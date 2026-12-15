// Tableau de bord : indicateurs, graphiques, dernières factures, stock bas et péremptions.
import { route } from '../registry.js';
import { java } from '../http.js';
import { saleFromJava, PAY_FROM_JAVA, day, dt } from '../mappers.js';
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
  const [k, series, hourly, top, recent, low, expiring, expired, held, pays] = await Promise.all([
    java.get('/dashboard/kpis', { from, to }),
    safe(java.get('/dashboard/series', { from: week, to, granularity: 'DAY' }), []),
    safe(java.get('/dashboard/hourly', { from, to }), []),
    safe(java.get('/dashboard/top-products', { from, to, by: 'QUANTITY', limit: 8 }), []),
    safe(java.get('/sales', { size: 8, from: startOf(addDays(to, -30)), to: endOf(to) }), { content: [] }),
    safe(java.get('/stock/levels', { belowMinOnly: true, size: 50 }), { content: [] }),
    safe(java.get('/stock/alerts/expiring', { days: 90 }), []),
    safe(java.get('/stock/alerts/expired'), []),
    safe(java.get('/sales/held'), []),
    // encaissements par mode sur toute la période (encaissé moins remboursé), comme la caisse et les factures
    safe(java.get('/dashboard/payments', { from, to }), [])
  ]);
  const byDay = Object.fromEntries(series.map((p) => [String(p.period).slice(0, 10), p.revenue]));
  const days = Array.from({ length: 7 }, (_, i) => addDays(to, i - 6));
  const expiry = [...expired, ...expiring].map((a) => ({
    ProductID: a.productId, ProductName: a.productName + (a.lotNumber ? ' (lot ' + a.lotNumber + ')' : ''), ExpiryDate: day(a.expiryDate),
    DaysLeft: Number(a.daysToExpiry), CurrentStock: a.boxes
  }));
  return {
    kpis: {
      // ventes nettes = encaissé moins les avoirs de la période ; les annulations n'y sont jamais
      sales: k.revenue, grossSales: k.grossRevenue ?? k.revenue, orders: k.sales, avgBill: k.averageBasket, discounts: k.discounts, tax: 0,
      voids: k.voided, voidedAmount: k.voidedAmount || 0, refunds: k.refunds || 0, refundAmount: k.refundAmount || 0, heldOrders: (held || []).length, openTables: 0,
      lowStockCount: (low.totalElements ?? (low.content || []).length), nearExpiryCount: expiring.length, expiredCount: expired.length,
      insurerBalance: 0, insurerPart: k.payerAmount, grossMargin: k.grossMargin, itemsSold: k.itemsSold, variety: k.variety,
      prescriptions: k.prescriptions, paymentFees: k.paymentFees, expenses: k.expenses, purchases: k.purchases, creditGranted: k.creditGranted
    },
    charts: {
      trend: days.map((d) => ({ label: d.slice(8, 10) + '/' + d.slice(5, 7), value: byDay[d] || 0 })),
      hourly: Array.from({ length: 24 }, (_, h) => { const x = hourly.find((p) => p.hour === h); return { label: String(h).padStart(2, '0') + 'h', value: x ? x.revenue : 0 }; }),
      paymentModes: pays.filter((p) => p.net > 0).map((p) => ({ label: PAY_FROM_JAVA[p.method] || p.method, value: p.net, received: p.received, refunded: p.refunded })),
      topProducts: top.map((t) => ({ label: t.name, value: Number(t.quantityBoxes) })),
      categorySales: []
    },
    recentBills: (recent.content || []).slice(0, 8).map((s) => { const b = saleFromJava(s, knownProducts()).bill; return { BillID: b.BillID, BillNo: b.BillNo, DateTime: b.DateTime, GrandTotal: b.GrandTotal, Status: b.Status }; }),
    lowStock: (low.content || []).slice(0, 10).map((l) => ({ ProductID: l.productId, ProductName: l.productName, Category: l.dci || '', CurrentStock: l.boxes, ReorderLevel: l.reorderMin })),
    nearExpiry: expiry.sort((a, b) => a.DaysLeft - b.DaysLeft).slice(0, 10),
    from, to
  };
});

// Activité du jour pour la page de vente : indicateurs, comparaison avec la veille, paiements, dernières ventes.
// Réservé aux profils qui voient le chiffre d'affaires (le serveur exige finance:read ou cash:validate).
// Le jour est celui du serveur : un poste réglé sur un autre fuseau horaire ne décale pas les chiffres.
route('GET', '/dashboard/today', async () => {
  const [o, recent] = await Promise.all([
    java.get('/dashboard/overview'),
    safe(java.get('/sales', { kind: 'SALE', size: 15, from: new Date(Date.now() - 30 * 3600 * 1000).toISOString() }), { content: [] })
  ]);
  const d = String(o.date || today()).slice(0, 10);
  const k = o.today || {};
  const prev = (o.comparisons || []).find((c) => c.label === 'Veille') || null;
  const pct = prev && prev.revenueChangePct !== null && prev.revenueChangePct !== undefined && Number.isFinite(Number(prev.revenueChangePct)) ? Number(prev.revenueChangePct) : null;
  return {
    date: d,
    kpis: {
      sales: k.revenue || 0, grossSales: k.grossRevenue ?? k.revenue ?? 0, orders: k.sales || 0, avgBill: k.averageBasket || 0, grossMargin: k.grossMargin || 0,
      discounts: k.discounts || 0, insurerPart: k.payerAmount || 0, itemsSold: k.itemsSold || 0, creditGranted: k.creditGranted || 0,
      voids: k.voided || 0, voidedAmount: k.voidedAmount || 0, refunds: k.refunds || 0, refundAmount: k.refundAmount || 0
    },
    yesterday: prev ? { sales: prev.kpis.revenue, orders: prev.kpis.sales, avgBill: prev.kpis.averageBasket, changePct: pct } : null,
    // par mode : net = encaissé moins remboursé (un avoir sur une vente Wave + espèces rend à chaque mode sa part)
    payments: (o.payments || Object.entries(o.paymentMethods || {}).map(([method, v]) => ({ method, net: v, received: v, refunded: 0 })))
      .filter((p) => p.received || p.refunded)
      .map((p) => ({ method: p.method, label: PAY_FROM_JAVA[p.method] || p.method, value: Number(p.net) || 0, received: Number(p.received) || 0, refunded: Number(p.refunded) || 0 })),
    recent: (recent.content || []).filter((s) => s.status !== 'HELD').map((s) => saleFromJava(s, knownProducts()))
      .filter((x) => String(x.bill.DateTime).slice(0, 10) >= d).slice(0, 8)
      .map(({ bill: b, items }) => ({
        BillID: b.BillID, BillNo: b.BillNo, DateTime: b.DateTime, GrandTotal: b.GrandTotal, Status: b.Status, CustomerName: b.CustomerName,
        Cashier: b.Cashier, PaymentMode: b.PaymentMode, PaymentDetail: b.PaymentDetail,
        Lines: items.map((it) => ({ name: it.ProductName, qty: it.Qty, unit: it.UnitName, total: it.LineTotal, returned: it.ReturnedQty, edited: it.PriceEdited === 'YES' }))
      })),
    refreshedAt: new Date().toISOString()
  };
});

// « Détails » de la page de vente, par caisse : le titulaire voit la journée, chaque équipe (matin, soir, garde) et chaque
// session de caisse ; un vendeur ne voit que sa caisse (le serveur choisit : droit cash:validate ou profil sans caisse).
const TEAM_LABEL = { MATIN: 'Matin', SOIR: 'Soir', GARDE: 'Garde', SANS_EQUIPE: 'Sans équipe' };
const kpisOf = (k) => ({
  sales: k.revenue || 0, grossSales: k.grossRevenue ?? k.revenue ?? 0, orders: k.sales || 0, avgBill: k.averageBasket || 0, grossMargin: k.grossMargin || 0,
  discounts: k.discounts || 0, insurerPart: k.payerAmount || 0, itemsSold: k.itemsSold || 0,
  voids: k.voided || 0, voidedAmount: k.voidedAmount || 0, refunds: k.refunds || 0, refundAmount: k.refundAmount || 0
});
route('GET', '/dashboard/activity', async ({ query }) => {
  const a = await java.get('/dashboard/activity', { date: query.date || undefined, team: query.team || undefined, sessionId: query.sessionId || undefined });
  const k = kpisOf(a.kpis || {});
  const y = a.yesterday ? kpisOf(a.yesterday) : null;
  return {
    date: String(a.date || today()).slice(0, 10), scope: a.scope, team: a.team || '', teamLabel: TEAM_LABEL[a.team] || a.team || '',
    sessionId: a.sessionId || '', sessionNumber: a.sessionNumber || '', fullView: !!a.fullView,
    kpis: k,
    yesterday: y ? { sales: y.sales, orders: y.orders, avgBill: y.avgBill, changePct: y.sales ? Math.round(((k.sales - y.sales) / y.sales) * 1000) / 10 : null } : null,
    payments: (a.payments || []).filter((p) => p.received || p.refunded)
      .map((p) => ({ method: p.method, label: PAY_FROM_JAVA[p.method] || p.method, value: Number(p.net) || 0, received: Number(p.received) || 0, refunded: Number(p.refunded) || 0 })),
    sessions: (a.sessions || []).map((s) => ({ id: s.id, number: s.number, team: s.team || '', teamLabel: TEAM_LABEL[s.team] || 'Sans équipe', cashier: s.cashierName || '',
      open: s.status === 'OPEN', openedAt: dt(s.openedAt), closedAt: s.closedAt ? dt(s.closedAt) : '', sales: s.sales || 0, revenue: s.revenue || 0, mine: !!s.mine })),
    teams: Object.fromEntries(['MATIN', 'SOIR', 'GARDE'].map((t) => [t, (a.teams || {})[t] || 0])),
    recent: (a.recent || []).map((s) => saleFromJava(s, knownProducts())).slice(0, 10)
      .map(({ bill: b, items }) => ({
        BillID: b.BillID, BillNo: b.BillNo, DateTime: b.DateTime, GrandTotal: b.GrandTotal, Status: b.Status, CustomerName: b.CustomerName,
        Cashier: b.Cashier, PaymentMode: b.PaymentMode, PaymentDetail: b.PaymentDetail,
        Lines: items.map((it) => ({ name: it.ProductName, qty: it.Qty, unit: it.UnitName, total: it.LineTotal, returned: it.ReturnedQty, edited: it.PriceEdited === 'YES' }))
      })),
    refreshedAt: new Date().toISOString()
  };
});

/** Prix modifiés à la caisse (prix catalogue, prix vendu, écart, motif, vendeur) : tableau de bord et rapport. */
export async function priceOverrides(from, to) {
  const rows = await java.get('/dashboard/price-overrides', { from, to });
  return rows.map((o) => ({
    SaleID: o.saleId, BillNo: o.saleNumber, DateTime: dt(o.soldAt), Status: o.status === 'VOIDED' ? 'Void' : 'Completed',
    Cashier: o.cashierName || '', CustomerName: o.customerName || '', ProductID: o.productId, Product: o.label,
    Unit: o.mode === 'UNIT' ? 'détail' : 'boîte', Qty: o.quantity, ListPrice: o.listPrice, Price: o.unitPrice,
    Difference: o.difference, Reason: o.note || ''
  }));
}

route('GET', '/dashboard/price-overrides', async ({ query }) => {
  const d = new Date().toISOString().slice(0, 10);
  return { rows: await priceOverrides(query.fromDate || d, query.toDate || query.fromDate || d) };
});
