// Clients : fiches, compte (dette / avoir), règlements, relevé, historique d'achats ; tiers payants (assureurs).
import { route } from '../registry.js';
import { java } from '../http.js';
import { customerFromJava, customerToJava, payerFromJava, saleFromJava, payMethod, dt } from '../mappers.js';
import { payersAndMembers, knownProducts } from './pos.js';

const KIND_FR = { CHARGE: 'Vente à crédit', PAYMENT: 'Règlement', CREDIT: 'Avoir', ADJUSTMENT: 'Ajustement' };
const PAY_FR = { CASH: 'Espèces', WAVE: 'Wave', ORANGE_MONEY: 'Orange Money', FREE_MONEY: 'Free Money', CARD: 'Carte bancaire', CHEQUE: 'Chèque', TRANSFER: 'Virement' };

async function customersWithInsurers() {
  const [rows, pm] = await Promise.all([java.all('/customers', {}, 200, 50), payersAndMembers()]);
  const names = Object.fromEntries(pm.payers.map((p) => [p.id, p.name]));
  return rows.map((c) => { const x = customerFromJava(c, pm.members); return { ...x, InsurerName: names[x.InsurerID] || '' }; });
}

route('GET', '/modules/customers', async () => ({ rows: await customersWithInsurers() }));

route('POST', '/modules/customers', async ({ body }) => {
  let saved;
  if (body.CustomerID) {
    const existing = await java.get('/customers/' + body.CustomerID);
    saved = await java.put('/customers/' + body.CustomerID, customerToJava(body, existing));
  } else {
    saved = await java.post('/customers', customerToJava(body));
  }
  // affiliation à un tiers payant (assureur, matricule, taux) : adhérent lié au client
  if (body.InsurerID && body.MemberNo) {
    const ms = await java.all('/third-party-payers/' + body.InsurerID + '/members', { q: body.MemberNo }, 100, 2).catch(() => []);
    const m = ms.find((x) => x.customerId === saved.id || String(x.memberNumber) === String(body.MemberNo));
    const req = { name: saved.name, memberNumber: String(body.MemberNo).trim(), customerId: saved.id, coveragePct: body.Coverage !== '' && body.Coverage !== undefined ? Number(body.Coverage) : null, active: true };
    if (m) await java.put('/third-party-payers/' + body.InsurerID + '/members/' + m.id, req);
    else await java.post('/third-party-payers/' + body.InsurerID + '/members', req);
  }
  return { id: saved.id, mode: body.CustomerID ? 'updated' : 'created', customer: customerFromJava(saved) };
});

route('DELETE', '/modules/customers/:id', async ({ params }) => {
  const c = await java.get('/customers/' + params.id);
  await java.put('/customers/' + params.id, customerToJava({ Status: 'Inactive' }, c));
  return { message: 'Client désactivé (son historique est conservé).' };
});

function accountOf(c, st) {
  const balance = Number(st ? st.balance : c.balance) || 0;
  const entries = (st ? st.lines : []).slice().reverse().map((l, i) => ({
    EntryID: i, DateTime: dt(l.date), Kind: l.type, KindLabel: KIND_FR[l.type] || l.type, Amount: Number(l.amount) || 0,
    PaymentMode: PAY_FR[l.method] || l.method || '', Notes: [l.comment, l.reference].filter(Boolean).join(' — '), Username: l.userName || '', Balance: l.runningBalance
  }));
  return {
    customer: customerFromJava(c),
    entries,
    balances: { debt: Math.max(0, balance), avoir: Math.max(0, -balance) },
    creditAllowed: Number(c.creditLimit) > 0,
    orders: []
  };
}

route('GET', '/customers/:id/account', async ({ params }) => {
  const [c, st] = await Promise.all([java.get('/customers/' + params.id), java.get('/customers/' + params.id + '/statement').catch(() => null)]);
  return accountOf(c, st);
});

// règlement d'une dette (« rembourser le crédit ») : encaissé dans la session de caisse si espèces
route('POST', '/customers/:id/credit-payment', async ({ params, body }) => {
  await java.post('/customers/' + params.id + '/payments', { amount: Math.round(Number(body.amount)), method: payMethod(body.mode || 'Espèces'), reference: body.reference || null, comment: body.notes || null });
  const [c, st] = await Promise.all([java.get('/customers/' + params.id), java.get('/customers/' + params.id + '/statement')]);
  return accountOf(c, st);
});

route('POST', '/customers/:id/credit-limit', async ({ params, body }) => {
  const c = await java.get('/customers/' + params.id);
  await java.put('/customers/' + params.id, customerToJava({ CreditLimit: Math.max(0, Math.round(Number(body.limit) || 0)) }, c));
  // compte à jour (la fenêtre « Compte client » le réaffiche)
  const [c2, st] = await Promise.all([java.get('/customers/' + params.id), java.get('/customers/' + params.id + '/statement').catch(() => null)]);
  return accountOf(c2, st);
});

route('GET', '/customers/:id/statement', async ({ params, query }) => {
  const [c, st] = await Promise.all([java.get('/customers/' + params.id), java.get('/customers/' + params.id + '/statement')]);
  const month = String(query.month || new Date().toISOString().slice(0, 7));
  const lines = st.lines || [];
  const before = lines.filter((l) => dt(l.date).slice(0, 7) < month);
  const inMonth = lines.filter((l) => dt(l.date).slice(0, 7) === month);
  const opening = before.length ? before[before.length - 1].runningBalance : 0;
  const closing = inMonth.length ? inMonth[inMonth.length - 1].runningBalance : opening;
  return {
    customer: customerFromJava(c), month, opening, closing,
    entries: inMonth.map((l, i) => ({ EntryID: i, DateTime: dt(l.date), Kind: l.type, KindLabel: KIND_FR[l.type] || l.type, Amount: l.amount, PaymentMode: PAY_FR[l.method] || l.method || '', Notes: [l.comment, l.reference].filter(Boolean).join(' — ') }))
  };
});

route('GET', '/customers/:id/history', async ({ params }) => {
  const [c, sales] = await Promise.all([java.get('/customers/' + params.id), java.all('/sales', { customerId: params.id, status: 'COMPLETED' }, 100, 5)]);
  const bills = sales.map((s) => saleFromJava(s, knownProducts()).bill);
  return { customer: customerFromJava(c), bills, totals: { visits: bills.length, spend: bills.reduce((a, b) => a + b.GrandTotal, 0) } };
});

/* ------------------------------------------------------------- crédits clients */
const creditRow = (r) => ({
  CustomerID: r.customerId, CustomerName: r.name, Mobile: r.phone || '', WhatsApp: r.whatsapp || r.phone || '', Active: r.active,
  CreditLimit: r.creditLimit, Debt: r.debt, Avoir: r.avoir, Available: r.available, Charged: r.charged, Paid: r.paid,
  CreditSales: r.creditSales, LastCharge: r.lastChargeAt ? dt(r.lastChargeAt) : '', LastPayment: r.lastPaymentAt ? dt(r.lastPaymentAt) : '',
  DebtSince: r.debtSince ? dt(r.debtSince) : '', Overdue: r.overdue, Insurer: r.insurer || '',
  OverLimit: r.creditLimit > 0 && r.debt > r.creditLimit
});

route('GET', '/customer-credits', async () => {
  const o = await java.get('/customer-credits');
  return {
    totals: { debt: o.totalDebt, avoir: o.totalAvoir, debtors: o.debtors, creditClients: o.creditClients, limits: o.totalLimits,
      overdue: o.overdue, overdueClients: o.overdueClients, paidThisMonth: o.paidThisMonth, overdueDays: o.overdueDays },
    rows: o.rows.map(creditRow)
  };
});

async function creditDetail(id) {
  const d = await java.get('/customers/' + id + '/credit');
  const lines = (d.statement && d.statement.lines) || [];
  return {
    customer: customerFromJava(d.customer), debt: d.debt, avoir: d.avoir, available: d.available, creditLimit: d.customer.creditLimit,
    debtSince: d.debtSince ? dt(d.debtSince) : '', insurer: d.insurer || '',
    open: (d.openCredits || []).map((o) => ({ SaleID: o.saleId || '', SaleNo: o.saleNumber || '', DateTime: dt(o.date), Amount: o.amount, Remaining: o.remaining, Notes: o.comment || '' })),
    entries: lines.slice().reverse().map((l, i) => ({
      EntryID: i, MovementID: l.id || '', SaleID: l.saleId || '', Method: l.method || '', Reference: l.reference || '', Comment: l.comment || '',
      DateTime: dt(l.date), Kind: l.type, KindLabel: KIND_FR[l.type] || l.type, Amount: Number(l.amount) || 0,
      PaymentMode: PAY_FR[l.method] || (l.method === 'CREDIT' ? 'Crédit client' : l.method) || '', Notes: [l.comment, l.reference].filter(Boolean).join(' — '),
      Username: l.userName || '', Balance: l.runningBalance
    }))
  };
}

// ajustement du solde (montant signé : + augmente la dette, − la diminue), motif obligatoire
route('POST', '/customers/:id/credit-adjust', async ({ params, body }) => {
  const amount = Math.round(Number(body.amount));
  if (!amount) throw new Error('Montant de l\'ajustement invalide.');
  await java.post('/customers/' + params.id + '/adjustments', { amount, reason: String(body.reason || '').trim() });
  return creditDetail(params.id);
});
// versement modifié (montant, mode, référence) ou supprimé : la caisse clôturée du versement est recalculée
route('PUT', '/customers/:id/credit-payments/:mid', async ({ params, body }) => {
  await java.put('/customers/' + params.id + '/payments/' + params.mid, { amount: Math.round(Number(body.amount)), method: payMethod(body.mode || 'Espèces'),
    reference: body.reference || null, comment: body.notes || null, reason: String(body.reason || '').trim() });
  return creditDetail(params.id);
});
route('POST', '/customers/:id/credit-payments/:mid/delete', async ({ params, body }) => {
  await java.post('/customers/' + params.id + '/payments/' + params.mid + '/delete', { reason: String(body.reason || '').trim() });
  return creditDetail(params.id);
});

route('GET', '/customers/:id/credit', async ({ params }) => creditDetail(params.id));

// remboursement (partiel ou total) : espèces dans la caisse ouverte ; Wave, OM... rattachés à la caisse ouverte
route('POST', '/customers/:id/credit-repayment', async ({ params, body }) => {
  const amount = Math.round(Number(body.amount));
  if (!(amount > 0)) throw new Error('Montant du remboursement invalide.');
  await java.post('/customers/' + params.id + '/payments', { amount, method: payMethod(body.mode || 'Espèces'), reference: body.reference || null, comment: body.notes || 'Remboursement du crédit' });
  return creditDetail(params.id);
});

/* ------------------------------------------------------------- tiers payants */
route('GET', '/modules/insurers', async () => ({ rows: (await payersAndMembers()).payers.map(payerFromJava) }));
route('POST', '/modules/insurers', async ({ body }) => {
  const req = { name: String(body.Name || '').trim(), shortName: body.ShortName || null, kind: ['IPM', 'ASSURANCE', 'MUTUELLE', 'ENTREPRISE'].includes(String(body.Type || body.Kind).toUpperCase()) ? String(body.Type || body.Kind).toUpperCase() : 'IPM', defaultCoveragePct: Number(body.DefaultCoverage) || 0,
    phone: body.Phone || null, email: body.Email || null, address: body.Address || null, active: body.Status !== 'Inactive',
    // bordereau du mois écoulé établi et envoyé par e-mail le 1er du mois (absent : réglage inchangé)
    autoMonthly: body.AutoMonthly === undefined ? null : body.AutoMonthly === 'YES' || body.AutoMonthly === true };
  const p = body.InsurerID ? await java.put('/third-party-payers/' + body.InsurerID, req) : await java.post('/third-party-payers', req);
  return { id: p.id, mode: body.InsurerID ? 'updated' : 'created' };
});
