#!/usr/bin/env node
// Convertit l'export IGS v1 (article.csv + rayon.csv) en catalogue de référence IGS v2.
//
//   node scripts/v1/convert-igs-v1-catalog.mjs <article.csv> <rayon.csv> [dossier-sortie] [--dump base.sql]
//
// --dump : extraction MySQL complète d'une pharmacie IGS v1 (phpMyAdmin). Le catalogue est alors enrichi
//          avec les articles réels de la pharmacie (table article + prix de la table stock), leurs
//          codes-barres / CIP (table codebarre) et les codes produits des grossistes (codeSOD, codeUBI,
//          codeLBX, codeDUO -> colonnes code_fournisseur_<grossiste>). Les rubriques d'une pharmacie lui sont
//          propres : un article n'est classé dans un rayon de base que si le libellé correspond.
//
// Sortie (UTF-8, séparateur « ; », format du modèle d'import « GLOBAL_PRODUCTS ») :
//   catalogue-base.csv  : une ligne par article ; les articles CH (détail, idCH) sont fusionnés dans la
//                         boîte d'origine (vente au détail, unités par boîte, prix de détail) ;
//   rayons-base.csv     : code ; libellé ; ordre ;
//   rapport.txt         : anomalies à vérifier (prix, CH orphelins, doublons…).
//
// Les listes déroulantes de la v1 (forme, dosage, conditionnement) ont des identifiants propres à chaque
// pharmacie et des valeurs par défaut peu fiables : la forme, le dosage et le conditionnement sont donc
// d'abord lus dans la désignation, la liste v1 ne sert qu'en secours.
import fs from 'node:fs';
import path from 'node:path';
import { loadDump } from './mysql-dump.mjs';
import { fixRubric } from './rubric-fixes.mjs';

const argv = process.argv.slice(2);
const dumpAt = argv.indexOf('--dump');
const dumpPath = dumpAt >= 0 ? argv[dumpAt + 1] : null;
if (dumpAt >= 0) argv.splice(dumpAt, 2);
const [articlePath, rayonPath, outDir = 'out-v1'] = argv;
if (!articlePath || !rayonPath) {
  console.error('Usage : node convert-igs-v1-catalog.mjs <article.csv> <rayon.csv> [dossier-sortie]');
  process.exit(1);
}

// ------------------------------------------------------------------ lecture CSV
function parseCsv(text) {
  const rows = [];
  let row = [], field = '', inQuotes = false, quoted = false;
  const push = () => { row.push(quoted ? field : (field === '' ? null : field)); field = ''; quoted = false; };
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (inQuotes) {
      if (c === '"') { if (text[i + 1] === '"') { field += '"'; i++; } else inQuotes = false; } else field += c;
    } else if (c === '"') { inQuotes = true; quoted = true; }
    else if (c === ',') push();
    else if (c === '\n' || c === '\r') { if (c === '\r' && text[i + 1] === '\n') i++; push(); rows.push(row); row = []; }
    else field += c;
  }
  if (field !== '' || row.length) { push(); rows.push(row); }
  const all = rows.filter(r => r.length > 1);
  const head = all.shift().map(h => h.replace(/^﻿/, ''));
  return all.map(r => Object.fromEntries(head.map((h, i) => [h, r[i]])));
}

// Caractères windows-1252 des octets 0x80-0x9F (ex. « ‹ » = 0x8B).
const CP1252 = { 0x20ac: 0x80, 0x201a: 0x82, 0x0192: 0x83, 0x201e: 0x84, 0x2026: 0x85, 0x2020: 0x86, 0x2021: 0x87,
  0x02c6: 0x88, 0x2030: 0x89, 0x0160: 0x8a, 0x2039: 0x8b, 0x0152: 0x8c, 0x017d: 0x8e, 0x2018: 0x91, 0x2019: 0x92,
  0x201c: 0x93, 0x201d: 0x94, 0x2022: 0x95, 0x2013: 0x96, 0x2014: 0x97, 0x02dc: 0x98, 0x2122: 0x99, 0x0161: 0x9a,
  0x203a: 0x9b, 0x0153: 0x9c, 0x017e: 0x9e, 0x0178: 0x9f };
const toCp1252Bytes = s => Buffer.from([...s].map(ch => {
  const c = ch.codePointAt(0);
  return c <= 0xff ? c : (CP1252[c] ?? 0x3f);
}));

/** Répare le double encodage UTF-8 de la v1 (« Ã\u0083Â  » → « à », « Ã‹ » → « Ë »). */
function repair(s) {
  if (s == null) return null;
  let cur = s;
  for (let pass = 0; pass < 3 && /[ÃÂ]/.test(cur); pass++) {
    const next = toCp1252Bytes(cur).toString('utf8');
    if (next.includes('�')) break;
    cur = next;
  }
  return cur.replace(/[ \u0080-\u009f]/g, ' ').replace(/\s+/g, ' ').trim();
}

// Certains exports commencent par un caractère parasite (BOM, « @ ») avant le premier en-tête.
const readText = p => fs.readFileSync(p, 'utf8').replace(/^[^"\w]+/, '');
const articles = parseCsv(readText(articlePath));
const rayons = parseCsv(readText(rayonPath));

// ------------------------------------------------------------------ listes v1 (relevées sur la fiche article)
const LIST = s => Object.fromEntries(s.split('|').map(x => { const i = x.indexOf('='); return [x.slice(0, i), x.slice(i + 1)]; }));
const V1_FORME = LIST('18=ACCESSOIRE|75=AEROSOL|70=AMPOULE|1=AMPOULE BUVABLE|2=AMPOULE INJECTABLE|50=ARGILE VERTE|31=BAIN DE BOUCHE|80=BANDE|77=BANDELETTES|43=BAUME|61=BROSSE A DENT|13=CAPSULE|69=CEREALES|33=COLLYRE|19=COMPRIME|11=COMPRIME DISPERSIBLE|8=COMPRIME EFFERVESCENT|9=COMPRIME ENROBE|38=COMPRIME PELLICULE|10=COMPRIME SECABLE|53=COMPRIME VAGINAL|26=COMPRIME A CROQUER|25=COMPRIME A SUCER|40=COUCHE|34=CREME|24=FEUILLE|55=GEL|29=GEL BUCCAL|56=GEL LAVANT|27=GEL LUBRIFIANT|37=GEL MOUSSANT|62=GEL NETTOYANT|12=GELULE|41=GENOUILLERE|5=GOUTTES AURICULAIRES|3=GOUTTES BUVABLES|4=GOUTTES NASALES|71=HUILE EMOLLIENTE|72=HUILE NETTOYANTE|20=LAIT CORPOREL|35=LAIT CORPOREL|73=LAIT EMOLLIENT|51=LECTEUR|39=LINGETTE|46=LIPO LEVRE|79=LIQUIDE|36=LOTION|30=NEBULISEUR|15=OVULE|16=PANSEMENT|60=PARFUM STICK|22=PASTILLE|28=PASTILLE|42=PATE DENTIFRICE|7=PERFUSION|54=POMMADE DERMIQUE|67=POUDRE|52=RASOIR|21=SACHET|57=SAVON|74=SAVON DERMATOLOGIQUE|44=SAVON SURGRAS|32=SERUM PHYSIOLOGIQUE|48=SERVIETTE HYGIENIQUE|58=SHAMPOOING|6=SIROP|59=SOLUTION BUVABLE|17=SOLUTION EXTERNE|47=STICK LEVRE|45=SUCRE DIABETIQUE|14=SUPPOSITOIRE');
const V1_COND = LIST('74=100G|36=15ML|85=2,5ML|48=250ML|81=400G|66=40ML|76=500G|60=500ML|25=B/1|3=B/10|15=B/100|13=B/1000|17=B/12|51=B/120|62=B/1200|6=B/14|7=B/15|22=B/16|12=B/16|37=B/18|38=B/180|52=B/180|28=B/2|4=B/20|83=B/200|19=B/21|34=B/22|20=B/24|2=B/25|5=B/28|31=B/3|1=B/30|26=B/32|86=B/35|39=B/36|21=B/4|10=B/40|32=B/42|18=B/45|77=B/48|33=B/5|14=B/50|55=B/56|54=B/6|27=B/6|11=B/60|9=B/7|75=B/70|63=B/8|16=B/80|35=B/90|40=F/100ML|23=F/10ML|49=F/110ML|46=F/120ML|70=F/125ML|47=F/150ML|43=F/15ML|44=F/200ML|24=F/20ML|78=F/225ML|71=F/300ML|30=F/30ML|58=F/400ML|84=F/450ML|56=F/5ML|45=F/60ML|29=F/75ML|50=F/90ML|82=P/900G|79=T/100ML|73=T/100ML|69=T/10G|72=T/15G|53=T/20G|65=T/30G|87=T/50G|57=T/50ML|80=T/75ML|64=T/7G');
const TABLEAU = { 1: 'A', 2: 'B', 3: 'C', 4: 'ST' };

// Libellés v2 (accents) des formes.
const FORM_LABEL = {
  'COMPRIME': 'Comprimé', 'COMPRIME DISPERSIBLE': 'Comprimé dispersible', 'COMPRIME EFFERVESCENT': 'Comprimé effervescent',
  'COMPRIME ENROBE': 'Comprimé enrobé', 'COMPRIME PELLICULE': 'Comprimé pelliculé', 'COMPRIME SECABLE': 'Comprimé sécable',
  'COMPRIME VAGINAL': 'Comprimé vaginal', 'COMPRIME A CROQUER': 'Comprimé à croquer', 'COMPRIME A SUCER': 'Comprimé à sucer',
  'GELULE': 'Gélule', 'CAPSULE': 'Capsule', 'SIROP': 'Sirop', 'SUSPENSION BUVABLE': 'Suspension buvable',
  'SOLUTION BUVABLE': 'Solution buvable', 'SOLUTION EXTERNE': 'Solution externe', 'AMPOULE BUVABLE': 'Ampoule buvable',
  'AMPOULE INJECTABLE': 'Ampoule injectable', 'AMPOULE': 'Ampoule', 'PERFUSION': 'Perfusion', 'SUPPOSITOIRE': 'Suppositoire',
  'OVULE': 'Ovule', 'GOUTTES BUVABLES': 'Gouttes buvables', 'GOUTTES AURICULAIRES': 'Gouttes auriculaires',
  'GOUTTES NASALES': 'Gouttes nasales', 'COLLYRE': 'Collyre', 'POMMADE OPHTALMIQUE': 'Pommade ophtalmique',
  'CREME': 'Crème', 'POMMADE DERMIQUE': 'Pommade', 'POMMADE': 'Pommade', 'GEL': 'Gel', 'SACHET': 'Sachet',
  'POUDRE': 'Poudre', 'LOTION': 'Lotion', 'SHAMPOOING': 'Shampooing', 'SAVON': 'Savon', 'SPRAY': 'Spray',
  'AEROSOL': 'Aérosol', 'PANSEMENT': 'Pansement', 'LAIT CORPOREL': 'Lait', 'LINGETTE': 'Lingette', 'PASTILLE': 'Pastille',
  'BAIN DE BOUCHE': 'Bain de bouche', 'PATE DENTIFRICE': 'Pâte dentifrice', 'HUILE': 'Huile', 'BAUME': 'Baume',
  'SERUM PHYSIOLOGIQUE': 'Sérum physiologique', 'COUCHE': 'Couche', 'ACCESSOIRE': 'Accessoire', 'CEREALES': 'Céréales',
  'LAIT INFANTILE': 'Lait infantile', 'SERVIETTE HYGIENIQUE': 'Serviette hygiénique', 'SIROP / SUSPENSION': 'Sirop',
  'STYLO INJECTABLE': 'Stylo injectable', 'SERINGUE': 'Seringue', 'BANDE': 'Bande', 'SPRAY NASAL': 'Spray nasal',
  'SOLUTION OPHTALMIQUE': 'Collyre', 'EMULSION': 'Émulsion', 'MOUSSE': 'Mousse'
};

// Abréviations IGS v1 dans les désignations → forme (le premier motif trouvé l'emporte).
const FORM_PATTERNS = [
  [/\b(CP|CPR|COMP|COMPRIMES?)\s*(EFF|EFFER|EFFERV|EFFERVESCENTS?)\b/, 'COMPRIME EFFERVESCENT'],
  [/\b(CP|CPR|COMP|COMPRIMES?)\s*(DISP|DISPERS|DISPERSIBLES?|ORODISP)\b/, 'COMPRIME DISPERSIBLE'],
  [/\b(CP|CPR|COMP|COMPRIMES?)\s*(SECA|SEC|SECABLES?)\b/, 'COMPRIME SECABLE'],
  [/\b(CP|CPR|COMP|COMPRIMES?)\s*(PELL|PELLIC|PELLICULES?)\b/, 'COMPRIME PELLICULE'],
  [/\b(CP|CPR|COMP|COMPRIMES?)\s*(ENROB|ENR|ENROBES?)\b/, 'COMPRIME ENROBE'],
  [/\b(CP|CPR|COMP|COMPRIMES?)\s*(VAG|VAGINAL|VAGINAUX)\b/, 'COMPRIME VAGINAL'],
  [/\b(CP|CPR|COMP|COMPRIMES?)\s*(A\s*)?CROQUER\b/, 'COMPRIME A CROQUER'],
  [/\b(CP|CPR|COMP|COMPRIMES?)\s*(A\s*)?SUCER\b/, 'COMPRIME A SUCER'],
  [/\bAMP(OULE)?S?\s*(INJ|INJECTABLES?)\b|\bINJ(ECTABLE)?\b|\bSOL\s*INJ\b/, 'AMPOULE INJECTABLE'],
  [/\bAMP(OULE)?S?\s*BUV(ABLES?)?\b/, 'AMPOULE BUVABLE'],
  [/\bSTYLO\b/, 'STYLO INJECTABLE'],
  [/\b(GTTES?|GOUTTES?)\s*(AUR|AURC|AURIC|AURICULAIRES?)\b|\bAURICUL/, 'GOUTTES AURICULAIRES'],
  [/\b(GTTES?|GOUTTES?)\s*(NAS|NASALES?)\b/, 'GOUTTES NASALES'],
  [/\b(SPRAY|PULV)\s*NAS(AL)?\b/, 'SPRAY NASAL'],
  [/\b(GTTES?|GOUTTES?)\s*(BUV|BUVABLES?|ORALES?)?\b/, 'GOUTTES BUVABLES'],
  [/\bCOLL(Y|YRE|YRES)?\b|\bSOL\s*OPHT|\bOPHTALMIQUE/, 'COLLYRE'],
  [/\bPOM(M)?(ADE)?\s*OPHT/, 'POMMADE OPHTALMIQUE'],
  [/\b(CP|CPR|COMP|COMPRIMES?)\b/, 'COMPRIME'],
  [/\b(GLLE|GLLES|GEL(L)?ULES?|GELL)\b/, 'GELULE'],
  [/\bCAPS(ULES?)?\b/, 'CAPSULE'],
  [/\b(SP|SIR|SIROP)\b/, 'SIROP'],
  [/\bSUSP(ENSION)?\b/, 'SUSPENSION BUVABLE'],
  [/\bSOL(UTION)?\s*BUV(ABLE)?\b/, 'SOLUTION BUVABLE'],
  [/\bPERF(USION)?\b/, 'PERFUSION'],
  [/\bSUPP(O|OS|OSITOIRES?)?\b/, 'SUPPOSITOIRE'],
  [/\bOV(ULES?)?\b/, 'OVULE'],
  [/\bSACH(ETS?)?\b|\bSACHET/, 'SACHET'],
  [/\b(PDRE|POUDRE)\b/, 'POUDRE'],
  [/\b(CREME|CR)\b/, 'CREME'],
  [/\b(POM|PDE|POMMADE)\b/, 'POMMADE'],
  [/\bBAD\b|\bBAIN DE BOUCHE\b/, 'BAIN DE BOUCHE'],
  [/\bDENTIFRICE\b|\bPATE\b/, 'PATE DENTIFRICE'],
  [/\bGEL\b/, 'GEL'],
  [/\bLOTION\b/, 'LOTION'],
  [/\bSHAMP(OING|OOING)?\b/, 'SHAMPOOING'],
  [/\b(SAV|SAVON)\b/, 'SAVON'],
  [/\bAEROSOL\b/, 'AEROSOL'],
  [/\bSPRAY\b|\bBRUME\b/, 'SPRAY'],
  [/\b(PANST|PANSEMENTS?|COMPRESSES?)\b/, 'PANSEMENT'],
  [/\bBANDES?\b/, 'BANDE'],
  [/\bLING(ETTES?)?\b/, 'LINGETTE'],
  [/\bPAST(ILLES?)?\b/, 'PASTILLE'],
  [/\bHUILE\b/, 'HUILE'],
  [/\bBAUME\b/, 'BAUME'],
  [/\bCOUCHES?\b/, 'COUCHE'],
  [/\bSERINGUES?\b/, 'SERINGUE'],
  [/\bSERUM PHY/, 'SERUM PHYSIOLOGIQUE'],
  [/\bEMULSION\b/, 'EMULSION'],
  [/\bMOUSSE\b/, 'MOUSSE'],
  [/\bCEREALES?\b/, 'CEREALES'],
  [/\bLAIT\b/, 'LAIT CORPOREL'],
  [/\b(ACCESS|ACCESSOIRE)\b/, 'ACCESSOIRE']
];

const UNIT = '(?:MG|G|GR|ML|L|µG|UG|MCG|UI|U|%|MEQ|MMOL|CM|M)';
const NUM = '\\d+(?:[.,]\\d+)?';
const DOSAGE_RE = new RegExp(`(?<![\\w/])${NUM}\\s?${UNIT}(?:\\s?\\/\\s?${NUM}\\s?${UNIT}?)*(?![\\w])`, 'i');
const PACK_RE = /\b(B|BT|BTE|F|FL|T|TB|P|POT|SACH|S)\s?\/\s?(\d+(?:[.,]\d+)?)\s?(ML|G|GR|L|CM)?(?:\s?[*X]\s?(\d+))?/i;

function normalizeForm(label) {
  if (!label) return null;
  const k = label.toUpperCase().replace(/\s+/g, ' ').trim();
  if (k === 'NS' || k === 'NON SPECIFIE' || k === 'NON SPEFICIE') return null;
  if (FORM_LABEL[k]) return FORM_LABEL[k];
  return k.charAt(0) + k.slice(1).toLowerCase();
}

function formOf(designation, v1Id) {
  const d = ' ' + designation.normalize('NFD').replace(/[̀-ͯ]/g, '').toUpperCase().replace(/[()]/g, ' ') + ' ';
  for (const [re, key] of FORM_PATTERNS) if (re.test(d)) return { value: normalizeForm(key), source: 'designation' };
  const fromList = normalizeForm(V1_FORME[v1Id]);
  return { value: fromList, source: fromList ? 'liste' : null };
}

function dosageOf(designation) {
  // On retire d'abord le conditionnement (F/100ML, T/30G) pour ne pas le prendre pour un dosage.
  const d = designation.replace(new RegExp(PACK_RE.source, 'gi'), ' ');
  const m = d.match(DOSAGE_RE);
  if (!m) return null;
  return m[0].toUpperCase().replace(/\s+/g, ' ').replace(/\s?\/\s?/g, '/').replace(/(\d)\s(?=[A-Zµ%])/g, '$1 ').trim()
    .replace(/(\d)([A-Zµ%])/g, '$1 $2').replace(/ \/ /g, '/');
}

function packagingOf(designation, v1Id) {
  const m = designation.match(PACK_RE);
  if (m) {
    const kind = m[1].toUpperCase();
    const prefix = { BT: 'B', BTE: 'B', FL: 'F', TB: 'T', POT: 'POT', SACH: 'SACH', S: 'SACH' }[kind] || kind;
    const qty = m[2].replace(',', '.');
    const unit = (m[3] || '').toUpperCase().replace('GR', 'G');
    return { value: `${prefix}/${m[2]}${unit}${m[4] ? '*' + m[4] : ''}`, count: unit ? null : Math.round(Number(qty) * (m[4] ? Number(m[4]) : 1)) };
  }
  const fromList = V1_COND[v1Id];
  // La liste v1 n'est retenue que si elle figure dans la désignation (beaucoup de valeurs par défaut).
  if (fromList && designation.toUpperCase().replace(/\s/g, '').includes(fromList.replace(/\s/g, ''))) {
    return { value: fromList, count: null };
  }
  return { value: null, count: null };
}

// ------------------------------------------------------------------ rayons
const rayonById = new Map();
const rayonRows = rayons.map((r, i) => {
  const code = (r.codeRubrique || `R${r.rubriqueID}`).trim().toUpperCase();
  const label = repair(r.libelleRubrique);
  rayonById.set(r.rubriqueID, code);
  return { code, label, order: i + 1 };
});

// ------------------------------------------------------------------ articles
const report = [];
const byId = new Map(articles.map(a => [a.articleID, a]));
const chByParent = new Map();
const orphanCh = [];
for (const a of articles) {
  if (a.idCH && a.idCH !== '0') {
    if (byId.has(a.idCH)) {
      const list = chByParent.get(a.idCH) || [];
      list.push(a);
      chByParent.set(a.idCH, list);
    } else {
      orphanCh.push(a);
    }
  }
}

const out = [];
const seen = new Map();
let formFromDesignation = 0, formFromList = 0, noForm = 0, noDosage = 0, noPack = 0;

/** Clé de rapprochement des désignations (majuscules, sans accents ni ponctuation). */
const nameKey = (s) => (s ?? '').normalize('NFD').replace(/[̀-ͯ]/g, '').toUpperCase()
  .replace(/[^A-Z0-9]+/g, ' ').trim();

/** Famille de produit (table « categorie » de la v1). */
const FAMILY = { 1: 'MEDICAMENT', 2: 'PARAPHARMACIE', 3: 'PANSEMENT', 4: 'ACCESSOIRE', 5: 'ORTHOPEDIE',
  6: 'DENTAIRE', 7: 'VETERINAIRE', 8: 'NUTRITION', 9: 'EDULCORANT' };

/** Ligne du catalogue de référence pour un article v1 (forme, dosage, conditionnement, détail CH). */
function buildRow(a, v1Rubric, ch) {
  const designation = repair(a.designation);
  // Rubriques 11/12 et 14/15 inversées dans l'export v1 : corrigées d'après le nom (voir rubric-fixes.mjs)
  const rubric = v1Rubric ? fixRubric(designation, v1Rubric) : v1Rubric;
  const form = formOf(designation, a.forme);
  if (form.source === 'designation') formFromDesignation++; else if (form.source === 'liste') formFromList++; else noForm++;
  let dosage = dosageOf(designation);
  const pack = packagingOf(designation, a.conditionement);
  // « SP 80ML » : un simple volume est un conditionnement (flacon), pas un dosage.
  if (!pack.value && dosage && /^\d+(?:[.,]\d+)? ML$/.test(dosage)) {
    pack.value = 'F/' + dosage.replace(' ', '');
    dosage = null;
  }
  if (!dosage) noDosage++;
  if (!pack.value) noPack++;

  const ppu = Number(a.ppuDefaut || 0);
  const pcu = Number(a.pcuDefaut || 0);
  if (ppu <= 0) report.push(`Prix de vente absent : « ${designation} » (v1 #${a.articleID})`);
  else if (pcu > ppu) report.push(`Prix d'achat (${pcu}) supérieur au prix de vente (${ppu}) : « ${designation} » (v1 #${a.articleID})`);

  let unitsPerBox = '', retailLabel = '', retailPrice = '';
  if (ch && ch.length) {
    const c = ch[0];
    const units = Number(c.qteCH || 0);
    if (units > 1) {
      unitsPerBox = String(units);
      retailPrice = Number(c.ppuDefaut || 0) > 0 ? String(Number(c.ppuDefaut)) : '';
      retailLabel = pack.count && pack.count !== units ? 'plaquette' : 'unité';
    } else {
      report.push(`Article CH sans quantité par boîte : « ${repair(c.designation)} » (v1 #${c.articleID})`);
    }
    if (ch.length > 1) report.push(`Plusieurs articles CH pour « ${designation} » : seul le premier est repris`);
  }

  return {
    designation,
    dosage: dosage || '',
    forme: form.value || '',
    conditionnement: pack.value || '',
    unites_par_boite: unitsPerBox,
    unite_detail: retailLabel,
    tableau: TABLEAU[a.tableau] || '',
    rubrique: rubric || '',
    categorie: rubric || '',
    prix_public: ppu > 0 ? String(ppu) : '',
    prix_public_detail: retailPrice,
    prix_achat: pcu > 0 ? String(pcu) : '',
    tva: a.tva === '1' ? 'oui' : 'non',
    liste_sociale: a.ls === '1' ? 'oui' : 'non',
    famille_produit: FAMILY[a.categorie] || '',
    ean: [],
    cip: [],
    code_fournisseur_sodipharm: [],
    code_fournisseur_ubipharm: [],
    code_fournisseur_laborex: [],
    code_fournisseur_duopharm: [],
    ref_v1: a.articleID
  };
}

/** Code scanné : EAN / CIP13 (8 à 14 chiffres) ou CIP7 (7 chiffres). */
function addScanCode(row, code) {
  const c = (code ?? '').trim();
  if (/^\d{8,14}$/.test(c)) row.ean.push(c);
  else if (/^\d{7}$/.test(c)) row.cip.push(c);
}

for (const a of articles) {
  if (a.idCH && a.idCH !== '0' && byId.has(a.idCH)) continue; // fusionné dans la boîte
  const designation = repair(a.designation);
  if (!designation) continue;
  const key = nameKey(designation);
  if (seen.has(key)) {
    report.push(`Doublon de désignation ignoré : « ${designation} » (v1 #${a.articleID}, déjà vu #${seen.get(key).ref_v1})`);
    continue;
  }
  const rubric = rayonById.get(a.rayon) || null;
  if (!rubric) report.push(`Rayon v1 inconnu (${a.rayon}) : « ${designation} »`);
  const row = buildRow(a, rubric, chByParent.get(a.articleID));
  addScanCode(row, a.codeUniverselle);
  seen.set(key, row);
  out.push(row);
}
for (const c of orphanCh) {
  report.push(`Article CH dont la boîte n'existe plus (repris tel quel) : « ${repair(c.designation)} » (v1 #${c.articleID}, boîte #${c.idCH})`);
}

// ------------------------------------------------------------------ enrichissement par le dump d'une pharmacie
const dumpStats = { articles: 0, added: 0, enriched: 0, codes: 0, supplierCodes: 0, sharedCodes: 0 };
if (dumpPath) {
  const db = loadDump(dumpPath, ['article', 'article1', 'stock', 'codebarre', 'fournisseur', 'rubrique']);
  const SUPPLIERS = { SOD: 'sodipharm', UBI: 'ubipharm', LBX: 'laborex', DUO: 'duopharm' };
  const supplierById = new Map(db.fournisseur.map((f) => [f.fournisseurID, SUPPLIERS[(f.code ?? '').trim().toUpperCase()]]));
  // Rubriques propres à la pharmacie : rattachées à un rayon de base de même libellé
  const baseRayonByLabel = new Map(rayonRows.map((r) => [nameKey(r.label), r.code]));
  const rubricOf = new Map(db.rubrique.map((r) => [r.rubriqueID, baseRayonByLabel.get(nameKey(repair(r.libelleRubrique))) ?? null]));
  const stockBy = new Map(db.stock.map((s) => [s.idarticle, s]));
  const dumpArticles = db.article.map((a) => ({
    articleID: a.articleID, designation: a.nom, tva: a.tva, rayon: a.rubrique, tableau: a.tableau, forme: a.forme,
    ls: a.ls, categorie: a.categorie, conditionement: a.conditionement, idCH: a.idCH, qteCH: a.qteCH,
    ppuDefaut: stockBy.get(a.articleID)?.ppuDefaut, pcuDefaut: stockBy.get(a.articleID)?.pcuDefaut,
    codeArticle: a.codeArticle, codeSOD: a.codeSOD, codeUBI: a.codeUBI, codeLBX: a.codeLBX, codeDUO: a.codeDUO
  }));
  const dumpById = new Map(dumpArticles.map((a) => [a.articleID, a]));
  const dumpCh = new Map();
  for (const a of dumpArticles) {
    if (a.idCH && a.idCH !== '0' && dumpById.has(a.idCH)) {
      (dumpCh.get(a.idCH) ?? dumpCh.set(a.idCH, []).get(a.idCH)).push(a);
    }
  }
  // Ligne du catalogue pour chaque article de la pharmacie (créée si absente du catalogue de base)
  const rowByDumpId = new Map();
  for (const a of dumpArticles) {
    if (a.idCH && a.idCH !== '0' && dumpById.has(a.idCH)) continue;
    const designation = repair(a.designation);
    if (!designation) continue;
    dumpStats.articles++;
    const key = nameKey(designation);
    let row = seen.get(key);
    if (row) {
      dumpStats.enriched++;
      if (!row.famille_produit) row.famille_produit = FAMILY[a.categorie] || '';
    } else {
      row = buildRow(a, rubricOf.get(a.rayon) ?? null, dumpCh.get(a.articleID));
      seen.set(key, row);
      out.push(row);
      dumpStats.added++;
    }
    rowByDumpId.set(a.articleID, row);
    for (const [col, sup] of [['codeSOD', 'sodipharm'], ['codeUBI', 'ubipharm'], ['codeLBX', 'laborex'], ['codeDUO', 'duopharm']]) {
      const c = (a[col] ?? '').trim();
      if (c && c !== '0') row['code_fournisseur_' + sup].push(c);
    }
    addScanCode(row, a.codeArticle);
  }
  // Table codebarre : code de l'article chez un fournisseur (souvent le CIP imprimé sur la boîte)
  const a1ById = new Map(db.article1.map((a) => [a.articleID, a]));
  for (const cb of db.codebarre) {
    let row = rowByDumpId.get(cb.idarticle);
    if (!row && a1ById.has(cb.idarticle)) row = seen.get(nameKey(repair(a1ById.get(cb.idarticle).nom)));
    if (!row) continue;
    const code = (cb.codebarre ?? '').trim();
    if (!code || code === '0') continue;
    addScanCode(row, code);
    const sup = supplierById.get(cb.idfournisseur);
    if (sup) row['code_fournisseur_' + sup].push(code);
  }
  // Un code ne peut désigner qu'un article (par type) : le premier le garde, les autres sont signalés
  const owner = new Map();
  for (const row of out) {
    for (const col of ['ean', 'cip', 'code_fournisseur_sodipharm', 'code_fournisseur_ubipharm', 'code_fournisseur_laborex',
      'code_fournisseur_duopharm']) {
      // Codes fournisseur : uniques par grossiste (un même CIP peut être commun à deux grossistes)
      const type = col;
      row[col] = [...new Set(row[col])].filter((c) => {
        const k = type + ':' + c;
        if (owner.has(k) && owner.get(k) !== row) {
          dumpStats.sharedCodes++;
          report.push(`Code ${c} partagé : gardé sur « ${owner.get(k).designation} », retiré de « ${row.designation} »`);
          return false;
        }
        owner.set(k, row);
        return true;
      });
    }
  }
}
for (const row of out) {
  dumpStats.codes += row.ean.length + row.cip.length;
  dumpStats.supplierCodes += row.code_fournisseur_sodipharm.length + row.code_fournisseur_ubipharm.length
    + row.code_fournisseur_laborex.length + row.code_fournisseur_duopharm.length;
  for (const k of Object.keys(row)) if (Array.isArray(row[k])) row[k] = row[k].join('|');
}

// ------------------------------------------------------------------ écriture
fs.mkdirSync(outDir, { recursive: true });
const esc = v => {
  const s = v == null ? '' : String(v);
  return /[";\n\r]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s;
};
const cols = Object.keys(out[0]);
fs.writeFileSync(path.join(outDir, 'catalogue-base.csv'),
  [cols.join(';'), ...out.map(r => cols.map(c => esc(r[c])).join(';'))].join('\n') + '\n', 'utf8');
fs.writeFileSync(path.join(outDir, 'rayons-base.csv'),
  ['code;libelle;ordre', ...rayonRows.map(r => [r.code, esc(r.label), r.order].join(';'))].join('\n') + '\n', 'utf8');

const chMerged = [...chByParent.values()].reduce((n, l) => n + l.length, 0);
const summary = [
  `Articles v1 lus           : ${articles.length}`,
  `Articles CH fusionnés     : ${chMerged} (dans ${chByParent.size} boîtes)`,
  `Articles CH orphelins     : ${orphanCh.length}`,
  `Fiches de référence       : ${out.length}`,
  `Forme lue dans le libellé : ${formFromDesignation} ; depuis la liste v1 : ${formFromList} ; inconnue : ${noForm}`,
  `Dosage non trouvé         : ${noDosage}`,
  `Conditionnement non trouvé: ${noPack}`,
  `Rayons                    : ${rayonRows.length}`,
  ...(dumpPath ? [`Dump : articles pharmacie  : ${dumpStats.articles} (ajoutés ${dumpStats.added}, enrichis ${dumpStats.enriched})`] : []),
  `Codes-barres / CIP        : ${dumpStats.codes} ; codes grossistes : ${dumpStats.supplierCodes} ; codes partagés retirés : ${dumpStats.sharedCodes}`,
  `Anomalies                 : ${report.length}`
];
fs.writeFileSync(path.join(outDir, 'rapport.txt'), summary.join('\n') + '\n\n' + report.join('\n') + '\n', 'utf8');
console.log(summary.join('\n'));
console.log(`\nFichiers écrits dans ${outDir}`);
