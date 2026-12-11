// Produits de substitution (équivalents) : même DCI (molécule). Tri : en stock d'abord, même dosage, même forme,
// puis prix croissant. Index DCI -> produits calculé une fois par chargement du catalogue.
const norm = (s) => String(s || '').toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[^a-z0-9]+/g, ' ').trim();
const STOP = ['acide', 'de', 'sodium', 'chlorhydrate', 'sel', 'base'];
export const dciKey = (d) => norm(d).split(' ').filter((w) => w.length > 2 && !STOP.includes(w)).sort().join(' ');

/** Dosage principal (« 1000 mg », « 1 g », « 20/120 mg ») ; null si absent. */
export function dosageOf(name) {
  const raw = String(name || '').toLowerCase();
  const r = raw.match(/(\d+(?:[.,]\d+)?)\s*\/\s*(\d+(?:[.,]\d+)?)\s*(mg|g)\b/);
  if (r) return r[1].replace(',', '.') + '/' + r[2].replace(',', '.') + r[3];
  const t = norm(name).replace(/(\d) (?=\d{3}\b)/g, '$1');
  const m = t.match(/(\d+(?:[.,]\d+)?)\s*(mg|g|mcg|µg|ug|ui|ml)\b/);
  if (!m) return null;
  const v = parseFloat(m[1].replace(',', '.'));
  return m[2] === 'g' ? v * 1000 + 'mg' : ['mcg', 'µg', 'ug'].includes(m[2]) ? v / 1000 + 'mg' : v + m[2];
}
const FORMS = [['cp', /\b(cp|comprime|cpr|lyoc|orodispersible)/], ['gelule', /\b(gelule|gel|caps)/], ['sirop', /\b(sirop|suspension|solution buvable|susp)/], ['sachet', /\b(sachet|poudre)/], ['injectable', /\b(inj|injectable|ampoule|amp|perf)/], ['suppositoire', /\b(suppo|suppositoire)/], ['pommade', /\b(pommade|creme|gel dermique)/], ['collyre', /\b(collyre)/], ['spray', /\b(spray|aerosol|inhal)/], ['effervescent', /\b(effervescent|eff)/]];
export function formOf(name, form) {
  const t = norm((form || '') + ' ' + (name || ''));
  const f = FORMS.find(([, re]) => re.test(t));
  return f ? f[0] : null;
}

/** Index DCI -> produits actifs. */
export function buildDciIndex(products) {
  const idx = new Map();
  for (const p of products) {
    if (p.Status === 'Inactive') continue;
    const k = dciKey(p.DCI);
    if (!k) continue;
    if (!idx.has(k)) idx.set(k, []);
    idx.get(k).push(p);
  }
  return idx;
}

/** Nombre d'équivalents (autres produits de même DCI). */
export function substituteCount(p, idx) {
  const l = idx.get(dciKey(p.DCI));
  return l && l.length > 1 ? l.length - 1 : 0;
}

/** Équivalents de p : [{ p, price, diff, sameDose, otherDose, sameForm, inStock, stock }]. */
export function substitutesOf(p, idx) {
  const list = idx.get(dciKey(p.DCI)) || [];
  const dose = dosageOf(p.ProductName + ' ' + (p.Dosage || '')), form = formOf(p.ProductName, p.Form), price = Number(p.SellingPrice) || 0;
  return list.filter((x) => x.ProductID !== p.ProductID).map((x) => {
    const xd = dosageOf(x.ProductName + ' ' + (x.Dosage || '')), xf = formOf(x.ProductName, x.Form);
    const st = Number(x.CurrentStock) || 0;
    return { p: x, price: Number(x.SellingPrice) || 0, diff: (Number(x.SellingPrice) || 0) - price, sameDose: !!dose && dose === xd, otherDose: !!dose && !!xd && dose !== xd, sameForm: !!form && form === xf, inStock: st > 0, stock: st };
  }).sort((a, b) => (b.inStock - a.inStock) || (b.sameDose - a.sameDose) || (a.otherDose - b.otherDose) || (b.sameForm - a.sameForm) || (a.price - b.price));
}
