// Client de la console IGS : jeton développeur séparé des comptes des pharmacies (gardé pour l'onglet seulement).
import { API_ORIGIN } from './format.js';

const KEY = 'igs-console-token';
export const consoleToken = { get: () => { try { return sessionStorage.getItem(KEY) || ''; } catch (e) { return ''; } }, set: (t) => { try { if (t) sessionStorage.setItem(KEY, t); else sessionStorage.removeItem(KEY); } catch (e) { /* stockage indisponible */ } } };
let onExpired = () => {};
export const onConsoleExpired = (fn) => { onExpired = fn; };

async function request(method, url, body) {
  const t = consoleToken.get();
  let res;
  try {
    res = await fetch(API_ORIGIN + '/api/console' + url, { method, headers: { 'Content-Type': 'application/json', ...(t ? { Authorization: 'Bearer ' + t } : {}) }, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch (e) { throw new Error('Impossible de joindre le serveur.'); }
  let data;
  try { data = await res.json(); } catch (e) { throw new Error(`Réponse invalide du serveur (${res.status}).`); }
  if (!data.ok) {
    if (res.status === 401 && t) { consoleToken.set(''); onExpired(); }
    const err = new Error(data.error || 'Erreur inconnue.'); err.status = res.status; throw err;
  }
  return data;
}
const qs = (q) => { const p = new URLSearchParams(); Object.entries(q || {}).forEach(([k, v]) => { if (v !== undefined && v !== null && v !== '') p.set(k, v); }); const s = p.toString(); return s ? '?' + s : ''; };
export const capi = {
  get: (u, q) => request('GET', u + qs(q)),
  post: (u, b = {}) => request('POST', u, b),
  put: (u, b = {}) => request('PUT', u, b),
  del: (u) => request('DELETE', u)
};
/** Téléchargement authentifié (sauvegarde d'une pharmacie). */
export async function cdownload(url, name) {
  const res = await fetch(API_ORIGIN + '/api/console' + url, { headers: { Authorization: 'Bearer ' + consoleToken.get() } });
  if (!res.ok) { let m = 'Téléchargement impossible.'; try { m = (await res.json()).error || m; } catch (e) { /* binaire */ } throw new Error(m); }
  const blob = await res.blob();
  const cd = res.headers.get('Content-Disposition') || '';
  const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = (cd.match(/filename="?([^";]+)/) || [])[1] || name; a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}
