// Gestion des stocks : lots d'un article, mouvements (journal), ajustements et entrées manuelles.
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, day } from '../mappers.js';
import { knownProducts } from './pos.js';

const TYPE_FR = { OPENING: 'Stock initial', RECEIPT: 'Réception', ADJUSTMENT: 'Ajustement', DECONDITION: 'Déconditionnement', INVENTORY: 'Inventaire', SALE: 'Vente', RETURN: 'Retour client', SUPPLIER_RETURN: 'Retour fournisseur', REGULARIZATION: 'Régularisation (vente au-delà du stock)' };

/** Unités par boîte d'un article (vente au détail), pour exprimer le stock en boîtes. */
function perBox(productId, fallback) {
  const p = knownProducts()[productId];
  const upb = Number(p && p.UnitsPerBox) || Number(fallback) || 0;
  return upb > 1 ? upb : 1;
}
const boxes = (b, u, upb) => Math.round((b + u / upb) * 10000) / 10000;

export function lotFromJava(b, upb) {
  return {
    LotID: b.id, LotNo: b.deficit ? 'À régulariser (vendu au-delà du stock)' : b.lotNumber || '', Deficit: b.deficit ? 'YES' : 'NO', ExpiryDate: day(b.expiryDate), Qty: boxes(b.sealedBoxes || 0, b.looseUnits || 0, upb),
    SealedBoxes: b.sealedBoxes, LooseUnits: b.looseUnits, UnitCost: b.purchasePriceBox, Source: b.supplierName || '',
    ReceivedAt: dt(b.receivedAt), Expired: b.expired ? 'YES' : 'NO', DaysLeft: b.daysToExpiry,
    Blocked: b.blocked ? 'YES' : 'NO', BlockReason: b.blockedReason || '', BlockedBy: b.blockedBy || '', BlockedAt: dt(b.blockedAt)
  };
}

function movementFromJava(m) {
  const upb = perBox(m.productId);
  const q = boxes(m.boxesDelta || 0, m.unitsDelta || 0, upb);
  return {
    LedgerID: m.id, DateTime: dt(m.createdAt), ProductID: m.productId, ProductName: m.productName, Category: '',
    TxnType: TYPE_FR[m.type] || m.type, Type: m.type, QtyIn: q > 0 ? q : 0, QtyOut: q < 0 ? -q : 0, Balance: '',
    Unit: '', Reference: [m.referenceType, m.referenceId].filter(Boolean).join(' '), Username: m.userName || '',
    Notes: [m.reason, m.comment].filter(Boolean).join(' — '), LotNo: m.lotNumber || ''
  };
}

route('GET', '/modules/stockledger', async ({ query }) => {
  const max = Math.min(Number(query.limit) || 1500, 5000);
  const rows = await java.all('/stock/movements', {}, 200, Math.ceil(max / 200));
  return { rows: rows.slice(0, max).map(movementFromJava) };
});

route('GET', '/products/:id/lots', async ({ params }) => {
  const [st, moves] = await Promise.all([
    java.get('/stock/products/' + params.id),
    java.get('/stock/movements', { productId: params.id, size: 60 }).catch(() => ({ content: [] }))
  ]);
  const upb = st.retailEnabled && st.unitsPerBox > 1 ? st.unitsPerBox : 1;
  const p = knownProducts()[params.id] || { ProductID: params.id, ProductName: st.productName };
  return {
    product: { ...p, CurrentStock: boxes(st.boxes, st.units, upb), SealedBoxes: st.boxes, LooseUnits: upb > 1 ? st.units : 0 },
    lots: (st.batches || []).map((b) => lotFromJava(b, upb)),
    movements: (moves.content || []).map(movementFromJava)
  };
});

/** Ventes faites au-delà du stock (« Vendre quand même ») : stock négatif de l'article, régularisé à la saisie du BL. */
export async function outOfStockSales(days = 90) {
  const rows = await java.get('/stock/out-of-stock-sales', { days });
  return (rows || []).map((r) => {
    const upb = perBox(r.productId);
    return {
      DateTime: dt(r.soldAt), BillNo: r.saleNumber, SaleID: r.saleId, ProductID: r.productId, ProductName: r.productName,
      Qty: boxes(r.boxes, r.units, upb), CurrentStock: boxes(r.productBoxes, r.productUnits, upb),
      ToSettle: boxes(r.shortfallBoxes, r.shortfallUnits, upb), Settled: r.shortfallBoxes || r.shortfallUnits ? 'NO' : 'YES', Cashier: r.cashierName || ''
    };
  });
}
route('GET', '/stock/out-of-stock-sales', async ({ query }) => ({ rows: await outOfStockSales(Number(query.days) || 90) }));

// ouvrir une boîte pour la vente au détail : 1 boîte en moins, ses unités au détail (refusé si une boîte entamée n'est pas finie, sauf force)
route('POST', '/stock/decondition', async ({ body }) => {
  await java.post('/stock/decondition', { batchId: body.lotId, boxes: 1, force: !!body.force });
  return {};
});

// type du template -> motif Java (liste ADJUSTMENT_REASON)
const REASON = { Adjustment: 'CORRECTION', Exit: 'OTHER', Breakage: 'DAMAGED', Expiry: 'EXPIRED' };

route('POST', '/inventory/adjust', async ({ body }) => {
  const st = await java.get('/stock/products/' + body.productId);
  const upb = st.retailEnabled && st.unitsPerBox > 1 ? st.unitsPerBox : 1;
  const comment = [body.reason, body.notes].filter(Boolean).join(' — ').slice(0, 500);
  // correction de la péremption du lot choisi (avec ou sans quantité)
  const lotRow = (st.batches || []).find((b) => b.id === body.lotId);
  let expiryChanged = false;
  if (lotRow && body.lotExpiry && body.lotExpiry !== day(lotRow.expiryDate)) {
    await java.put('/stock/batches/' + lotRow.id + '/expiry', { expiryDate: body.lotExpiry, reason: comment || 'Mouvement de stock' });
    expiryChanged = true;
  }
  // quantité : boîtes (décimales possibles) ou, vente au détail, boîtes + unités (plaquettes) de la boîte entamée
  const hasUnits = body.units !== undefined && body.units !== null && body.units !== '';
  let total = hasUnits ? Math.round((Number(body.boxes) || 0) * upb + (Number(body.units) || 0)) : Math.round((Number(body.qty) || 0) * upb);
  if (!total) {
    if (expiryChanged) {
      const now = await java.get('/stock/products/' + body.productId);
      return { newBalance: boxes(now.boxes, now.units, upb), expiryChanged };
    }
    throw new Error('Saisissez une quantité non nulle (ou corrigez la péremption du lot).');
  }
  if (body.type === 'Entry') {
    // entrée : nouveau lot (ou lot existant) avec sa péremption
    const lot = (st.batches || []).find((b) => b.id === body.lotId);
    total = Math.abs(total);
    await java.post('/stock/receipts', {
      productId: body.productId, lotNumber: lot ? lot.lotNumber : (body.lotNo || null),
      expiryDate: lot ? (body.lotExpiry || lot.expiryDate) : (body.expiryDate || null),
      boxes: Math.floor(total / upb), units: total % upb, purchasePriceBox: null, type: 'RECEIPT', comment
    });
  } else {
    if (['Exit', 'Breakage', 'Expiry'].includes(body.type)) total = -Math.abs(total);
    const sign = total < 0 ? -1 : 1;
    const abs = Math.abs(total);
    await java.post('/stock/adjustments', {
      productId: body.productId, batchId: body.lotId || null, boxesDelta: sign * Math.floor(abs / upb), unitsDelta: sign * (abs % upb),
      reason: REASON[body.type] || 'CORRECTION', comment
    });
  }
  const after = await java.get('/stock/products/' + body.productId);
  return { newBalance: boxes(after.boxes, after.units, upb), expiryChanged };
});

// corriger la péremption (et le n° de lot) d'un lot, sans toucher aux quantités
route('PUT', '/stock/lots/:id/expiry', async ({ params, body }) => {
  const b = await java.put('/stock/batches/' + params.id + '/expiry', {
    expiryDate: body.expiryDate, lotNumber: body.lotNo === undefined ? null : body.lotNo, reason: body.reason || null
  });
  return { ok: true, ExpiryDate: day(b.expiryDate), LotNo: b.lotNumber || '' };
});
