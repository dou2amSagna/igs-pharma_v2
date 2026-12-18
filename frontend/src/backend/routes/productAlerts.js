// Alertes produits : à zéro et non commandés depuis plus de 24 h, dormants (non vendus depuis la durée réglée dans
// Paramètres), à retourner (BL reçu avec une péremption trop proche, produit dormant commandé ou reçu).
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt } from '../mappers.js';

export const FLAG_LABEL = { RETURN_SHORT_EXPIRY: 'Péremption trop proche', RETURN_DORMANT_ORDERED: 'Dormant commandé' };

route('GET', '/product-alerts/summary', async () => java.get('/stock/alerts/summary'));

route('GET', '/product-alerts/zero', async () => ({
  rows: (await java.get('/stock/alerts/zero-not-ordered')).map((r) => ({
    ProductID: r.productId, ProductName: r.name, ProductCode: r.code || '', Shelf: r.shelf || '', ZeroSince: dt(r.zeroSince),
    LastSale: r.lastSaleAt ? dt(r.lastSaleAt) : '', LastReceived: r.lastReceivedAt ? dt(r.lastReceivedAt) : '', Supplier: r.lastSupplier || '', DraftOrder: r.draftOrder || ''
  }))
}));

route('GET', '/product-alerts/dormant', async () => ({
  rows: (await java.get('/stock/alerts/dormant')).map((r) => {
    const upb = Math.max(1, Number(r.unitsPerBox) || 1);
    const boxes = Math.floor(r.units / upb);
    const loose = r.units - boxes * upb;
    return {
      ProductID: r.productId, ProductName: r.name, ProductCode: r.code || '', Shelf: r.shelf || '', Units: r.units,
      StockLabel: boxes + ' boîte(s)' + (loose ? ' + ' + loose + ' unité(s)' : ''), StockValue: r.stockValue,
      LastSale: r.lastSaleAt ? dt(r.lastSaleAt) : '', FirstReceived: r.firstReceivedAt ? dt(r.firstReceivedAt) : '',
      LastReceived: r.lastReceivedAt ? dt(r.lastReceivedAt) : '', ToReturn: !!r.toReturn
    };
  })
}));

const flagRow = (f) => ({
  FlagID: f.id, ProductID: f.productId, ProductName: f.productName, ProductCode: f.code || '', Kind: f.kind, KindLabel: FLAG_LABEL[f.kind] || f.kind,
  Detail: f.detail || '', RefType: f.refType || '', RefNumber: f.refNumber || '', Supplier: f.supplier || '', Lot: f.lotNumber || '',
  Expiry: f.expiryDate || '', Quantity: f.quantity ?? '', CreatedAt: dt(f.createdAt), CreatedBy: f.createdBy || ''
});
route('GET', '/product-alerts/returns', async () => ({ rows: (await java.get('/stock/alerts/returns')).map(flagRow) }));
route('POST', '/product-alerts/returns/:id/resolve', async ({ params, body }) => {
  await java.post('/stock/alerts/returns/' + encodeURIComponent(params.id) + '/resolve', { note: body.note || null });
  return { done: true };
});

/** Produits à retourner (pastille) : { productId: libellé } ; vide sans le droit de voir le stock. */
export async function returnFlags() {
  try {
    const out = {};
    for (const f of await java.get('/stock/alerts/returns')) {
      out[f.productId] = out[f.productId] ? out[f.productId] : FLAG_LABEL[f.kind] || 'À retourner';
    }
    return out;
  } catch (e) { return {}; }
}
