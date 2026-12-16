// Lecture des fichiers exportés d'un ancien logiciel (assistant de migration) : feuille Excel au choix,
// ligne des intitulés détectée (les exports ont souvent un titre au-dessus), encodage des CSV
// (UTF-8 ou Windows / Latin-1 des vieux logiciels), séparateur ; , ou tabulation.
import { todayStr } from './format.js';
import { isSignatureRow } from './brand.js';

const lib = () => import('xlsx');
const isText = (n) => /\.(csv|tsv|txt)$/i.test(n);

/** Décode un CSV : UTF-8 si possible, sinon Windows-1252 (accents des logiciels Windows). */
export function decodeText(buf, encoding = 'auto') {
  if (encoding !== 'auto') return { text: new TextDecoder(encoding).decode(buf), encoding };
  try { return { text: new TextDecoder('utf-8', { fatal: true }).decode(buf).replace(/^﻿/, ''), encoding: 'utf-8' }; } catch (e) { return { text: new TextDecoder('windows-1252').decode(buf), encoding: 'windows-1252' }; }
}
const sepOf = (text) => { const l = text.split(/\r?\n/).slice(0, 10).join('\n'); const c = { ';': (l.match(/;/g) || []).length, '\t': (l.match(/\t/g) || []).length, ',': (l.match(/,/g) || []).length }; return Object.entries(c).sort((a, b) => b[1] - a[1])[0][0]; };

/** Ligne des intitulés : la première ligne (parmi les 15 premières) qui a le plus de cellules de texte non numériques. */
export function guessHeaderRow(aoa) {
  let best = 0, score = -1;
  aoa.slice(0, 15).forEach((r, i) => {
    const cells = r.filter((c) => String(c ?? '').trim() !== '');
    const txt = cells.filter((c) => typeof c === 'string' && !/^[\d\s.,/:-]+$/.test(c)).length;
    const sc = txt * 10 + cells.length - i * 0.1;
    if (cells.length >= 2 && txt >= 2 && sc > score) { score = sc; best = i; }
  });
  return best;
}

/**
 * Lit le fichier. o = { sheet, headerRow, encoding } (facultatifs).
 * Renvoie { sheets, sheet, encoding, isText, raw (15 premières lignes brutes), headerRow, headers, rows }.
 */
export async function readTable(file, o = {}) {
  const XLSX = await lib();
  const buf = await file.arrayBuffer();
  let wb, encoding = '';
  if (isText(file.name)) {
    const d = decodeText(buf, o.encoding || 'auto'); encoding = d.encoding;
    // raw : les valeurs restent du texte (dates JJ/MM/AAAA et nombres « 1 300,50 » lus par le serveur, jamais à l'américaine)
    wb = XLSX.read(d.text, { type: 'string', FS: sepOf(d.text), raw: true, cellDates: false });
  } else wb = XLSX.read(buf, { type: 'array', cellDates: true });
  const sheets = wb.SheetNames;
  const sheet = sheets.includes(o.sheet) ? o.sheet : sheets.find((n) => { const ref = wb.Sheets[n]['!ref']; return ref && ref !== 'A1'; }) || sheets[0];
  const aoa = XLSX.utils.sheet_to_json(wb.Sheets[sheet], { header: 1, defval: '', raw: true, blankrows: false })
    .map((r) => r.map((c) => (c instanceof Date ? todayStr(c) + (c.getHours() || c.getMinutes() ? ` ${String(c.getHours()).padStart(2, '0')}:${String(c.getMinutes()).padStart(2, '0')}` : '') : c)));
  const headerRow = Number.isInteger(o.headerRow) && o.headerRow >= 0 && o.headerRow < aoa.length ? o.headerRow : guessHeaderRow(aoa);
  const seen = {};
  const headers = (aoa[headerRow] || []).map((h, i) => { let n = String(h ?? '').trim() || `Colonne ${i + 1}`; if (seen[n]) n = `${n} (${++seen[n]})`; else seen[n] = 1; return n; });
  const rows = aoa.slice(headerRow + 1)
    .filter((r) => r.some((c) => String(c ?? '').trim() !== '') && !isSignatureRow(r))
    .map((r) => Object.fromEntries(headers.map((h, i) => [h, typeof r[i] === 'string' ? r[i].trim() : r[i] ?? ''])));
  return { sheets, sheet, encoding, isText: isText(file.name), raw: aoa.slice(0, 15), headerRow, headers, rows };
}
