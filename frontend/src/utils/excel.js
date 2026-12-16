// Excel via SheetJS, chargé à la demande pour alléger le premier affichage.
import { todayStr } from './format.js';
import { SIGNATURE, isSignatureRow } from './brand.js';

const lib = () => import('xlsx');

// Signature IGS Pharma sous les données exportées (pas sur les modèles d'import vides) ; ignorée à la réimportation.
const signed = (rows) => (rows.length ? [...rows, [], [SIGNATURE]] : rows);

export async function exportRows(name, headers, rows, sheet = 'Données') {
  const XLSX = await lib();
  const ws = XLSX.utils.aoa_to_sheet([headers, ...signed(rows)]);
  const wb = XLSX.utils.book_new();
  wb.Props = { Title: String(name || '').replace(/_/g, ' '), Author: 'IGS Pharma', Company: 'IGS Pharma · igs-pharma.tech', CreatedDate: new Date() };
  XLSX.utils.book_append_sheet(wb, ws, sheet);
  XLSX.writeFile(wb, `${name}_${todayStr()}.xlsx`);
}

/** CSV lisible par Excel en français : séparateur « ; », UTF-8 avec BOM, décimales avec une virgule. */
export function exportCsv(name, headers, rows) {
  const cell = (v) => {
    if (v === null || v === undefined) return '';
    let s = typeof v === 'number' ? String(v).replace('.', ',') : String(v);
    if (/[";\n\r]/.test(s)) s = '"' + s.replace(/"/g, '""') + '"';
    return s;
  };
  const text = '﻿' + [headers, ...signed(rows)].map((r) => r.map(cell).join(';')).join('\r\n');
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([text], { type: 'text/csv;charset=utf-8' }));
  a.download = `${name}_${todayStr()}.csv`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}

export async function exportObjects(fileName, headers, objects) {
  return exportRows(fileName, headers, objects.map((o) => headers.map((h) => o[h] ?? '')));
}

export async function readFirstSheet(file) {
  const XLSX = await lib();
  const wb = XLSX.read(await file.arrayBuffer(), { type: 'array', cellDates: true });
  const rows = XLSX.utils.sheet_to_json(wb.Sheets[wb.SheetNames[0]], { defval: '', raw: true });
  // ligne de signature d'un export IGS (et lignes vides de fin) : pas une donnée
  while (rows.length && (isSignatureRow(rows[rows.length - 1]) || Object.values(rows[rows.length - 1]).every((v) => String(v ?? '').trim() === ''))) rows.pop();
  // les dates Excel deviennent AAAA-MM-JJ (format attendu par l'API)
  return rows.map((r) => {
    const o = {};
    Object.keys(r).forEach((k) => { o[k] = r[k] instanceof Date ? todayStr(r[k]) : r[k]; });
    return o;
  });
}
