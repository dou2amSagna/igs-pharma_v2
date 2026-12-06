// Lecture d'un dump phpMyAdmin / mysqldump (instructions INSERT INTO `table` (colonnes) VALUES (...),(...);).
// Les valeurs sont renvoyées en texte (NULL -> null), sans interprétation des types.
import fs from 'node:fs';

const BS = String.fromCharCode(92);
const UNESCAPE = { n: '\n', r: '\r', t: '\t', 0: '\0', Z: '\x1a' };

/** Découpe la partie VALUES en lignes (tableaux de chaînes). */
function parseValues(values) {
  const rows = [];
  let row = null, cur = '', inStr = false, depth = 0, quoted = false;
  const push = () => { row.push(quoted ? cur : (cur.trim().toUpperCase() === 'NULL' ? null : cur.trim())); cur = ''; quoted = false; };
  for (let i = 0; i < values.length; i++) {
    const ch = values[i];
    if (inStr) {
      if (ch === BS) { const n = values[++i]; cur += UNESCAPE[n] ?? n; continue; }
      if (ch === "'") { if (values[i + 1] === "'") { cur += "'"; i++; continue; } inStr = false; continue; }
      cur += ch;
      continue;
    }
    if (ch === "'") { if (!quoted) cur = ''; inStr = true; quoted = true; continue; }
    if (ch === '(') { if (depth === 0) { row = []; cur = ''; quoted = false; } depth++; continue; }
    if (ch === ')') { depth--; if (depth === 0) { push(); rows.push(row); } continue; }
    if (ch === ',' && depth === 1) { push(); continue; }
    if (depth >= 1) cur += ch;
  }
  return rows;
}

/** Charge un dump : { table: [ {colonne: valeur} ] } pour les tables demandées (toutes si vide). */
export function loadDump(file, tables = []) {
  const sql = fs.readFileSync(file, 'utf8');
  const wanted = new Set(tables);
  const out = {};
  const marker = 'INSERT INTO `';
  let pos = 0;
  while ((pos = sql.indexOf(marker, pos)) >= 0) {
    const nameEnd = sql.indexOf('`', pos + marker.length);
    const table = sql.slice(pos + marker.length, nameEnd);
    const open = sql.indexOf('(', nameEnd);
    const close = sql.indexOf(')', open);
    const start = sql.indexOf('VALUES', close) + 6;
    const end = sql.indexOf(';\n', start);
    if (!wanted.size || wanted.has(table)) {
      const cols = sql.slice(open + 1, close).split(',').map((c) => c.trim().replace(/`/g, ''));
      const list = (out[table] ??= []);
      for (const r of parseValues(sql.slice(start, end))) {
        list.push(Object.fromEntries(cols.map((c, i) => [c, r[i]])));
      }
    }
    pos = end;
  }
  for (const t of wanted) out[t] ??= [];
  return out;
}
