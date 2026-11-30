// Conditionnements d'un produit : la boîte, puis jusqu'à 3 niveaux plus petits (plaquette, comprimé, sachet...).
// Le stock reste compté en boîtes (fractions) : vendre une plaquette d'une boîte de 3 plaquettes retire 1/3 de boîte.
// ⚠ Fichier identique côté navigateur (frontend/src/utils/packaging.js) : modifier les deux ensemble.

// La vente au comprimé / à la gélule est interdite : ces niveaux (et ce qui est en dessous) sont ignorés.
export const NO_UNIT_SALE = /^\s*(comprim|g[ée]lule|capsule|cp\b)/i;
const n = (v) => (Number.isFinite(Number(v)) ? Number(v) : 0);
const plural = (w, k) => (k > 1 && !/[sxz]$/i.test(w) ? w + 's' : w);

/** Niveaux sous la boîte : [{ name, per, price }] ; per = combien dans le niveau au-dessus. */
export function packLevels(p) {
  let lv = [];
  try { lv = typeof p.Packaging === 'string' ? JSON.parse(p.Packaging || '[]') : p.Packaging || []; } catch (e) { lv = []; }
  lv = (Array.isArray(lv) ? lv : []).filter((l) => l && String(l.name || '').trim() && n(l.per) >= 2).slice(0, 3)
    .map((l) => ({ name: String(l.name).trim(), per: Math.round(n(l.per)), price: n(l.price) }));
  // ancienne fiche : un seul niveau (unités par boîte)
  if (!lv.length && n(p.UnitsPerBox) > 1) lv = [{ name: p.UnitName || 'unité', per: Math.round(n(p.UnitsPerBox)), price: n(p.UnitPrice) }];
  const cut = lv.findIndex((l) => NO_UNIT_SALE.test(l.name));
  return cut === -1 ? lv : lv.slice(0, cut);
}

/** unit : 'box' | 'L1' | 'L2' | 'L3' | 'unit' (= le plus petit niveau). Renvoie null si le produit ne se vend pas ainsi. */
export function unitInfo(p, unit) {
  const lv = packLevels(p);
  if (!unit || unit === 'box') return { key: 'box', name: 'boîte', perBox: 1, price: n(p.SellingPrice) };
  const idx = unit === 'unit' ? lv.length : Number(String(unit).slice(1));
  if (!(idx >= 1 && idx <= lv.length)) return null;
  let perBox = 1;
  for (let i = 0; i < idx; i++) perBox *= lv[i].per;
  const l = lv[idx - 1];
  return { key: 'L' + idx, name: l.name, perBox, price: l.price > 0 ? l.price : Math.round((n(p.SellingPrice) / perBox) * 100) / 100 };
}

/** Boîtes (fractions) → [{ qty, name }] : 5,4667 boîtes de 3 plaquettes de 10 → 5 boîtes, 1 plaquette, 4 comprimés. */
export function splitStock(p, qty) {
  const lv = packLevels(p);
  const neg = n(qty) < 0;
  let q = Math.abs(n(qty));
  if (!lv.length) return [{ qty: Math.round(n(qty) * 100) / 100, name: 'boîte' }];
  // tout en plus petite unité, arrondi : évite 4,9999 comprimés
  let total = 1;
  lv.forEach((l) => { total *= l.per; });
  let units = Math.round(q * total);
  const sizes = [];
  let s = total;
  sizes.push(s);
  lv.forEach((l) => { s /= l.per; sizes.push(s); });
  const names = ['boîte', ...lv.map((l) => l.name)];
  const out = [];
  sizes.forEach((sz, i) => { const k = Math.floor(units / sz); units -= k * sz; out.push({ qty: neg ? -k : k, name: names[i] }); });
  return out;
}

/** Texte lisible : « 5 boîtes + 1 plaquette + 4 comprimés » (les zéros sont omis, « 0 boîte » si vide). */
export function describeStock(p, qty) {
  const parts = splitStock(p, qty).filter((x) => x.qty !== 0);
  if (!parts.length) return '0 boîte';
  return parts.map((x) => `${x.qty} ${plural(x.name, Math.abs(x.qty))}`).join(' + ');
}

/** Boîtes ouvertes par une sortie (déconditionnement automatique) : stock avant → après. */
export function boxesOpened(before, after) {
  return Math.max(0, Math.floor(n(before) + 1e-6) - Math.floor(n(after) + 1e-6));
}
