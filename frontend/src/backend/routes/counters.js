// Comptoirs (paniers préparés en attente d'encaissement) et file de dispensation (tickets de préparation).
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, alias } from '../mappers.js';

const ST = { AVAILABLE: 'Available', OCCUPIED: 'Occupied', ON_HOLD: 'On Hold', BILLING: 'Billing' };
const ST_BACK = Object.fromEntries(Object.entries(ST).map(([k, v]) => [v, k]));
const TK = { PENDING: 'Pending', PREPARING: 'Preparing', READY: 'Ready', SERVED: 'Served', CANCELLED: 'Cancelled' };
const TK_BACK = Object.fromEntries(Object.entries(TK).map(([k, v]) => [v, k]));

const counterRow = (c) => ({
  TableID: c.id, TableNumber: c.number, Area: c.area || '', Capacity: c.capacity, Status: ST[c.status] || c.status, CurrentOrderID: c.currentSaleId || '',
  Notes: c.notes || '', Active: c.active ? 'YES' : 'NO',
  OpenOrder: c.openSale ? { OrderID: c.openSale.id, OrderNo: c.openSale.number || '', CustomerName: c.openSale.customerName || 'Client de passage', GrandTotal: c.openSale.total, ItemCount: c.openSale.lines, DateTime: dt(c.openSale.createdAt), CreatedBy: c.openSale.cashierName || '' } : null
});

export async function countersBoard() { return (await java.get('/counters')).map(counterRow); }

route('GET', '/tables/board', async () => ({ rows: await countersBoard() }));
route('GET', '/modules/tables', async () => ({ rows: await countersBoard() }));

route('POST', '/modules/tables', async ({ body }) => {
  const req = { number: String(body.TableNumber || '').trim(), area: body.Area || null, capacity: Math.max(1, Number(body.Capacity) || 1), notes: body.Notes || null, active: true };
  const c = body.TableID ? await java.put('/counters/' + body.TableID, req) : await java.post('/counters', req);
  if (body.TableID && body.Status && ST_BACK[body.Status] && ST_BACK[body.Status] !== c.status) await java.post('/counters/' + c.id + '/status', { status: ST_BACK[body.Status] });
  return { id: c.id, mode: body.TableID ? 'updated' : 'created' };
});
route('DELETE', '/modules/tables/:id', async ({ params }) => {
  const c = (await java.get('/counters')).find((x) => x.id === params.id);
  if (c) await java.put('/counters/' + params.id, { number: c.number, area: c.area, capacity: c.capacity, notes: c.notes, active: false });
  return {};
});
route('POST', '/tables/:id/status', async ({ params, body }) => {
  await java.post('/counters/' + params.id + '/status', { status: ST_BACK[body.status] || 'AVAILABLE' });
  return {};
});

/** Place un panier en attente sur le comptoir nommé (création de la commande au comptoir ou transfert). */
export async function placeOnCounter(counterNumber, saleId) {
  if (!counterNumber || !saleId) return;
  const c = (await java.get('/counters')).find((x) => x.number.toLowerCase() === String(counterNumber).toLowerCase());
  if (!c) throw new Error('Comptoir « ' + counterNumber + ' » introuvable.');
  await java.post('/counters/' + c.id + '/assign', { saleId });
}
route('POST', '/orders/:id/transfer', async ({ params, body }) => { await placeOnCounter(body.tableNumber, params.id); return {}; });

/* ------------------------------------------------------------- file de dispensation */
const ticketRow = (t) => ({
  KOTID: t.id, KOTNo: alias(t.number, t.id), DateTime: dt(t.createdAt), OrderID: t.saleId || '', BillID: t.saleNumber || '', TableNumber: t.counterNumber || '',
  TicketType: 'Dispensation', Status: TK[t.status] || t.status, Notes: t.notes || '', CreatedBy: t.createdBy || '', UpdatedAt: dt(t.updatedAt),
  ItemsJSON: JSON.stringify((t.lines || []).map((l) => ({ name: l.name, qty: l.quantity || '', notes: l.notes || '', rx: !!l.rx })))
});

route('GET', '/kots', async ({ query }) => ({ rows: (await java.get('/dispensing-tickets', { active: query.activeOnly !== 'false' })).map(ticketRow) }));
route('POST', '/kots/:id/status', async ({ params, body }) => {
  await java.post('/dispensing-tickets/' + params.id + '/status', { status: TK_BACK[body.status] || 'PENDING' });
  return {};
});

/** Ticket de préparation pour une vente (en attente ou encaissée). Renvoie son numéro. */
export async function dispensingTicket(saleId, counterNumber, notes) {
  const t = await java.post('/dispensing-tickets', { saleId, counterNumber: counterNumber || null, notes: notes || null });
  return t.number;
}
