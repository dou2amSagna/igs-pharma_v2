// Produits vendus, une ligne par produit et par vente (jamais regroupés) : n° de vente, PPU, heure, quantité, stock du
// logiciel avant et après la vente. Même tableau dans la file de dispensation et dans les ventes d'une caisse.
import { stockLabel, plural } from './packaging.js';

/** Champs de stock d'une ligne de vente du serveur (null : vente antérieure, hors visa ou article sans suivi de stock). */
export const lineStock = (l) => ({ stockBefore: l.stockBefore ?? null, stockAfter: l.stockAfter ?? null, stockUpb: l.stockUnitsPerBox ?? null });

/** Stock (en unités au détail) écrit en boîtes et unités : « 4 boîtes + 3 plaquettes », « -2 boîtes ». */
export function stockText(units, upb, unitName) {
  if (units === null || units === undefined) return '—';
  const per = Number(upb) > 1 ? Number(upb) : 1;
  return stockLabel({ UnitsPerBox: per, UnitName: unitName }, Number(units) / per, { move: true });
}

/**
 * @param sale { id, no, at, cashier, voided } et line { id, productId, name, retail, qty, returned, price, stockBefore… }
 * @param unitName nom de l'unité au détail (plaquette, sachet…) d'après la fiche article, si elle est chargée
 */
export function productLine(sale, line, unitName) {
  const unit = unitName || 'unité';
  const per = Number(line.stockUpb) > 1 ? Number(line.stockUpb) : 1;
  const boxes = (v) => (v === null || v === undefined ? null : v / per);
  const returned = Number(line.returned) || 0;
  return {
    key: line.id, saleId: sale.id, saleNo: sale.no || '—', at: sale.at, seller: sale.cashier || '', productId: line.productId, name: line.name,
    ppu: Number(line.price) || 0, qty: Number(line.qty) || 0,
    qtyText: line.qty + ' ' + plural(line.retail ? unit : 'boîte', line.qty),
    before: boxes(line.stockBefore), beforeText: stockText(line.stockBefore, per, unit),
    after: boxes(line.stockAfter), afterText: stockText(line.stockAfter, per, unit),
    state: sale.voided ? 'Vente annulée' : returned >= line.qty && returned ? 'Retourné' : returned ? returned + ' retourné(s)' : 'Vendu'
  };
}
