// Sessions de caisse : ouverture comptée par coupure, apports / retraits, clôture à l'aveugle, résumé, validation.
import { route } from '../registry.js';
import { java } from '../http.js';
import { shiftFromJava, shiftUuid, PAY_FROM_JAVA, dt } from '../mappers.js';
import { currentShift } from './pos.js';
import { lineStock } from '../../utils/saleLines.js';
import { useOffline } from '../../stores/offline.js';

let denoms = null;
async function denominations() {
  if (!denoms) denoms = await java.get('/settings/cash-denominations');
  return denoms;
}
/** Grille du template { 10000: 3, 500: 2 } -> lignes Java [{ denominationId, quantity }] (aussi pour le journal hors ligne). */
export async function counts(d = {}) {
  const list = await denominations();
  const out = [];
  Object.entries(d || {}).forEach(([value, qty]) => {
    const q = Math.round(Number(qty) || 0);
    if (q <= 0) return;
    const den = list.find((x) => Number(x.value) === Number(value));
    if (!den) throw new Error('Coupure de ' + value + ' inconnue du serveur.');
    out.push({ denominationId: den.id, quantity: q });
  });
  return out;
}

const GAP = (s) => (s.JavaStatus === 'VALIDATED' ? 'Vérifiée' : s.JavaStatus === 'CLOSED' && Number(s.Difference) !== 0 ? 'Écart à vérifier' : s.JavaStatus === 'CLOSED' ? 'À valider' : '');
// recette nette des ventes en espèces : fond de clôture - fond de départ, retraits rajoutés, apports retirés
const netTakings = (s) => { const sm = s.summary || {}; return s.countedCash === null || s.countedCash === undefined ? null : Number(s.countedCash) - Number(s.openingFloat || 0) - (Number(sm.cashIn) || 0) + (Number(sm.cashOut) || 0); };
const row = (s) => { const x = shiftFromJava(s); return { ...x, ActualCash: x.ClosingCash === '' ? null : x.ClosingCash, ExpectedCash: x.ExpectedCash === '' ? null : x.ExpectedCash, TotalSales: Number((s.summary || {}).revenue ?? x.TotalSales) || null, NetTakings: netTakings(s), FloatMode: s.countedCash === null || s.countedCash === undefined ? '' : (s.summary || {}).floatIncluded === false ? 'Fond mis de côté' : 'Fond compris', GapState: GAP(x) }; };

// historique des sessions : titulaire (cash:validate) ; un vendeur ne voit que la caisse en cours (clôture à l'aveugle)
async function sessions() {
  try { return (await java.all('/cash-sessions', {}, 100, 3)).map(row); } catch (e) {
    if (e.status !== 403) throw e;
    const cur = await currentShift();
    return cur ? [row(cur)].map(({ ExpectedCash, Difference, TotalSales, ...r }) => r) : [];
  }
}
route('GET', '/shifts/list', async () => ({ rows: await sessions() }));

// ventes d'une session (titulaire) : correction possible même après la clôture (ligne ajoutée, retirée, quantité)
const MODE_LABEL = { BOX: 'boîte', UNIT: 'détail' };
export const saleRow = (s) => ({
  id: s.id, number: s.number, kind: s.kind, status: s.status, team: s.team || '', cashier: s.cashierName || '', cashierId: s.cashierId || '',
  customerId: s.customerId || '', customerName: s.customerName || '', payerId: s.payerId || '', coveragePct: s.coveragePct ?? null,
  at: dt(s.completedAt || s.createdAt), total: s.total, patientAmount: s.patientAmount, payerAmount: s.payerAmount,
  payments: (s.payments || []).map((p) => ({ method: p.method, label: PAY_FROM_JAVA[p.method] || p.method, amount: p.amount })),
  lines: (s.lines || []).map((l) => ({ id: l.id, productId: l.productId, label: l.label, mode: l.mode, modeLabel: MODE_LABEL[l.mode] || l.mode,
    quantity: l.quantity, returnedQty: l.returnedQty || 0, unitPrice: l.unitPrice, discountAmount: l.discountAmount || 0, lineTotal: l.lineTotal, ...lineStock(l) })),
  corrections: s.corrections || []
});
route('GET', '/shifts/:id/sales', async ({ params }) => {
  const list = await java.all('/sales', { sessionId: shiftUuid(params.id) }, 100, 20);
  return { rows: list.filter((s) => s.kind !== 'QUOTE' && s.status !== 'HELD').map(saleRow) };
});
// une vente à corriger ouverte depuis une autre page (crédits clients)
route('GET', '/sales/:id/fix', async ({ params }) => ({ sale: saleRow(await java.get('/sales/' + encodeURIComponent(params.id))) }));
route('POST', '/shifts/sales/:id/correct', async ({ params, body }) => {
  const r = await java.post('/sales/' + encodeURIComponent(params.id) + '/corrections', {
    lines: body.lines || [], added: body.added || [], reason: body.reason, paymentMethod: body.paymentMethod || 'CASH'
  });
  return { ...r, sale: saleRow(r.sale) };
});
route('GET', '/modules/shifts', async () => ({ rows: await sessions() }));
route('GET', '/shifts/current', async () => ({ shift: shiftFromJava(await currentShift()) }));

// option « espèces gardées dans le tiroir » : non gérée par le serveur v2 (les espèces partent au coffre à la clôture)
route('GET', '/shifts/drawers', async () => ({ rows: [], total: 0, takebacks: [] }));
route('GET', '/shifts/my-drawer', async () => ({ drawer: null }));

route('POST', '/shifts/open', async ({ body }) => {
  const s = await java.post('/cash-sessions/open', { team: body.team || null, counts: await counts(body.denominations) });
  const shift = shiftFromJava(s);
  useOffline().noteShift(shift); // copie du poste à jour : la caisse reste ouverte si la coupure arrive maintenant
  return { shift, openingGap: 0 };
});

const MOVE = { 'Retrait coffre': ['CASH_OUT', 'Retrait vers le coffre'], 'Dépense': ['CASH_OUT', 'Dépense'], Apport: ['CASH_IN', 'Apport'] };
route('POST', '/shifts/cash-movement', async ({ body }) => {
  const cur = await currentShift();
  if (!cur) throw new Error('Aucune caisse ouverte.');
  const [type, label] = MOVE[body.type] || ['CASH_OUT', body.type];
  await java.post('/cash-sessions/' + cur.id + '/movements', { type, amount: Math.round(Number(body.amount)), reason: [label, body.reason, body.notes].filter(Boolean).join(' : ').slice(0, 300) });
  return {};
});

async function summaryOf(id) {
  const r = await java.get('/cash-sessions/' + id + '/report');
  const s = r.session;
  const live = { ...(s.summary || {}), ...(r.live || {}) };
  const byMethod = live.byPaymentMethod || {};
  const blind = live.expectedCash === undefined && s.expectedCash === null;
  // remboursements de la session par mode (un avoir sur une vente Wave + espèces rend à chaque mode sa part)
  const refundBy = live.refunds && typeof live.refunds === 'object' ? live.refunds : {};
  const refundTotal = Object.values(refundBy).reduce((a, v) => a + (Number(v) || 0), 0);
  const modes = [...new Set([...Object.keys(byMethod), ...Object.keys(refundBy).filter((k) => k !== 'CUSTOMER_CREDIT')])];
  // électronique (Wave, Orange Money...) net des remboursements faits dans ce mode
  const electronic = {};
  modes.forEach((k) => { if (k !== 'CASH') electronic[PAY_FROM_JAVA[k] || k] = (Number(byMethod[k]) || 0) - (Number(refundBy[k]) || 0); });
  const shift = { ...shiftFromJava(s), ActualCash: s.countedCash, KeepInDrawer: 'NO' };
  return {
    shift,
    summary: {
      blind, bySeller: live.bySeller || [], billCount: live.salesCount || 0, totalSales: live.revenue || 0, expectedCash: s.expectedCash ?? live.expectedCash,
      byMode: modes.map((k) => ({ mode: PAY_FROM_JAVA[k] || k, total: Number(byMethod[k]) || 0, refunded: Number(refundBy[k]) || 0, net: (Number(byMethod[k]) || 0) - (Number(refundBy[k]) || 0) })),
      refunds: refundTotal,
      refundsByMode: Object.entries(refundBy).filter(([, v]) => Number(v) > 0).map(([k, v]) => ({ mode: PAY_FROM_JAVA[k] || k, total: Number(v) || 0 })), cashOther: live.creditCollected || 0, cashIn: live.cashIn || 0, cashOut: live.cashOut || 0, cashExpenses: 0,
      electronic, grossMargin: live.grossMargin, discounts: live.discounts, voidedCount: live.voidedCount, voidedTotal: live.voidedTotal,
      // fond compris dans le comptage, ou mis de côté puis ajouté au compté (clôture)
      floatIncluded: live.floatIncluded !== false, floatSetAside: Number(live.floatSetAside) || 0, drawerCount: live.drawerCount ?? null
    },
    movements: (r.movements || []).map((mv) => ({ Type: mv.type === 'CASH_IN' ? 'Apport' : 'Retrait', Reason: mv.reason, Amount: mv.amount, DateTime: dt(mv.createdAt) })),
    counts: r.counts || [],
    readings: r.readings || []
  };
}
route('GET', '/shifts/:id/summary', async ({ params }) => summaryOf(shiftUuid(params.id)));

// relevés de conservation à saisir à la clôture (températures, compteur Woyofal...) : types actifs, obligatoires en tête
route('GET', '/shifts/reading-types', async () => ({
  rows: (await java.get('/readings/types')).filter((t) => t.active).sort((a, b) => (b.requiredAtClose - a.requiredAtClose) || (a.sortOrder - b.sortOrder))
}));

route('POST', '/shifts/:id/close', async ({ params, body }) => {
  const readings = (body.readings || []).filter((r) => r && r.typeCode && r.value !== '' && r.value !== null && r.value !== undefined && Number.isFinite(Number(r.value)))
    .map((r) => ({ typeCode: r.typeCode, value: Number(r.value), comment: r.comment || null }));
  const s = await java.post('/cash-sessions/' + shiftUuid(params.id) + '/close', { counts: await counts(body.denominations), readings, notes: body.notes || null, differenceReason: body.differenceReason || null,
    floatIncluded: body.floatIncluded !== false, floatSetAside: body.floatIncluded === false && body.floatSetAside !== null && body.floatSetAside !== undefined ? Math.max(0, Math.round(Number(body.floatSetAside) || 0)) : null });
  const x = shiftFromJava(s);
  useOffline().noteShift(null, s.id);
  return { blind: s.cashDifference === null || s.cashDifference === undefined, counted: s.countedCash, difference: s.cashDifference, shift: x };
});

// corrections du titulaire : le comptage (ou le fond) d'origine reste dans le résumé de la session
// titulaire : fermer la caisse d'un employé restée ouverte (sans comptage : attendu repris, aucun écart)
route('POST', '/shifts/:id/force-close', async ({ params, body }) => {
  const s = await java.post('/cash-sessions/' + shiftUuid(params.id) + '/force-close', {
    reason: String(body.reason || '').trim(), countedCash: body.countedCash === null || body.countedCash === undefined || body.countedCash === '' ? null : Math.round(Number(body.countedCash))
  });
  return { difference: s.cashDifference ?? 0, shift: shiftFromJava(s) };
});
route('POST', '/shifts/:id/correct-count', async ({ params, body }) => {
  const s = await java.post('/cash-sessions/' + shiftUuid(params.id) + '/correct-count', { amount: Math.round(Number(body.actualCash) || 0), reason: body.reason || '' });
  return { difference: s.cashDifference, shift: shiftFromJava(s) };
});
route('POST', '/shifts/:id/correct-opening', async ({ params, body }) => {
  const s = await java.post('/cash-sessions/' + shiftUuid(params.id) + '/correct-opening', { amount: Math.round(Number(body.openingCash) || 0), reason: body.reason || '' });
  return { shift: shiftFromJava(s) };
});

route('POST', '/shifts/:id/verify', async ({ params, body }) => {
  await java.post('/cash-sessions/' + shiftUuid(params.id) + '/validate', { notes: body.notes || null });
  return {};
});
