// Caisse : chargement du poste, ventes, commandes en attente (ventes « HELD »), proformas.
import { route } from '../registry.js';
import { java, ApiError } from '../http.js';
import { saleFromJava, payMethod, shiftFromJava, customerFromJava, payerFromJava, dt } from '../mappers.js';
import { loadCatalog, catalogRefs, categoryFromJava } from './catalog.js';
import { settingsCache } from '../settings.js';
import { prescriberFromJava } from './regulatory.js';
import { collectOrder } from './customerorders.js';
import { countersBoard, placeOnCounter, dispensingTicket } from './counters.js';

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

const promoRound = (v) => Math.max(5, Math.round(v / 5) * 5);
/**
 * Promotion en cours (meilleur prix du serveur) : la caisse affiche le prix promo, le prix normal barré et le % ;
 * les prix des conditionnements plus petits baissent dans la même proportion. Le serveur applique le même prix.
 */
function withPromo(p, promos) {
  const pm = promos[p.ProductID];
  const base = Number(p.SellingPrice) || 0;
  if (!pm || !(pm.price < base)) return p;
  // même calcul que le serveur (SaleService.promoUnit) : prix de détail × prix promo / prix normal, arrondi à 5 F
  const unitPromo = (v) => Math.min(v, promoRound((v * pm.price) / base));
  const retail = Number(p.UnitPrice) > 0 ? Number(p.UnitPrice) : 0;
  let pk = p.Packaging;
  try {
    const lv = typeof pk === 'string' ? JSON.parse(pk || '[]') : pk;
    if (Array.isArray(lv) && lv.length) {
      // niveau de détail sans prix propre : le serveur vend au prix de détail de la fiche
      const adj = lv.map((l, i) => (Number(l.price) > 0 ? { ...l, price: unitPromo(Number(l.price)) } : i === 0 && retail ? { ...l, price: unitPromo(retail) } : l));
      pk = typeof p.Packaging === 'string' ? JSON.stringify(adj) : adj;
    }
  } catch (e) { /* conditionnement illisible : inchangé */ }
  return { ...p, SellingPrice: pm.price, Packaging: pk, UnitPrice: retail ? unitPromo(retail) : p.UnitPrice,
    Promo: { id: pm.promotionId, name: pm.name, base, pct: pm.pct, endsOn: pm.endsOn || '' } };
}

route('GET', '/pos/bootstrap', async ({ query }) => {
  const [products, refs, custs, pm, held, shift, settings, prescribers, counters, promos] = await Promise.all([
    loadCatalog({ fresh: query.fresh === '1' }),
    catalogRefs(),
    java.all('/customers', { active: true }, 200, 50).catch(() => []),
    payersAndMembers(),
    java.get('/sales/held').catch(() => []),
    currentShift().catch(() => null),
    settingsCache.load(),
    java.get('/prescribers').then((r) => r.map(prescriberFromJava)).catch(() => []),
    countersBoard().catch(() => []),
    java.get('/promotions/active').catch(() => ({}))
  ]);
  rememberProducts(products);
  return {
    products: products.filter((p) => p.Status === 'Active').map((p) => withPromo(p, promos || {})),
    categories: refs.cats.filter((c) => c.active).map(categoryFromJava),
    tables: counters,
    customers: custs.map((c) => customerFromJava(c, pm.members)),
    insurers: pm.payers.filter((p) => p.active).map(payerFromJava),
    prescribers: prescribers.filter((x) => x.Status === 'Active'),
    countingLots: {},
    heldOrders: list(held).map(heldToOrder).map((o) => ({ ...o, TableNumber: (counters.find((c) => c.OpenOrder && c.OpenOrder.OrderID === o.OrderID) || {}).TableNumber || '' })),
    openShift: shiftFromJava(shift),
    refreshedAt: dt(new Date().toISOString()),
    settings
  };
});

/** Panier du template -> SaleRequest Java. */
async function saleRequest(p, extra = {}) {
  const items = p.items || [];
  if (!items.length) throw new Error('Le panier est vide.');
  const lines = items.map((i) => {
    const unit = !i.unit || i.unit === 'box' ? 'BOX' : 'UNIT';
    if (unit === 'UNIT' && String(i.unit) !== 'L1' && String(i.unit) !== 'unit') throw new Error('Un seul niveau de détail (plaquette, sachet…) est géré par article.');
    // prix modifié à la caisse : le serveur garde le prix catalogue sur la ligne et contrôle le droit (ou la validation PIN)
    const edited = !!i.priceEdited;
    // article à prix libre (frais de livraison de la boutique en ligne) : prix saisi envoyé, sans être un prix modifié
    return { productId: i.productId, mode: unit, quantity: Math.round(Number(i.qty)), discountAmount: Math.round(Number(i.itemDiscount) || 0) || null,
      unitPrice: edited || i.freePrice ? Math.round(Number(i.price) || 0) : null, priceNote: edited ? String(i.priceNote || '').trim().slice(0, 200) || null : null,
      // « Vendre quand même » à la caisse : au-delà du stock, le serveur passe le manque en stock négatif (à régulariser)
      outOfStock: i.outOfStock ? true : null };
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
    // taux affiché (et éventuellement corrigé selon le bon de prise en charge) : le serveur calcule la part avec lui
    coveragePct: p.insurerId && p.coverageRate !== '' && p.coverageRate !== null && p.coverageRate !== undefined
      ? Math.min(100, Math.max(0, Number(p.coverageRate) || 0)) : null,
    // contrôle d'ordonnance + ordonnancier (patient, prescripteur de l'annuaire, date de l'ordonnance)
    prescription: p.rxVerified || rxRef || p.prescriberName || p.prescriberId || p.patientName ? {
      verified: !!p.rxVerified, number: rxRef || p.coverageRef || null, prescriber: p.prescriberName || null,
      patientName: p.patientName || null, patientAddress: p.patientAddress || null, prescriberId: p.prescriberId || null, rxDate: p.rxDate || null
    } : null,
    notes: [p.notes, p.discountReason ? 'Motif de remise : ' + p.discountReason : ''].filter(Boolean).join(' — ') || null,
    heldSaleId: p.sourceOrderId || null,
    quoteId: QUOTE_IDS[p.quoteId] || p.quoteId || null,
    approvals: p.approvals && Object.keys(p.approvals).length ? p.approvals : null,
    ...extra
  };
}

/** Vente complète prête à envoyer (lignes, paiements, monnaie rendue) : utilisée en ligne et à la synchro hors ligne. */
export async function buildSale(body, clientUuid) {
  const req = await saleRequest(body);
  if (clientUuid) {
    req.clientUuid = clientUuid;
    // vente faite pendant une coupure : les produits sont déjà partis, un stock dépassé passe en négatif (à régulariser)
    req.lines.forEach((l) => { l.outOfStock = true; });
  }
  // montant dû calculé par le serveur (remises, part du tiers payant) : la monnaie rendue sort des espèces
  const preview = await java.post('/sales/preview', { ...req, payments: [] });
  const due = preview.patientAmount;
  // tiers payant : la part patient affichée à la caisse doit être celle du serveur. Sinon le trop-perçu repartait en
  // « monnaie » et le patient payait tout pendant que l'organisme était aussi facturé : la caisse reprend le bon montant.
  if (body.insurerId && body.expectedDue !== undefined && body.expectedDue !== null && Math.round(Number(body.expectedDue)) !== due) {
    const fmt = (v) => Number(v || 0).toLocaleString('fr-FR') + ' F';
    const err = new Error('Part patient recalculée par le serveur : ' + fmt(due) + ' (part de l\'organisme ' + fmt(preview.payerAmount)
      + ', taux ' + Number(preview.coveragePct || 0).toLocaleString('fr-FR') + ' %). Le montant à encaisser a été corrigé : vérifiez puis validez.');
    err.code = 'PATIENT_SHARE_CHANGED';
    err.details = { due, payerAmount: preview.payerAmount, lines: preview.lines || [] };
    throw err;
  }
  // vente sans tiers payant : un prix a changé depuis l'ajout au panier (réception, fiche article, promotion commencée ou
  // terminée) : la caisse reprend les prix du serveur au lieu de bloquer le paiement. Pas à la synchro d'une coupure
  // (clientUuid) : la vente est déjà faite, personne n'est là pour revalider.
  if (!body.insurerId && !clientUuid && body.expectedDue !== undefined && body.expectedDue !== null && Math.round(Number(body.expectedDue)) !== due) {
    const err = new Error('Le montant à payer a changé : ' + due.toLocaleString('fr-FR') + ' F. Vérifiez puis validez.');
    err.code = 'SALE_DUE_CHANGED';
    err.details = { due, lines: preview.lines || [] };
    throw err;
  }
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
  return { ...req, payments, cashTendered };
}

route('POST', '/sales', async ({ body }) => {
  const s = await java.post('/sales', await buildSale(body));
  // commande client retirée : rattachée à cette vente
  if (body.custOrderId) await collectOrder(body.custOrderId, s.id).catch(() => {});
  // commande de la boutique en ligne : marquée encaissée (n° de vente) et payée
  if (body.shopOrder) await java.post('/shop/orders/' + body.shopOrder + '/sale', { saleId: s.id }).catch(() => {});
  const out = saleFromJava(s, knownProducts());
  // ticket de dispensation automatique (Paramètres) pour la préparation
  if (settingsCache.get().AutoDispensingTicket === 'YES') out.kotNumbers = [await dispensingTicket(s.id, body.tableNumber).catch(() => null)].filter(Boolean);
  return out;
});

route('POST', '/sales/preview', async ({ body }) => {
  const s = await java.post('/sales/preview', { ...(await saleRequest(body)), payments: [] });
  return saleFromJava(s, knownProducts());
});

/* --------------------------------------------------------- commandes en attente */
route('POST', '/orders/hold', async ({ body }) => {
  const req = await saleRequest({ ...body, sourceOrderId: '' });
  const s = await java.post('/sales/hold', req);
  // commande reprise puis remise en attente : l'ancienne version est retirée
  if (body.orderId && body.orderId !== s.id) await java.del('/sales/held/' + body.orderId).catch(() => {});
  // panier préparé au comptoir, ticket de préparation envoyé à la file de dispensation
  if (body.tableNumber) await placeOnCounter(body.tableNumber, s.id);
  const kotNumbers = body.sendKot ? [await dispensingTicket(s.id, body.tableNumber, body.notes)] : [];
  const held = await java.get('/sales/held').catch(() => []);
  return { orderId: s.id, kotNumbers, heldOrders: list(held).map(heldToOrder) };
});

route('GET', '/orders/:id', async ({ params }) => {
  const s = await java.get('/sales/' + params.id);
  const sale = saleFromJava(s, knownProducts());
  // tiers payant : matricule de l'adhérent repris avec le panier
  const members = s.payerId && s.memberId ? await java.all('/third-party-payers/' + s.payerId + '/members', {}, 200, 10).catch(() => []) : [];
  const member = members.find((x) => x.id === s.memberId);
  return {
    order: { ...heldToOrder(s), MemberNo: member ? member.memberNumber : '', DiscountType: Number(s.discountTotal) > 0 ? 'Amount' : 'Percent', DiscountValue: 0 },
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
  // même forme que la liste et le détail : numéro lisible et lignes (aperçu de la proforma au format du modèle)
  const q = saleFromJava(s, knownProducts());
  return { quote: { ...quoteFromJava(s), QuoteNo: s.number, Status: 'Open' }, items: q.items, id: s.id, number: s.number };
});

// liste des proformas : numéro lisible affiché (QuoteID), UUID Java retrouvé pour le détail
const QUOTE_IDS = {};
function quoteFromJava(s) {
  const q = saleFromJava(s, knownProducts());
  if (s.number) QUOTE_IDS[s.number] = s.id;
  const expired = s.validUntil && s.validUntil < new Date().toISOString().slice(0, 10);
  return {
    ...q.bill, QuoteID: s.number || s.id, QuoteUUID: s.id, CreatedBy: s.cashierName || '', ValidUntil: s.validUntil || '',
    Expired: expired ? 'YES' : 'NO', Status: s.status === 'CONVERTED' ? 'Transformée' : expired ? 'Expirée' : 'Ouverte',
    items: q.items.map((it) => ({ productId: it.ProductID, name: it.ProductName, qty: it.Qty, price: it.Price, itemDiscount: it.ItemDiscount, lineTotal: it.LineTotal, unit: it.SaleUnit === 'unit' ? 'L1' : 'box', ProductID: it.ProductID, Qty: it.Qty, Price: it.Price, SaleUnit: it.SaleUnit === 'unit' ? 'L1' : 'box' }))
  };
}
route('GET', '/quotes', async ({ query }) => {
  const q = { kind: 'QUOTE' };
  if (query.fromDate) q.from = new Date(query.fromDate + 'T00:00:00').toISOString();
  if (query.toDate) q.to = new Date(query.toDate + 'T23:59:59.999').toISOString();
  return { rows: (await java.all('/sales', q, 100, query.fromDate ? 50 : 5)).map(quoteFromJava) };
});
route('GET', '/quotes/:id', async ({ params }) => ({ quote: quoteFromJava(await java.get('/sales/' + (QUOTE_IDS[params.id] || params.id))) }));
route('POST', '/quotes/:id/cancel', async () => { throw new Error('Une proforma ne s\'annule pas sur IGS Pharma v2 : elle expire à sa date de validité.'); });
