// Lots : blocage (rappel, défaut) et traçabilité inverse (qui a acheté ce lot ?).
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt } from '../mappers.js';

/** Ventes d'un lot au format de l'écran Stock : une ligne par vente terminée. */
async function buyers(lotId) {
  const t = await java.get('/stock/batches/' + encodeURIComponent(lotId) + '/sales');
  return t.sales.filter((s) => s.status === 'COMPLETED').map((s) => ({
    BillNo: s.saleNumber, SaleID: s.saleId, DateTime: dt(s.date), CustomerName: s.customerName || 'Client de passage',
    Mobile: s.customerPhone || '', Cashier: s.cashierName || '', Qty: s.boxes + s.units, Boxes: s.boxes, Units: s.units // une vente prend des boîtes ou des unités au détail
  }));
}

route('POST', '/lots/:id/block', async ({ params, body }) => {
  const b = await java.post('/stock/batches/' + encodeURIComponent(params.id) + '/block', { blocked: !!body.blocked, reason: body.reason || null });
  // au blocage, la liste des clients à prévenir s'affiche tout de suite
  const recall = b.blocked ? await buyers(params.id).catch(() => []) : null;
  return { blocked: b.blocked, recall };
});

route('GET', '/lots/:id/customers', async ({ params }) => ({ rows: await buyers(params.id) }));
