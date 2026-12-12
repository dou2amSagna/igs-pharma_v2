#!/usr/bin/env node
// Convertit l'export CSV des articles d'une pharmacie IGS v1 (une ligne par article, stock et prix compris) en
// extraction MySQL minimale (tables article et stock), lisible par la reprise IGS v1 de la console
// (scripts/v1/migrate-igs-v1.mjs). Utile quand la pharmacie ne fournit pas l'extraction phpMyAdmin complète.
//
//   node scripts/v1/csv-articles-to-dump.mjs <articles.csv> <sortie.sql>
//
// Colonnes reconnues (séparateur « ; », Windows-1252 ou UTF-8) : nom (obligatoire), codeArticle, codeSOD, codeUBI,
// codeLBX, codeDUO, raccourcis, pcuDefaut, ppuDefaut, qteTot, min, max.
// - Chaque article reçoit le numéro de sa ligne (articleID) : la reprise est rejouable sans doublon tant que le
//   même fichier est utilisé (staging puis production).
// - codeArticle : code-barres ; les chaînes GS1 DataMatrix (01 + GTIN-14…) sont ramenées à l'EAN-13.
// - codeSOD / UBI / LBX / DUO : codes article des grossistes, transmis tels quels (le serveur les range).
// - Sans tableau, liste sociale ni TVA dans l'export : la reprise les prend dans la fiche du référentiel liée.
// Rien n'est envoyé : le fichier produit reste sur le poste (données réelles, jamais dans Git).
import fs from 'node:fs';

const [input, output] = process.argv.slice(2);
if (!input || !output) {
  console.error('Usage : node csv-articles-to-dump.mjs <articles.csv> <sortie.sql>');
  process.exit(1);
}

const bytes = fs.readFileSync(input);
let text;
try {
  text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
} catch {
  text = new TextDecoder('windows-1252').decode(bytes);
}
text = text.replace(/^\uFEFF/, '');

function parseLine(line) {
  const out = [];
  let f = '', q = false;
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (q) {
      if (c === '"') {
        if (line[i + 1] === '"') { f += '"'; i++; } else q = false;
      } else f += c;
    } else if (c === '"') q = true;
    else if (c === ';') { out.push(f); f = ''; }
    else f += c;
  }
  out.push(f);
  return out;
}

const lines = text.split(/\r?\n/).filter((l) => l.trim());
const head = parseLine(lines[0]).map((h) => h.trim());
const col = Object.fromEntries(head.map((h, i) => [h.toLowerCase(), i]));
if (col.nom === undefined) {
  console.error('Colonne « nom » absente : en-tête lu = ' + head.join(' | '));
  process.exit(1);
}
// Seuils de commande : seulement s'ils sont dans l'export (sinon un rejeu garderait ceux saisis dans IGS)
const thresholds = col.min !== undefined && col.max !== undefined;
const get = (r, name) => (col[name.toLowerCase()] === undefined ? '' : String(r[col[name.toLowerCase()]] ?? '').trim());
const num = (v) => {
  const n = Number(String(v || '').replace(/\s/g, '').replace(',', '.'));
  return Number.isFinite(n) ? Math.round(n) : 0;
};

/** Code-barres scannable (7 à 14 chiffres) ; une chaîne GS1 est ramenée à son GTIN. */
function barcode(raw) {
  const s = raw.replace(/\s/g, '').replace(/^\(01\)/, '01');
  if (/^\d{7,14}$/.test(s) && !/^0+$/.test(s)) return { code: s };
  const junk = s.match(/^(\d{13})[<&]/); // EAN suivi de restes HTML collés à l'export
  if (junk) return { code: junk[1], gs1: true };
  const twice = s.match(/^(\d{8,14})\1$/); // code scanné deux fois
  if (twice) return { code: twice[1], gs1: true };
  let gtin = s.match(/^01(\d{14})/)?.[1];
  if (!gtin) {
    const m = s.match(/^(\d{13})01(\d{14})/);
    if (m && m[2].endsWith(m[1])) gtin = m[2];
  }
  if (gtin) return { code: gtin.startsWith('0') ? gtin.slice(1) : gtin, gs1: true };
  return s ? { rejected: s } : {};
}

// Textes doublement encodés d'IGS v1 (« Ã© » pour « é ») : l'espace insécable de « Ã  » (à) ou « Â  » a souvent été
// perdu à l'export, ce qui empêche la réparation d'ensemble faite par le serveur : ces restes sont corrigés ici d'abord.
const CP1252 = { 0x20ac: 0x80, 0x201a: 0x82, 0x192: 0x83, 0x201e: 0x84, 0x2026: 0x85, 0x2020: 0x86, 0x2021: 0x87, 0x2c6: 0x88,
  0x2030: 0x89, 0x160: 0x8a, 0x2039: 0x8b, 0x152: 0x8c, 0x17d: 0x8e, 0x2018: 0x91, 0x2019: 0x92, 0x201c: 0x93, 0x201d: 0x94,
  0x2022: 0x95, 0x2013: 0x96, 0x2014: 0x97, 0x2dc: 0x98, 0x2122: 0x99, 0x161: 0x9a, 0x203a: 0x9b, 0x153: 0x9c, 0x17e: 0x9e, 0x178: 0x9f };
function repairText(s) {
  const nbsp = String.fromCharCode(0xa0);
  let cur = s.replace(/Ã[\s\xa0]/g, 'à ').replace(/Â([\s\xa0]|$)/g, ' ').split(nbsp).join(' ');
  for (let pass = 0; pass < 3 && /[ÃÂ]/.test(cur); pass++) {
    const bytes = [...cur].map((ch) => { const cp = ch.codePointAt(0); return CP1252[cp] ?? (cp < 256 ? cp : -1); });
    if (bytes.includes(-1)) break;
    try {
      cur = new TextDecoder('utf-8', { fatal: true }).decode(Uint8Array.from(bytes));
    } catch {
      break;
    }
  }
  return cur.replace(/[\x80-\x9f\xa0]/g, ' ').replace(/\s+/g, ' ').trim();
}

const sql = (v) => (v === null || v === undefined || v === '' ? "''" : "'" + String(v).replace(/\\/g, '\\\\').replace(/'/g, "\\'") + "'");
const articles = [], stock = [];
const report = { articles: 0, sansNom: 0, repares: [], gs1: 0, codesRejetes: [], enStock: 0, boites: 0, stockNegatif: 0, sansPrixVente: 0, valeurAchat: 0 };
lines.slice(1).forEach((line, i) => {
  const r = parseLine(line);
  const raw = get(r, 'nom');
  const name = repairText(raw);
  if (!name) { report.sansNom++; return; }
  if (name !== raw.replace(/\s+/g, ' ').trim()) report.repares.push(`${raw.trim()} → ${name}`);
  const id = i + 1;
  const bc = barcode(get(r, 'codeArticle'));
  if (bc.gs1) report.gs1++;
  if (bc.rejected) report.codesRejetes.push(`${name} : ${bc.rejected}`);
  const qty = num(get(r, 'qteTot')), pcu = num(get(r, 'pcuDefaut')), ppu = num(get(r, 'ppuDefaut'));
  report.articles++;
  if (qty > 0) { report.enStock++; report.boites += qty; report.valeurAchat += qty * pcu; }
  if (qty < 0) report.stockNegatif++;
  if (ppu <= 0) report.sansPrixVente++;
  articles.push(`(${id}, ${sql(name)}, 0, ${sql(bc.code)}, ${sql(get(r, 'codeSOD'))}, ${sql(get(r, 'codeUBI'))}, `
    + `${sql(get(r, 'codeLBX'))}, ${sql(get(r, 'codeDUO'))}, ${sql(get(r, 'raccourcis'))})`);
  stock.push(`(${id}, ${qty}, ${pcu}, ${ppu}` + (thresholds ? `, ${Math.max(0, num(get(r, 'min')))}, ${Math.max(0, num(get(r, 'max')))}` : '') + ')');
});

const chunks = (rows, headSql) => {
  const out = [];
  for (let i = 0; i < rows.length; i += 500) out.push(headSql + ' VALUES\n' + rows.slice(i, i + 500).join(',\n') + ';\n');
  return out.join('\n');
};
fs.writeFileSync(output, [
  `-- Converti depuis ${input.split(/[\\/]/).pop()} le ${new Date().toISOString().slice(0, 10)} (scripts/v1/csv-articles-to-dump.mjs)`,
  chunks(articles, 'INSERT INTO `article` (`articleID`, `nom`, `idCH`, `codeArticle`, `codeSOD`, `codeUBI`, `codeLBX`, `codeDUO`, `raccourcis`)'),
  chunks(stock, 'INSERT INTO `stock` (`idarticle`, `qteTot`, `pcuDefaut`, `ppuDefaut`' + (thresholds ? ', `min`, `max`' : '') + ')'),
].join('\n'), 'utf8');

console.log(`${report.articles} article(s) écrits dans ${output}`);
console.log(`  en stock : ${report.enStock} article(s), ${report.boites} boîte(s), valeur d'achat ${report.valeurAchat.toLocaleString('fr-FR')}`);
console.log(`  stock négatif (repris à 0) : ${report.stockNegatif} · sans prix de vente : ${report.sansPrixVente} · lignes sans nom : ${report.sansNom}`);
console.log(`  codes GS1 ou doublés ramenés à l'EAN : ${report.gs1} · codes-barres illisibles ignorés : ${report.codesRejetes.length}`);
report.codesRejetes.slice(0, 15).forEach((c) => console.log('    - ' + c));
console.log(`  désignations réparées (accents mal encodés) : ${report.repares.length}`);
report.repares.slice(0, 8).forEach((c) => console.log('    - ' + c));
