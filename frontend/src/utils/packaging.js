// Conditionnements d'un produit : la boîte, puis jusqu'à 3 niveaux plus petits (plaquette, comprimé, sachet...).
// Le stock reste compté en boîtes (fractions) : vendre une plaquette d'une boîte de 3 plaquettes retire 1/3 de boîte.
// ⚠ Fichier identique côté navigateur (frontend/src/utils/packaging.js) : modifier les deux ensemble.

// La vente au comprimé / à la gélule est interdite : ces niveaux (et ce qui est en dessous) sont ignorés.
export const NO_UNIT_SALE = /^\s*(comprim|g[ée]lule|capsule|cp\b)/i;
const n = (v) => (Number.isFinite(Number(v)) ? Number(v) : 0);
export const plural = (w, k) => (k > 1 && !/[sxz]$/i.test(w) ? w + 's' : w);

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

/**
 * Stock sans virgule : boîtes entières + boîte entamée (déconditionnée pour la vente au détail).
 * 4,31 boîtes de 100 plaquettes -> { whole: 4, units: 31, name: 'plaquette' } ; units garde le signe d'un stock négatif.
 */
export function openedBox(p, qty) {
  const upb = n(p && p.UnitsPerBox) > 1 ? Math.round(n(p.UnitsPerBox)) : 1;
  const total = Math.round(n(qty) * upb);
  const whole = Math.trunc(total / upb);
  return { whole, units: total - whole * upb, upb, name: String((p && p.UnitName) || 'unité').trim() || 'unité' };
}

/**
 * « 4 boîtes + 1 entamée (31 plaquettes) », « 4 boîtes », « 0 boîte ». short : « 4 + entamée (31 plaquettes) » ;
 * bare : sans le mot « boîte » (« 4 » ou « 4 + entamée (31 plaquettes) »).
 * move : quantité d'un mouvement ou d'un écart, pas un stock (« 1 boîte + 9 plaquettes », « -3 plaquettes »).
 * Une quantité négative (écart, stock négatif) s'écrit « -2 boîtes - 3 plaquettes ».
 */
export function stockLabel(p, qty, opts = {}) {
  // article ou lot qui connaît ses boîtes fermées et ses unités au détail : compter les boîtes entamées réelles
  if (!opts.move && p && p.SealedBoxes != null && p.LooseUnits != null && n(p.LooseUnits) > 0) {
    const upb = n(p.UnitsPerBox) > 1 ? Math.round(n(p.UnitsPerBox)) : 1;
    if (Math.abs(n(p.SealedBoxes) + n(p.LooseUnits) / upb - n(qty)) < 1e-6) return boxesLabel(p, p.SealedBoxes, p.LooseUnits, opts);
  }
  const o = openedBox(p, qty);
  const neg = o.whole < 0 || o.units < 0;
  const whole = Math.abs(o.whole);
  const units = Math.abs(o.units);
  const sign = neg ? '-' : '';
  const boxes = (k, word) => (word ? `${k.toLocaleString('fr-FR')} ${plural('boîte', k)}` : k.toLocaleString('fr-FR'));
  const word = !(opts.bare || opts.short);
  if (!units) return sign + boxes(whole, word);
  const u = `${units} ${plural(o.name, units)}`;
  if (neg) return whole ? `-${boxes(whole, true)} - ${u}` : `-${u}`;
  if (opts.move) return whole ? `${boxes(whole, true)} + ${u}` : u;
  return `${boxes(whole, word)} + ${word ? '1 entamée' : 'entamée'} (${u})`;
}

/**
 * Stock d'après les boîtes fermées et les unités au détail enregistrées : « 4 boîtes + 1 entamée (31 plaquettes) »,
 * ou « 0 boîte + 2 entamées (15 plaquettes) » quand une boîte a été ouverte avant la fin de la précédente.
 * Un stock négatif (lot à régulariser) s'écrit comme dans stockLabel.
 */
export function boxesLabel(p, sealed, loose, opts = {}) {
  const upb = n(p && p.UnitsPerBox) > 1 ? Math.round(n(p.UnitsPerBox)) : 1;
  const s = Math.round(n(sealed));
  const l = Math.round(n(loose));
  const plain = { ...opts, move: false };
  if (s < 0 || l <= 0 || upb === 1) return stockLabel({ UnitsPerBox: upb, UnitName: p && p.UnitName }, s + l / upb, plain);
  const opened = Math.ceil(l / upb);
  const word = !(opts.bare || opts.short);
  const head = word ? `${s.toLocaleString('fr-FR')} ${plural('boîte', s)}` : s.toLocaleString('fr-FR');
  const name = String((p && p.UnitName) || 'unité').trim() || 'unité';
  const ent = word || opened > 1 ? `${opened} ${plural('entamée', opened)}` : 'entamée';
  return `${head} + ${ent} (${l} ${plural(name, l)})`;
}

/** Boîtes ouvertes par une sortie (déconditionnement automatique) : stock avant → après. */
export function boxesOpened(before, after) {
  return Math.max(0, Math.floor(n(before) + 1e-6) - Math.floor(n(after) + 1e-6));
}
