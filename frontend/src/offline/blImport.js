// Chargement d'un BL (CSV, Excel) pendant une coupure : lecture des colonnes et rapprochement du catalogue faits sur
// le poste, avec les mêmes règles que le serveur (DeliveryImportService : en-têtes reconnus, nombres « 1 450,50 »,
// péremptions « 12/2027 », désignations comparées mot à mot, dosages qui doivent correspondre). Différences hors ligne :
// pas de format propre à un grossiste (lu par le serveur), pas de code article du fournisseur ni du référentiel IGS ;
// les codes-barres, CIP et codes internes des fiches reconnaissent les lignes.

const HEADERS = [
  // code-barres universel avant le code article : « Code barre », « EAN13 », « GTIN » ne sont pas le code du fournisseur
  ['barcode', /^(ean|gtin|barcode|bar code|gencod|code ?barres?|code a barres?|cb|cip ?13|ean ?13)\b/],
  ['code', /^(code|cip|ref|reference|art|article code|code article|cod)\b/],
  ['name', /(designation|libelle|produit|article|description|nom|denomination|product)/],
  ['lot', /^(lot|n ?lot|numero de lot|batch)/],
  ['expiry', /(per|peremption|exp|expiration|dluo|ddp|date limite)/],
  // gratuites avant la quantité, prix public avant le prix de cession
  ['free', /^(ug|gratuit\w*|(qte|unites?|quantite) (ug|gratuit\w*)|bonus)\b/],
  ['sale', /^((prix|p|px|pu) ?(de )?(public|vente)|ppub|ppv|ppc|pv|public)\b/],
  ['qty', /^(qte|qt|quantite|qty|quantity|nb|nombre|colis|unites?|livre|stock)/],
  ['price', /(p ?u|prix|pu ht|prix unitaire|unit|tarif|pght|cession|cost|cout)/],
  ['amount', /(montant|total|valeur|amount)/],
  ['vat', /^(taux )?(de )?(tva|vat|taxe)/]
];
const SYN = { cpr: 'cp', cps: 'cp', comp: 'cp', comprime: 'cp', comprimes: 'cp', gelule: 'gel', gelules: 'gel', gls: 'gel', sir: 'sirop', sol: 'solution',
  susp: 'suspension', inj: 'injectable', amp: 'ampoule', ampoules: 'ampoule', sach: 'sachet', sachets: 'sachet', fl: 'flacon', efferv: 'effervescent', eff: 'effervescent', pdre: 'poudre' };
const STOP = new Set(['b', 'bte', 'boite', 'de', 'du', 'la', 'le', 'x', 'et', 'pour', 'en', 'mg', 'ml', 'g']);
const NOT_PRODUCT = /^(total|sous total|net a payer|tva|remise|montant)/;

const nz = (s) => (s === null || s === undefined ? '' : String(s));
export const norm = (s) => nz(s).toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').replace(/[^a-z0-9]+/g, ' ').trim();

export function tokens(s) {
  const spaced = nz(s).replace(/(\d)([a-z])/gi, '$1 $2').replace(/([a-z])(\d)/gi, '$1 $2');
  const out = new Set();
  norm(spaced).split(' ').forEach((w) => { const t = SYN[w] || w; if (t && !STOP.has(t)) out.add(t); });
  return out;
}

const pre4 = (a, b) => a.length > 3 && b.length > 3 && (a.startsWith(b.slice(0, 4)) || b.startsWith(a.slice(0, 4)));

/** Ressemblance des noms ; les dosages doivent correspondre, le premier mot (marque ou DCI) compte davantage. */
export function similarity(ta, tp, first) {
  if (!ta.size || !tp.size) return 0;
  let hit = 0;
  ta.forEach((w) => { if (tp.has(w)) hit += 1; else if ([...tp].some((x) => pre4(x, w))) hit += 0.6; });
  const doseA = [...ta].filter((x) => /^\d{2,}$/.test(x));
  const doseP = [...tp].filter((x) => /^\d{2,}$/.test(x));
  const doseOk = !doseA.length || !doseP.length || doseA.some((d) => doseP.includes(d));
  const bonus = first && ta.has(first) ? 0.15 : 0;
  return Math.min(1, (2 * hit) / (ta.size + tp.size) + bonus) * (doseOk ? 1 : 0.45);
}

/** Chaque mot significatif de la fiche figure sur la ligne du BL, tel quel ou par ses 4 premières lettres. */
export function covers(line, product) {
  for (const t of product) {
    const significant = /^\d{2,}$/.test(t) || (t.length >= 3 && !/^\d+$/.test(t));
    if (!significant || line.has(t)) continue;
    const prefix = t.length > 3 && !/^\d+$/.test(t) && [...line].some((w) => w.length > 3 && (w.startsWith(t.slice(0, 4)) || t.startsWith(w.slice(0, 4))));
    if (!prefix) return false;
  }
  return true;
}

/** « 1 450 », « 1.450,50 », « 1450.5 », « 12 600 F » → nombre (NaN si illisible). */
export function parseNum(v) {
  if (v === null || v === undefined) return NaN;
  let s = String(v).replace(/[^\d,.\- ]/g, '').trim();
  if (!/\d/.test(s)) return NaN;
  s = s.replace(/(\d)\s+(?=\d{3}\b)/g, '$1').replace(/\s/g, '');
  if (/,\d{1,2}$/.test(s)) s = s.replace(/\./g, '').replace(/,/g, '.');
  else if (/\.\d{3}(?:\D.*)?$/.test(s) && !/\.\d{1,2}$/.test(s)) s = s.replace(/\./g, '').replace(/,/g, '');
  else s = s.replace(/,/g, '');
  if (!/^-?\d+(\.\d+)?$/.test(s)) return NaN;
  return Number(s);
}

const pad = (n) => String(n).padStart(2, '0');
const endOfMonth = (y, m) => (m >= 1 && m <= 12 ? `${y}-${pad(m)}-${pad(new Date(Date.UTC(y, m, 0)).getUTCDate())}` : null);
function ymd(y, m, d) {
  const t = new Date(Date.UTC(y, m - 1, d));
  return t.getUTCFullYear() === y && t.getUTCMonth() === m - 1 && t.getUTCDate() === d ? `${y}-${pad(m)}-${pad(d)}` : null;
}
/** « 12/2027 », « 2027-12 », « 31/12/27 » → AAAA-MM-JJ (fin de mois si le jour manque), null si illisible. */
export function parseDate(v) {
  if (v === null || v === undefined) return null;
  const s = String(v).trim();
  let m = s.match(/^(\d{4})-(\d{2})(?:-(\d{2}))?/);
  if (m) return m[3] ? ymd(+m[1], +m[2], +m[3]) : endOfMonth(+m[1], +m[2]);
  m = s.match(/(\d{1,2})[/.-](\d{1,2})[/.-](\d{2,4})/);
  if (m) return ymd(m[3].length === 2 ? 2000 + +m[3] : +m[3], +m[2], +m[1]);
  m = s.match(/(\d{1,2})[/.-](\d{4}|\d{2})\b/);
  if (m && +m[1] <= 12) return endOfMonth(m[2].length === 2 ? 2000 + +m[2] : +m[2], +m[1]);
  return null;
}

const positive = (v) => (v > 0 ? v : 0);
/** Taux de TVA en % (« 18 », « 0,18 ») ; un montant de TVA dans la colonne n'est pas un taux. */
const rate = (v) => (Number.isNaN(v) || v < 0 || v > 30 ? null : v > 0 && v < 1 ? Math.round(v * 10000) / 100 : v);

export function mapHeader(cells) {
  const map = {};
  cells.forEach((c, i) => {
    const n = norm(c);
    if (!n) return;
    for (const [k, rx] of HEADERS) {
      if (map[k] === undefined && rx.test(n)) { map[k] = i; break; }
    }
  });
  return map;
}

/** Une ligne de produit d'après ses cellules ; null si ce n'est pas une ligne de produit. */
export function lineFrom(cells, map) {
  const get = (k) => (map[k] !== undefined && map[k] < cells.length ? cells[map[k]] : null);
  let name = nz(get('name')).trim();
  let code = nz(get('code')).replace(/\s/g, '');
  let barcode = nz(get('barcode')).replace(/\s/g, '');
  if (barcode === code) barcode = '';
  let qty = parseNum(get('qty'));
  let price = parseNum(get('price'));
  let amount = parseNum(get('amount'));
  let lot = nz(get('lot')).replace(/^lot\s*:?\s*/i, '');
  let expiry = parseDate(get('expiry'));
  if (map.name === undefined || map.qty === undefined) {
    const nums = [];
    cells.forEach((cell, i) => {
      const t = nz(cell).trim();
      const compact = t.replace(/\s/g, '');
      if (!code && /^\d{7,14}$/.test(compact)) { code = compact; return; }
      if (/^lot\b/i.test(t)) { lot = t.replace(/^lot\s*:?\s*/i, ''); return; }
      if (!expiry && /^\d{1,2}[/.-]\d{2,4}([/.-]\d{2,4})?$/.test(t)) { expiry = parseDate(t); return; }
      const n = parseNum(t);
      if (/^[\d\s.,]+\s*(f|fcfa|cfa)?$/i.test(t) && !Number.isNaN(n)) nums.push([i, n]);
      else if (t.length > name.length && /[a-z]{3}/i.test(t)) name = t;
    });
    if (nums.length >= 2) {
      let found = false;
      for (let a = 0; a < nums.length && !found; a++) {
        for (let b = 0; b < nums.length && !found; b++) {
          for (let c = 0; c < nums.length && !found; c++) {
            if (a === b || b === c || a === c) continue;
            const qa = nums[a][1];
            if (qa === Math.round(qa) && qa > 0 && qa < 100000 && Math.abs(qa * nums[b][1] - nums[c][1]) <= Math.max(1, nums[c][1] * 0.01)) {
              qty = qa; price = nums[b][1]; amount = nums[c][1]; found = true;
            }
          }
        }
      }
      if (!found) {
        const q = nums.find((x) => x[1] === Math.round(x[1]) && x[1] > 0 && x[1] < 10000);
        if (q) {
          qty = q[1];
          const rest = nums.filter((x) => x !== q);
          price = rest.length ? rest[0][1] : NaN;
          amount = rest.length > 1 ? rest[rest.length - 1][1] : NaN;
        }
      }
    } else if (nums.length === 1 && nums[0][1] === Math.round(nums[0][1])) {
      qty = nums[0][1];
    }
  }
  if (Number.isNaN(price) && !Number.isNaN(amount) && qty > 0) price = Math.round((amount / qty) * 100) / 100;
  if (name.length < 3 || !(qty > 0) || NOT_PRODUCT.test(norm(name))) return null;
  name = name.replace(/\s+/g, ' ');
  return { code, name: name.slice(0, 160), qty, price: Number.isNaN(price) ? 0 : price, lot: lot.slice(0, 40), expiry, raw: '',
    barcode: /^\d{8,14}$/.test(barcode) ? barcode : '', free: positive(parseNum(get('free'))), vat: rate(parseNum(get('vat'))), publicPrice: positive(parseNum(get('sale'))) };
}

/* ------------------------------------------------------------------ catalogue du poste */
let cache = { key: null, cat: null, codes: null };
/** Fiches actives de la copie du poste : mots du nom, et tous leurs codes (code-barres, CIP, code interne). */
function catalog(products, key) {
  if (cache.key === key && cache.cat) return cache;
  const cat = [];
  const codes = new Map();
  const addCode = (c, p) => { const k = nz(c).replace(/\s/g, '').toUpperCase(); if (k && !codes.has(k)) codes.set(k, p); };
  (products || []).forEach((p) => {
    if (p.Status && p.Status !== 'Active') return;
    const t = tokens(p.ProductName);
    cat.push({ p, tokens: t, first: t.size ? [...t][0] : null });
    addCode(p.Barcode, p); addCode(p.ProductCode, p);
    (p.Barcodes || []).forEach((b) => addCode(b && (b.code || b.Code || b), p));
  });
  cache = { key, cat, codes };
  return cache;
}

function matchOne(l, cat, codes) {
  let best = null;
  let score = 0;
  for (const c of [l.barcode, l.code]) {
    const k = nz(c).replace(/\s/g, '').toUpperCase();
    if (!best && k && codes.has(k)) best = codes.get(k);
  }
  if (best) score = 1;
  const ta = tokens(l.name);
  const ranked = cat.map((c) => [c, similarity(ta, c.tokens, c.first)]).filter((e) => e[1] > 0.2).sort((a, b) => b[1] - a[1]).slice(0, 4);
  if (!best && ranked.length && ranked[0][1] >= 0.55 && covers(ta, ranked[0][0].tokens)) {
    best = ranked[0][0].p;
    score = Math.min(0.99, Math.round(ranked[0][1] * 100) / 100);
  }
  return {
    code: l.code, name: l.name, qty: l.qty, price: l.price, lot: l.lot, expiry: l.expiry, raw: l.raw,
    productId: best ? best.ProductID : null, productName: best ? best.ProductName : '', score, lastCost: best ? Number(best.PurchasePrice) || 0 : 0,
    suggestions: ranked.map(([c, v]) => ({ productId: c.p.ProductID, name: c.p.ProductName, score: Math.round(v * 100) / 100 })),
    refId: null, refName: '', refPrice: 0, barcode: l.barcode || '', free: l.free || 0, vat: l.vat === undefined ? null : l.vat, publicPrice: l.publicPrice || 0
  };
}

const stats = (lines) => ({ total: lines.length, matched: lines.filter((l) => l.productId).length, amount: Math.round(lines.reduce((a, l) => a + l.qty * l.price, 0)) });

/**
 * Aperçu d'un fichier CSV / Excel déjà lu en lignes par l'écran (colonnes → valeurs), au format du serveur
 * (/purchasing/deliveries/import/preview) : en-tête, colonnes, correspondance, lignes rapprochées, statistiques.
 */
export function previewRows(body, products, key) {
  const rows = body.rows || [];
  if (!rows.length) throw new Error('Le fichier est vide.');
  const columns = Object.keys(rows[0]);
  const auto = mapHeader(columns);
  const map = {};
  HEADERS.forEach(([k]) => {
    const chosen = body.mapping && body.mapping[k];
    const col = chosen ? columns.indexOf(chosen) : auto[k];
    if (col !== undefined && col >= 0) map[k] = col;
  });
  if (map.code === undefined && map.barcode !== undefined) map.code = map.barcode;
  if (map.name === undefined && map.code === undefined) throw new Error('Colonne « Désignation » ou « Code » introuvable : choisissez les colonnes.');
  if (map.qty === undefined) throw new Error('Colonne « Quantité » introuvable : choisissez les colonnes.');
  if (map.name === undefined) map.name = map.code;
  const parsed = [];
  rows.slice(0, 3000).forEach((row) => {
    const cells = columns.map((c) => nz(row[c]));
    const x = lineFrom(cells, map);
    if (x) { x.raw = cells.join(' · '); parsed.push(x); }
  });
  if (!parsed.length) throw new Error('Aucune ligne de produit reconnue : vérifiez le fichier ou choisissez les colonnes.');
  const { cat, codes } = catalog(products, key);
  const lines = parsed.map((l) => matchOne(l, cat, codes));
  const mapping = Object.fromEntries(Object.entries(map).map(([k, i]) => [k, columns[i]]));
  return { head: { invoiceNo: '', date: null, supplierGuess: '', supplierId: body.supplierId || null }, columns, mapping, lines, text: '',
    stats: { ...stats(lines), format: 'Lu sur ce poste (hors ligne)' } };
}

/** Rapprochement de libellés ou de codes (/purchasing/deliveries/import/match). */
export function matchLines(lines, products, key) {
  const { cat, codes } = catalog(products, key);
  return (lines || []).map((l) => matchOne({ code: nz(l.code), barcode: '', name: nz(l.name), qty: Number(l.qty) || 1, price: 0, lot: '', expiry: null, raw: '' }, cat, codes));
}
