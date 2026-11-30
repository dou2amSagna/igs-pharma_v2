// Caisse : chargement du poste, ventes, commandes en attente (ventes « HELD »), proformas.
import { route } from '../registry.js';
import { java, ApiError } from '../http.js';
import { saleFromJava, payMethod, shiftFromJava, customerFromJava, payerFromJava, dt } from '../mappers.js';
import { loadCatalog, catalogRefs, categoryFromJava } from './catalog.js';
import { settingsCache } from '../settings.js';

const uuid = () => (crypto.randomUUID ? crypto.randomUUID() : 'xxxxxxxx-xxxx-4xxx-8xxx-xxxxxxxxxxxx'.replace(/x/g, () => ((Math.random() * 16) | 0).toString(16)));
const list = (r) => (Array.isArray(r) ? r : (r && r.content) || []);

// produits du dernier chargement : libellés, unités et catégories des lignes de vente
let productsById = {};
export const rememberProducts = (rows) => { productsById = Object.fromEntries(rows.map((p) => [p.ProductID, p])); };
export const knownProducts = () => productsById;

/** Assureurs (tiers payants) et adhérents liés aux clients. */
export async function payersAndMembers() {
  const payers = list(await java.get('/third-party-payers').catch(() => []));
  const members = [];
  await Promise.all(payers.filter((p) => p.active).map(async (p) => {
    const ms = await java.all('/third-party-payers/' + p.id + '/members', {}, 200, 10).catch(() => []);
    members.push(...ms);
  }));
  return { payers, members };
}

export async function currentShift() {
  try { return await java.get('/cash-sessions/current'); } catch (e) { if (e instanceof ApiError && (e.status === 404 || e.status === 409)) return null; throw e; }
}

const heldToOrder = (s) => ({
  OrderID: s.id, OrderNo: s.number, DateTime: dt(s.createdAt), OrderType: s.orderType || 'Vente directe', TableNumber: '',
  CustomerID: s.customerId || '', CustomerName: s.customerName || 'Client de passage', Mobile: s.customerPhone || '',
  ItemCount: (s.lines || []).length, Subtotal: s.subtotal, DiscountAmount: s.discountTotal, GrandTotal: s.total,
  Status: 'Held', Notes: s.notes || '', CreatedBy: s.cashierName || '', InsurerID: s.payerId || '', CoverageRate: Number(s.coveragePct) || 0
});

route('GET', '/pos/bootstrap', async () => {
  const [products, refs, custs, pm, held, shift, settings] = await Promise.all([
    loadCatalog(),
    catalogRefs(),
    java.all('/customers', { active: true }, 200, 50).catch(() => []),
    payersAndMembers(),
    java.get('/sales/held').catch(() => []),
    currentShift().catch(() => null),
    settingsCache.load()
  ]);
  rememberProducts(products);
  return {
    products: products.filter((p) => p.Status === 'Active'),
    categories: refs.cats.filter((c) => c.active).map(categoryFromJava),
    tables: [],
    customers: custs.map((c) => customerFromJava(c, pm.members)),
    insurers: pm.payers.filter((p) => p.active).map(payerFromJava),
    prescribers: [],
    countingLots: {},
    heldOrders: list(held).map(heldToOrder),
    openShift: shiftFromJava(shift),
    refreshedAt: dt(new Date().toISOString()),
    settings
  };
});

/** Panier du template -> SaleRequest Java. */
async function saleRequest(p, extra = {}) {
  const items = p.items || [];
  if (!items.length) throw new Error('Le panier est vide.');
  const edited = items.find((i) => i.priceEdited);
  if (edited) throw new Error('Le prix d\'un article ne se modifie pas à la caisse sur IGS Pharma v2 : corrigez le prix sur la fiche produit.');
  const lines = items.map((i) => {
    const unit = !i.unit || i.unit === 'box' ? 'BOX' : 'UNIT';
    if (unit === 'UNIT' && String(i.unit) !== 'L1' && String(i.unit) !== 'unit') throw new Error('Un seul niveau de détail (plaquette, sachet…) est géré par article.');
    return { productId: i.productId, mode: unit, quantity: Math.round(Number(i.qty)), discountAmount: Math.round(Number(i.itemDiscount) || 0) || null };
  });
  let memberId = null;
  if (p.insurerId) {
    const ms = await java.get('/third-party-payers/' + p.insurerId + '/members', { q: p.memberNo, size: 20 });
    const m = list(ms).find((x) => String(x.memberNumber).toLowerCase() === String(p.memberNo || '').trim().toLowerCase());
    memberId = m ? m.id : (await java.post('/third-party-payers/' + p.insurerId + '/members', {
      name: p.customerName && p.customerName !== 'Client de passage' ? p.customerName : (p.patientName || 'Adhérent ' + p.memberNo),
      memberNumber: String(p.memberNo || '').trim(), customerId: p.customerId || null, coveragePct: Number(p.coverageRate) || null
    })).id;
  }
  const pct = p.discountType === 'Percent' ? Number(p.discountValue) || 0 : 0;
  const amt = p.discountType !== 'Percent' ? Math.round(Number(p.discountValue) || 0) : 0;
  const rxRef = p.prescriptionRef || '';
  return {
    clientUuid: uuid(),
    kind: 'SALE',
    orderType: (p.orderType || '').slice(0, 20) || null,
    lines,
    discountPct: pct || null,
    discountAmount: amt || null,
    customerId: p.customerId || null,
    customerName: p.customerName && p.customerName !== 'Client de passage' ? p.customerName : (p.patientName || null),
    customerPhone: p.customerMobile || null,
    payerId: p.insurerId || null,
    memberId,
    prescription: p.rxVerified || rxRef || p.prescriberName ? { verified: !!p.rxVerified, number: rxRef || p.coverageRef || null, prescriber: p.prescriberName || null } : null,
    notes: [p.notes, p.discountReason ? 'Motif de remise : ' + p.discountReason : ''].filter(Boolean).join(' — ') || null,
    heldSaleId: p.sourceOrderId || null,
    quoteId: p.quoteId || null,
    ...extra
  };
}

route('POST', '/sales', async ({ body }) => {
  const req = await saleRequest(body);
  // montant dû calculé par le serveur (remises, part du tiers payant) : la monnaie rendue sort des espèces
  const preview = await java.post('/sales/preview', { ...req, payments: [] });
  const due = preview.patientAmount;
  const pays = (body.payments || []).filter((x) => Number(x.amount) > 0).map((x) => ({ method: payMethod(x.mode), amount: Math.round(Number(x.amount)), reference: x.reference || null }));
  const paid = pays.reduce((a, x) => a + x.amount, 0);
  if (paid < due) throw new Error('Montant payé insuffisant : ' + due.toLocaleString('fr-FR') + ' attendus.');
  let change = paid - due;
  let cashTendered = null;
  const cash = pays.find((x) => x.method === 'CASH');
  if (change > 0) {
    if (!cash || cash.amount < change) throw new Error('Seules les espèces permettent de rendre la monnaie.');
    cashTendered = cash.amount;
    cash.amount -= change;
  }
  const payments = pays.filter((x) => x.amount > 0);
  if (!payments.length && due > 0) throw new Error('Ajoutez un paiement.');
  const s = await java.post('/sales', { ...req, payments, cashTendered });
  const out = saleFromJava(s, knownProducts());
  return out;
});

route('POST', '/sales/preview', async ({ body }) => {
  const s = await java.post('/sales/preview', { ...(await saleRequest(body)), payments: [] });
  return saleFromJava(s, knownProducts());
});

/* --------------------------------------------------------- commandes en attente */
route('POST', '/orders/hold', async ({ body }) => {
  const s = await java.post('/sales/hold', await saleRequest(body));
  const held = await java.get('/sales/held').catch(() => []);
  return { orderId: s.id, kotNumbers: [], heldOrders: list(held).map(heldToOrder) };
});

route('GET', '/orders/:id', async ({ params }) => {
  const s = await java.get('/sales/' + params.id);
  const sale = saleFromJava(s, knownProducts());
  return {
    order: { ...heldToOrder(s), DiscountType: Number(s.discountTotal) > 0 ? 'Amount' : 'Percent', DiscountValue: 0 },
    items: sale.items.map((it) => ({ ...it, SaleUnit: it.SaleUnit === 'unit' ? 'L1' : 'box' }))
  };
});

route('POST', '/orders/:id/cancel', async ({ params }) => {
  await java.del('/sales/held/' + params.id);
  const held = await java.get('/sales/held').catch(() => []);
  return { heldOrders: list(held).map(heldToOrder) };
});

route('GET', '/modules/orders', async () => ({ rows: list(await java.get('/sales/held').catch(() => [])).map(heldToOrder) }));

/* ------------------------------------------------------------------- proformas */
route('POST', '/quotes', async ({ body }) => {
  const s = await java.post('/sales/quotes', await saleRequest(body, { kind: 'QUOTE' }));
  const q = saleFromJava(s, knownProducts());
  return { quote: { ...q.bill, QuoteID: s.id, QuoteNo: s.number, Status: 'Open' }, items: q.items, id: s.id, number: s.number };
});
