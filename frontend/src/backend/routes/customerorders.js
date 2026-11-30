// Commandes clients (produits à faire venir), acompte en avoir, avoir rendu en espèces.
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, alias, realId, payMethod } from '../mappers.js';
import { PAY_FROM_JAVA } from '../mappers.js';

const STATUS = { PENDING: 'Pending', AVAILABLE: 'Available', NOTIFIED: 'Notified', COLLECTED: 'Collected', CANCELLED: 'Cancelled' };

export function orderFromJava(o) {
  return {
    CustOrderID: alias(o.number, o.id), CustOrderUUID: o.id, DateTime: dt(o.createdAt), CustomerID: o.customerId, CustomerName: o.customerName,
    Mobile: o.phone || '', Total: o.total, Deposit: o.deposit, Status: STATUS[o.status] || o.status, BillID: o.saleId || '', NotifiedAt: dt(o.notifiedAt),
    Notes: o.notes || '', CancelReason: o.cancelReason || '', CreatedBy: o.createdBy || '', Balance: o.customerAvoir,
    items: (o.lines || []).map((l) => ({ productId: l.productId, name: l.name, qty: l.quantity, price: l.unitPrice, stock: l.stockBoxes, available: l.available }))
  };
}

route('GET', '/customer-orders', async ({ query }) => {
  const rows = (await java.get('/customer-orders', { open: query.status === 'open' })).map(orderFromJava);
  return { rows: query.status && query.status !== 'open' ? rows.filter((r) => r.Status === query.status) : rows };
});

route('POST', '/customer-orders', async ({ body }) => {
  const o = await java.post('/customer-orders', {
    customerId: body.customerId, notes: body.notes || null,
    lines: (body.items || []).filter((i) => Number(i.qty) > 0).map((i) => ({ productId: i.productId, quantity: Math.round(Number(i.qty)) })),
    deposit: Math.round(Number(body.deposit) || 0) || null, depositMethod: body.depositMode ? payMethod(body.depositMode) : null
  });
  return { custOrderId: alias(o.number, o.id), order: orderFromJava(o) };
});

route('POST', '/customer-orders/:id/status', async ({ params, body }) => {
  if (body.status === 'Notified') await java.post('/customer-orders/' + params.id + '/notified', {});
  else if (body.status === 'Cancelled') await java.post('/customer-orders/' + params.id + '/cancel', { reason: body.reason || null, refund: !!body.refund });
  else throw new Error('Statut invalide.');
  return {};
});

// acompte : sur une commande (custOrderId) ou versement libre sur le compte du client (avoir)
route('POST', '/customers/:id/deposit', async ({ params, body }) => {
  const amount = Math.round(Number(body.amount));
  const method = payMethod(body.mode || 'Espèces');
  let balance;
  if (body.custOrderId) {
    const o = await java.post('/customer-orders/' + realId(body.custOrderId) + '/deposits', { amount, method, reference: body.reference || null });
    balance = o.customerAvoir;
  } else {
    const st = await java.post('/customers/' + params.id + '/payments', { amount, method, reference: body.reference || null, comment: body.notes || 'Acompte' });
    balance = Math.max(0, -st.balance);
  }
  const c = await java.get('/customers/' + params.id);
  return { receipt: { customer: c.name, amount, mode: PAY_FROM_JAVA[method] || body.mode, custOrderId: body.custOrderId || '', at: dt(new Date().toISOString()), balances: { avoir: balance, debt: Math.max(0, c.balance) } } };
});

// rendre l'avoir en espèces (sortie de la caisse ouverte)
route('POST', '/customers/:id/cash-back', async ({ params, body }) => {
  await java.post('/customers/' + params.id + '/refunds', { amount: Math.round(Number(body.amount)), comment: body.notes || null });
  return {};
});

/** Retrait d'une commande client : rattachée à la vente qui l'a payée. */
export async function collectOrder(custOrderId, saleId) {
  if (!custOrderId || !saleId) return;
  await java.post('/customer-orders/' + realId(custOrderId) + '/collect', { saleId });
}
