import { num, yes, roundTo } from './format.js';

/** Calcul du panier : identique à backend/src/services/calc.js (le serveur recalcule et fait foi). */
export function computeTotals(items, s, opts = {}) {
  const dec = Math.max(0, Math.min(3, num(s.CurrencyDecimals ?? 2)));
  const rc = (v) => roundTo(v, dec);
  const taxOn = yes(s.TaxEnabled);
  // prix toutes taxes comprises (défaut) : la TVA est calculée à l'intérieur du prix, au taux de chaque produit
  const inclusive = String(s.PricesIncludeTax ?? 'YES').toUpperCase() !== 'NO';
  const taxOf = (g, r) => (inclusive ? (g * r) / (100 + r) : (g * r) / 100);
  let subtotal = 0;
  let tax = 0;
  const lines = items.map((it) => {
    const gross = roundTo(num(it.qty) * num(it.price) - num(it.itemDiscount), 4);
    const rate = taxOn ? (it.taxRate === null || it.taxRate === undefined || it.taxRate === '' ? num(s.DefaultTaxRate) : num(it.taxRate)) : 0;
    subtotal += gross;
    tax += taxOf(gross, rate);
    return { gross, rate, reimbursable: it.reimbursable !== false && it.reimbursable !== 'NO' };
  });
  subtotal = rc(subtotal);
  const dv = num(opts.discountValue);
  let disc = opts.discountType === 'Amount' ? dv : (subtotal * dv) / 100;
  disc = rc(Math.min(Math.max(disc, 0), subtotal));
  const factor = subtotal > 0 ? (subtotal - disc) / subtotal : 1;
  tax = rc(tax * factor);
  const serviceCharge = yes(s.ServiceChargeEnabled) ? rc(Math.max(0, num(opts.serviceCharge))) : 0;
  const tip = yes(s.TipEnabled) ? rc(Math.max(0, num(opts.tip))) : 0;
  const total = rc(subtotal - disc + (inclusive ? 0 : tax) + serviceCharge + tip);
  // tiers payant : part assureur sur les lignes remboursables (TTC, après remise) — identique au serveur
  const covRate = Math.min(100, Math.max(0, num(opts.coverageRate)));
  const covered = lines.filter((l) => l.reimbursable).reduce((a, l) => a + l.gross * factor + (inclusive ? 0 : roundTo((l.gross * l.rate * factor) / 100, 4)), 0);
  const insurerShare = opts.insurerId && covRate > 0 ? Math.min(total, rc((covered * covRate) / 100)) : 0;
  return {
    subtotal, discount: disc, tax, serviceCharge, tip, total,
    insurerShare, patientShare: rc(total - insurerShare),
    items: items.reduce((a, c) => a + num(c.qty), 0)
  };
}
