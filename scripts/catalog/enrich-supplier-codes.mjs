#!/usr/bin/env node
// Codes des grossistes et CIP du catalogue de référence IGS (catalogue-base.csv), repris des catalogues de leurs
// extranets : SODIPHARM (pro2.sodipharm.sn, « Tous les produits »), UBIPHARM (client-senegal.ubipharm.com, recherche
// produits exportée en CSV, et BL valorisés pour les codes équivalents), DUOPHARM (BL CSV). LABOREX : à ajouter.
//
//   node scripts/catalog/enrich-supplier-codes.mjs <catalogue-base.csv> <dossier-rapport>
//        --sodipharm=<catalogue.csv> --ubipharm=<catalogue.csv> [--ubipharm-blv=<dossier des BLV_*.csv>]
//        [--duopharm-bl=<bl.csv>[,<bl.csv>…]] [--sql=<migration.sql>] [--apply]
//
//   --apply  réécrit catalogue-base.csv (lignes modifiées seulement) et écrit la migration --sql (codes ajoutés aux
//            fiches du référentiel déjà chargées en base) ; sinon : contrôle à blanc, rapport seulement.
//
// Rapprochement, du plus sûr au moins sûr :
//   1. par code : code du grossiste (et ses équivalents CIP 7 / CIP 13, codes du BL valorisé) déjà connu d'une seule
//      fiche du référentiel (EAN, CIP ou code d'un autre grossiste) ;
//   2. par désignation : même nom (tous les mots significatifs des deux côtés), mêmes dosages, même conditionnement,
//      même forme, prix public à ±30 % quand le grossiste le donne ; un seul article du grossiste pour une seule fiche.
// Un code n'est jamais retiré ni remplacé ; un code déjà pris par une autre fiche est laissé de côté. Le CIP n'est
// rempli que s'il est sûr : CIP 13 (34009…) d'un grossiste, ou même code à 7 chiffres chez SODIPHARM et UBIPHARM.
// Rejouable : une seconde exécution n'ajoute rien de plus avec les mêmes fichiers.
import fs from 'node:fs';
import path from 'node:path';

const args = process.argv.slice(2);
const opt = (name) => (args.find((a) => a.startsWith('--' + name + '=')) || '').slice(name.length + 3) || null;
const apply = args.includes('--apply');
const [catalogPath, reportDir] = args.filter((a) => !a.startsWith('--'));
if (!catalogPath || !reportDir || !opt('sodipharm') || !opt('ubipharm')) {
  console.error('Usage : node enrich-supplier-codes.mjs <catalogue-base.csv> <dossier-rapport> --sodipharm=<csv> '
    + '--ubipharm=<csv> [--ubipharm-blv=<dossier>] [--duopharm-bl=<csv,…>] [--sql=<migration.sql>] [--apply]');
  process.exit(1);
}

// ----------------------------------------------------------------------------------------------------- CSV

function decode(buf) {
  const utf8 = new TextDecoder('utf-8', { fatal: true });
  try { return utf8.decode(buf).replace(/^﻿/, ''); } catch { return new TextDecoder('windows-1252').decode(buf); }
}
function parseLine(line, sep = ';') {
  const out = []; let cell = ''; let q = false;
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (q) { if (c === '"' && line[i + 1] === '"') { cell += '"'; i++; } else if (c === '"') q = false; else cell += c; continue; }
    if (c === '"') q = true; else if (c === sep) { out.push(cell); cell = ''; } else cell += c;
  }
  out.push(cell);
  return out;
}
const quote = (v) => (/[;"\r\n]/.test(v) ? '"' + v.replace(/"/g, '""') + '"' : v);
const readLines = (p) => decode(fs.readFileSync(p)).split(/\r?\n/).filter((l) => l.trim());

// ----------------------------------------------------------------------------------------------- codes

function ean13(first12) {
  let sum = 0;
  for (let i = 0; i < 12; i++) sum += (first12.charCodeAt(i) - 48) * (i % 2 ? 3 : 1);
  return first12 + ((10 - (sum % 10)) % 10);
}
const isCip13 = (c) => /^34009\d{8}$/.test(c);
/** Équivalents d'un code : CIP 7 d'un CIP 13, CIP 13 d'un CIP 7, EAN-13 d'un code à 12 chiffres (zéro perdu). */
function variants(c) {
  const out = [c];
  if (isCip13(c)) out.push(c.slice(5, 12));
  else if (/^\d{7}$/.test(c)) out.push(ean13('34009' + c));
  else if (/^\d{12}$/.test(c)) out.push('0' + c);
  return out;
}

// ------------------------------------------------------------------------------------------ désignations

const STOP = new Set(['DE', 'DU', 'DES', 'LA', 'LE', 'LES', 'ET', 'EN', 'A', 'AU', 'AUX', 'POUR', 'AVEC', 'D', 'L', 'X',
  'MG', 'ML', 'G', 'GR', 'MCG', 'UI', 'B', 'BT', 'BTE', 'BOITE', 'BOITES', 'FL', 'FLACON', 'FLAC', 'T', 'TUBE', 'TB', 'ETUI',
  'PLQ', 'BLIST', 'AFR', 'NF', 'BUV', 'BUVABLE', 'PELL', 'PELLIC', 'PELLICULE', 'PELLICULES', 'SEC', 'SECABLE', 'ENR',
  'ENROBE', 'ENROBES', 'ORAL', 'ORALE', 'BUC', 'PO', 'UNIDOSE', 'UNIDOSES', 'DOSE', 'DOSES', 'PC', 'PCT', 'POT', 'TAB']);
const FORMS = {
  CP: ['CP', 'CPR', 'CPS', 'CPRS', 'COMP', 'COMPR', 'COMPRIME', 'COMPRIMES', 'DRAG', 'DRAGEE', 'DRAGEES', 'LYOC'],
  GELU: ['GELU', 'GELULE', 'GELULES', 'GLES', 'GLE', 'CAPS', 'CAPSULE', 'CAPSULES', 'CAP'],
  SUP: ['SUP', 'SUPPO', 'SUPPOS', 'SUPPOSITOIRE', 'SUPPOSITOIRES'],
  SIROP: ['SP', 'SIR', 'SIROP'],
  INJ: ['INJ', 'INJECTABLE', 'AMP', 'AMPOULE', 'AMPOULES', 'IV', 'IM', 'PERF', 'PERFUSION'],
  SUSP: ['SUSP', 'SUSPENSION'],
  PDR: ['PDR', 'PDRE', 'POUDRE', 'PLV'],
  SACH: ['SACH', 'SACHET', 'SACHETS', 'SAC'],
  CREME: ['CR', 'CREM', 'CREME', 'CRE'],
  POM: ['POM', 'POMM', 'POMMADE'],
  COLLY: ['COLLY', 'COLLYRE', 'COLL', 'OPHT'],
  GTTE: ['GTTE', 'GTTES', 'GOUTTE', 'GOUTTES', 'GTT'],
  OV: ['OV', 'OVULE', 'OVULES'],
  SOL: ['SOL', 'SOLUTION', 'SOLUTE'],
  SPRAY: ['SPR', 'SPRAY', 'AEROSOL', 'AER'],
  GEL: ['GEL'], // gel ou gélule selon le grossiste
};
const FORM_OF = new Map(Object.entries(FORMS).flatMap(([k, v]) => v.map((w) => [w, k])));
const SYN = { ENFANT: 'ENF', ENFANTS: 'ENF', NOURRISSON: 'NOUR', NOURRISSONS: 'NOUR', NOURR: 'NOUR', ADULTE: 'AD',
  ADULTES: 'AD', ADUL: 'AD', ADT: 'AD', SS: 'SANS', EFFERVESCENT: 'EFF', EFFERV: 'EFF', EFFERVESCENTS: 'EFF',
  RETARD: 'LP', LIBERATION: 'LP', PROLONGEE: 'LP', FORT: 'FORTE' };

function norm(s) {
  return String(s || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toUpperCase().replace(/µ/g, 'MC')
    .replace(/(\d),(\d)/g, '$1.$2')
    // notation des grossistes : 6MG25 = 6,25 mg, 0PC3 = 0,3 %
    .replace(/(\d+)(MCG|MG|ML|G|PC)(\d+)(?![\d.])/g, '$1.$3$2').replace(/(\d+(?:\.\d+)?)\s*PC(?![A-Z])/g, '$1%');
}
/** Nom, dosages (valeurs), conditionnement et forme d'une désignation. */
function features(...parts) {
  let s = ' ' + norm(parts.filter(Boolean).join(' ')) + ' ';
  const values = new Set(); const packs = new Set(); const forms = new Set();
  s = s.replace(/\b(?:B|BT|BTE|BOITE|BOI|BTES)\s*\/?\s*(\d+)(?:\s*\+\s*\d+)?(?![\d.A-Z])/g, (m, n) => { packs.add(String(Number(n))); return ' '; });
  s = s.replace(/(\d+(?:\.\d+)?)\s*(MCG|MG|GR|G|ML|UI|MUI|CL|KG|L|%)(?![A-Z])/g, (m, n, u) => {
    const v = Number(n); values.add(String(u === 'G' || u === 'GR' ? v * 1000 : u === 'KG' ? v * 1e6 : v)); return ' ';
  });
  const words = [];
  for (const raw of s.split(/[^A-Z0-9]+/)) {
    if (!raw) continue;
    if (/^\d+(\.\d+)?$/.test(raw)) { if (Number(raw) > 0) values.add(String(Number(raw))); continue; }
    if (/^\d/.test(raw)) continue; // 0PC3, 2PC… : concentrations abrégées
    const f = FORM_OF.get(raw);
    if (f) { forms.add(f); continue; }
    if (STOP.has(raw) || raw.length < 2) continue;
    words.push(SYN[raw] || raw);
  }
  return { words, values, packs, forms };
}
const sameWord = (a, b) => a === b || (Math.min(a.length, b.length) >= 4 && (a.startsWith(b) || b.startsWith(a)));
const covered = (xs, ys) => xs.every((x) => ys.some((y) => sameWord(x, y)));
const eqSet = (a, b) => a.size === b.size && [...a].every((x) => b.has(x));
function formsCompatible(a, b) {
  if (!a.size || !b.size) return true;
  for (const x of a) for (const y of b) {
    if (x === y || (x === 'GEL' && y === 'GELU') || (x === 'GELU' && y === 'GEL')) return true;
  }
  return false;
}
/** Code commun : la désignation doit confirmer (marque commune, dosages compatibles) — un numéro peut désigner deux
 *  articles différents chez deux grossistes. */
function consistent(r, s) {
  const a = r.f.words; const b = s.f.words;
  if (!a.length || !b.length) return false;
  const brand = b.some((w) => sameWord(a[0], w)) || a.some((w) => sameWord(b[0], w));
  const dose = !r.f.values.size || !s.f.values.size || [...r.f.values].some((v) => s.f.values.has(v));
  return brand && dose;
}
function sameProduct(r, s) {
  if (!r.f.words.length || !s.f.words.length || !sameWord(r.f.words[0], s.f.words[0])) return false;
  if (!covered(r.f.words, s.f.words) || !covered(s.f.words, r.f.words)) return false;
  if (!eqSet(r.f.values, s.f.values)) return false;
  if (r.f.packs.size && s.f.packs.size && !eqSet(r.f.packs, s.f.packs)) return false;
  if (r.f.packs.size !== s.f.packs.size && (r.f.packs.size || s.f.packs.size) && r.f.values.size === 0) return false;
  return formsCompatible(r.f.forms, s.f.forms);
}

// ------------------------------------------------------------------------------------ catalogue de référence

const lines = decode(fs.readFileSync(catalogPath)).split(/\r?\n/);
const eol = fs.readFileSync(catalogPath, 'latin1').includes('\r\n') ? '\r\n' : '\n';
const header = parseLine(lines[0]);
const col = (n) => { const i = header.indexOf(n); if (i < 0) throw new Error('Colonne absente : ' + n); return i; };
const CODE_COLS = { EAN: col('ean'), CIP: col('cip'), SODIPHARM: col('code_fournisseur_sodipharm'),
  UBIPHARM: col('code_fournisseur_ubipharm'), LABOREX: col('code_fournisseur_laborex'), DUOPHARM: col('code_fournisseur_duopharm') };
const iDesig = col('designation'); const iDosage = col('dosage'); const iForme = col('forme');
const iCond = col('conditionnement'); const iPrice = col('prix_public');
const refs = [];
for (let n = 1; n < lines.length; n++) {
  if (!lines[n].trim()) continue;
  const cells = parseLine(lines[n]);
  const codes = Object.fromEntries(Object.entries(CODE_COLS).map(([k, i]) => [k, (cells[i] || '').split('|').map((c) => c.trim()).filter(Boolean)]));
  refs.push({ n, cells, codes, before: JSON.parse(JSON.stringify(codes)), designation: cells[iDesig].trim(),
    price: Number(cells[iPrice]) || 0, f: features(cells[iDesig], cells[iDosage], cells[iForme], cells[iCond]) });
}
// index des codes connus : code -> fiches (toutes colonnes, avec équivalents CIP)
const byCode = new Map();
const indexCode = (r, c) => { for (const v of variants(c)) { if (!byCode.has(v)) byCode.set(v, new Set()); byCode.get(v).add(r); } };
for (const r of refs) for (const list of Object.values(r.codes)) list.forEach((c) => indexCode(r, c));
// codes déjà pris, par colonne (unicité exigée par le référentiel)
const taken = Object.fromEntries(Object.keys(CODE_COLS).map((k) => [k, new Map()]));
for (const r of refs) for (const [k, list] of Object.entries(r.codes)) list.forEach((c) => taken[k].set(c, r));
const byBrand = new Map();
for (const r of refs) {
  const k = (r.f.words[0] || '').slice(0, 4);
  if (k.length >= 2) { if (!byBrand.has(k)) byBrand.set(k, []); byBrand.get(k).push(r); }
}

// ----------------------------------------------------------------------------------- articles des grossistes

const items = []; // { supplier, code, alt[], label, price }
{
  const rows = readLines(opt('sodipharm'));
  const h = parseLine(rows[0]);
  const ix = (n) => h.indexOf(n);
  for (const l of rows.slice(1)) {
    const c = parseLine(l);
    items.push({ supplier: 'SODIPHARM', code: c[ix('code')].trim(), alt: [], label: c[ix('libelle')].trim(),
      long: c[ix('libelle_long')], price: Number(c[ix('prix_public')]) || 0 });
  }
}
const ubiAlt = new Map(); const ubiPrice = new Map();
if (opt('ubipharm-blv')) {
  for (const f of fs.readdirSync(opt('ubipharm-blv')).filter((x) => /^.*BLV_.*\.csv$/i.test(x))) {
    const rows = readLines(path.join(opt('ubipharm-blv'), f));
    for (const l of rows.slice(1)) {
      const c = parseLine(l);
      const code = (c[3] || '').trim();
      if (!code) continue;
      const alt = c.slice(12).map((x) => x.trim()).filter((x) => /^\d{6,14}$/.test(x));
      ubiAlt.set(code, [...new Set([...(ubiAlt.get(code) || []), ...alt])]);
      if (Number(c[9]) > 0) ubiPrice.set(code, Math.round(Number(c[9])));
    }
  }
}
for (const l of readLines(opt('ubipharm'))) {
  const c = parseLine(l);
  const code = (c[2] || '').trim();
  if (!/^\d{6,14}$/.test(code)) continue;
  items.push({ supplier: 'UBIPHARM', code, alt: ubiAlt.get(code) || [], label: (c[1] || '').trim(), price: ubiPrice.get(code) || 0 });
}
for (const p of (opt('duopharm-bl') || '').split(',').filter(Boolean)) {
  for (const l of readLines(p)) {
    const c = parseLine(l);
    if (!/^\d{8}$/.test(c[0] || '') || !/^\d{6,14}$/.test((c[2] || '').trim())) continue;
    items.push({ supplier: 'DUOPHARM', code: c[2].trim(), alt: [], label: c[3].trim(),
      price: Math.round(Number(String(c[7]).replace(',', '.'))) || 0 });
  }
}
// doublons d'un même article (plusieurs BL) : une seule entrée par fournisseur et par code
{
  const seen = new Set();
  for (let i = items.length - 1; i >= 0; i--) {
    const k = items[i].supplier + ':' + items[i].code;
    if (seen.has(k)) items.splice(i, 1); else seen.add(k);
  }
}
for (const s of items) s.f = features(s.label);
const current = {};
for (const s of items) (current[s.supplier] ||= new Set()).add(s.code);

// ------------------------------------------------------------------------------------------- rapprochement
// Par passes : un code ajouté (par le nom chez un grossiste, CIP déduit) peut en rapprocher d'autres par code ; on
// recommence jusqu'à ce qu'une passe n'ajoute plus rien, si bien qu'une nouvelle exécution n'ajoute rien de plus.

const report = []; // rapprochements retenus et CIP ajoutés
let issues = []; // ambiguïtés et écarts de la dernière passe
const links = []; // { r, s, method }
const stats = {};
const count = (k) => { stats[k] = (stats[k] || 0) + 1; };
const added = new Map(); // fiche -> [{ type, supplier, code }]
const add = (r, type, supplier, code) => {
  if (!added.has(r)) added.set(r, []);
  added.get(r).push({ type, supplier, code });
};
const byRef = new Map(); // fiche -> articles rapprochés

function pass() {
  let changes = 0;
  issues = [];
  byCode.clear();
  for (const r of refs) for (const list of Object.values(r.codes)) list.forEach((c) => indexCode(r, c));
  const found = [];
  for (const s of items) {
    if (s.done) continue;
    s.unlinked = false;
    const all = new Set();
    for (const c of [s.code, ...s.alt]) for (const v of variants(c)) for (const r of byCode.get(v) || []) all.add(r);
    // fiche qui porte déjà ce code chez ce grossiste : rien à apprendre
    if ([...all].some((r) => r.codes[s.supplier].includes(s.code))) {
      s.done = true;
      if (!s.linked) count(s.supplier + ' déjà connu');
      continue;
    }
    const hits = [...all].filter((r) => consistent(r, s));
    for (const r of all) {
      if (!hits.includes(r)) issues.push([s.supplier, 'CODE_INCOHERENT', r.designation, s.label, s.code, '', r.price, s.price, '', 'code connu de la fiche, autre article chez le grossiste']);
    }
    if (hits.length === 1) { found.push({ r: hits[0], s, method: 'CODE' }); continue; }
    if (hits.length > 1) {
      issues.push([s.supplier, 'AMBIGU_CODE', '', s.label, s.code, '', '', s.price, '', hits.map((r) => r.designation).join(' / ')]);
      continue;
    }
    if (!all.size) s.unlinked = true; // code connu d'une autre fiche : pas de rapprochement par le nom
  }
  // par désignation : candidats réciproques et uniques
  const claims = new Map(); // fiche -> articles candidats (par fournisseur)
  for (const s of items.filter((x) => !x.done && x.unlinked)) {
    const cands = (byBrand.get((s.f.words[0] || '').slice(0, 4)) || []).filter((r) => sameProduct(r, s));
    if (cands.length !== 1) {
      if (cands.length > 1) issues.push([s.supplier, 'AMBIGU_NOM', '', s.label, s.code, '', '', s.price, '', cands.map((r) => r.designation).join(' / ')]);
      continue;
    }
    s.cand = cands[0];
    const k = s.supplier + '|' + cands[0].n;
    if (!claims.has(k)) claims.set(k, []);
    claims.get(k).push(s);
  }
  for (const [, list] of claims) {
    if (list.length !== 1) {
      list.forEach((s) => issues.push([s.supplier, 'AMBIGU_NOM', s.cand.designation, s.label, s.code, '', s.cand.price, s.price, '', list.length + ' articles du grossiste pour cette fiche']));
      continue;
    }
    const s = list[0]; const r = s.cand;
    if (s.price && r.price && (s.price / r.price > 1.43 || s.price / r.price < 0.7)) {
      issues.push([s.supplier, 'PRIX_ELOIGNE', r.designation, s.label, s.code, '', r.price, s.price, '', '']);
      continue;
    }
    // la fiche a déjà un code chez ce grossiste : un rapprochement par le nom ne l'enrichit pas
    if (r.codes[s.supplier].length) { issues.push([s.supplier, 'NOM_FICHE_DEJA_CODEE', r.designation, s.label, s.code, '', r.price, s.price, '', r.codes[s.supplier].join('|')]); continue; }
    found.push({ r, s, method: 'NOM' });
  }
  // ajouts
  for (const l of found) {
    const { r, s, method } = l;
    const other = taken[s.supplier].get(s.code);
    if (other && other !== r) {
      issues.push([s.supplier, 'CODE_DEJA_PRIS', r.designation, s.label, s.code, '', r.price, s.price, '', 'code déjà donné à ' + other.designation]);
      continue;
    }
    r.codes[s.supplier].push(s.code); taken[s.supplier].set(s.code, r); add(r, 'SUPPLIER', s.supplier, s.code);
    s.done = true; s.linked = true; links.push(l); changes++;
    if (!byRef.has(r)) byRef.set(r, []);
    byRef.get(r).push(s);
    count(s.supplier + ' par ' + (method === 'CODE' ? 'code' : 'nom'));
    report.push([s.supplier, method, r.designation, s.label, s.code, '', r.price, s.price, '', '']);
  }
  // CIP sûrs pour les fiches sans CIP : CIP 13 d'un grossiste, ou code à 7 chiffres commun à SODIPHARM et UBIPHARM
  for (const r of refs) {
    if (r.codes.CIP.length) continue;
    const linked = byRef.get(r) || [];
    const all = [...r.codes.SODIPHARM.map((c) => ['SODIPHARM', c]), ...r.codes.UBIPHARM.map((c) => ['UBIPHARM', c]),
      ...r.codes.DUOPHARM.map((c) => ['DUOPHARM', c]), ...r.codes.LABOREX.map((c) => ['LABOREX', c]),
      ...linked.flatMap((s) => s.alt.map((c) => [s.supplier + '-BLV', c]))];
    const cips = new Set();
    for (const [, c] of all) if (isCip13(c)) cips.add(c.slice(5, 12));
    const sodi7 = new Set(r.codes.SODIPHARM.filter((c) => /^\d{7}$/.test(c)));
    for (const [sup, c] of all) if (sup.startsWith('UBIPHARM') && /^\d{7}$/.test(c) && sodi7.has(c)) cips.add(c);
    const free = [...cips].filter((c) => !taken.CIP.has(c));
    if (free.length === 1) {
      r.codes.CIP.push(free[0]); taken.CIP.set(free[0], r); add(r, 'CIP', null, free[0]); count('CIP ajoutés'); changes++;
      report.push(['', 'CIP', r.designation, '', '', free[0], r.price, '', '', all.map((x) => x.join(':')).join(' ')]);
    } else if (free.length > 1) {
      issues.push(['', 'CIP_AMBIGU', r.designation, '', '', [...free].join('|'), r.price, '', '', '']);
    }
  }
  return changes;
}
let passes = 0;
while (pass() > 0 && ++passes < 10) { /* jusqu'à stabilité */ }
stats.passes = passes + 1;
for (const i of issues) count((i[0] ? i[0] + ' ' : '') + i[1]);
report.push(...issues);

// Fiche à plusieurs codes chez un grossiste : le bon de commande et le pré-remplissage prennent le plus petit ; s'il
// n'est plus au catalogue du grossiste et qu'un seul de ses codes y est, ce dernier est le code en vigueur.
const preferred = [];
for (const r of refs) {
  for (const sup of ['SODIPHARM', 'UBIPHARM', 'DUOPHARM']) {
    const list = r.codes[sup];
    if (list.length < 2 || !current[sup] || current[sup].size < 1000) continue; // catalogue complet seulement
    const smallest = [...list].sort()[0];
    const live = list.filter((c) => current[sup].has(c));
    if (current[sup].has(smallest) || live.length !== 1) continue;
    preferred.push({ r, supplier: sup, code: live[0], obsolete: list.filter((c) => c !== live[0]) });
    count(sup + ' code en vigueur à préférer');
    report.push([sup, 'CODE_EN_VIGUEUR', r.designation, '', live[0], '', r.price, '', '', 'remplace ' + list.filter((c) => c !== live[0]).join('|') + ' (absents du catalogue du grossiste)']);
  }
}

// -------------------------------------------------------------------------------------------- sorties

fs.mkdirSync(reportDir, { recursive: true });
const rep = [['fournisseur', 'methode', 'fiche_referentiel', 'libelle_grossiste', 'code_grossiste', 'cip_ajoute',
  'prix_public_referentiel', 'prix_public_grossiste', '', 'note'], ...report].map((r) => r.map((v) => quote(String(v ?? ''))).join(';'));
fs.writeFileSync(path.join(reportDir, 'codes-grossistes' + (apply ? '' : '-blanc') + '.csv'), '﻿' + rep.join('\r\n') + '\r\n');
const before = refs.filter((r) => Object.values(r.before).every((l) => !l.length)).length;
const after = refs.filter((r) => Object.values(r.codes).every((l) => !l.length)).length;
console.log(JSON.stringify({ fiches: refs.length, articlesGrossistes: items.length, fichesModifiees: added.size,
  sansAucunCodeAvant: before, sansAucunCodeApres: after, ...stats }, null, 2));

if (apply && opt('sql') && fs.existsSync(opt('sql'))) {
  console.error('Migration déjà écrite : ' + opt('sql') + ' — choisir un nouveau numéro (une migration appliquée ne change plus).');
  process.exit(1);
}
if (apply) {
  for (const r of added.keys()) {
    for (const [k, i] of Object.entries(CODE_COLS)) r.cells[i] = r.codes[k].join('|');
    lines[r.n] = r.cells.map(quote).join(';');
  }
  fs.writeFileSync(catalogPath, lines.join(eol));
  if (opt('sql')) {
    const esc = (v) => "'" + String(v).replace(/'/g, "''") + "'";
    const arr = (l) => (l.length ? 'ARRAY[' + l.map(esc).join(',') + ']' : "'{}'::text[]");
    const keyOf = (r) => {
      const known = [...r.before.EAN, ...r.before.CIP];
      const knownSup = Object.entries(r.before).filter(([k]) => !['EAN', 'CIP'].includes(k)).flatMap(([k, l]) => l.map((c) => k + ':' + c));
      return `${esc(r.designation)}, ${arr(known)}, ${arr(knownSup)}`;
    };
    const values = [];
    for (const [r, list] of added) {
      for (const a of list) values.push(`('ADD', ${keyOf(r)}, ${esc(a.type)}, ${esc(a.code)}, ${a.supplier ? esc(a.supplier) : 'NULL'}, '{}'::text[])`);
    }
    for (const x of preferred) values.push(`('PREFER', ${keyOf(x.r)}, 'SUPPLIER', ${esc(x.code)}, ${esc(x.supplier)}, ${arr(x.obsolete)})`);
    const sql = `-- ---------------------------------------------------------------------------------------------------------------------
-- Codes des grossistes et CIP ajoutés au catalogue de référence IGS (fiches déjà chargées depuis catalogue-base.csv),
-- repris des catalogues des extranets SODIPHARM et UBIPHARM et des BL DUOPHARM (décembre 2026).
-- Généré par scripts/catalog/enrich-supplier-codes.mjs (rapport : codes-grossistes.csv) ; catalogue-base.csv porte les
-- mêmes codes pour les nouvelles installations. Référentiel : ajouts seulement, un code déjà pris par une autre fiche
-- est laissé de côté ; fiche retrouvée par l'un de ses codes, sinon par sa désignation (unique). Pharmacies : codes
-- reportés sur leurs fiches liées, et code en vigueur à la place d'un code pré-rempli périmé (jamais un code saisi).
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TEMP TABLE ref_code_additions
(
    kind          text   NOT NULL, -- ADD : code ajouté ; PREFER : code en vigueur chez le grossiste
    designation   text   NOT NULL,
    known_codes   text[] NOT NULL, -- EAN et CIP de la fiche avant ajout
    known_sup     text[] NOT NULL, -- codes grossistes de la fiche avant ajout (GROSSISTE:code)
    code_type     text   NOT NULL,
    code          text   NOT NULL,
    supplier_code text,
    obsolete      text[] NOT NULL, -- PREFER : codes de la fiche absents du catalogue du grossiste
    gid           uuid
) ON COMMIT DROP;

INSERT INTO ref_code_additions (kind, designation, known_codes, known_sup, code_type, code, supplier_code, obsolete)
VALUES
${values.join(',\n')};

-- Fiche du référentiel : par l'un de ses codes, sinon par sa désignation si elle est unique.
UPDATE ref_code_additions a
SET gid = coalesce((SELECT c.global_product_id
                    FROM global_product_codes c
                    WHERE c.code_type <> 'SUPPLIER' AND c.code = ANY (a.known_codes)
                    LIMIT 1),
                   (SELECT c.global_product_id
                    FROM global_product_codes c
                             JOIN global_suppliers gs ON gs.id = c.supplier_id
                    WHERE c.code_type = 'SUPPLIER' AND gs.code || ':' || c.code = ANY (a.known_sup)
                    LIMIT 1),
                   (SELECT min(g.id::text)::uuid
                    FROM global_products g
                    WHERE g.designation = a.designation
                    HAVING count(*) = 1));

INSERT INTO global_product_codes (id, global_product_id, code_type, code, supplier_id)
SELECT gen_random_uuid(), a.gid, a.code_type, a.code, s.id
FROM ref_code_additions a
         LEFT JOIN global_suppliers s ON s.code = a.supplier_code
WHERE a.kind = 'ADD'
  AND a.gid IS NOT NULL
  AND (a.supplier_code IS NULL OR s.id IS NOT NULL)
ON CONFLICT DO NOTHING;

-- Codes article des grossistes reportés sur les fiches des pharmacies liées au référentiel (comme V40) : un code déjà
-- saisi n'est jamais remplacé ; un code déjà pris par une autre fiche de la pharmacie chez ce fournisseur est ignoré.
INSERT INTO product_supplier_codes (id, tenant_id, product_id, supplier_id, code, updated_by)
SELECT gen_random_uuid(), p.tenant_id, p.id, s.id, x.code, 'Référentiel IGS'
FROM products p
         JOIN suppliers s ON s.tenant_id = p.tenant_id AND s.global_supplier_id IS NOT NULL
         JOIN LATERAL (SELECT min(g.code) AS code
                       FROM global_product_codes g
                       WHERE g.global_product_id = p.global_product_id AND g.code_type = 'SUPPLIER'
                         AND g.supplier_id = s.global_supplier_id) x ON x.code IS NOT NULL
WHERE p.global_product_id IS NOT NULL AND p.status <> 'MERGED'
ON CONFLICT DO NOTHING;

-- Code en vigueur : un code pré-rempli par le référentiel (jamais un code saisi par la pharmacie) qui n'est plus au
-- catalogue du grossiste est remplacé par le code en vigueur de la même fiche, s'il n'est pas déjà pris.
UPDATE product_supplier_codes psc
SET code = t.code, updated_at = now()
FROM (SELECT DISTINCT ON (c.tenant_id, c.supplier_id, a.code) c.id, a.code
      FROM ref_code_additions a
               JOIN global_suppliers gs ON gs.code = a.supplier_code
               JOIN products p ON p.global_product_id = a.gid
               JOIN suppliers s ON s.tenant_id = p.tenant_id AND s.global_supplier_id = gs.id
               JOIN product_supplier_codes c ON c.product_id = p.id AND c.supplier_id = s.id
      WHERE a.kind = 'PREFER'
        AND c.updated_by = 'Référentiel IGS'
        AND c.code = ANY (a.obsolete)
        AND NOT EXISTS (SELECT 1
                        FROM product_supplier_codes o
                        WHERE o.tenant_id = c.tenant_id AND o.supplier_id = c.supplier_id AND o.code = a.code)
      ORDER BY c.tenant_id, c.supplier_id, a.code, c.id) t
WHERE psc.id = t.id;
`;
    fs.writeFileSync(opt('sql'), sql);
    console.log('Migration écrite : ' + opt('sql') + ' (' + values.length + ' codes)');
  }
}
