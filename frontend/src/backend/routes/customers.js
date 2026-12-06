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
    PaymentMode: PAY_FR[l.method] || l.method || '', Notes: [l.comment, l.reference].filter(Boolean).join(' — '), Username: '', Balance: l.runningBalance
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
  await java.put('/customers/' + params.id, customerToJava({ CreditLimit: Number(body.limit) || 0 }, c));
  return {};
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

/* ------------------------------------------------------------- tiers payants */
route('GET', '/modules/insurers', async () => ({ rows: (await payersAndMembers()).payers.map(payerFromJava) }));
route('POST', '/modules/insurers', async ({ body }) => {
  const req = { name: String(body.Name || '').trim(), shortName: body.ShortName || null, kind: ['IPM', 'ASSURANCE', 'MUTUELLE', 'ENTREPRISE'].includes(String(body.Type || body.Kind).toUpperCase()) ? String(body.Type || body.Kind).toUpperCase() : 'IPM', defaultCoveragePct: Number(body.DefaultCoverage) || 0,
    phone: body.Phone || null, email: body.Email || null, address: body.Address || null, active: body.Status !== 'Inactive' };
  const p = body.InsurerID ? await java.put('/third-party-payers/' + body.InsurerID, req) : await java.post('/third-party-payers', req);
  return { id: p.id, mode: body.InsurerID ? 'updated' : 'created' };
});
