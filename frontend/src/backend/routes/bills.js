// Factures : liste par période, détail, annulation, remboursement (retour d'articles -> avoir).
import { route } from '../registry.js';
import { java } from '../http.js';
import { saleFromJava, payMethod, PAY_FROM_JAVA, splitText, dt } from '../mappers.js';
import { knownProducts } from './pos.js';

const startOf = (d) => new Date(d + 'T00:00:00').toISOString();
const endOf = (d) => new Date(d + 'T23:59:59.999').toISOString();
const STATUS = { Completed: 'COMPLETED', Void: 'VOIDED', Voided: 'VOIDED', 'Partial Refund': 'COMPLETED', Refunded: 'COMPLETED' };

route('GET', '/modules/bills', async ({ query }) => {
  const q = { kind: 'SALE' };
  if (query.fromDate) q.from = startOf(query.fromDate);
  if (query.toDate) q.to = endOf(query.toDate);
  if (query.status && STATUS[query.status]) q.status = STATUS[query.status];
  const pages = Math.ceil(Math.min(Number(query.limit) || 2000, 5000) / 100);
  const sales = await java.all('/sales', q, 100, pages);
  const known = knownProducts();
  let rows = sales.filter((s) => s.status !== 'HELD' && s.status !== 'QUOTE').map((s) => {
    const x = saleFromJava(s, known);
    // produits vendus : détail dépliable dans la liste, et texte pour la recherche et l'export
    const lines = x.items.map((it) => ({ name: it.ProductName, qty: it.Qty, unit: it.UnitName, total: it.LineTotal, returned: it.ReturnedQty, price: it.Price, listPrice: it.ListPrice }));
    return { ...x.bill, SelfCashed: 'NO', Lines: lines, Products: lines.map((l) => l.name + ' ×' + l.qty + (l.unit ? ' ' + l.unit : '')).join(' ; ') };
  });
  if (query.status) rows = rows.filter((r) => r.Status === query.status);
  return { rows };
});

route('GET', '/bills/:id', async ({ params }) => {
  const [s, notes] = await Promise.all([java.get('/sales/' + params.id), java.get('/sales/' + params.id + '/credit-notes').catch(() => [])]);
  const out = saleFromJava(s, knownProducts());
  // avoirs de la facture : montant et répartition du remboursement par mode
  out.creditNotes = (notes || []).map((c) => ({
    Number: c.number, DateTime: dt(c.createdAt), Total: c.total, Reason: c.reason || '', By: c.createdBy || '',
    Detail: splitText(c.refunds && c.refunds.length ? c.refunds : [{ method: c.refundMethod, amount: c.total }])
  }));
  return out;
});

/**
 * Encaissements par mode sur une période (même calcul que le tableau de bord et la caisse) : encaissé, remboursé
 * (avoirs répartis par mode) et net. Réservé aux profils qui voient le chiffre d'affaires.
 */
route('GET', '/bills/payments', async ({ query }) => {
  const [rows, k] = await Promise.all([java.get('/dashboard/payments', { from: query.fromDate, to: query.toDate }),
    java.get('/dashboard/kpis', { from: query.fromDate, to: query.toDate })]);
  return {
    // chiffre d'affaires de la période : ventes encaissées moins les avoirs, annulations exclues
    total: { revenue: k.revenue, sales: k.sales, refundAmount: k.refundAmount || 0 },
    rows: rows.map((p) => ({ method: p.method, label: PAY_FROM_JAVA[p.method] || p.method, received: p.received, refunded: p.refunded, net: p.net, sales: p.sales, refunds: p.refunds, fees: p.fees }))
  };
});

/** Reçu ou facture envoyé par e-mail : le PDF produit sur le poste part en pièce jointe, au nom de la pharmacie. */
route('POST', '/bills/:id/email', async ({ params, body }) => {
  const title = (body.kind === 'invoice' ? 'Facture ' : 'Reçu ') + (body.number || '');
  return java.post('/documents/email', {
    to: String(body.email || '').trim(), fileName: body.fileName || title.trim().replace(/[^\w.-]+/g, '_') + '.pdf', pdfBase64: body.pdfBase64,
    title: title.trim(), message: body.message || null, refType: 'Sale', refId: params.id
  });
});

/** Client inscrit sur la facture d'une vente faite sans client du fichier (« Client fidèle » sinon). */
route('PUT', '/bills/:id/contact', async ({ params, body }) => {
  const s = await java.put('/sales/' + params.id + '/invoice-contact', { name: String(body.name || '').trim() || null, phone: String(body.phone || '').trim() || null });
  return saleFromJava(s, knownProducts());
});

route('POST', '/bills/:id/void', async ({ params, body }) => {
  await java.post('/sales/' + params.id + '/void', { reason: String(body.reason || '').trim() || 'Annulation', approvalToken: body.approvalToken || null });
  return {};
});

/**
 * Remboursement : le serveur v2 rembourse des articles (avoir), pas un montant libre. Sans montant, tout ce qui reste
 * est retourné ; avec un montant, les lignes sont retournées dans l'ordre de la facture jusqu'à l'atteindre exactement.
 */
route('POST', '/bills/:id/refund', async ({ params, body }) => {
  const s = await java.get('/sales/' + params.id);
  const avail = (s.lines || []).map((l) => ({ l, left: l.quantity - (l.returnedQty || 0), unit: l.quantity ? l.lineTotal / l.quantity : 0 })).filter((x) => x.left > 0);
  if (!avail.length) throw new Error('Tous les articles de cette facture ont déjà été remboursés.');
  let lines;
  const wanted = Number(body.amount);
  if (!wanted) {
    lines = avail.map((x) => ({ saleLineId: x.l.id, quantity: x.left }));
  } else {
    let rest = wanted;
    lines = [];
    for (const x of avail) {
      if (rest <= 0) break;
      const q = Math.min(x.left, Math.floor((rest + 0.5) / x.unit));
      if (q > 0) { lines.push({ saleLineId: x.l.id, quantity: q }); rest -= q * x.unit; }
    }
    if (!lines.length || Math.abs(rest) > 1) {
      const options = avail.map((x) => x.l.label + ' : ' + Math.round(x.unit).toLocaleString('fr-FR') + ' F l\'unité').join(' ; ');
      throw new Error('Sur IGS Pharma v2, on rembourse des articles entiers : le montant doit correspondre à des articles de la facture (' + options + '). Laissez le montant vide pour tout rembourser.');
    }
  }
  // par défaut : remboursé comme le client a payé (le serveur répartit sur les modes encaissés : espèces, Wave...)
  const m = String(body.method || 'ORIGINAL');
  const refundMethod = body.keepAsCredit || m === 'CUSTOMER_CREDIT' ? 'CUSTOMER_CREDIT' : m === 'ORIGINAL' ? 'ORIGINAL' : payMethod(m);
  // avoir gardé pour un client de passage : nom et téléphone (client retrouvé ou créé, rattaché à la vente)
  const cn = await java.post('/sales/' + params.id + '/returns', { lines, reason: String(body.reason || 'Produit retourné'), refundMethod, restock: body.restock !== false, approvalToken: body.approvalToken || null,
    customerName: refundMethod === 'CUSTOMER_CREDIT' ? body.customerName || null : null, customerPhone: refundMethod === 'CUSTOMER_CREDIT' ? body.customerPhone || null : null });
  return { creditNote: { number: cn.number, total: cn.total, detail: splitText(cn.refunds && cn.refunds.length ? cn.refunds : [{ method: cn.refundMethod, amount: cn.total }]) } };
});
