// Tableau de bord : indicateurs, graphiques, dernières factures, stock bas et péremptions.
import { route } from '../registry.js';
import { java } from '../http.js';
import { saleFromJava, PAY_FROM_JAVA, day } from '../mappers.js';
import { knownProducts } from './pos.js';

const today = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; };
const addDays = (s, n) => { const [y, m, d] = s.split('-').map(Number); const x = new Date(y, m - 1, d + n); return `${x.getFullYear()}-${String(x.getMonth() + 1).padStart(2, '0')}-${String(x.getDate()).padStart(2, '0')}`; };
const safe = (p, v) => p.catch(() => v);
const startOf = (d) => new Date(d + 'T00:00:00').toISOString();
const endOf = (d) => new Date(d + 'T23:59:59').toISOString();

route('GET', '/dashboard', async ({ query }) => {
  const from = query.fromDate || today();
  const to = query.toDate || today();
  const week = addDays(to, -6);
  const [k, series, hourly, top, recent, low, expiring, expired, held, overview] = await Promise.all([
    java.get('/dashboard/kpis', { from, to }),
    safe(java.get('/dashboard/series', { from: week, to, granularity: 'DAY' }), []),
    safe(java.get('/dashboard/hourly', { from, to }), []),
    safe(java.get('/dashboard/top-products', { from, to, by: 'QUANTITY', limit: 8 }), []),
    safe(java.get('/sales', { size: 8, from: startOf(addDays(to, -30)), to: endOf(to) }), { content: [] }),
    safe(java.get('/stock/levels', { belowMinOnly: true, size: 50 }), { content: [] }),
    safe(java.get('/stock/alerts/expiring', { days: 90 }), []),
    safe(java.get('/stock/alerts/expired'), []),
    safe(java.get('/sales/held'), []),
    safe(java.get('/dashboard/overview', { date: to }), null)
  ]);
  const byDay = Object.fromEntries(series.map((p) => [String(p.period).slice(0, 10), p.revenue]));
  const days = Array.from({ length: 7 }, (_, i) => addDays(to, i - 6));
  const expiry = [...expired, ...expiring].map((a) => ({
    ProductID: a.productId, ProductName: a.productName + (a.lotNumber ? ' (lot ' + a.lotNumber + ')' : ''), ExpiryDate: day(a.expiryDate),
    DaysLeft: Number(a.daysToExpiry), CurrentStock: a.boxes
  }));
  const pay = overview && overview.paymentMethods ? overview.paymentMethods : {};
  return {
    kpis: {
      sales: k.revenue, orders: k.sales, avgBill: k.averageBasket, discounts: k.discounts, tax: 0, voids: k.voided,
      refunds: 0, refundAmount: 0, heldOrders: (held || []).length, openTables: 0,
      lowStockCount: (low.totalElements ?? (low.content || []).length), nearExpiryCount: expiring.length, expiredCount: expired.length,
      insurerBalance: 0, insurerPart: k.payerAmount, grossMargin: k.grossMargin, itemsSold: k.itemsSold, variety: k.variety,
      prescriptions: k.prescriptions, paymentFees: k.paymentFees, expenses: k.expenses, purchases: k.purchases, creditGranted: k.creditGranted
    },
    charts: {
      trend: days.map((d) => ({ label: d.slice(8, 10) + '/' + d.slice(5, 7), value: byDay[d] || 0 })),
      hourly: Array.from({ length: 24 }, (_, h) => { const x = hourly.find((p) => p.hour === h); return { label: String(h).padStart(2, '0') + 'h', value: x ? x.revenue : 0 }; }),
      paymentModes: Object.entries(pay).map(([m, v]) => ({ label: PAY_FROM_JAVA[m] || m, value: v })).sort((a, b) => b.value - a.value),
      topProducts: top.map((t) => ({ label: t.name, value: Number(t.quantityBoxes) })),
      categorySales: []
    },
    recentBills: (recent.content || []).slice(0, 8).map((s) => { const b = saleFromJava(s, knownProducts()).bill; return { BillID: b.BillID, BillNo: b.BillNo, DateTime: b.DateTime, GrandTotal: b.GrandTotal, Status: b.Status }; }),
    lowStock: (low.content || []).slice(0, 10).map((l) => ({ ProductID: l.productId, ProductName: l.productName, Category: l.dci || '', CurrentStock: l.boxes, ReorderLevel: l.reorderMin })),
    nearExpiry: expiry.sort((a, b) => a.DaysLeft - b.DaysLeft).slice(0, 10),
    from, to
  };
});
