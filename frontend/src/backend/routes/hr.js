// Espace RH : personnel, jours fériés, planning (semaine, mois, proposition, publication avec notifications,
// demandes de changement) et Mon espace (planning publié, disponibilités).
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, day } from '../mappers.js';

/* ------------------------------------------------------------------ salariés */
const BOOL = ['isPharmacist', 'spouseWorks', 'isCadre', 'foreign', 'ipmMember', 'notifyEmail', 'notifyWhatsapp'];
const DATES = ['birthDate', 'hireDate', 'trialEnd', 'contractEnd'];
const NUM = ['baseSalary', 'sursalaire', 'transportAllowance', 'housingAllowance', 'minCategorySalary', 'children', 'parts', 'savingsMonthly', 'workHoursWeek'];
const pascal = (k) => k.charAt(0).toUpperCase() + k.slice(1);
const camel = (k) => k.charAt(0).toLowerCase() + k.slice(1);
export const CONTRACTS = ['CDI', 'CDD', 'Stage', 'Journalier / temporaire', 'Contrat de prestation'];
const ST = { ACTIVE: 'Active', EXITED: 'Left', DELETED: 'Deleted' };

/** Salarié Java -> fiche du template (EmployeeID, FirstName, IsPharmacist: 'YES'…). */
export function employeeFromJava(r) {
  const out = { EmployeeID: r.id, Status: ST[r.status] || r.status, ExitDate: day(r.exitDate), ExitReason: r.exitReason || '', Username: r.username || '',
    EndingSoon: r.endingSoon || '', Availability: r.availability || {}, Documents: r.documents || [], CreatedAt: dt(r.createdAt),
    // fiche créée d'office avec le compte : à compléter (date d'entrée, salaire…) ; repasse à faux à l'enregistrement
    ToComplete: !!r.toComplete };
  Object.entries(r.data || {}).forEach(([k, v]) => {
    const K = k === 'userId' ? 'UserID' : pascal(k);
    out[K] = BOOL.includes(k) ? (v ? 'YES' : 'NO') : DATES.includes(k) ? day(v) : v ?? '';
  });
  out.OtherAllowances = r.data && r.data.otherAllowances ? r.data.otherAllowances : [];
  out.PlanningPosts = (r.data && r.data.planningPosts) || ['Officine'];
  out.WeekTemplate = (r.data && r.data.weekTemplate) || {};
  out.Name = [out.FirstName, out.LastName].filter(Boolean).join(' ');
  return out;
}

/** Fiche du template -> données Java (seuls les champs fournis sont envoyés). */
export function employeeToJava(b) {
  const out = {};
  Object.entries(b).forEach(([K, v]) => {
    if (['EmployeeID', 'Status', 'Username', 'EndingSoon', 'Availability', 'Documents', 'CreatedAt', 'Name', 'ExitDate', 'ExitReason', 'Pin', 'LeaveBalance', 'ToComplete'].includes(K)) return;
    const k = K === 'UserID' ? 'userId' : camel(K);
    if (BOOL.includes(k)) out[k] = v === true || v === 'YES';
    else if (DATES.includes(k)) out[k] = v || null;
    else if (NUM.includes(k)) out[k] = v === '' || v === null || v === undefined ? null : Number(v);
    else if (k === 'userId') out[k] = v || null;
    else if (k === 'planningPosts') out[k] = Array.isArray(v) ? v : (typeof v === 'string' && v ? JSON.parse(v) : null);
    else if (k === 'weekTemplate') out[k] = typeof v === 'string' ? (v ? JSON.parse(v) : {}) : v;
    else if (k === 'otherAllowances') out[k] = Array.isArray(v) ? v.map((a) => ({ label: a.label || a.Label || '', amount: Number(a.amount ?? a.Amount) || 0, taxable: a.taxable ?? a.Taxable !== 'NO' })) : null;
    else out[k] = v === '' ? null : v;
  });
  return out;
}

route('GET', '/hr/employees', async ({ query }) => ({ rows: (await java.get('/hr/employees', { all: !!query.all })).map(employeeFromJava), contracts: CONTRACTS }));
route('POST', '/hr/employees', async ({ body }) => {
  if (body.Pin !== undefined && Object.keys(body).length <= 4) throw new Error('Sur IGS Pharma v2, le pointage se fait par le QR code de la caisse : pas de code PIN de pointage.');
  const d = employeeToJava(body);
  const r = body.EmployeeID ? await java.put('/hr/employees/' + body.EmployeeID, d) : await java.post('/hr/employees', d);
  return { id: r.id, employee: employeeFromJava(r), mode: body.EmployeeID ? 'updated' : 'created' };
});
// fiches du personnel créées avec les comptes et encore à compléter (badge RH du titulaire)
route('GET', '/hr/todo', async () => java.get('/hr/todo'));
route('POST', '/hr/employees/:id/exit', async ({ params, body }) => { await java.post('/hr/employees/' + params.id + '/exit', { date: body.date || null, reason: body.reason || null }); return {}; });
route('POST', '/hr/employees/:id/reinstate', async ({ params, body }) => { await java.post('/hr/employees/' + params.id + '/reinstate', { reason: body.reason || null }); return {}; });
route('POST', '/hr/employees/:id/delete', async ({ params, body }) => { await java.post('/hr/employees/' + params.id + '/delete', { reason: body.reason || null }); return {}; });
route('POST', '/hr/employees/:id/duplicate', async ({ params }) => { const r = await java.post('/hr/employees/' + params.id + '/duplicate', {}); return { id: r.id, employee: employeeFromJava(r) }; });
route('POST', '/hr/employees/:id/documents', async ({ params, body }) => ({ documents: await java.post('/hr/employees/' + params.id + '/documents', { name: body.name, url: body.url }) }));
route('DELETE', '/hr/employees/:id/documents/:idx', async ({ params }) => ({ documents: await java.del('/hr/employees/' + params.id + '/documents/' + params.idx) }));
route('GET', '/hr/employees/:id/availability', async ({ params }) => {
  const r = await java.get('/hr/employees/' + params.id);
  return { name: [r.data.firstName, r.data.lastName].filter(Boolean).join(' '), employeeId: r.id, availability: r.availability || {} };
});
route('POST', '/hr/employees/:id/availability', async ({ params, body }) => ({ availability: await java.put('/hr/employees/' + params.id + '/availability', body.availability || {}) }));

route('GET', '/hr/users', async () => ({
  rows: (await java.all('/users', {}, 100, 5)).map((u) => ({ UserID: u.id, Username: u.username, Name: [u.firstName, u.lastName].filter(Boolean).join(' '), Role: (u.roles || []).map((x) => x.name).join(', ') })),
  staffCustomers: []
}));

route('GET', '/hr/register', async () => {
  const rows = (await java.get('/hr/employees', { all: true })).map(employeeFromJava);
  return { rows: rows.map((e) => ({ Matricule: e.Matricule, Nom: e.Name, Poste: e.Position, Contrat: e.ContractType, Categorie: e.EmpCategory, Entree: e.HireDate, FinContrat: e.ContractEnd, Sortie: e.ExitDate, Motif: e.ExitReason, IPRES: e.IpresNo, CSS: e.CssNo, Nationalite: e.Foreign === 'YES' ? 'Étrangère' : 'Sénégalaise' })) };
});

/* ------------------------------------------------------------------ jours fériés */
const KIND = { legal: 'legal', lunar: 'lunar', announced: 'announced' };
const holidayRow = (h) => ({ Date: day(h.date), Name: h.name, Kind: KIND[h.kind] || h.kind, Status: h.status });
route('GET', '/hr/holidays', async ({ query }) => ({ rows: (await java.get('/hr/holidays', { year: query.year || undefined })).map(holidayRow) }));
route('POST', '/hr/holidays', async ({ body }) => ({ rows: (await java.post('/hr/holidays', { date: body.date, name: body.name || null, action: body.action || null })).map(holidayRow) }));

/* ------------------------------------------------------------------ planning */
const rowFromJava = (r) => ({ EmployeeID: r.employeeId, Date: day(r.date), Start: r.start, End: r.end, Guard: r.guard ? 'YES' : 'NO', Post: r.post || 'Officine' });
const rowToJava = (r) => ({ employeeId: r.EmployeeID, date: r.Date, start: r.Start, end: r.End, guard: r.Guard === 'YES' || r.Guard === true, post: r.Post || 'Officine' });
const issueFromJava = (i) => ({ level: i.level, EmployeeID: i.employeeId || '', Date: day(i.date), msg: i.message });
const LEAVE_FR = { PAID: 'Congé payé', SICK: 'Maladie', ABSENCE: 'Absence' };

function planningFromJava(p) {
  return {
    monday: day(p.from), month: day(p.from).slice(0, 7), from: day(p.from), to: day(p.to),
    days: p.days.map((d) => ({ date: day(d.date), dow: d.dow, holiday: d.holiday || '' })),
    employees: p.employees.map((e) => ({ EmployeeID: e.id, Name: e.name, Position: e.position || '', WorkHoursWeek: e.workHoursWeek, IsPharmacist: e.isPharmacist ? 'YES' : 'NO',
      PlanningPosts: e.posts, WeekTemplate: e.weekTemplate || {}, expected: e.expectedMinutes, planned: e.plannedMinutes, HasEmail: e.hasEmail, HasPhone: e.hasPhone })),
    rows: p.rows.map(rowFromJava),
    leaves: (p.absences || []).map((a) => ({ EmployeeID: a.employeeId, DateFrom: day(a.from), DateTo: day(a.to), Type: LEAVE_FR[a.kind] || a.kind, Status: a.approved ? 'Approved' : 'Pending' })),
    issues: p.issues.map(issueFromJava), needs: p.needs,
    publication: p.publication ? { id: p.publication.id, version: p.publication.version, publishedAt: dt(p.publication.publishedAt), publishedBy: p.publication.publishedBy || '', outdated: p.publication.outdated } : null,
    pendingRequests: p.pendingRequests || 0
  };
}
const proposalFromJava = (r) => ({
  rows: r.rows.map(rowFromJava), issues: (r.issues || []).map(issueFromJava), summary: r.summary || {}, fairness: r.fairness || {},
  uncovered: (r.uncovered || []).map((u) => ({ Date: day(u.date), slot: u.slot, post: u.post, what: u.what, reason: u.reason })),
  why: (r.why || []).map((w) => ({ EmployeeID: w.employeeId, Date: day(w.date), Start: w.start, reason: w.reason }))
});
const addDays = (s, n) => { const d = new Date(s + 'T12:00:00'); d.setDate(d.getDate() + n); return d.toISOString().slice(0, 10); };

route('GET', '/hr/planning', async ({ query }) => planningFromJava(await java.get('/hr/planning/week', { date: query.date || undefined })));
route('POST', '/hr/planning', async ({ body }) => planningFromJava(await java.put('/hr/planning/week', { monday: body.monday, rows: (body.rows || []).map(rowToJava) })));
route('POST', '/hr/planning/templates', async ({ body }) => ({ rows: (await java.post('/hr/planning/templates', { from: body.monday, to: addDays(body.monday, 6), keepExisting: false })).map(rowFromJava) }));
route('POST', '/hr/planning/copy', async ({ body }) => ({ rows: (await java.post('/hr/planning/copy', { monday: body.monday })).map(rowFromJava) }));
route('POST', '/hr/planning/propose', async ({ body }) => proposalFromJava(await java.post('/hr/planning/propose', { monday: body.monday, constraints: body.constraints || [] })));
route('POST', '/hr/planning/request-change', async () => {
  throw new Error('Pour ajuster la proposition, renseignez les disponibilités du salarié (jours de repos, préférences, dates impossibles) puis relancez « Proposer un planning ».');
});
route('POST', '/hr/planning/needs', async ({ body }) => ({ rows: await java.put('/hr/settings/needs', body.rows || []) }));
route('GET', '/hr/planning/month', async ({ query }) => planningFromJava(await java.get('/hr/planning/month', { month: query.month || undefined })));
route('POST', '/hr/planning/month', async ({ body }) => planningFromJava(await java.put('/hr/planning/month', { month: body.month, rows: (body.rows || []).map(rowToJava) })));
route('POST', '/hr/planning/month/fill', async ({ body }) => {
  if (body.mode === 'week') return proposalFromJava(await java.post('/hr/planning/month/fill', { month: body.month, monday: body.monday || null, overwrite: !!body.overwrite }));
  const [y, m] = body.month.split('-').map(Number);
  const last = new Date(Date.UTC(y, m, 0)).getUTCDate();
  const rows = await java.post('/hr/planning/templates', { from: body.month + '-01', to: body.month + '-' + String(last).padStart(2, '0'), keepExisting: !body.overwrite });
  return { rows: rows.map(rowFromJava), issues: [] };
});

// publication : mail automatique à chaque salarié concerné, liens WhatsApp prêts à envoyer
const deliveryFromJava = (d) => ({ EmployeeID: d.employeeId, Name: d.name, EmailQueued: d.emailQueued, InApp: d.inApp, Phone: d.phone || '', WhatsAppURL: d.whatsappUrl || '', WhatsAppSent: !!d.whatsappSent });
route('POST', '/hr/planning/publish', async ({ body }) => {
  const r = await java.post('/hr/planning/publish', { from: body.from, to: body.to, message: body.message || null, notifyEveryone: !!body.notifyEveryone });
  return { version: r.version, employees: r.employees, changed: r.changed, emailsQueued: r.emailsQueued, deliveries: r.deliveries.map(deliveryFromJava) };
});

const KIND_FR = { CHANGE: 'Changement', SWAP: 'Échange', OFF: 'Absence', PREFERENCE: 'Préférence' };
const REQ_ST = { PENDING: 'Pending', ACCEPTED: 'Approved', REFUSED: 'Refused' };
const requestFromJava = (r) => ({ RequestID: r.id, EmployeeID: r.employeeId, Name: r.employeeName, Date: day(r.date), Kind: KIND_FR[r.kind] || r.kind, Message: r.message,
  Status: REQ_ST[r.status] || r.status, Answer: r.answer || '', DecidedBy: r.decidedBy || '', CreatedAt: dt(r.createdAt), delivery: r.delivery ? deliveryFromJava(r.delivery) : null });
route('GET', '/hr/planning/requests', async () => ({ rows: (await java.get('/hr/planning/requests')).map(requestFromJava) }));
route('POST', '/hr/planning/requests/:id/decide', async ({ params, body }) => ({ request: requestFromJava(await java.post('/hr/planning/requests/' + params.id + '/decide', { accept: !!body.accept, answer: body.answer || null })) }));

route('GET', '/hr/notification-settings', async () => { const s = await java.get('/hr/settings'); return { notifyEmail: s.notifyEmail, notifyWhatsapp: s.notifyWhatsapp }; });
route('POST', '/hr/notification-settings', async ({ body }) => { const s = await java.put('/hr/settings/notifications', { notifyEmail: !!body.notifyEmail, notifyWhatsapp: !!body.notifyWhatsapp }); return { notifyEmail: s.notifyEmail, notifyWhatsapp: s.notifyWhatsapp }; });

/* ------------------------------------------------------------------ Mon espace (planning) */
route('GET', '/me/planning-month', async ({ query }) => {
  const r = await java.get('/me/planning', { month: query.month || undefined });
  const year = String(r.month).slice(0, 4);
  const hols = await java.get('/me/holidays', { year }).catch(() => []);
  return { month: r.month, name: r.employeeName, rows: r.rows.map(rowFromJava), leaves: [], holidays: hols.filter((h) => h.status === 'confirmed').map(holidayRow) };
});
route('GET', '/me/availability', async () => ({ availability: await java.get('/me/availability') }));
route('POST', '/me/availability', async ({ body }) => ({ availability: await java.put('/me/availability', body.availability || {}) }));
route('GET', '/me/planning-requests', async () => ({ rows: (await java.get('/me/planning-requests')).map(requestFromJava) }));
route('POST', '/me/planning-requests', async ({ body }) => {
  const kind = Object.entries(KIND_FR).find(([, v]) => v === body.kind)?.[0] || body.kind || 'CHANGE';
  return { request: requestFromJava(await java.post('/me/planning-requests', { date: body.date || null, kind, message: body.message })) };
});
