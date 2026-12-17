// Rapports : calculés sur le poste à partir des données du serveur Java (ventes, stock, achats, dépenses…).
// Format attendu par l'écran : { columns, rows, summary: [[libellé, valeur]], from, to }.
import { route, dispatch } from '../registry.js';
import { java } from '../http.js';
import { saleFromJava, day, dt, PAY_FROM_JAVA } from '../mappers.js';
import { knownProducts } from './pos.js';
import { loadCatalog } from './catalog.js';
import { priceOverrides } from './dashboard.js';
import { outOfStockSales } from './stock.js';
import { openedBox } from '../../utils/packaging.js';

const today = () => new Date().toISOString().slice(0, 10);
const startOf = (d) => new Date(d + 'T00:00:00').toISOString();
const endOf = (d) => new Date(d + 'T23:59:59.999').toISOString();
const sum = (rows, k) => rows.reduce((a, r) => a + (Number(r[k]) || 0), 0);
const by = (rows, keyFn) => { const m = {}; rows.forEach((r) => { const k = keyFn(r); (m[k] = m[k] || []).push(r); }); return m; };
const table = (rows, from, to, summary = []) => ({ columns: rows.length ? Object.keys(rows[0]).filter((c) => !c.startsWith('_')) : [], rows, summary, from, to });

async function salesOf(from, to, all = false) {
  const q = { kind: 'SALE', from: startOf(from), to: endOf(to) };
  const list = await java.all('/sales', q, 100, 50);
  return list.filter((s) => all || s.status === 'COMPLETED').map((s) => ({ s, ...saleFromJava(s, knownProducts()) }));
}
const inPeriod = (d, from, to) => d && d.slice(0, 10) >= from && d.slice(0, 10) <= to;

const REPORTS = {
  async daily_sales(from, to) {
    const sales = await salesOf(from, to);
    const rows = Object.entries(by(sales, (x) => x.bill.DateTime.slice(0, 10))).sort().map(([d, xs]) => ({
      Date: d, Bills: xs.length, Subtotal: sum(xs.map((x) => x.bill), 'Subtotal'), Discount: sum(xs.map((x) => x.bill), 'DiscountAmount'),
      Total: sum(xs.map((x) => x.bill), 'GrandTotal'), Refunds: sum(xs.map((x) => x.bill), 'RefundAmount'),
      NetSales: sum(xs.map((x) => x.bill), 'GrandTotal') - sum(xs.map((x) => x.bill), 'RefundAmount')
    }));
    return table(rows, from, to, [['Factures', sum(rows, 'Bills')], ['Ventes nettes', sum(rows, 'NetSales')]]);
  },
  async bill_wise(from, to) {
    const sales = await salesOf(from, to, true);
    const rows = sales.map(({ bill: b }) => ({ BillNo: b.BillNo, DateTime: b.DateTime, CustomerName: b.CustomerName, Cashier: b.Cashier, ItemCount: b.ItemCount, DiscountAmount: b.DiscountAmount, GrandTotal: b.GrandTotal, PaymentMode: b.PaymentMode, Status: b.Status, RxVerified: b.RxVerified, PrescriptionRef: b.PrescriptionRef }));
    return table(rows, from, to, [['Factures', rows.length], ['Total', sum(rows.filter((r) => r.Status !== 'Void'), 'GrandTotal')]]);
  },
  async item_wise(from, to) {
    const sales = await salesOf(from, to);
    const prods = knownProducts();
    const items = sales.flatMap((x) => x.items);
    const rows = Object.entries(by(items, (i) => i.ProductID)).map(([pid, xs]) => {
      const p = prods[pid] || {};
      const boxes = sum(xs, 'StockQty');
      const total = sum(xs, 'LineTotal');
      const cost = Math.round(boxes * (Number(p.PurchasePrice) || 0));
      return { Product: xs[0].ProductName, Category: p.Category || '', Qty: Math.round(boxes * 100) / 100, Sales: total, Cost: cost, Margin: total - cost, MarginPct: total ? Math.round((total - cost) / total * 1000) / 10 : 0 };
    }).sort((a, b) => b.Sales - a.Sales);
    return table(rows, from, to, [['Produits', rows.length], ['Ventes', sum(rows, 'Sales')], ['Marge brute', sum(rows, 'Margin')]]);
  },
  async category_wise(from, to) {
    const r = await REPORTS.item_wise(from, to);
    const rows = Object.entries(by(r.rows, (x) => x.Category || 'Autre')).map(([c, xs]) => ({ Category: c, Qty: sum(xs, 'Qty'), Sales: sum(xs, 'Sales'), Margin: sum(xs, 'Margin') })).sort((a, b) => b.Sales - a.Sales);
    return table(rows, from, to, [['Ventes', sum(rows, 'Sales')]]);
  },
  async cashier_wise(from, to) {
    const rows = (await java.get('/dashboard/cashiers', { from, to })).map((c) => ({ Cashier: c.cashierName, Bills: c.sales, Sales: c.revenue, AvgBill: c.averageBasket, Discounts: c.discounts, Count: c.voided, Amount: c.voidedAmount }));
    return table(rows, from, to, [['Ventes', sum(rows, 'Sales')]]);
  },
  async payment_mode(from, to) {
    // même calcul que le tableau de bord, les factures et la caisse : encaissé moins remboursé (avoirs répartis par mode)
    const pays = await java.get('/dashboard/payments', { from, to });
    const rows = pays.filter((p) => p.received || p.refunded).map((p) => ({
      PaymentMode: PAY_FROM_JAVA[p.method] || p.method, Count: p.sales, Amount: p.received, RefundAmount: p.refunded, NetSales: p.net, _fees: p.fees
    }));
    return table(rows, from, to, [['Encaissé', sum(rows, 'Amount')], ['Remboursé', sum(rows, 'RefundAmount')], ['Net', sum(rows, 'NetSales')], ['Frais Wave / OM', sum(rows, '_fees')]]);
  },
  async discounts(from, to) {
    const sales = await salesOf(from, to);
    const rows = sales.filter((x) => x.bill.DiscountAmount > 0).map(({ bill: b }) => ({ BillNo: b.BillNo, DateTime: b.DateTime, Cashier: b.Cashier, Total: b.Subtotal, DiscountAmount: b.DiscountAmount, Reason: (b.Notes.match(/Motif de remise : (.*)/) || [])[1] || '' }));
    return table(rows, from, to, [['Remises', sum(rows, 'DiscountAmount')]]);
  },
  async void_refund(from, to) {
    const sales = await salesOf(from, to, true);
    const rows = sales.filter((x) => x.bill.Status !== 'Completed').map(({ bill: b }) => ({ BillNo: b.BillNo, DateTime: b.DateTime, Cashier: b.Cashier, GrandTotal: b.GrandTotal, RefundAmount: b.Status === 'Void' ? b.GrandTotal : b.RefundAmount, Status: b.Status, Reason: b.VoidRefundReason }));
    return table(rows, from, to, [['Annulations', rows.filter((r) => r.Status === 'Void').length], ['Remboursé', sum(rows, 'RefundAmount')]]);
  },
  async shift_report(from, to) {
    const r = await dispatch('GET', '/shifts/list');
    const rows = r.rows.filter((s) => inPeriod(s.OpeningTime, from, to)).map((s) => ({ ShiftID: s.ShiftID, Username: s.Username, OpeningTime: s.OpeningTime, ClosingTime: s.ClosingTime, OpeningCash: s.OpeningCash, TotalSales: s.TotalSales, ExpectedCash: s.ExpectedCash, ActualCash: s.ActualCash, Difference: s.Difference, Status: s.Status }));
    return table(rows, from, to, [['Sessions', rows.length], ['Écart total', sum(rows, 'Difference')]]);
  },
  async stock_report(from, to) {
    const rows = (await loadCatalog()).filter((p) => p.StockTracking === 'YES' && p.Status === 'Active').map((p) => ({ ProductCode: p.ProductCode, ProductName: p.ProductName, Category: p.Category, RackLocation: p.RackLocation, CurrentStock: openedBox(p, p.CurrentStock).whole, OpenedUnits: openedBox(p, p.CurrentStock).units, PurchasePrice: p.PurchasePrice, SellingPrice: p.SellingPrice, StockValue: Math.round(p.CurrentStock * p.PurchasePrice), SaleValue: Math.round(p.CurrentStock * p.SellingPrice), BatchNo: p.BatchNo, ExpiryDate: p.ExpiryDate }));
    return table(rows, from, to, [['Produits', rows.length], ['Valeur du stock (prix de cession)', sum(rows, 'StockValue')], ['Valeur du stock (prix public)', sum(rows, 'SaleValue')]]);
  },
  async low_stock(from, to) {
    const rows = (await loadCatalog()).filter((p) => p.StockTracking === 'YES' && p.Status === 'Active' && p.ReorderLevel > 0 && p.CurrentStock <= p.ReorderLevel)
      .map((p) => ({ ProductName: p.ProductName, CurrentStock: openedBox(p, p.CurrentStock).whole, OpenedUnits: openedBox(p, p.CurrentStock).units, ReorderLevel: p.ReorderLevel, MaxStock: p.MaxStock, ToOrder: Math.max(0, Math.ceil((p.MaxStock || p.ReorderLevel * 2) - p.CurrentStock)) }));
    return table(rows, from, to, [['Produits à commander', rows.length]]);
  },
  async expiry_report(from, to) { return REPORTS.expiring_lots(from, to); },
  async expiring_lots(from, to) {
    const rows = (await java.get('/stock/alerts/expiring', { days: 90 })).map((a) => ({ ProductName: a.productName, LotNo: a.lotNumber || '', ExpiryDate: day(a.expiryDate), DaysLeft: Number(a.daysToExpiry), Boxes: a.boxes, Value: a.valueAtCost }));
    return table(rows, from, to, [['Lots', rows.length], ['Valeur', sum(rows, 'Value')]]);
  },
  async expired_lots(from, to) {
    const rows = (await java.get('/stock/alerts/expired')).map((a) => ({ ProductName: a.productName, LotNo: a.lotNumber || '', ExpiryDate: day(a.expiryDate), Boxes: a.boxes, Value: a.valueAtCost }));
    return table(rows, from, to, [['Lots périmés', rows.length], ['Valeur', sum(rows, 'Value')]]);
  },
  async stock_value(from, to) {
    const v = await java.get('/dashboard/stock-value');
    const rows = [{ Type: 'Valeur au prix d\'achat', Value: v.valueAtCost }, { Type: 'Valeur au prix de vente', Value: v.valueAtSalePrice }, { Type: 'Périmés (prix d\'achat)', Value: v.expiredValueAtCost }];
    return table(rows, from, to, [['Produits', v.products], ['En stock', v.productsInStock]]);
  },
  async dormant_stock(from, to) {
    const v = await java.get('/dashboard/stock-value', { dormantDays: 90 });
    const rows = (v.dormant || []).map((d) => ({ ProductName: d.name, Stock: d.boxes, Value: d.valueAtCost, LastSale: day(d.lastSale) }));
    return table(rows, from, to, [['Produits dormants', rows.length], ['Valeur', sum(rows, 'Value')]]);
  },
  async overstock(from, to) {
    const rows = (await loadCatalog()).filter((p) => p.MaxStock > 0 && p.CurrentStock > p.MaxStock).map((p) => ({ ProductName: p.ProductName, Stock: p.CurrentStock, MaxStock: p.MaxStock, Excess: Math.round((p.CurrentStock - p.MaxStock) * 100) / 100, ExcessValue: Math.round((p.CurrentStock - p.MaxStock) * p.PurchasePrice) }));
    return table(rows, from, to, [['Produits', rows.length], ['Valeur en trop', sum(rows, 'ExcessValue')]]);
  },
  async losses(from, to) {
    const d = await REPORTS.loss_details(from, to);
    const rows = Object.entries(by(d.rows, (r) => r.Reason || 'Autre')).map(([k, xs]) => ({ Reason: k, Count: xs.length, Qty: sum(xs, 'QtyOut') }));
    return table(rows, from, to, [['Sorties', d.rows.length]]);
  },
  async loss_details(from, to) {
    const r = await dispatch('GET', '/modules/stockledger?limit=3000');
    const rows = r.rows.filter((m) => m.Type === 'ADJUSTMENT' && m.QtyOut > 0 && inPeriod(m.DateTime, from, to)).map((m) => ({ DateTime: m.DateTime, ProductName: m.ProductName, LotNo: m.LotNo, QtyOut: m.QtyOut, Reason: m.Notes, Username: m.Username }));
    return table(rows, from, to, [['Sorties', rows.length]]);
  },
  async purchase_report(from, to) {
    const r = await dispatch('GET', '/modules/purchases');
    const rows = r.rows.filter((p) => inPeriod(p.Date, from, to)).map((p) => ({ PurchaseID: p.PurchaseID, Date: p.Date, SupplierName: p.SupplierName, InvoiceNo: p.InvoiceNo, Total: p.Total, PaidAmount: p.PaidAmount, PaymentStatus: p.PaymentStatus }));
    return table(rows, from, to, [['Achats', rows.length], ['Total', sum(rows, 'Total')]]);
  },
  async supplier_payments(from, to) {
    const debts = await java.get('/finance/supplier-debts');
    const rows = debts.map((d) => ({ SupplierName: d.supplierName, Balance: d.invoicesDue, Amount: d.overdue, Purchases: d.deliveriesNotInvoiced }));
    return table(rows, from, to, [['Reste dû', sum(rows, 'Balance')]]);
  },
  async expense_report(from, to) {
    const r = await dispatch('GET', '/modules/expenses');
    const rows = r.rows.filter((e) => e.Cancelled !== 'YES' && inPeriod(e.Date, from, to)).map((e) => ({ ExpenseID: e.ExpenseID, Date: e.Date, Category: e.Category, PaidTo: e.PaidTo, Amount: e.Amount, PaymentMode: e.PaymentMode }));
    return table(rows, from, to, [['Dépenses', sum(rows, 'Amount')]]);
  },
  async customer_sales(from, to) {
    const sales = (await salesOf(from, to)).filter((x) => x.bill.CustomerID);
    const rows = Object.values(by(sales, (x) => x.bill.CustomerID)).map((xs) => ({ Customer: xs[0].bill.CustomerName, Mobile: xs[0].bill.Mobile, Bills: xs.length, Spend: sum(xs.map((x) => x.bill), 'GrandTotal') })).sort((a, b) => b.Spend - a.Spend);
    return table(rows, from, to, [['Clients', rows.length]]);
  },
  async insurer_receivables(from, to) {
    const r = await dispatch('GET', `/insurance/receivables?fromDate=${from}&toDate=${to}`);
    const rows = r.summary.map((x) => ({ Insurer: x.InsurerName, Bills: x.OpenBills, Amount: x.Pending + x.Billed, Paid: x.Paid, Balance: x.Balance }));
    return table(rows, from, to, [['Reste dû', sum(rows, 'Balance')]]);
  },
  async insurer_bills(from, to) {
    const r = await dispatch('GET', `/insurance/receivables?fromDate=${from}&toDate=${to}`);
    const rows = r.rows.map((b) => ({ BillNo: b.BillNo, DateTime: b.DateTime, Insurer: b.InsurerName, CustomerName: b.CustomerName, MemberNo: b.MemberNo, GrandTotal: b.GrandTotal, InsurerPart: b.InsurerShare, PatientPart: b.PatientShare, InsurerStatus: b.InsurerStatus, ClaimID: b.ClaimID }));
    return table(rows, from, to, [['Part assureurs', sum(rows, 'InsurerPart')]]);
  },
  async avg_sales(from, to) {
    const r = await REPORTS.item_wise(from, to);
    const days = Math.max(1, Math.round((Date.parse(to) - Date.parse(from)) / 86400000) + 1);
    const prods = Object.values(knownProducts());
    const rows = r.rows.map((x) => {
      const p = prods.find((q) => q.ProductName === x.Product) || {};
      const perDay = x.Qty / days;
      return { ProductID: p.ProductID, Product: x.Product, Boxes: x.Qty, Stock: p.CurrentStock, MinStock: p.ReorderLevel, MaxStock: p.MaxStock, PerDay: Math.round(perDay * 100) / 100, PerWeek: Math.round(perDay * 7 * 10) / 10, PerMonth: Math.round(perDay * 30 * 10) / 10, CoverageDays: perDay > 0 ? Math.round(p.CurrentStock / perDay) : null };
    });
    return table(rows, from, to, [['Jours', days]]);
  },
  async audit_report(from, to) {
    const r = await dispatch('GET', '/modules/audit?limit=3000');
    const rows = r.rows.filter((a) => inPeriod(a.Timestamp, from, to)).map((a) => ({ Timestamp: a.Timestamp, Username: a.Username, Action: a.Action, Module: a.Module, RecordID: a.RecordID, Details: a.Details }));
    return table(rows, from, to, [['Entrées', rows.length]]);
  }
};

// variantes calculées à partir des mêmes données
REPORTS.margins_product = (f, t) => REPORTS.item_wise(f, t);
REPORTS.margins_category = (f, t) => REPORTS.category_wise(f, t);
REPORTS.sold_at_loss = async (f, t) => { const r = await REPORTS.item_wise(f, t); const rows = r.rows.filter((x) => x.Margin < 0); return table(rows, f, t, [['Produits', rows.length], ['Perte', sum(rows, 'Margin')]]); };
async function byZone(f, t) {
  const r = await REPORTS.item_wise(f, t);
  const prods = Object.values(knownProducts());
  const zone = (name) => (prods.find((p) => p.ProductName === name) || {}).RackLocation || 'Sans rayon';
  const rows = Object.entries(by(r.rows, (x) => zone(x.Product))).map(([z, xs]) => ({ Zone: z, Qty: sum(xs, 'Qty'), Sales: sum(xs, 'Sales'), Margin: sum(xs, 'Margin') })).sort((a, b) => b.Sales - a.Sales);
  return table(rows, f, t, [['Ventes', sum(rows, 'Sales')]]);
}
REPORTS.sales_by_zone = byZone;
REPORTS.margins_zone = byZone;
// prix modifiés à la caisse (droit « Modifier les prix ») : prix catalogue, prix vendu, écart et motif
REPORTS.price_edits = async (from, to) => {
  const rows = (await priceOverrides(from, to)).map((o) => ({ DateTime: o.DateTime, BillNo: o.BillNo, Cashier: o.Cashier, Product: o.Product, Unit: o.Unit, Qty: o.Qty, ListPrice: o.ListPrice, Price: o.Price, Difference: o.Difference, Reason: o.Reason, Status: o.Status }));
  return table(rows, from, to, [['Lignes', rows.length], ['Écart total', sum(rows.filter((r) => r.Status !== 'Void'), 'Difference')]]);
};
// ventes au-delà du stock (« Vendre quand même ») : stock négatif, régularisé à la saisie du BL
REPORTS.out_of_stock_sales = async (from, to) => {
  const days = Math.max(1, Math.ceil((Date.now() - Date.parse(from || new Date().toISOString().slice(0, 10))) / 86400000) + 1);
  const rows = (await outOfStockSales(days)).filter((r) => (!from || r.DateTime.slice(0, 10) >= from) && (!to || r.DateTime.slice(0, 10) <= to))
    .map((r) => ({ DateTime: r.DateTime, BillNo: r.BillNo, Product: r.ProductName, Qty: r.Qty, CurrentStock: r.CurrentStock, ToSettle: r.ToSettle, Cashier: r.Cashier }));
  return table(rows, from, to, [['Ventes', rows.length], ['Articles encore à régulariser', new Set(rows.filter((r) => r.ToSettle > 0).map((r) => r.Product)).size]]);
};
// pas de ticket de cuisine ni de ventes par table en v2 : contrôles vides par construction
for (const k of ['kot_report', 'table_sales']) REPORTS[k] = async (f, t) => ({ columns: ['Info'], rows: [], summary: [['Info', 'Sans objet sur IGS Pharma v2']], from: f, to: t });

// Rapports calculés par le serveur (agrégats SQL sur toute la période, sans limite de volume) :
// colonnes typées (libellé et format) et export CSV / Excel côté serveur.
export const SERVER_REPORTS = new Set(['sales_by_seller', 'tax_summary', 'discount_reasons', 'rotation', 'stockouts', 'monthly_pnl',
  'cost_anomalies', 'margins_supplier', 'price_history', 'stock_by_category', 'stock_lots', 'blocked_lots', 'stock_movements',
  'inventory_results', 'never_received', 'cash_sessions', 'supplier_invoices', 'supplier_orders', 'customer_accounts',
  'expenses_by_category', 'same_person']);

async function serverReport(key, from, to) {
  const r = await java.get('/reports/' + key, { from, to });
  const labels = Object.fromEntries(r.columns.map((c) => [c.key, c.label]));
  const types = Object.fromEntries(r.columns.map((c) => [c.key, c.type]));
  // les montants arrivent en nombres ; les pourcentages en décimaux (12.5)
  return {
    columns: r.columns.map((c) => c.key), rows: r.rows,
    summary: r.summary.map((s) => [s.label, s.value]), summaryTypes: r.summary.map((s) => s.type),
    from: r.from, to: r.to, title: r.title, section: r.section, meta: { labels, types }, server: true
  };
}

route('GET', '/reports-catalog', async () => ({ rows: await java.get('/reports').catch(() => []) }));

route('GET', '/reports/:key', async ({ params, query }) => {
  const from = query.fromDate || today();
  const to = query.toDate || today();
  if (SERVER_REPORTS.has(params.key)) return serverReport(params.key, from, to);
  const fn = REPORTS[params.key];
  if (!fn) throw new Error('Ce rapport n\'est pas encore disponible sur IGS Pharma v2.');
  return fn(from, to);
});

// seuils conseillés (stock min / max) appliqués aux fiches produits
route('POST', '/reports/apply-thresholds', async ({ body }) => {
  const r = await REPORTS.avg_sales(body.fromDate, body.toDate);
  let n = 0;
  for (const id of body.productIds || []) {
    const x = r.rows.find((y) => y.ProductID === id);
    if (!x || !x.PerDay) continue;
    const p = await java.get('/catalog/products/' + id);
    const { id: _id, stock, completeness, missingFields, imageMediaId, updatedAt, mergedIntoId, ...req } = p;
    await java.put('/catalog/products/' + id, { ...req, reorderMin: Math.ceil(x.PerDay * (Number(body.minDays) || 7)), reorderMax: Math.ceil(x.PerDay * (Number(body.maxDays) || 30)) });
    n++;
  }
  return { updated: n };
});

export { dt };
