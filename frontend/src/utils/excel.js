// Excel via SheetJS, chargé à la demande pour alléger le premier affichage.
import { todayStr } from './format.js';

const lib = () => import('xlsx');

export async function exportRows(name, headers, rows, sheet = 'Données') {
  const XLSX = await lib();
  const ws = XLSX.utils.aoa_to_sheet([headers, ...rows]);
  const wb = XLSX.utils.book_new();
  XLSX.utils.book_append_sheet(wb, ws, sheet);
  XLSX.writeFile(wb, `${name}_${todayStr()}.xlsx`);
}

export async function exportObjects(fileName, headers, objects) {
  return exportRows(fileName, headers, objects.map((o) => headers.map((h) => o[h] ?? '')));
}

export async function readFirstSheet(file) {
  const XLSX = await lib();
  const wb = XLSX.read(await file.arrayBuffer(), { type: 'array', cellDates: true });
  const rows = XLSX.utils.sheet_to_json(wb.Sheets[wb.SheetNames[0]], { defval: '', raw: true });
  // les dates Excel deviennent AAAA-MM-JJ (format attendu par l'API)
  return rows.map((r) => {
    const o = {};
    Object.keys(r).forEach((k) => { o[k] = r[k] instanceof Date ? todayStr(r[k]) : r[k]; });
    return o;
  });
}
