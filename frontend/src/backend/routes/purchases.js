// Fournisseurs et achats. Un « achat » du template = un bon de livraison (BL) validé côté Java (entrée en stock),
// et sa facture fournisseur (finance) pour le suivi des paiements.
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, day, alias } from '../mappers.js';
import { knownProducts } from './pos.js';

const today = () => new Date().toISOString().slice(0, 10);

/* ------------------------------------------------------------------ fournisseurs */
export function supplierFromJava(s) {
  return {
    SupplierID: s.id, SupplierCode: s.code, SupplierName: s.name, ContactPerson: '', Mobile: s.phone || '', WhatsApp: s.phone || '',
    Email: s.email || '', Address: s.address || '', PaymentTerms: s.paymentTermsDays ? s.paymentTermsDays + ' jours' : '',
    PaymentTermsDays: s.paymentTermsDays, LeadTimeDays: s.leadTimeDays, CustomerAccount: s.customerAccount || '', ExtranetURL: s.extranetUrl || '',
    MinOrderAmount: s.minOrderAmount, Status: s.active ? 'Active' : 'Inactive', Notes: s.notes || '', GlobalSupplierID: s.globalSupplierId || '',
    OrderFormat: s.orderFormat || 'CSV', ExchangeProfile: s.exchangeProfileVersion || null
  };
}
function supplierToJava(rec, e = {}) {
  const name = String(rec.SupplierName ?? e.name ?? '').trim();
  const terms = parseInt(String(rec.PaymentTerms ?? '').replace(/\D/g, ''), 10);
  return {
    code: rec.SupplierCode || e.code || name.toUpperCase().replace(/[^A-Z0-9]+/g, '-').slice(0, 30) || 'FOURNISSEUR',
    name, globalSupplierId: rec.GlobalSupplierID !== undefined ? (rec.GlobalSupplierID || null) : (e.globalSupplierId || null),
    customerAccount: (rec.CustomerAccount ?? e.customerAccount ?? null) || null,
    extranetUrl: rec.ExtranetURL !== undefined ? (String(rec.ExtranetURL || '').trim() || null) : (e.extranetUrl ?? null),
    orderFormat: rec.OrderFormat || e.orderFormat || null, phone: rec.Mobile || rec.WhatsApp || e.phone || null,
    email: (rec.Email ?? e.email) || null, address: rec.Address ?? e.address ?? null, leadTimeDays: e.leadTimeDays ?? null,
    paymentTermsDays: Number.isFinite(terms) ? terms : (e.paymentTermsDays ?? null), minOrderAmount: e.minOrderAmount ?? null,
    active: rec.Status !== undefined ? rec.Status !== 'Inactive' : e.active !== false,
    notes: [rec.ContactPerson ? 'Contact : ' + rec.ContactPerson : '', rec.Notes ?? e.notes ?? ''].filter(Boolean).join(' — ') || null
  };
}
const list = (r) => (Array.isArray(r) ? r : (r && r.content) || []);
export const allSuppliers = async () => list(await java.get('/purchasing/suppliers'));

route('GET', '/modules/suppliers', async () => ({ rows: (await allSuppliers()).map(supplierFromJava) }));
// grossistes du référentiel IGS (Laborex, Ubipharm, Sodipharm, Duopharm…) et leurs extranets : à lier au fournisseur
route('GET', '/suppliers/reference', async () => ({
  rows: (await java.get('/catalog/suppliers').catch(() => [])).filter((g) => g.active !== false)
    .map((g) => ({ id: g.id, code: g.code, name: g.name, extranetUrl: g.extranetUrl || '' }))
}));
route('POST', '/modules/suppliers', async ({ body }) => {
  const e = body.SupplierID ? await java.get('/purchasing/suppliers/' + body.SupplierID) : {};
  const s = body.SupplierID ? await java.put('/purchasing/suppliers/' + body.SupplierID, supplierToJava(body, e)) : await java.post('/purchasing/suppliers', supplierToJava(body));
  return { id: s.id, mode: body.SupplierID ? 'updated' : 'created' };
});
route('DELETE', '/modules/suppliers/:id', async ({ params }) => {
  const e = await java.get('/purchasing/suppliers/' + params.id);
  await java.put('/purchasing/suppliers/' + params.id, supplierToJava({ Status: 'Inactive' }, e));
  return { message: 'Fournisseur désactivé (son historique est conservé).' };
});

/* ------------------------------------------------------------------ achats (BL) */
const PAY = { Virement: 'TRANSFER', 'Chèque': 'CHEQUE', Wave: 'WAVE', 'Orange Money': 'ORANGE_MONEY', 'Free Money': 'FREE_MONEY', 'Espèces (coffre)': 'CASH', 'Espèces (tiroir de caisse)': 'CASH', 'Espèces': 'CASH' };
const PAY_FR = { TRANSFER: 'Virement', CHEQUE: 'Chèque', WAVE: 'Wave', ORANGE_MONEY: 'Orange Money', FREE_MONEY: 'Free Money', CASH: 'Espèces' };
const STATE = { UNPAID: 'Unpaid', PARTIAL: 'Partial', PAID: 'Paid', CANCELLED: 'Cancelled' };

async function invoicesByDelivery() {
  const invs = await java.all('/finance/supplier-invoices', {}, 100, 10).catch(() => []);
  const map = {};
  invs.forEach((i) => (i.deliveryIds || []).forEach((d) => { map[d] = i; }));
  return { invs, map };
}

function purchaseRow(d, inv) {
  const paid = inv ? inv.paidAmount : 0;
  const pending = d.pendingLines || 0;
  return {
    PurchaseID: alias(d.number, d.id), PurchaseUUID: d.id, PurchaseNo: d.number, Date: day(d.deliveredOn) || dt(d.validatedAt).slice(0, 10), SupplierID: d.supplierId, SupplierName: d.supplierName,
    InvoiceNo: (inv && inv.supplierInvoiceNumber) || d.supplierReference || '', Subtotal: d.totalHt, TaxAmount: d.totalVat, Total: d.totalTtc,
    PaidAmount: paid, PaymentStatus: inv ? (STATE[inv.status] || inv.status) : 'Unpaid', InvoiceID: inv ? inv.id : '',
    Status: d.status === 'VALIDATED' ? (pending ? 'Pending' : 'Received') : d.status === 'DRAFT' ? 'Draft' : 'Cancelled', PendingLines: pending,
    Notes: d.notes || '', CreatedBy: d.validatedBy || '', CreatedAt: dt(d.validatedAt), Validated: d.status === 'VALIDATED'
  };
}

route('GET', '/modules/purchases', async () => {
  const [dels, { map }] = await Promise.all([java.all('/purchasing/deliveries', { status: 'VALIDATED' }, 100, 10), invoicesByDelivery()]);
  return { rows: dels.map((d) => purchaseRow(d, map[d.id])) };
});

/**
 * Achat saisi à la main : un seul appel au serveur, qui enregistre tout ou rien (BL, entrée en stock, facture, paiement).
 * Les lignes sans péremption valide sont enregistrées en attente de complétion : elles n'entrent pas en stock.
 */
/** Ligne de BL saisie à la main (écran Achats) au format du serveur : quantités et prix ramenés à la boîte de stock. */
function entryLine(it) {
  const p = knownProducts()[it.productId] || {};
  const f = Number(it.conversionFactor) || 1;
  return {
    productId: it.productId, rawLabel: p.ProductName || it.productName || null, rawCode: String(it.supplierCode || '').trim().slice(0, 60) || null,
    quantity: Math.round(Number(it.qty) * f), freeQuantity: Math.max(0, Math.round((Number(it.freeQty) || 0) * f)),
    lotNumber: it.batchNo || null, expiryDate: it.expiryDate || null, unitPrice: Math.round(Number(it.rate) / f), vatRate: Number(it.taxRate) || 0,
    // prix public : nouveau prix de vente de la fiche (droit « Modifier les prix ») ; ligne non livrée : hors stock, avoir à réclamer
    salePrice: Number(it.salePrice) > 0 ? Math.round(Number(it.salePrice)) : null, notDelivered: it.delivered === false,
    // détail (CH) : reporté sur la fiche à l'entrée en stock
    forRetail: it.forRetail || false, retailPrice: it.retailPrice || null, unitsPerBox: it.unitsPerBox || null, retailUnitLabel: it.retailUnitLabel || null
  };
}

/** Achat saisi à la main (écran Achats) au format du serveur ; aussi pour un BL saisi pendant une coupure. */
export function entryRequest(body) {
  const items = body.items || [];
  if (!items.length) throw new Error('Ajoutez au moins une ligne.');
  const paid = Math.round(Number(body.paidAmount) || 0);
  return {
    supplierId: body.supplierId, deliveredOn: body.date || today(), invoiceNumber: String(body.invoiceNo || '').trim() || null, notes: body.notes || null, lines: items.map(entryLine),
    payment: paid > 0 ? { paymentDate: body.date || today(), amount: paid, method: PAY[body.paymentMode] || 'TRANSFER', bankAccountId: body.accountId || null, reference: body.paymentRef || null } : null,
    storeMode: body.storeMode || null,
    // BL d'une commande fournisseur : la commande passe reçue (ou reçue en partie) à l'enregistrement
    orderId: body.orderId || null
  };
}

route('POST', '/purchases', async ({ body }) => {
  const d = await java.post('/purchasing/purchases', entryRequest(body));
  return { purchaseId: d.number, pendingLines: d.pendingLines || 0 };
});

/** Préremplissage d'une ligne de BL saisi à la main : prix cession, prix public, TVA, dernière péremption, lot, code fournisseur. */
route('GET', '/purchases/last-entry/:productId', async ({ params, query }) => {
  const e = await java.get('/purchasing/products/' + params.productId + '/last-entry', query.supplierId ? { supplierId: query.supplierId } : undefined);
  return { ...e, lastExpiry: day(e.lastExpiry), lastDeliveredOn: day(e.lastDeliveredOn), vatRate: Number(e.vatRate) || 0 };
});

/** Dernière péremption enregistrée de plusieurs articles : { [productId]: { expiry: 'AAAA-MM-JJ', lot } }, proposée à vérifier. */
export async function lastExpiries(productIds) {
  const ids = [...new Set((productIds || []).filter(Boolean))];
  if (!ids.length) return {};
  const rows = await java.post('/purchasing/products/last-expiries', { productIds: ids });
  return Object.fromEntries((rows || []).map((r) => [r.productId, { expiry: day(r.lastExpiry), lot: r.lastLot || '' }]));
}
route('POST', '/purchases/last-expiries', async ({ body }) => ({ map: await lastExpiries(body.productIds) }));

route('GET', '/purchases/:id', async ({ params }) => {
  const [d, { map }] = await Promise.all([java.get('/purchasing/deliveries/' + params.id), invoicesByDelivery()]);
  return {
    purchase: purchaseRow(d, map[d.id]),
    items: (d.lines || []).filter((l) => !l.ignored).map((l) => ({
      PurchaseItemID: l.id, ProductID: l.productId, ProductName: l.productName || l.rawLabel, Qty: l.quantity, PurchaseUnit: '', ConversionFactor: 1,
      StockQty: l.quantity + (l.freeQuantity || 0), Rate: l.unitPrice, TaxRate: Number(l.vatRate) || 0, LineTotal: l.quantity * l.unitPrice, BatchNo: l.lotNumber || '', ExpiryDate: day(l.expiryDate),
      Pending: !!l.awaitingCompletion, FreeQty: l.freeQuantity || 0, RawCode: l.rawCode || '', SalePrice: l.salePrice || null, NotDelivered: !!l.notDelivered,
      ForRetail: !!l.forRetail, RetailPrice: l.retailPrice || null, UnitsPerBox: l.unitsPerBox || null, RetailUnitLabel: l.retailUnitLabel || ''
    }))
  };
});

/**
 * BL enregistré : correction d'une ligne (article, code, quantités, prix cession, TVA, prix public, lot, péremption) ;
 * stock ajusté, facture non réglée alignée, titulaire prévenu. Champ absent (undefined) : inchangé.
 */
route('POST', '/purchases/:id/lines/:lineId/correct', async ({ params, body }) => {
  const opt = (v, f) => (v === undefined || v === null || v === '' ? null : f(v));
  const r = await java.post('/purchasing/deliveries/' + params.id + '/lines/' + params.lineId + '/correct', {
    quantity: body.quantity, freeQuantity: body.freeQuantity, productId: body.productId || null, code: body.code ?? null, label: body.label || null, reason: body.reason,
    unitPrice: opt(body.rate, (v) => Math.round(Number(v))), vatRate: opt(body.taxRate, Number), salePrice: opt(body.salePrice, (v) => Math.round(Number(v))),
    lotNumber: body.batchNo === undefined ? null : String(body.batchNo || ''), expiryDate: body.expiryDate || null
  });
  const d = r.delivery || r;
  return { ok: true, totalTtc: d.totalTtc, invoiceNote: r.invoiceNote || '' };
});

/**
 * BL enregistré : produits oubliés à la saisie ajoutés après coup. Ligne avec une péremption valide : entrée en stock ;
 * sinon en attente de complétion. Facture non réglée alignée, titulaire prévenu.
 */
route('POST', '/purchases/:id/lines', async ({ params, body }) => {
  const items = body.items || [];
  if (!items.length) throw new Error('Ajoutez au moins un produit.');
  const r = await java.post('/purchasing/purchases/' + params.id + '/lines', { lines: items.map(entryLine),
    reason: String(body.reason || '').trim().slice(0, 300) || null, storeMode: body.storeMode || null });
  const d = r.delivery || r;
  // lignes ajoutées : les dernières du BL (numérotées à la suite)
  const added = (d.lines || []).slice(-items.length);
  return { totalTtc: d.totalTtc, added: items.length, pendingLines: added.filter((l) => l.awaitingCompletion).length, invoiceNote: r.invoiceNote || '' };
});

/* ------------------------------------------------------------------ corbeille (achats supprimés, brouillons annulés) */
route('GET', '/purchases/trash', async () => ({
  rows: (await java.get('/purchasing/purchases/trash')).map((t) => ({
    PurchaseID: alias(t.number, t.id), PurchaseUUID: t.id, PurchaseNo: t.number, SupplierName: t.supplierName || '', InvoiceNo: t.supplierReference || '',
    Date: day(t.deliveredOn), Total: t.totalTtc, Lines: t.lines, Recorded: !!t.recorded, Kind: t.recorded ? 'Achat supprimé' : 'Brouillon annulé',
    DeletedAt: dt(t.deletedAt), DeletedBy: t.deletedBy || '', Reason: t.deleteReason || '', CreatedBy: t.validatedBy || ''
  }))
}));
route('POST', '/purchases/:id/restore', async ({ params, body }) => {
  const r = await java.post('/purchasing/purchases/' + params.id + '/restore', { approvalToken: (body && body.approvalToken) || null });
  return { purchaseId: r.number, status: r.status, stockBack: r.stockBack || [], invoiceNumber: r.invoiceNumber || '', invoiceNote: r.invoiceNote || '' };
});

/* ------------------------------------------------------------------ brouillons de BL saisi à la main */
const draftRow = (x) => ({ id: x.id, supplierId: x.supplierId || '', supplierName: x.supplierName || '', reference: x.reference || '', lines: x.linesCount, total: x.totalTtc, version: x.version, createdBy: x.createdBy || '', updatedBy: x.updatedBy || '', updatedAt: dt(x.updatedAt) });
route('GET', '/purchase-drafts', async () => ({ rows: (await java.get('/purchasing/purchase-drafts')).map(draftRow) }));
route('GET', '/purchase-drafts/:id', async ({ params }) => {
  const d = await java.get('/purchasing/purchase-drafts/' + params.id);
  return { draft: draftRow(d.summary), form: d.payload };
});
// brouillon gardé sur le poste pendant une coupure (HLD-…, déjà envoyé au retour du réseau) : enregistré comme un nouveau
const serverDraft = (id) => (id && !String(id).startsWith('HLD-') ? id : null);
route('POST', '/purchase-drafts', async ({ body }) => {
  const id = serverDraft(body.id);
  const b = { supplierId: body.supplierId || null, supplierName: body.supplierName || null, reference: body.reference || null, linesCount: body.lines || 0, totalTtc: Math.round(Number(body.total) || 0), payload: body.form, version: id ? body.version ?? null : null };
  const r = id ? await java.put('/purchasing/purchase-drafts/' + id, b) : await java.post('/purchasing/purchase-drafts', b);
  return { draft: draftRow(r) };
});
route('DELETE', '/purchase-drafts/:id', async ({ params }) => { if (serverDraft(params.id)) await java.del('/purchasing/purchase-drafts/' + params.id); return {}; });

/** Modifier un achat enregistré : n° de facture, notes, et complétion des lignes en attente (elles entrent alors en stock). */
route('POST', '/purchases/:id/update', async ({ params, body }) => {
  await java.put('/purchasing/purchases/' + params.id, { invoiceNumber: String(body.invoiceNo || '').trim() || null, notes: body.notes || null });
  const lines = (body.lines || []).filter((l) => l.lineId && l.expiryDate).map((l) => ({ lineId: l.lineId, lotNumber: l.batchNo || null, expiryDate: l.expiryDate,
    quantity: Math.round(Number(l.qty)), freeQuantity: Math.max(0, Math.round(Number(l.freeQty) || 0)), unitPrice: Math.round(Number(l.rate) || 0), vatRate: Number(l.taxRate) || 0,
    salePrice: Number(l.salePrice) > 0 ? Math.round(Number(l.salePrice)) : null, forRetail: l.forRetail || false, retailPrice: l.retailPrice || null, unitsPerBox: l.unitsPerBox || null, retailUnitLabel: l.retailUnitLabel || null }));
  let d = null;
  if (lines.length) d = await java.post('/purchasing/deliveries/' + params.id + '/complete', { lines });
  else d = await java.get('/purchasing/deliveries/' + params.id);
  return { completed: lines.length, pendingLines: d.pendingLines || 0 };
});

/** Suppression d'un achat enregistré (BL saisi deux fois…) : récapitulatif avec l'effet sur le stock et les paiements. */
route('GET', '/purchases/:id/deletion-preview', async ({ params }) => {
  const p = await java.get('/purchasing/purchases/' + params.id + '/deletion-preview');
  return {
    preview: {
      ...p, PurchaseID: alias(p.number, p.id), deliveredOn: day(p.deliveredOn), validatedAt: dt(p.validatedAt),
      payments: (p.payments || []).map((x) => ({ ...x, date: day(x.date), methodLabel: PAY_FR[x.method] || x.method }))
    }
  };
});
/** Supprime l'achat : stock retiré (au-delà du stock restant : stock négatif), commande remise à jour, facture et paiements annulés. */
route('POST', '/purchases/:id/delete', async ({ params, body }) => {
  const reason = String(body.reason || '').trim();
  if (!reason) throw new Error('Indiquez le motif de la suppression.');
  await java.post('/purchasing/purchases/' + params.id + '/delete', { reason: reason.slice(0, 300), approvalToken: body.approvalToken || null });
  return {};
});

/**
 * Facture à payer : la facture elle-même (ligne de l'onglet Factures fournisseurs), celle du BL, sinon créée pour ce BL
 * (n° et échéance de `init` s'ils sont donnés, sinon n° du BL chez le fournisseur et son délai de paiement).
 */
async function invoiceFor(purchaseId, init = {}) {
  const { invs, map } = await invoicesByDelivery();
  const own = invs.find((i) => i.id === purchaseId);
  if (own) return own;
  if (map[purchaseId]) return map[purchaseId];
  const d = await java.get('/purchasing/deliveries/' + purchaseId);
  return java.post('/finance/supplier-invoices', { supplierId: d.supplierId, supplierInvoiceNumber: init.number || d.supplierReference || d.number, invoiceDate: day(d.deliveredOn) || today(), dueDate: init.dueDate || null, totalHt: d.totalHt, totalVat: d.totalVat, deliveryIds: [d.id], autoMatchDeliveries: false });
}

/**
 * Bouton « TVA » : TVA de la facture (le TTC ne change pas, le HT suit), n° de facture du fournisseur et échéance.
 * Un BL encore sans facture reçoit la sienne. La réponse signale une TVA différente de celle des BL (déclarations).
 */
route('POST', '/purchases/:id/vat', async ({ params, body }) => {
  const number = String(body.invoiceNo ?? '').trim() || null;
  const raw = String(body.vatAmount ?? '').trim();
  const vat = raw === '' ? null : Math.round(Number(raw));
  if (vat !== null && !(Number.isFinite(vat) && vat >= 0)) throw new Error('TVA : montant positif ou nul attendu.');
  const inv = await invoiceFor(params.id, { number }); // échéance posée (et vérifiée) par la correction ci-dessous
  const r = await java.patch('/finance/supplier-invoices/' + inv.id, { supplierInvoiceNumber: number, totalVat: vat, dueDate: body.dueDate || null });
  return { invoiceId: r.invoice.id, note: r.note || '' };
});

route('POST', '/purchases/:id/pay', async ({ params, body }) => {
  const inv = await invoiceFor(params.id);
  await java.post('/finance/supplier-invoices/' + inv.id + '/payments', { paymentDate: body.date || today(), amount: Math.round(Number(body.amount)), method: PAY[body.mode] || 'TRANSFER', bankAccountId: body.accountId || null, reference: body.reference || null });
  return {};
});

/** Valide un BL tout juste créé ; s'il est refusé, le brouillon est annulé (il bloquerait sinon sa référence). */
export async function validateOrDiscard(d, opts) {
  try {
    return await java.post('/purchasing/deliveries/' + d.id + '/validate', opts);
  } catch (e) {
    await java.post('/purchasing/deliveries/' + d.id + '/cancel', {}).catch(() => {});
    throw e;
  }
}

/* -------------------------------------------------------------- factures fournisseurs */
const daysLate = (due) => Math.round((Date.parse(today()) - Date.parse(due)) / 86400000);
const addDays = (d, n) => { const t = new Date(d + 'T12:00:00Z'); t.setUTCDate(t.getUTCDate() + n); return t.toISOString().slice(0, 10); };
function invoiceRow(i, bls = {}) {
  const due = day(i.dueDate);
  const late = i.remaining > 0 && due && due < today();
  return {
    PurchaseID: alias(i.number, i.id), InvoiceID: i.id, DeliveryID: '', Kind: 'invoice', InvoiceNo: i.supplierInvoiceNumber, Date: day(i.invoiceDate), SupplierID: i.supplierId, SupplierName: i.supplierName,
    Subtotal: i.totalHt, Total: i.totalTtc, TaxAmount: i.totalVat, PaidAmount: i.paidAmount, Rest: i.remaining, Due: due, PaymentStatus: STATE[i.status] || i.status,
    State: i.status === 'PAID' ? 'Payée' : late ? 'En retard' : i.status === 'PARTIAL' ? 'Partiellement payée' : 'À payer',
    DaysLate: late ? daysLate(due) : 0, Origin: i.openingBalance ? 'Reprise' : 'Facture',
    BLs: (i.deliveryIds || []).map((d) => bls[d]).filter(Boolean).join(', ')
  };
}
/** BL validé sans facture : dû au fournisseur pour son montant, échéance = livraison + délai de paiement du fournisseur. */
function deliveryDebtRow(d, terms) {
  const date = day(d.deliveredOn) || dt(d.validatedAt).slice(0, 10);
  const due = date ? addDays(date, Number(terms) || 0) : '';
  const late = d.totalTtc > 0 && due && due < today();
  return {
    PurchaseID: alias(d.number, d.id), InvoiceID: '', DeliveryID: d.id, Kind: 'bl', InvoiceNo: d.supplierReference || '', Date: date, SupplierID: d.supplierId, SupplierName: d.supplierName,
    Subtotal: d.totalHt, Total: d.totalTtc, TaxAmount: d.totalVat, PaidAmount: 0, Rest: d.totalTtc, Due: due, PaymentStatus: 'Unpaid',
    State: late ? 'En retard' : 'À payer', DaysLate: late ? daysLate(due) : 0, Origin: 'BL', BLs: d.number
  };
}
/**
 * Dettes fournisseurs : factures (non annulées) et BL validés encore sans facture, pour qu'une sélection (fournisseur,
 * période) donne tous les BL reçus, facturés ou non.
 */
route('GET', '/purchases/invoices', async ({ query }) => {
  const [invs, dels, sups] = await Promise.all([
    java.all('/finance/supplier-invoices', {}, 100, 10),
    java.all('/purchasing/deliveries', { status: 'VALIDATED' }, 100, 10).catch(() => []),
    allSuppliers().catch(() => [])
  ]);
  const live = invs.filter((i) => i.status !== 'CANCELLED');
  const invoiced = new Set(live.flatMap((i) => i.deliveryIds || []));
  const bls = Object.fromEntries(dels.map((d) => [d.id, d.number]));
  const terms = Object.fromEntries(sups.map((s) => [s.id, s.paymentTermsDays]));
  const rows = live.map((i) => invoiceRow(i, bls)).concat(dels.filter((d) => !invoiced.has(d.id) && d.totalTtc > 0).map((d) => deliveryDebtRow(d, terms[d.supplierId])));
  rows.sort((a, b) => String(b.Date).localeCompare(String(a.Date)));
  const f = query.filter || 'due';
  const shown = rows.filter((r) => f === 'all' || (f === 'paid' ? r.PaymentStatus === 'Paid' : f === 'late' ? r.State === 'En retard' : r.Rest > 0));
  const open = rows.filter((r) => r.Rest > 0);
  const in7 = addDays(today(), 7);
  const sum = (l) => l.reduce((a, r) => a + r.Rest, 0);
  return { rows: shown, totals: { due: sum(open), late: sum(open.filter((r) => r.State === 'En retard')), within7: sum(open.filter((r) => r.State !== 'En retard' && r.Due && r.Due <= in7)) } };
});

route('POST', '/purchases/invoices', async ({ body }) => {
  const total = Math.round(Number(body.total) || 0);
  const vat = Math.round(Number(body.vatAmount) || 0);
  // facture hors commande (service, frais…) : aucun BL rattaché
  await java.post('/finance/supplier-invoices', { supplierId: body.supplierId, supplierInvoiceNumber: body.invoiceNo, invoiceDate: body.date || today(), dueDate: body.dueDate || body.due || null, totalHt: total - vat, totalVat: vat, autoMatchDeliveries: false, notes: body.notes || null });
  return {};
});

route('GET', '/purchases/:id/detail', async ({ params }) => {
  let i;
  try { i = await java.get('/finance/supplier-invoices/' + params.id); } catch (e) { i = await invoiceFor(params.id); }
  return {
    purchase: invoiceRow(i),
    payments: (i.payments || []).map((p) => ({ PayID: p.id, Date: day(p.paymentDate), Amount: p.amount, Mode: PAY_FR[p.method] || p.method, Reference: p.reference || '', AccountName: '', Note: '', Cancelled: 'NO', CancelReason: '', SettlementID: p.settlementId || '' }))
  };
});

/* ---------------------------------------- règlements groupés (facture récapitulative du fournisseur) */
// Les BL et factures d'un fournisseur sur une quinzaine, un mois ou une période, payés en une fois (tout ou partie) :
// un seul chèque ou virement, réparti du plus ancien au plus récent ; facture du fournisseur jointe.
const settlementRow = (s) => ({
  SettlementID: s.id, Number: s.number, SupplierID: s.supplierId, SupplierName: s.supplierName, RecapNo: s.supplierInvoiceNumber || '',
  RecapDate: day(s.invoiceDate), PeriodFrom: day(s.periodFrom), PeriodTo: day(s.periodTo),
  AttachmentURL: s.attachmentMediaId ? '/api/v1/media/' + s.attachmentMediaId + '/content' : '',
  Subtotal: s.totalHt, TaxAmount: s.totalVat, Total: s.totalTtc, Amount: s.amount, Date: day(s.paymentDate),
  Mode: PAY_FR[s.method] || s.method, Method: s.method, AccountID: s.bankAccountId || '', ChequeNo: s.chequeNumber || '', Reference: s.reference || '',
  Notes: s.notes || '', Status: s.status, State: s.status === 'CANCELLED' ? 'Annulé' : 'Enregistré', CancelReason: s.cancelReason || '',
  CreatedBy: s.createdBy || '', CreatedAt: dt(s.createdAt), Count: (s.lines || []).length,
  Lines: (s.lines || []).map((l) => ({ InvoiceID: l.invoiceId, Number: l.number, InvoiceNo: l.supplierInvoiceNumber, Date: day(l.invoiceDate),
    BLs: (l.deliveryNumbers || []).join(', '), Subtotal: l.totalHt, TaxAmount: l.totalVat, Total: l.totalTtc, Settled: l.settled, Rest: l.remaining,
    State: l.status === 'PAID' ? 'Payée' : l.status === 'PARTIAL' ? 'Partiellement payée' : l.status === 'CANCELLED' ? 'Annulée' : 'À payer' }))
});
route('GET', '/purchases/settlements', async ({ query }) => ({
  rows: (await java.all('/finance/supplier-settlements', query.supplierId ? { supplierId: query.supplierId } : {}, 100, 5)).map(settlementRow)
}));
route('GET', '/purchases/settlements/:id', async ({ params }) => ({ settlement: settlementRow(await java.get('/finance/supplier-settlements/' + params.id)) }));
route('POST', '/purchases/settlements', async ({ body }) => {
  const s = await java.post('/finance/supplier-settlements', {
    supplierId: body.supplierId, invoiceIds: body.invoiceIds || [], deliveryIds: body.deliveryIds || [],
    amount: Math.round(Number(body.amount) || 0), paymentDate: body.date || today(), method: PAY[body.mode] || 'TRANSFER',
    bankAccountId: body.accountId || null, chequeNumber: Number(body.chequeNumber) > 0 ? Math.round(Number(body.chequeNumber)) : null,
    reference: String(body.reference || '').trim() || null, supplierInvoiceNumber: String(body.recapNo || '').trim() || null,
    invoiceDate: body.recapDate || null, periodFrom: body.periodFrom || null, periodTo: body.periodTo || null,
    attachmentMediaId: body.attachmentId || null, notes: String(body.notes || '').trim() || null
  });
  return { settlement: settlementRow(s) };
});
route('POST', '/purchases/settlements/:id/document', async ({ params, body }) => ({
  settlement: settlementRow(await java.post('/finance/supplier-settlements/' + params.id + '/document', {
    attachmentMediaId: body.attachmentId || null, supplierInvoiceNumber: String(body.recapNo || '').trim() || null, invoiceDate: body.recapDate || null }))
}));
route('POST', '/purchases/settlements/:id/cancel', async ({ params, body }) => ({
  settlement: settlementRow(await java.post('/finance/supplier-settlements/' + params.id + '/cancel', { reason: String(body.reason || '').trim() }))
}));

route('GET', '/suppliers/:id/ledger', async ({ params }) => {
  const [s, invs, dels] = await Promise.all([
    java.get('/purchasing/suppliers/' + params.id),
    java.all('/finance/supplier-invoices', { supplierId: params.id }, 100, 5).catch(() => []),
    java.all('/purchasing/deliveries', { supplierId: params.id, status: 'VALIDATED' }, 100, 5).catch(() => [])
  ]);
  const rows = [];
  invs.forEach((i) => {
    rows.push({ Date: day(i.invoiceDate), Kind: 'Facture', Ref: i.supplierInvoiceNumber, Debit: i.totalTtc, Credit: 0 });
    (i.payments || []).forEach((p) => rows.push({ Date: day(p.paymentDate), Kind: 'Paiement ' + (PAY_FR[p.method] || p.method), Ref: p.reference || i.supplierInvoiceNumber, Debit: 0, Credit: p.amount }));
  });
  rows.sort((a, b) => a.Date.localeCompare(b.Date));
  let bal = 0;
  rows.forEach((r) => { bal += r.Debit - r.Credit; r.Balance = bal; });
  const byDel = {};
  invs.forEach((i) => (i.deliveryIds || []).forEach((d) => { byDel[d] = i; }));
  const total = invs.reduce((a, i) => a + i.totalTtc, 0);
  const paid = invs.reduce((a, i) => a + i.paidAmount, 0);
  return { supplier: supplierFromJava(s), rows, balance: bal, totals: { total, paid, balance: total - paid }, purchases: dels.map((d) => purchaseRow(d, byDel[d.id])) };
});

/* ------------------------------------------------- import d'un BL / d'une facture (CSV, Excel, PDF) */
// Lecture et rapprochement par le serveur (sans profil préalable), contrôle à l'écran, puis BL validé (entrée de stock)
// ou mise du stock à la quantité comptée (mode « count »).
// produit non reconnu : fiche du catalogue de référence au même code (ref*), reprise si la fiche est créée
export const importLine = (l) => ({ code: l.code || '', barcode: l.barcode || '', name: l.name, qty: l.qty, price: l.price, lot: l.lot || '', expiry: day(l.expiry), raw: l.raw || '',
  productId: l.productId || '', productName: l.productName || '', score: l.score, factor: 1, lastCost: l.lastCost || 0,
  suggestions: (l.suggestions || []).map((s) => ({ productId: s.productId, name: s.name, score: s.score })),
  refId: l.refId || '', refName: l.refName || '', refPrice: l.refPrice || 0,
  // unités gratuites et TVA lues dans le fichier du grossiste
  free: l.free || 0, vat: l.vat === null || l.vat === undefined ? null : l.vat, filePublic: l.publicPrice || 0 });
export const previewOut = (r, aiUsed) => ({ head: { invoiceNo: r.head.invoiceNo || '', date: day(r.head.date), supplierGuess: r.head.supplierGuess || '', supplierId: r.head.supplierId || '' },
  columns: r.columns || [], mapping: r.mapping || {}, lines: r.lines.map(importLine), aiUsed, ai: aiUsed, text: r.text || '', stats: r.stats });
// photo ou PDF (même scanné) lu par l'assistant IA réglé dans la console : mêmes rapprochements, même contrôle avant l'entrée en stock
const aiPreview = async (body) => previewOut(await java.post('/purchasing/deliveries/import/ai',
  { base64: body.base64, fileName: body.fileName || null, supplierId: body.supplierId || null }), true);
route('POST', '/supply/import/preview', async ({ body }) => {
  if (body.kind === 'image' || (body.kind === 'pdf' && body.useAi === true)) return aiPreview(body);
  // fournisseur déjà choisi : ses codes article reconnaissent les lignes
  try {
    const r = await java.post('/purchasing/deliveries/import/preview', body.kind === 'pdf'
      ? { kind: 'pdf', base64: body.base64, supplierId: body.supplierId || null }
      : { kind: 'csv', rows: (body.rows || []).map((row) => Object.fromEntries(Object.entries(row).map(([k, v]) => [k, v === null || v === undefined ? '' : String(v)]))), mapping: body.mapping || {}, supplierId: body.supplierId || null,
        base64: body.base64 || null, fileName: body.fileName || null });
    return previewOut(r, false);
  } catch (e) {
    // PDF illisible par la lecture automatique (scanné, format inconnu) : relecture par l'IA si la pharmacie y a accès
    if (body.kind === 'pdf' && body.aiAllowed && e.status === 400) return aiPreview(body);
    throw e;
  }
});
route('POST', '/supply/match', async ({ body }) => ({
  lines: (await java.post('/purchasing/deliveries/import/match' + (body.supplierId ? '?supplierId=' + encodeURIComponent(body.supplierId) : ''),
    (body.lines || []).map((l) => ({ code: l.code || '', name: l.name || '', qty: Number(l.qty) || 1 })))).map(importLine)
}));
/**
 * Fiches des produits non reconnus d'un BL, créées en un clic (droits « Achats » et « Créer et modifier les articles »).
 * Une fiche par ligne, dans le même ordre ; une fiche déjà existante (même code ou même nom) est rattachée sans doublon.
 */
route('POST', '/supply/import/products', async ({ body }) => {
  const list = await java.post('/purchasing/deliveries/import/products', { supplierId: body.supplierId || null,
    lines: (body.lines || []).map((l) => ({ code: String(l.code || '').trim() || null, barcode: String(l.barcode || '').trim() || null, name: String(l.name || '').trim(),
      purchasePrice: Math.round(Number(l.purchasePrice) || 0), salePrice: Number(l.salePrice) > 0 ? Math.round(Number(l.salePrice)) : null,
      globalProductId: l.refId || null })) });
  return { products: list.map((p) => ({ productId: p.productId, name: p.name, purchasePrice: p.purchasePrice, salePrice: p.salePrice, created: p.created, fromReference: p.fromReference })) };
});
/** Lignes à enregistrer d'un BL chargé (CSV, Excel, PDF) : chaque ligne gardée doit avoir sa fiche. */
export function importedLines(body) {
  const lines = (body.lines || []).filter((l) => !l.skip && Number(l.qty) >= 0);
  if (!lines.length) throw new Error('Aucune ligne à enregistrer.');
  const missing = lines.filter((l) => !l.productId);
  if (missing.length) throw new Error(`Produit non reconnu : « ${missing[0].name} ». Créez sa fiche (« Produits non reconnus »), choisissez une fiche existante ou décochez la ligne.`);
  return lines;
}
/** BL chargé au format du serveur (/purchasing/deliveries) ; aussi pour un BL chargé pendant une coupure. */
export function deliveryRequest(body) {
  const lines = importedLines(body);
  if (!body.supplierId) throw new Error('Choisissez le fournisseur.');
  return {
    supplierId: body.supplierId, orderId: body.orderId || null, supplierReference: body.invoiceNo || null, deliveredOn: body.date || today(),
    // lignes absentes du fichier, ajoutées à la main au chargement : signalées dans les notes du BL
    notes: (('Import ' + (body.fileName || '')).trim() + (Number(body.handAdded) > 0 ? ' · ' + Number(body.handAdded) + ' ligne(s) ajoutée(s) à la main' : '')).slice(0, 1000),
    lines: lines.map((l) => ({ productId: l.productId, rawCode: l.code || null, rawLabel: l.name || null, quantity: Math.round(Number(l.qty)), freeQuantity: Math.max(0, Math.round(Number(l.free) || 0)),
      lotNumber: l.lot || null, expiryDate: l.expiry || null, unitPrice: Math.round(Number(l.price) || 0),
      vatRate: l.vat !== null && l.vat !== undefined && l.vat !== '' ? Number(l.vat) : Number(l.taxRate) || 0,
      salePrice: Number(l.salePrice) > 0 ? Math.round(Number(l.salePrice)) : null, notDelivered: l.delivered === false,
      forRetail: l.forRetail || false, retailPrice: l.retailPrice || null, unitsPerBox: l.unitsPerBox || null, retailUnitLabel: l.retailUnitLabel || null }))
  };
}
route('POST', '/supply/import/confirm', async ({ body }) => {
  const lines = importedLines(body);
  if (body.mode === 'count') {
    let changed = 0;
    for (const l of lines) {
      const st = await java.get('/stock/products/' + l.productId);
      const delta = Math.round(Number(l.qty)) - (st.boxes || 0);
      if (!delta) continue;
      await java.post('/stock/adjustments', { productId: l.productId, batchId: null, boxesDelta: delta, unitsDelta: 0, reason: 'CORRECTION',
        comment: ('Import de stock ' + (body.fileName || '')).trim().slice(0, 500) });
      changed++;
    }
    return { mode: 'count', changed, created: 0 };
  }
  let d = await java.post('/purchasing/deliveries', deliveryRequest(body));
  d = await validateOrDiscard(d, { allowMissingExpiry: true, storeMode: body.storeMode || null });
  return { mode: 'reception', purchaseId: d.number, created: 0 };
});
