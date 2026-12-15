// Approvisionnement : proposition de commande (ventes, couverture, stock min/max), bons de commande, réception.
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, day, alias, realId } from '../mappers.js';
import { knownProducts } from './pos.js';
import { validateOrDiscard, supplierFromJava } from './purchases.js';

const ORDER_FR = { DRAFT: 'Brouillon', SENT: 'Envoyée', PARTIAL: 'Reçue partiellement', RECEIVED: 'Reçue', CANCELLED: 'Annulée' };
const today = () => new Date().toISOString().slice(0, 10);

route('GET', '/supply/suggest', async ({ query }) => {
  const rows = await java.get('/purchasing/suggestions', { coverDays: query.coverDays || undefined, supplierId: query.supplierId || undefined });
  const budget = Number(query.budget) || 0;
  let spent = 0;
  const lines = rows.map((s) => {
    const daily = Number(s.dailySales) || 0;
    const daysLeft = daily > 0 ? Math.round(s.stockBoxes / daily) : null;
    const priority = s.stockBoxes <= 0 ? 'Rupture' : daysLeft !== null && daysLeft <= (Number(query.leadDays) || 3) ? 'Urgent' : 'Normal';
    spent += s.estimatedCost;
    const p = knownProducts()[s.productId] || {};
    return {
      productId: s.productId, name: s.productName, productName: s.productName, code: p.ProductCode || '', supplierId: s.lastSupplierId || '', supplierName: s.lastSupplierName || '',
      stock: s.stockBoxes, avgDaily: daily, daysLeft, qty: s.suggestedBoxes, unitCost: s.unitPrice, lastCost: s.unitPrice, price: s.unitPrice, factor: 1, purchaseUnit: 'boîte',
      priority, trend: '', reason: `Stock ${s.stockBoxes} (min ${s.reorderMin}, max ${s.reorderMax}), ${daily.toFixed(2)} vendue(s) par jour`,
      inBudget: !budget || spent <= budget, onOrder: 0, expiry: '', lot: '', score: 0
    };
  });
  return {
    params: { ...query }, lines,
    totals: { lines: lines.length, amount: lines.reduce((a, l) => a + l.qty * l.unitCost, 0), ruptures: lines.filter((l) => l.priority === 'Rupture').length, urgent: lines.filter((l) => l.priority === 'Urgent').length, outOfBudget: lines.filter((l) => !l.inBudget).length }
  };
});

function orderRow(o) {
  return { OrderID: alias(o.number, o.id), OrderUUID: o.id, CreatedAt: dt(o.createdAt), SupplierID: o.supplierId, SupplierName: o.supplierName, Lines: (o.lines || []).length, Total: o.totalTtc, Status: ORDER_FR[o.status] || o.status, Notes: o.notes || '', AiSummary: '', ExtranetURL: o.extranetUrl || '', SentAt: dt(o.sentAt) };
}

route('GET', '/supply/orders', async () => ({ rows: (await java.all('/purchasing/orders', {}, 100, 5)).map(orderRow) }));

route('GET', '/supply/orders/:id', async ({ params }) => {
  const o = await java.get('/purchasing/orders/' + params.id);
  const sup = o.supplierId ? await java.get('/purchasing/suppliers/' + o.supplierId).catch(() => null) : null;
  return {
    order: orderRow(o),
    // fournisseur : WhatsApp, lien extranet et format de BC accepté (CSV, PDF ou les deux)
    supplier: sup ? supplierFromJava(sup) : null,
    items: (o.lines || []).map((l) => ({ ItemID: l.id, ProductID: l.productId, ProductName: l.label, ProductCode: l.supplierCode || (knownProducts()[l.productId] || {}).ProductCode || '', Qty: l.quantity, ReceivedQty: l.receivedQty, UnitCost: l.unitPrice, Factor: 1, Reason: '' }))
  };
});

// création ou mise à jour d'un brouillon de bon de commande
route('POST', '/supply/orders', async ({ body }) => {
  const req = { supplierId: body.supplierId, notes: [body.notes, body.aiSummary].filter(Boolean).join(' — ') || null, lines: (body.items || []).filter((i) => Number(i.qty) > 0).map((i) => ({ productId: i.productId, quantity: Math.round(Number(i.qty) * (Number(i.factor) || 1)), unitPrice: Math.round(Number(i.unitCost) || 0) || null })) };
  if (!req.supplierId) throw new Error('Choisissez le fournisseur du bon de commande.');
  const o = body.orderId ? await java.put('/purchasing/orders/' + realId(body.orderId), req) : await java.post('/purchasing/orders', req);
  return { orderId: alias(o.number, o.id) };
});

route('POST', '/supply/orders/:id/status', async ({ params, body }) => {
  if (body.status === 'Envoyée') await java.post('/purchasing/orders/' + params.id + '/send', {});
  else if (body.status === 'Annulée') await java.post('/purchasing/orders/' + params.id + '/cancel', {});
  else throw new Error('Changement d\'état non pris en charge : ' + body.status);
  return {};
});

// contrôle avant export CSV : lignes sans code article chez le fournisseur ; profil d'échange manquant = message clair
route('GET', '/supply/orders/:id/export-check', async ({ params }) => {
  try {
    const c = await java.get('/purchasing/orders/' + params.id + '/export/check');
    return { ok: true, lines: c.lines, mapped: c.mapped, codeType: c.codeType, unmapped: (c.unmapped || []).map((l) => l.label) };
  } catch (e) {
    return { ok: false, message: e.message || 'Export CSV indisponible pour ce fournisseur.' };
  }
});

// réception d'un bon de commande : BL lié à la commande, validé (entrée en stock)
route('POST', '/supply/orders/:id/receive', async ({ params, body }) => {
  const o = await java.get('/purchasing/orders/' + params.id);
  const lines = (body.lines || []).map((l) => ({ productId: l.productId, quantity: Math.round(Number(l.qty) * (Number(l.factor) || 1)), freeQuantity: 0, lotNumber: l.lot || null, expiryDate: l.expiry || null, unitPrice: Math.round(Number(l.price) || 0) }));
  let d = await java.post('/purchasing/deliveries', { supplierId: o.supplierId, orderId: o.id, supplierReference: body.invoiceNo || null, deliveredOn: body.date || today(), lines });
  d = await validateOrDiscard(d, { allowMissingExpiry: false, storeMode: body.storeMode || null });
  return { purchaseId: d.number };
});

// assistant IA de l'ancienne version : non porté en v2
route('GET', '/supply/ai-config', async () => ({ configured: false, enabled: false, model: '' }));
