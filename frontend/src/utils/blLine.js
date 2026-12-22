// Vente au détail (« CH ») d'une ligne de BL : même saisie pour le BL tapé à la main, le BL chargé (PDF, CSV) et les lignes
// à compléter. Reportée sur la fiche article à l'entrée en stock.
import { num } from './format.js';
import { NO_UNIT_SALE } from './packaging.js';

/** État de départ : p = article du catalogue, ou réponse de /purchases/last-entry (mêmes informations, autres noms). */
export function chOf(p) {
  if (!p) return { on: false, locked: false, label: '', per: '', price: '', before: 0 };
  const j = p._java || p;
  const on = !!j.retailEnabled && num(j.unitsPerBox) > 1;
  const price = on ? num(j.retailPrice) : 0;
  return { on, locked: on, label: j.retailUnitLabel || '', per: num(j.unitsPerBox) > 1 ? num(j.unitsPerBox) : '', price: price || '', before: price };
}
/** Prix du détail proposé : prix de la boîte / unités, arrondi aux 5 F supérieurs (comme le serveur). */
export const chSuggest = (ch, sale) => (num(ch.per) > 1 && num(sale) > 0 ? Math.ceil(Math.ceil(num(sale) / num(ch.per)) / 5) * 5 : 0);
/** Champs envoyés avec la ligne ; rien à changer : vide. */
export function chBody(ch, canPrice) {
  if (!ch || !ch.on) return {};
  const price = num(ch.price) > 0 ? Math.round(num(ch.price)) : null;
  if (ch.locked) return canPrice && price && price !== ch.before ? { forRetail: true, retailPrice: price } : {};
  return { forRetail: true, retailPrice: price, unitsPerBox: Math.round(num(ch.per)), retailUnitLabel: String(ch.label || '').trim() || 'plaquette' };
}
/** Saisie incomplète ou interdite (message), sinon ''. */
export function chError(ch) {
  if (!ch || !ch.on || ch.locked) return '';
  if (NO_UNIT_SALE.test(ch.label || '')) return 'la vente au comprimé ou à la gélule est interdite : choisissez plaquette, sachet, ampoule…';
  if (!(Math.round(num(ch.per)) >= 2)) return 'vente au détail : indiquez la quantité dans la boîte (au moins 2)';
  return '';
}
