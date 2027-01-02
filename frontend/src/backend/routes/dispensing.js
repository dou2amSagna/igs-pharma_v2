// File de dispensation : produits vendus dans les caisses en cours (ventes avec leurs lignes, annulations, retours),
// sans les factures des caisses déjà clôturées. Annulation d'une ligne = retour de l'article (avoir), comme en caisse.
// Correction d'une vente (quantité, ligne retirée, article oublié) : fenêtre SaleFixModal, route /shifts/sales/:id/correct.
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, PAY_FROM_JAVA } from '../mappers.js';
import { lineStock } from '../../utils/saleLines.js';

const payLabel = (m) => PAY_FROM_JAVA[m] || m || '';

function saleRow(s, notes) {
  const refunds = notes.filter((c) => c.saleId === s.id).map((c) => ({
    number: c.number, amount: c.total, at: dt(c.createdAt), reason: c.reason || '', by: c.createdBy || '',
    mode: (c.refunds && c.refunds.length ? c.refunds : [{ method: c.refundMethod, amount: c.total }]).map((r) => payLabel(r.method)).join(' + '),
    lines: (c.lines || []).map((l) => ({ label: l.label, qty: l.quantity, amount: l.amount }))
  }));
  const lines = (s.lines || []).map((l) => ({
    lineId: l.id, productId: l.productId || '', name: l.label, unit: l.mode === 'UNIT' ? 'unité' : '', qty: l.quantity, price: l.unitPrice,
    disc: l.discountAmount || 0, amount: l.lineTotal, returned: l.returnedQty || 0, rx: !!l.rxRequired,
    lots: (l.allocations || []).map((a) => a.lotNumber).filter(Boolean), listPrice: l.listPrice ?? null, ...lineStock(l)
  }));
  const pays = (s.payments || []).map((p) => ({ mode: payLabel(p.method), amount: p.amount }));
  const returnedAll = lines.length > 0 && lines.every((l) => l.returned >= l.qty);
  const status = s.status === 'VOIDED' ? 'void' : returnedAll ? 'void' : lines.some((l) => l.returned > 0) ? 'part' : 'ok';
  return {
    id: s.id, no: s.number, at: dt(s.completedAt || s.createdAt), sessionId: s.sessionId, kind: s.kind,
    customer: s.customerName || 'Client de passage', phone: s.customerPhone || '', cashier: s.cashierName || '', cashierId: s.cashierId || '',
    subtotal: s.subtotal, discount: s.discountTotal, total: s.total, patient: s.patientAmount, insurer: s.payerAmount,
    mode: pays.length > 1 ? 'Fractionné' : pays.length ? pays[0].mode : '', pays, status,
    voided: s.status === 'VOIDED', voidReason: s.voidReason || '', voidedBy: s.voidedBy || '', voidedAt: s.voidedAt ? dt(s.voidedAt) : '',
    lines, refunds, refunded: refunds.reduce((a, r) => a + (Number(r.amount) || 0), 0),
    corrections: (s.corrections || []).map((c) => ({ at: dt(c.at), by: c.by || '', reason: c.reason || '', before: c.totalBefore, after: c.totalAfter }))
  };
}

route('GET', '/dispensing/open-sessions', async () => {
  const b = await java.get('/sales/open-sessions');
  const notes = b.creditNotes || [];
  return {
    at: dt(b.at),
    sessions: (b.sessions || []).map((x) => ({ id: x.id, number: x.number, team: x.team || '', cashier: x.cashierName || '', openedAt: dt(x.openedAt), mine: x.mine })),
    sales: (b.sales || []).map((s) => saleRow(s, notes))
  };
});

// annuler une ligne : retour de l'article (avoir), remboursé comme le client a payé, remis en stock
route('POST', '/dispensing/sales/:id/return-line', async ({ params, body }) => {
  const cn = await java.post('/sales/' + params.id + '/returns', {
    lines: [{ saleLineId: body.lineId, quantity: Math.max(1, Math.round(Number(body.qty) || 1)) }],
    reason: String(body.reason || 'Ligne annulée').trim(), refundMethod: 'ORIGINAL', restock: body.restock !== false,
    approvalToken: body.approvalToken || null
  });
  return { creditNote: { number: cn.number, total: cn.total } };
});

// annuler toute la vente (session en cours) : stock remis, vente exclue du chiffre d'affaires
route('POST', '/dispensing/sales/:id/void', async ({ params, body }) => {
  await java.post('/sales/' + params.id + '/void', { reason: String(body.reason || '').trim() || 'Annulation', approvalToken: body.approvalToken || null });
  return {};
});
