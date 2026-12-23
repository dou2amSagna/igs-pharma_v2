// Petites fonctions d'affichage de la console développeurs.
export const money = (v) => (v === null || v === undefined || v === '' ? '—' : Math.round(Number(v) || 0).toLocaleString('fr-FR').replace(/ | /g, ' ') + ' FCFA');
export const num = (v) => Math.round(Number(v) || 0).toLocaleString('fr-FR').replace(/ | /g, ' ');
export const big = (v) => { const n = Number(v) || 0; return n >= 1e6 ? (n / 1e6).toFixed(2).replace('.', ',') + ' M' : n >= 1e4 ? Math.round(n / 1e3) + ' k' : num(n); };
export const fd = (s) => { if (!s) return '—'; const [d, t] = String(s).split(/[ T]/); const [y, m, j] = d.split('-'); return `${j}/${m}/${y}${t ? ' ' + t.slice(0, 5) : ''}`; };
export const fdate = (s) => (s ? fd(String(s).slice(0, 10)) : '—');
/** Date et heure à la seconde (journal d'audit) : 24/12/2026 09:41:07. */
export const fdt = (s) => { if (!s) return '—'; const [d, t] = String(s).split(/[ T]/); const [y, m, j] = d.split('-'); return `${j}/${m}/${y}${t ? ' ' + t.slice(0, 8) : ''}`; };
export const size = (b) => { b = Number(b) || 0; return b > 1073741824 ? (b / 1073741824).toFixed(1).replace('.', ',') + ' Go' : b > 1048576 ? (b / 1048576).toFixed(1).replace('.', ',') + ' Mo' : Math.max(1, Math.round(b / 1024)) + ' Ko'; };
export function ago(t) {
  if (!t) return '—';
  const ms = Date.now() - new Date(String(t).replace(' ', 'T')).getTime();
  if (!Number.isFinite(ms)) return fd(t);
  const m = Math.round(ms / 60000);
  return m < 2 ? 'à l\'instant' : m < 60 ? `il y a ${m} min` : m < 1440 ? `il y a ${Math.round(m / 60)} h` : m < 43200 ? `il y a ${Math.round(m / 1440)} j` : fd(t);
}
export const dur = (s) => { const d = Math.floor(s / 86400), h = Math.floor((s % 86400) / 3600), m = Math.floor((s % 3600) / 60); return d ? `${d} j ${h} h` : h ? `${h} h ${m} min` : `${m} min`; };
const MO = ['janv.', 'févr.', 'mars', 'avr.', 'mai', 'juin', 'juil.', 'août', 'sept.', 'oct.', 'nov.', 'déc.'];
const MOL = ['janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre', 'novembre', 'décembre'];
export const monthShort = (m) => { const [y, mo] = m.split('-'); return MO[+mo - 1] + ' ' + y.slice(2); };
export const monthLong = (m) => { const [y, mo] = m.split('-'); return MOL[+mo - 1] + ' ' + y; };
export const dayShort = (d) => { const [, m, j] = d.split('-'); return `${+j} ${MO[+m - 1]}`; };
export const genPw = () => Array.from(crypto.getRandomValues(new Uint8Array(8)), (b) => 'abcdefghjkmnpqrstuvwxyz23456789'[b % 31]).join('');
export function csv(name, headers, rows) {
  const esc = (v) => { const s = String(v ?? ''); return /[;"\n]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s; };
  const blob = new Blob(['﻿' + [headers, ...rows].map((r) => r.map(esc).join(';')).join('\n')], { type: 'text/csv;charset=utf-8' });
  const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = name + '.csv'; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}
