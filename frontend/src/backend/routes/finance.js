// Finances : dépenses (justificatifs), comptes de trésorerie (banque) et leurs mouvements, vue d'ensemble,
// résultat estimé, TVA, créances clients.
import { route } from '../registry.js';
import { java, call } from '../http.js';
import { day, dt, alias } from '../mappers.js';

const today = () => new Date().toISOString().slice(0, 10);
const list = (r) => (Array.isArray(r) ? r : (r && r.content) || []);
const monthStart = (d = new Date()) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-01`;

/* ------------------------------------------------------------------ dépenses */
let cats = null;
async function categories() { if (!cats) cats = list(await java.get('/finance/expense-categories')); return cats; }
async function categoryId(label) {
  const all = await categories();
  const l = String(label || '').trim().toLowerCase();
  const c = all.find((x) => x.label.toLowerCase() === l || x.code.toLowerCase() === l) || all.find((x) => x.label.toLowerCase().includes(l));
  if (c) return c.id;
  const created = await java.post('/finance/expense-categories', { code: l.toUpperCase().replace(/[^A-Z0-9]+/g, '_').slice(0, 30) || 'AUTRE', label: String(label).trim(), kind: 'OPERATING' });
  cats = null;
  return created.id;
}
const METHOD = { 'Espèces': 'CASH', Wave: 'WAVE', 'Orange Money': 'ORANGE_MONEY', 'Free Money': 'FREE_MONEY', 'Carte bancaire': 'CARD', 'Chèque': 'CHEQUE', Virement: 'TRANSFER' };
const METHOD_FR = Object.fromEntries(Object.entries(METHOD).map(([k, v]) => [v, k]));
/** Origine de l'argent dépensé (serveur : PaidFrom). */
export const FUND_SOURCES = {
  CASH_REGISTER: 'Caisse (recettes du jour)', CASH_FLOAT: 'Fond de caisse', WORKING_CAPITAL: 'Fond de roulement', BANK: 'Compte bancaire',
  MOBILE_MONEY: 'Compte Wave / Orange Money', DEPOSITS: 'Versements (recettes remises)', OTHER: 'Autre origine'
};

function expenseFromJava(e) {
  return {
    ExpenseID: alias(e.number, e.id), ExpenseUUID: e.id, Date: day(e.expenseDate), Category: e.categoryLabel, CategoryID: e.categoryId, PaidTo: e.beneficiary || '',
    Label: e.label, Amount: e.amount, VatAmount: e.vatAmount, PaymentMode: METHOD_FR[e.paymentMethod] || e.paymentMethod, PaidFrom: e.paidFrom,
    PaidFromLabel: FUND_SOURCES[e.paidFrom] || e.paidFrom,
    ShiftID: e.sessionId || '', AccountID: e.bankAccountId || '', Reference: e.reference || '', AttachmentURL: e.attachmentMediaId ? '/api/v1/media/' + e.attachmentMediaId + '/content' : '',
    Cancelled: e.status === 'CANCELLED' ? 'YES' : 'NO', CancelReason: e.cancelReason || '', Kind: 'Expense', Source: 'Saisie', CreatedBy: e.createdBy || '', CreatedAt: dt(e.createdAt)
  };
}
const mediaId = (url) => { const m = String(url || '').match(/media\/([0-9a-f-]{36})/); return m ? m[1] : null; };

async function expenseRequest(x) {
  const mode = x.PaymentMode || x.mode || 'Espèces';
  const method = METHOD[mode] || 'CASH';
  const account = x.AccountID || x.accountId || null;
  // origine choisie dans le formulaire ; à défaut (anciens écrans) : déduite du mode et du compte
  const from = FUND_SOURCES[x.PaidFrom || x.paidFrom] ? (x.PaidFrom || x.paidFrom) : method === 'CASH' && !account ? 'CASH_REGISTER' : account ? 'BANK' : 'OTHER';
  const label = String(x.Label || x.label || x.PaidTo || x.paidTo || x.Category || x.category || 'Dépense').trim().slice(0, 300);
  return {
    expenseDate: x.Date || x.date || today(), categoryId: x.CategoryID || x.categoryId || await categoryId(x.Category || x.category), label,
    beneficiary: (x.PaidTo || x.paidTo || null), amount: Math.round(Number(x.Amount ?? x.amount)), vatAmount: Math.round(Number(x.VatAmount ?? x.vatAmount) || 0),
    paymentMethod: method, paidFrom: from, bankAccountId: from === 'BANK' ? account : null, reference: x.Reference || x.reference || null,
    attachmentMediaId: mediaId(x.AttachmentURL)
  };
}

route('GET', '/modules/expenses', async () => ({ rows: (await java.all('/finance/expenses', {}, 200, 10)).map(expenseFromJava) }));
route('POST', '/modules/expenses', async ({ body }) => {
  const e = await java.post('/finance/expenses', await expenseRequest(body));
  return { id: alias(e.number, e.id), mode: 'created' };
});
// correction : la dépense est annulée (motif) puis ressaisie, l'historique reste visible
route('POST', '/finance/expenses/:id/correct', async ({ params, body }) => {
  await java.post('/finance/expenses/' + params.id + '/cancel', { reason: 'Correction : ' + String(body.reason || '').slice(0, 280) });
  const e = await java.post('/finance/expenses', await expenseRequest(body));
  return { id: alias(e.number, e.id) };
});
route('POST', '/finance/expenses/:id/cancel', async ({ params, body }) => { await java.post('/finance/expenses/' + params.id + '/cancel', { reason: body.reason || 'Annulation' }); return {}; });
route('DELETE', '/modules/expenses/:id', async ({ params }) => { await java.post('/finance/expenses/' + params.id + '/cancel', { reason: 'Supprimée par l\'utilisateur' }); return {}; });
route('GET', '/finance/expenses/last-account', async () => ({ accountId: '' }));

// catégories de dépenses : créées et renommées par la pharmacie (désactivée = plus proposée, historique gardé)
const KIND_FR = { OPERATING: 'Fonctionnement', PETTY: 'Petite dépense', ENERGY: 'Énergie (Woyofal, eau)', SALARY: 'Salaires', TAX: 'Impôts et taxes', BANK: 'Frais bancaires', OTHER: 'Autre' };
export { KIND_FR as EXPENSE_KINDS };
route('GET', '/finance/expense-categories', async () => { cats = null; return { rows: (await categories()).map((c) => ({ ...c, kindLabel: KIND_FR[c.kind] || c.kind })) }; });
route('POST', '/finance/expense-categories', async ({ body }) => {
  const label = String(body.label || '').trim();
  if (!label) throw new Error('Nom de la catégorie obligatoire.');
  const code = label.toUpperCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[^A-Z0-9]+/g, '_').replace(/^_|_$/g, '').slice(0, 30) || 'AUTRE';
  const c = await java.post('/finance/expense-categories', { code, label, kind: body.kind || 'OPERATING' });
  cats = null;
  return c;
});
route('PUT', '/finance/expense-categories/:id', async ({ params, body }) => {
  const c = await java.put('/finance/expense-categories/' + params.id, { code: body.code, label: String(body.label || '').trim(), kind: body.kind || 'OPERATING', active: body.active !== false, sortOrder: body.sortOrder ?? null });
  cats = null;
  return c;
});

// justificatif joint (photo, PDF) : stocké par le serveur, lien vers le média
route('POST', '/uploads', async ({ body }) => {
  const bin = atob(String(body.base64 || '').replace(/^data:[^,]*,/, ''));
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  const form = new FormData();
  form.append('file', new Blob([bytes], { type: body.type || 'application/octet-stream' }), body.name || 'justificatif');
  const m = await call('POST', '/finance/attachments', undefined, { form });
  return { url: '/api/v1/media/' + m.id + '/content', id: m.id };
});

/* ---------------------------------------------------------- comptes de trésorerie */
const accountRow = (a) => ({ AccountID: a.id, Name: a.name, Kind: a.bankName || 'Banque', Number: a.accountNumber || '', OpeningBalance: a.openingBalance, StartDate: day(a.openingDate), Balance: a.balance, Status: a.active ? 'Active' : 'Closed', IsMain: 'NO', AccountingCode: '' });
route('GET', '/finance/accounts', async () => ({ rows: list(await java.get('/finance/bank-accounts')).map(accountRow) }));
route('POST', '/finance/accounts', async ({ body }) => {
  const req = { name: body.name, bankName: body.kind || 'Banque', accountNumber: body.accountingCode || null, openingBalance: Math.round(Number(body.openingBalance) || 0), openingDate: body.startDate || null, active: body.status !== 'Closed' };
  if (body.accountId) await java.put('/finance/bank-accounts/' + body.accountId, req); else await java.post('/finance/bank-accounts', req);
  return {};
});

const TX_FR = { DEPOSIT: 'Versement', WITHDRAWAL: 'Retrait', FEE: 'Frais', TRANSFER_IN: 'Virement reçu', TRANSFER_OUT: 'Virement émis', SUPPLIER_PAYMENT: 'Paiement fournisseur', EXPENSE: 'Dépense', PAYER_PAYMENT: 'Règlement tiers payant', CHEQUE: 'Chèque' };
const OUT = ['WITHDRAWAL', 'FEE', 'TRANSFER_OUT', 'SUPPLIER_PAYMENT', 'EXPENSE', 'CHEQUE'];
route('GET', '/finance/accounts/:id/statement', async ({ params, query }) => {
  const [accs, txs] = await Promise.all([java.get('/finance/bank-accounts'), java.all('/finance/bank-accounts/' + params.id + '/transactions', {}, 200, 10)]);
  const a = list(accs).find((x) => x.id === params.id);
  let bal = a ? a.openingBalance : 0;
  let rows = txs.slice().sort((x, y) => String(x.operationDate).localeCompare(String(y.operationDate))).map((t) => {
    const amount = OUT.includes(t.type) ? -t.amount : t.amount;
    bal += amount;
    return { id: t.id, date: day(t.operationDate), type: TX_FR[t.type] || t.type, label: t.label, ref: t.receiptNumber || '', amount, balance: bal, source: t.refType ? String(t.refType).toLowerCase() : 'move', auto: !!t.refType, editable: false, cancelled: false };
  });
  if (query.from) rows = rows.filter((r) => r.date >= query.from);
  if (query.to) rows = rows.filter((r) => r.date <= query.to);
  if (query.direction === 'in') rows = rows.filter((r) => r.amount > 0);
  if (query.direction === 'out') rows = rows.filter((r) => r.amount < 0);
  if (query.q) rows = rows.filter((r) => (r.label + ' ' + r.ref).toLowerCase().includes(String(query.q).toLowerCase()));
  return { account: a ? accountRow(a) : { AccountID: params.id }, rows: rows.reverse() };
});

// mouvements : virement entre comptes, entrée / sortie, ajustement au solde réel
route('POST', '/finance/moves', async ({ body }) => {
  const base = { operationDate: body.date || today(), label: String(body.label || 'Mouvement').slice(0, 300), receiptNumber: body.reference || null };
  if (body.kind === 'transfer') {
    await java.post('/finance/bank-accounts/' + body.accountId + '/operations', { ...base, type: 'TRANSFER_OUT', amount: Math.round(Number(body.amount)), targetAccountId: body.toAccountId });
  } else if (body.kind === 'adjust') {
    const a = list(await java.get('/finance/bank-accounts')).find((x) => x.id === body.accountId);
    const diff = Math.round(Number(body.realBalance) - (a ? a.balance : 0));
    if (!diff) return {};
    await java.post('/finance/bank-accounts/' + body.accountId + '/operations', { ...base, type: diff > 0 ? 'DEPOSIT' : 'WITHDRAWAL', depositKind: diff > 0 ? 'AUTRE' : null, amount: Math.abs(diff), label: 'Ajustement au solde réel : ' + base.label });
  } else {
    await java.post('/finance/bank-accounts/' + body.accountId + '/operations', { ...base, type: body.direction === 'in' ? 'DEPOSIT' : 'WITHDRAWAL', depositKind: body.direction === 'in' ? 'AUTRE' : null, amount: Math.round(Number(body.amount)) });
  }
  return {};
});

/* ---------------------------------------------------------------- vue d'ensemble */
function resultOf(s, bills = 0) {
  return {
    from: s.from, to: s.to, bills, salesTtc: s.revenue, salesHt: s.netRevenue - s.vatCollected, costOfSales: s.costOfSales, grossMargin: s.grossMargin,
    marginPct: Number(s.grossMarginPct) || 0, otherRevenue: 0, charges: s.expenses, stockLosses: 0, result: s.operatingResult, linesWithoutCost: 0
  };
}
async function summary(from, to) {
  const [s, k] = await Promise.all([java.get('/finance/summary', { from, to }), java.get('/dashboard/kpis', { from, to }).catch(() => ({ sales: 0 }))]);
  return { s, r: resultOf(s, k.sales) };
}

// charges récurrentes (loyer, salaires…) : la dépense du mois est inscrite une seule fois par le serveur
const recurringRow = (c) => ({
  RecurringID: c.id, Label: c.label, Category: c.categoryLabel || '', Amount: c.amount, VatAmount: c.vatAmount, DayOfMonth: c.dayOfMonth,
  StartMonth: c.startMonth, AccountID: c.bankAccountId || '', LastPeriod: c.lastPeriod || '', Periods: c.periods, Status: c.active ? 'Active' : 'Inactive'
});
route('POST', '/finance/recurring', async ({ body }) => {
  if (!String(body.Label || '').trim()) throw new Error('Libellé obligatoire.');
  if (!body.Category) throw new Error('Catégorie obligatoire.');
  const req = {
    label: String(body.Label).trim(), categoryId: await categoryId(body.Category), beneficiary: body.Beneficiary || null,
    amount: Math.round(Number(body.Amount) || 0), vatAmount: Math.round(Number(body.VatAmount) || 0),
    dayOfMonth: Math.min(28, Math.max(1, Math.round(Number(body.DayOfMonth) || 1))), startMonth: String(body.StartMonth || '').slice(0, 7),
    bankAccountId: body.AccountID || null, active: body.Status !== 'Inactive'
  };
  const r = body.RecurringID ? await java.put('/finance/recurring-charges/' + body.RecurringID, req) : await java.post('/finance/recurring-charges', req);
  return { recurring: recurringRow(r) };
});

route('GET', '/finance/overview', async () => {
  const now = new Date();
  const yearFrom = new Date(now.getFullYear() - 1, now.getMonth() + 1, 1);
  const from12 = `${yearFrom.getFullYear()}-${String(yearFrom.getMonth() + 1).padStart(2, '0')}-01`;
  const [year, month, fy, accs, rec] = await Promise.all([
    java.get('/finance/summary', { from: from12, to: today() }),
    summary(monthStart(), today()),
    summary(`${now.getFullYear()}-01-01`, today()),
    java.get('/finance/bank-accounts').catch(() => []),
    java.get('/finance/recurring-charges').catch(() => [])
  ]);
  const purchByMonth = {};
  const months = (year.monthly || []).map((p) => ({ Month: p.month, Sales: p.revenue, Expenses: p.expenses, Purchases: purchByMonth[p.month] || 0, SalesMinusSpend: p.revenue - p.expenses }));
  const cur = months.find((x) => x.Month === today().slice(0, 7)) || { Month: today().slice(0, 7), Sales: month.s.revenue, Expenses: month.s.expenses, Purchases: month.s.purchasesTtc, SalesMinusSpend: month.s.revenue - month.s.expenses - month.s.purchasesTtc };
  cur.Purchases = month.s.purchasesTtc;
  cur.SalesMinusSpend = cur.Sales - cur.Expenses - cur.Purchases;
  const accounts = list(accs).map(accountRow);
  return {
    months, month: cur, accounts, result: month.r, fiscalYear: fy.r,
    receivables: { insurers: year.payerReceivables, suppliers: year.supplierDebts, customers: year.customerReceivables },
    drawers: 0, available: accounts.filter((a) => a.Status === 'Active').reduce((a, x) => a + x.Balance, 0), recurring: (rec || []).map(recurringRow)
  };
});

route('GET', '/finance/result', async ({ query }) => {
  const f = query.from || monthStart();
  const t = query.to || today();
  const days = Math.round((Date.parse(t) - Date.parse(f)) / 86400000);
  const shift = (d, n) => { const x = new Date(d + 'T12:00:00'); x.setDate(x.getDate() + n); return x.toISOString().slice(0, 10); };
  const prevTo = shift(f, -1);
  const prevFrom = shift(prevTo, -days);
  const ly = (d) => String(Number(d.slice(0, 4)) - 1) + d.slice(4);
  const [c, p, l] = await Promise.all([summary(f, t), summary(prevFrom, prevTo), summary(ly(f), ly(t))]);
  return { current: c.r, previous: p.r, lastYear: l.r };
});

route('GET', '/finance/vat', async ({ query }) => {
  const f = query.from || monthStart();
  const t = query.to || today();
  const s = await java.get('/finance/summary', { from: f, to: t });
  const row = { Month: f.slice(0, 7), Collected: s.vatCollected, Deductible: s.vatDeductible, Payable: s.vatDue };
  return { rows: [row], totals: { collected: s.vatCollected, deductible: s.vatDeductible, payable: s.vatDue } };
});

route('GET', '/finance/customer-accounts', async () => {
  const rows = await java.all('/customers', {}, 200, 20);
  return { rows: rows.filter((c) => c.balance !== 0).map((c) => ({ CustomerID: c.id, CustomerName: c.name, Mobile: c.phone || '', debt: Math.max(0, c.balance), avoir: Math.max(0, -c.balance), CreditLimit: c.creditLimit })) };
});
