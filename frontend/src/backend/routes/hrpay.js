// Espace RH, lots 3 et 4 : congés, présences, contrats, avances, épargne, paie, tableau de bord, Mon espace.
// Chaque action qui prévient le personnel (congé accordé ou refusé, avance versée, bulletin disponible, salaire versé…)
// renvoie les envois : ils s'affichent dans la fenêtre « Personnel prévenu » avec un bouton « Informer via WhatsApp ».
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, day } from '../mappers.js';
import { employeeFromJava, employeeToJava } from './hr.js';

/* ------------------------------------------------------------------ envois (mail, WhatsApp) */
const delivery = (d) => ({ EmployeeID: d.employeeId, Name: d.name, EmailQueued: d.emailQueued, InApp: d.inApp, Phone: d.phone || '', WhatsAppURL: d.whatsappUrl || '', WhatsAppSent: !!d.whatsappSent });
/** Ouvre la fenêtre « Personnel prévenu » (composant HrNotified, monté dans la mise en page). */
export function announce(title, list) {
  const rows = (list || []).filter(Boolean).map(delivery);
  if (rows.length && typeof window !== 'undefined') window.dispatchEvent(new CustomEvent('igs-hr-notified', { detail: { title, rows } }));
}

/* ------------------------------------------------------------------ tableau de bord, cloche */
route('GET', '/hr/dashboard', async () => {
  const d = await java.get('/hr/dashboard');
  return { ...d, byContract: d.byContract || [], byPosition: d.byPosition || [], leavesByType: d.leavesByType || [] };
});

route('GET', '/hr/alerts', async () => {
  const safe = (p) => p.catch(() => null);
  const [reqs, week, emps, lv, adv, att] = await Promise.all([
    safe(java.get('/hr/planning/requests')), safe(java.get('/hr/planning/week')), safe(java.get('/hr/employees')),
    safe(java.get('/hr/leaves')), safe(java.get('/hr/advances')),
    safe(java.get('/hr/attendance', { from: addDays(today(), -7), to: today(), onlyFlagged: true }))
  ]);
  const rows = [];
  const pendLeaves = (lv || []).filter((l) => l.status === 'PENDING').length;
  if (pendLeaves) rows.push({ label: pendLeaves + ' demande(s) de congé à traiter', to: '/hr?tab=leave' });
  const pendAdv = (adv || []).filter((a) => a.status === 'REQUESTED').length;
  if (pendAdv) rows.push({ label: pendAdv + ' demande(s) d\'avance', to: '/hr?tab=adv' });
  const pendReq = (reqs || []).filter((r) => r.status === 'PENDING').length;
  if (pendReq) rows.push({ label: pendReq + ' demande(s) de planning en attente', to: '/hr?tab=plan' });
  if (week && week.publication && week.publication.outdated) rows.push({ label: 'Planning de la semaine modifié depuis sa publication : republiez pour prévenir le personnel', to: '/hr?tab=plan' });
  (emps || []).filter((e) => e.endingSoon).forEach((e) => rows.push({ label: [e.data.firstName, e.data.lastName].join(' ') + ' : ' + e.endingSoon, to: '/hr?tab=emp' }));
  // fiches créées d'office avec les comptes (Mon espace, pointage) : à compléter par le titulaire
  const toComplete = (emps || []).filter((e) => e.toComplete).length;
  if (toComplete) rows.push({ label: toComplete + (toComplete > 1 ? ' fiches du personnel à compléter (comptes créés)' : ' fiche du personnel à compléter (compte créé)'), to: '/hr?tab=emp&todo=1' });
  const flagged = att ? att.rows.reduce((a, r) => a + r.days.reduce((b, d) => b + d.punches.filter((p) => p.flag && !p.verified).length, 0), 0) : 0;
  if (flagged) rows.push({ label: flagged + ' pointage(s) à vérifier', to: '/hr?tab=att&flag=1' });
  return { rows };
});

/* ------------------------------------------------------------------ fiche détaillée */
route('GET', '/hr/employees/:id/detail', async ({ params }) => {
  const safe = (p, d) => p.catch(() => d);
  const [r, ctr, lv, adv] = await Promise.all([java.get('/hr/employees/' + params.id), safe(java.get('/hr/employees/' + params.id + '/contracts'), []),
    safe(java.get('/hr/leaves', { employeeId: params.id }), []), safe(java.get('/hr/advances'), [])]);
  return { employee: employeeFromJava(r), contracts: ctr, leaves: lv.map(leaveRow), advances: adv.filter((a) => a.employeeId === params.id).map(advanceRow), slips: [], usage: {} };
});

/* ------------------------------------------------------------------ congés */
const LEAVE_ST = { PENDING: 'Pending', APPROVED: 'Approved', REFUSED: 'Rejected', CANCELLED: 'Cancelled' };
const leaveRow = (l) => ({ LeaveID: l.id, Number: l.number, EmployeeID: l.employeeId, Name: l.employeeName, Type: l.type, DateFrom: day(l.from), DateTo: day(l.to),
  Days: Number(l.days), Paid: l.paid ? 'YES' : 'NO', Status: LEAVE_ST[l.status] || l.status, Reason: l.reason || '', DecidedBy: l.decidedBy || '', DecisionNote: l.decisionNote || '',
  BalanceAfter: l.balanceAfter === null || l.balanceAfter === undefined ? null : Number(l.balanceAfter), CreatedAt: dt(l.createdAt) });
const TYPES = ['Congé payé', 'Maladie', 'Permission (événement familial)', 'Congé de maternité', 'Congé sans solde', 'Absence injustifiée', 'Autre absence'];
const leaveResult = (r, title) => {
  if (r.needForce) return { needForce: true, balance: Number(r.balance), days: Number(r.days) };
  announce(title, [r.delivery]);
  return { id: r.leave && r.leave.id, days: Number(r.days), removed: r.removed };
};

route('GET', '/hr/leaves', async () => ({ rows: (await java.get('/hr/leaves')).map(leaveRow), types: TYPES }));
route('POST', '/hr/leaves', async ({ body }) => leaveResult(await java.post('/hr/leaves', { employeeId: body.employeeId, type: body.type, from: body.from, to: body.to,
  reason: body.reason || null, approve: body.approve !== false, force: !!body.force }), 'Congé enregistré'));
route('POST', '/hr/leaves/:id/decide', async ({ params, body }) => leaveResult(await java.post('/hr/leaves/' + params.id + '/decide', { approve: !!body.approve, note: body.note || null, force: !!body.force }),
  body.approve ? 'Congé accordé' : 'Congé refusé'));
route('POST', '/hr/leaves/:id/cancel', async ({ params, body }) => { await java.post('/hr/leaves/' + params.id + '/cancel', { reason: body.reason || null }); return { ok: true }; });
route('GET', '/hr/leaves/:id/whatsapp', async ({ params }) => delivery(await java.get('/hr/leaves/' + params.id + '/whatsapp')));
const balances = (b) => ({ threshold: b.threshold, rows: b.rows.map((x) => ({ EmployeeID: x.employeeId, Name: x.name, Acquired: x.acquired === null ? null : Number(x.acquired),
  Taken: Number(x.taken), Asked: Number(x.asked), Balance: x.balance === null ? null : Number(x.balance), ToTake: x.toTake })) });
route('GET', '/hr/leave-balances', async () => balances(await java.get('/hr/leave-balances')));
route('POST', '/hr/leave-threshold', async ({ body }) => balances(await java.put('/hr/leave-threshold', { threshold: Math.round(Number(body.threshold) || 0) })));

/* ------------------------------------------------------------------ présences */
const today = () => new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 10);
const addDays = (s, n) => { const d = new Date(s + 'T12:00:00'); d.setDate(d.getDate() + n); return d.toISOString().slice(0, 10); };
const attRow = (r) => ({ EmployeeID: r.employeeId, Name: r.name, Position: r.position || '', CanPunch: r.canPunch, daysPresent: r.daysPresent, minutes: r.minutes, planned: r.planned,
  late: r.late, lateDays: r.lateDays, absent: r.absent, days: r.days.map((d) => ({ ...d, date: day(d.date), punches: d.punches.map((p) => ({ ...p, flag: p.flag || '' })) })) });
async function clock() {
  const ref = await java.get('/attendance/reference').catch(() => null);
  return { enabled: true, lat: ref ? ref.latitude : null, lng: ref ? ref.longitude : null, radius: ref ? ref.radiusM : 300, source: ref ? ref.source : '' };
}
route('GET', '/hr/attendance', async ({ query }) => {
  const [a, c] = await Promise.all([java.get('/hr/attendance', { from: query.from || undefined, to: query.to || undefined, onlyFlagged: !!query.onlyFlagged }), clock()]);
  return { from: day(a.from), to: day(a.to), clock: c, rows: a.rows.map(attRow) };
});
// Cadre du pointage : rayon (300 m au plus) et repère recalé sur la position relevée sur place
route('POST', '/hr/clock-settings', async ({ body }) => {
  if (body.radius) await java.put('/attendance/radius', { radiusM: Math.round(Number(body.radius)) });
  if (body.moved && body.lat !== null && body.lat !== undefined && body.lng !== null && body.lng !== undefined) {
    await java.put('/attendance/location', { latitude: Number(body.lat), longitude: Number(body.lng) });
  }
  return { clock: await clock() };
});
route('POST', '/hr/punches', async ({ body }) => { await java.post('/hr/punches', { employeeId: body.employeeId, dateTime: String(body.dateTime).replace(' ', 'T'), kind: body.kind, reason: body.reason }); return { ok: true }; });
route('PUT', '/hr/punches/:id', async ({ params, body }) => { await java.put('/hr/punches/' + params.id, { time: body.time, reason: body.reason }); return { ok: true }; });
route('POST', '/hr/punches/:id/delete', async ({ params, body }) => { await java.post('/hr/punches/' + params.id + '/delete', { reason: body.reason }); return { ok: true }; });
route('POST', '/hr/punches/:id/verify', async ({ params }) => { await java.post('/hr/punches/' + params.id + '/verify', {}); return { ok: true }; });

/* ------------------------------------------------------------------ contrats, certificat */
route('GET', '/hr/contracts/options', async () => java.get('/hr/contracts/options'));
route('POST', '/hr/contracts/check', async ({ body }) => {
  const { employee, ...contract } = body;
  return java.post('/hr/contracts/check', { contract, employee: employee || null });
});
route('POST', '/hr/contracts', async ({ body }) => java.post('/hr/contracts', body));
route('POST', '/hr/hire', async ({ body }) => {
  const c = body.contract || {};
  const emp = await java.post('/hr/employees', employeeToJava({ ...body.employee, ContractType: c.Type || 'CDI', HireDate: c.StartDate || '', Position: c.Position || body.employee.Position }));
  const r = await java.post('/hr/contracts', { ...c, EmployeeID: emp.id });
  return { employeeId: emp.id, contractId: r.contractId, warnings: r.warnings, steps: r.steps };
});
route('GET', '/hr/employees/:id/contracts', async ({ params }) => ({ rows: await java.get('/hr/employees/' + params.id + '/contracts') }));
route('POST', '/hr/contracts/:id/status', async ({ params, body }) => java.post('/hr/contracts/' + params.id + '/status', { status: body.status, date: body.date || null, ref: body.ref || null, reason: body.reason || null }));
route('POST', '/hr/contracts/:id/extend', async ({ params, body }) => java.post('/hr/contracts/' + params.id + '/extend', { kind: body.kind, endDate: body.endDate || null, startDate: body.startDate || null, reason: body.reason || null }));
route('GET', '/hr/contracts/:id/document', async ({ params }) => java.get('/hr/contracts/' + params.id + '/document'));
route('GET', '/hr/employees/:id/certificate', async ({ params }) => java.get('/hr/employees/' + params.id + '/certificate'));

/* ------------------------------------------------------------------ comptes d'où part l'argent */
route('GET', '/hr/pay-accounts', async () => {
  const banks = await java.get('/finance/bank-accounts').catch(() => []);
  const list = Array.isArray(banks) ? banks : banks.content || [];
  return { rows: [
    { AccountID: 'CASH', Name: 'Ma caisse ouverte (espèces)', Kind: 'Coffre', IsMain: 'YES', Status: 'Active' },
    ...list.filter((a) => a.active).map((a, i) => ({ AccountID: a.id, Name: a.name, Kind: 'Banque', IsMain: i === 0 ? 'YES' : 'NO', Status: 'Active' })),
    { AccountID: 'OTHER', Name: 'Hors caisse (Wave, Orange Money, autre)', Kind: 'Mobile', IsMain: 'NO', Status: 'Active' }
  ] };
});

/* ------------------------------------------------------------------ avances, épargne */
const ADV_ST = { REQUESTED: 'Requested', PAID: 'Paid', REFUSED: 'Refused', CANCELLED: 'Cancelled' };
const advanceRow = (a) => ({ AdvID: a.id, Number: a.number, EmployeeID: a.employeeId, Name: a.employeeName, Amount: a.amount, Reason: a.reason || '', Status: ADV_ST[a.status] || a.status,
  PaidDate: day(a.paidDate), SlipID: a.slipId || '', Source: a.source || '', Note: a.note || '', CreatedAt: dt(a.createdAt) });
route('GET', '/hr/advances', async () => ({ rows: (await java.get('/hr/advances')).map(advanceRow) }));
route('POST', '/hr/advances', async ({ body }) => {
  const r = await java.post('/hr/advances', { employeeId: body.employeeId, amount: Math.round(Number(body.amount) || 0), reason: body.reason || null, pay: true, accountId: body.accountId || 'OTHER', date: body.date || null });
  announce('Avance versée', [r.delivery]);
  return { id: r.advance.id };
});
route('POST', '/hr/advances/:id/pay', async ({ params, body }) => {
  const r = await java.post('/hr/advances/' + params.id + '/pay', { amount: body.amount ? Math.round(Number(body.amount)) : null, accountId: body.accountId || 'OTHER', date: body.date || null });
  announce('Avance versée', [r.delivery]);
  return { id: params.id };
});
route('POST', '/hr/advances/:id/refuse', async ({ params, body }) => { const r = await java.post('/hr/advances/' + params.id + '/refuse', { note: body.note || null }); announce('Avance refusée', [r.delivery]); return { ok: true }; });
route('POST', '/hr/advances/:id/cancel', async ({ params, body }) => { await java.post('/hr/advances/' + params.id + '/cancel', { reason: body.reason }); return { ok: true }; });
route('GET', '/hr/savings', async () => {
  const s = await java.get('/hr/savings');
  return { rows: s.rows.map((x) => ({ EmployeeID: x.employeeId, Name: x.name, Monthly: x.monthly, Balance: x.balance })),
    moves: s.moves.map((m) => ({ SavID: m.id, EmployeeID: m.employeeId, Name: m.name, Date: day(m.date), Kind: m.kind === 'DEPOSIT' ? 'deposit' : 'withdraw', Amount: m.amount, Cancelled: m.cancelled ? 'YES' : 'NO', CancelReason: m.cancelReason || '' })) };
});
route('POST', '/hr/savings/give', async ({ body }) => {
  const r = await java.post('/hr/savings/give', { employeeId: body.employeeId, amount: Math.round(Number(body.amount) || 0), accountId: body.accountId || 'OTHER', date: body.date || null });
  announce('Épargne remise', [r.delivery]);
  return { ok: true };
});
route('POST', '/hr/savings/:id/cancel', async ({ params, body }) => { await java.post('/hr/savings/' + params.id + '/cancel', { reason: body.reason }); return { ok: true }; });

/* ------------------------------------------------------------------ paie */
const RUN_ST = { DRAFT: 'Draft', VALIDATED: 'Validated', PAID: 'Paid' };
const runRow = (r) => ({ RunID: r.id, Period: r.period, Status: RUN_ST[r.status] || r.status, TotalGross: r.totalGross, TotalNet: r.totalNet, TotalEmployer: r.totalEmployer,
  CreatedBy: r.createdBy, ValidatedBy: r.validatedBy || '', ValidatedAt: dt(r.validatedAt), PayDate: day(r.payDate), ReopenReason: r.reopenReason || '' });
const slipRow = (s) => ({ SlipID: s.id, Number: s.number, RunID: s.runId, Period: s.period, EmployeeID: s.employeeId, EmployeeName: s.employeeName, vars: s.vars || {}, result: s.result || {},
  Gross: s.gross, Net: s.net, NetToPay: s.netToPay, EmployerCost: s.employerCost, Note: s.note || '', Paid: s.paid, PaidStatus: s.paidStatus });
const payRow = (p) => ({ PayID: p.id, Kind: p.kind === 'SALARY' ? 'salary' : 'organism', SlipID: p.slipId || '', Organism: p.organism || '', Amount: p.amount, Date: day(p.date),
  Reference: p.reference || '', Source: p.source, Cancelled: p.cancelled ? 'YES' : 'NO', CancelReason: p.cancelReason || '' });
route('GET', '/hr/runs', async () => ({ rows: (await java.get('/hr/runs')).map(runRow) }));
route('POST', '/hr/runs', async ({ body }) => ({ id: (await java.post('/hr/runs', { period: body.period })).id }));
route('GET', '/hr/runs/:id', async ({ params }) => {
  const r = await java.get('/hr/runs/' + params.id);
  return { run: runRow(r.run), slips: r.slips.map(slipRow), payments: r.payments.map(payRow), organisms: r.organisms, recurringSalaryWarning: '' };
});
route('DELETE', '/hr/runs/:id', async ({ params }) => { await java.del('/hr/runs/' + params.id); return { ok: true }; });
route('POST', '/hr/runs/:id/recompute', async ({ params }) => { await java.post('/hr/runs/' + params.id + '/recompute', {}); return { ok: true }; });
route('POST', '/hr/runs/:id/validate', async ({ params }) => {
  const r = await java.post('/hr/runs/' + params.id + '/validate', {});
  announce('Paie validée : bulletins disponibles', r.deliveries);
  return { ok: true };
});
route('POST', '/hr/runs/:id/reopen', async ({ params, body }) => { await java.post('/hr/runs/' + params.id + '/reopen', { reason: body.reason }); return { ok: true }; });
route('POST', '/hr/runs/:id/pay', async ({ params, body }) => {
  const r = await java.post('/hr/runs/' + params.id + '/pay', { slipIds: body.slipIds || [], accountId: body.accountId || 'OTHER', date: body.date || null, reference: body.reference || null });
  announce('Salaires versés', r.deliveries);
  return { paid: r.count };
});
route('POST', '/hr/runs/:id/organisms', async ({ params, body }) => ({ id: (await java.post('/hr/runs/' + params.id + '/organisms', { organism: body.organism, amount: body.amount ? Math.round(Number(body.amount)) : null,
  accountId: body.accountId || 'OTHER', date: body.date || null, reference: body.reference || null })).id }));
route('POST', '/hr/payments/:id/cancel', async ({ params, body }) => { await java.post('/hr/payments/' + params.id + '/cancel', { reason: body.reason }); return { ok: true }; });
route('GET', '/hr/runs/:id/declarations', async ({ params }) => {
  const d = await java.get('/hr/runs/' + params.id + '/declarations');
  return { ...d, run: runRow(d.run) };
});
route('PUT', '/hr/slips/:id', async ({ params, body }) => ({ slip: slipRow(await java.put('/hr/slips/' + params.id, body)) }));
route('GET', '/hr/slips/:id/whatsapp', async ({ params }) => delivery(await java.get('/hr/slips/' + params.id + '/whatsapp')));
route('GET', '/hr/params', async () => ({ params: await java.get('/hr/params') }));
route('GET', '/hr/params/default', async () => ({ params: await java.get('/hr/params/default') }));
route('POST', '/hr/params', async ({ body }) => ({ params: await java.put('/hr/params', body.params || {}) }));
route('POST', '/hr/simulate', async ({ body }) => ({ result: await java.post('/hr/simulate', {
  baseSalary: Math.round(Number(body.BaseSalary) || 0), sursalaire: Math.round(Number(body.Sursalaire) || 0), transportAllowance: Math.round(Number(body.TransportAllowance) || 0),
  housingAllowance: Math.round(Number(body.HousingAllowance) || 0), otherAllowances: (body.OtherAllowances || []).map((a) => ({ label: a.label || '', amount: Number(a.amount) || 0, taxable: a.taxable !== 'NO' && a.taxable !== false })),
  maritalStatus: body.MaritalStatus || 'Célibataire', children: Number(body.Children) || 0, spouseWorks: body.SpouseWorks === 'YES', parts: Number(body.Parts) || 0,
  isCadre: body.IsCadre === 'YES', ipmMember: body.IpmMember !== 'NO', hireDate: body.HireDate || null, contractType: body.ContractType || 'CDI', period: body.period || null, vars: body.vars || {}
}) }));

/* ------------------------------------------------------------------ Mon espace */
const slipDoc = (d) => ({ ...slipRow(d.slip), result: { ...d.slip.result, employee: d.employee || (d.slip.result || {}).employee }, netInWords: d.netInWords, validated: d.validated, status: RUN_ST[d.status] || d.status });
route('GET', '/hr/slips/:id', async ({ params }) => ({ slip: slipDoc(await java.get('/hr/slips/' + params.id)) }));
route('GET', '/me', async ({ query }) => {
  const r = await java.get('/me/hr', { month: query.month || undefined });
  if (!r.linked) return { linked: false };
  const att = r.attendance || { minutes: 0, daysPresent: 0, days: [] };
  const t = r.today || { minutes: 0, plan: [], punches: [], late: 0, open: false };
  return {
    linked: true, month: r.month,
    employee: { EmployeeID: r.employee.id, Name: r.employee.name, Position: r.employee.position || '', LeaveBalance: r.employee.leaveBalance === null ? null : Number(r.employee.leaveBalance) },
    today: { ...t, punches: (t.punches || []).map((p) => ({ id: p.id, time: p.time, kind: p.kind })) },
    clock: { enabled: true, radiusM: (r.clock && r.clock.radiusM) || 300, reference: (r.clock && r.clock.reference) || 'NONE' },
    attendance: { minutes: att.minutes, daysPresent: att.daysPresent, days: (att.days || []).map((d) => ({ ...d, date: day(d.date) })) },
    leaves: r.leaves.map(leaveRow), leaveTypes: r.leaveTypes, advances: r.advances.map(advanceRow),
    savings: { monthly: r.savings.monthly, balance: r.savings.balance, moves: r.savings.moves.map((m) => ({ SavID: m.id, Date: day(m.date), Kind: m.kind === 'DEPOSIT' ? 'deposit' : 'withdraw', Amount: m.amount })) },
    payslips: r.payslips.map((s) => ({ SlipID: s.id, Number: s.number, Period: s.period, Gross: s.gross, Net: s.net, NetToPay: s.netToPay, Status: RUN_ST[s.status] || s.status })),
    planning: (r.planning || []).map((x) => ({ Date: day(x.date), Start: x.start, End: x.end, Guard: x.guard ? 'YES' : 'NO', Post: x.post })),
    holidays: Object.entries(r.holidays || {}).map(([d, n]) => ({ Date: d, Name: n })),
    mustChangeCode: false, phoneUser: false
  };
});
// Pointage, toujours à la pharmacie (300 m au plus, contrôlé par le serveur) : QR tournant de la caisse principale (ou
// son code à 6 chiffres), ou position du téléphone seule. Hors du rayon ou sans position, le serveur refuse.
const WHERE = {
  IN_ZONE: (r) => `à la pharmacie${r.distanceM !== null && r.distanceM !== undefined ? ' (' + r.distanceM + ' m)' : ''}`,
  NO_REFERENCE: () => 'distance non contrôlée (position de la pharmacie pas encore enregistrée)'
};
const uuid = () => (crypto.randomUUID ? crypto.randomUUID() : ([1e7] + -1e3 + -4e3 + -8e3 + -1e11).replace(/[018]/g, (c) => (c ^ (Math.random() * 16) >> (c / 4)).toString(16)));
const geoOf = (g) => ({ latitude: g ? g.lat : null, longitude: g ? g.lng : null, accuracyM: g && g.accuracy !== undefined && g.accuracy !== null ? Math.round(g.accuracy) : null });
const punchResult = (r) => ({ kind: r.kind === 'OUT' ? 'out' : 'in', at: dt(r.recordedAt), where: (WHERE[r.locationStatus] || (() => ''))(r), flag: r.locationStatus !== 'IN_ZONE', method: r.method });
route('POST', '/me/punch', async ({ body }) => {
  if (!body.qrPayload) throw new Error('Scannez le QR code affiché sur la caisse principale, ou tapez son code à 6 chiffres.');
  return punchResult(await java.post('/attendance/check', { clientUuid: uuid(), kind: body.kind === 'OUT' ? 'OUT' : 'IN', qrPayload: String(body.qrPayload), ...geoOf(body.geo) }));
});
route('POST', '/me/punch-position', async ({ body }) => punchResult(await java.post('/attendance/check-position', { clientUuid: uuid(), kind: body.kind === 'OUT' ? 'OUT' : 'IN', ...geoOf(body.geo) })));
route('POST', '/me/leaves', async ({ body }) => {
  const r = await java.post('/me/leaves', { type: body.type, from: body.from, to: body.to, reason: body.reason || null });
  return { id: r.leave.id, days: Number(r.days) };
});
route('POST', '/me/advances', async ({ body }) => ({ id: (await java.post('/me/advances', { amount: Math.round(Number(body.amount) || 0), reason: body.reason || null })).advance.id }));
route('GET', '/me/slips/:id', async ({ params }) => ({ slip: slipDoc(await java.get('/me/slips/' + params.id)) }));
route('POST', '/me/code', async () => { throw new Error('Pas de code de pointage sur IGS Pharma v2 : le pointage se fait par QR code.'); });
