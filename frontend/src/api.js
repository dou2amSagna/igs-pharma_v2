// Client HTTP des écrans : même interface que la version Node (api.get / post / put / del, réponses { ok, ... }),
// mais chaque appel est traduit vers le backend Java IGS Pharma v2 par ./backend (registry + routes/*).
import { dispatch } from './backend/registry.js';
import './backend/routes/index.js';
import { configureHttp, NetworkError, java, call, javaHealth, currentDeviceId as deviceIdFn } from './backend/http.js';
import { qs } from './backend/http.js';

// Identifiant pharmacie (code donné par IGS, ex. PH-DEMO) : mémorisé sur le poste, saisi à la connexion.
const TENANT_KEY = 'igs-tenant';
export function getTenant() { try { return localStorage.getItem(TENANT_KEY) || ''; } catch (e) { return ''; } }
export function setTenant(code) {
  try { if (!code) localStorage.removeItem(TENANT_KEY); else localStorage.setItem(TENANT_KEY, String(code).trim().toUpperCase()); } catch (e) { /* stockage indisponible */ }
}
export const currentDeviceId = deviceIdFn;

let tokenGetter = () => null;
let onUnauthorized = () => {};
let tokenSetter = () => {};
export function configureApi({ getToken, unauthorized, setToken }) {
  tokenGetter = getToken;
  onUnauthorized = unauthorized;
  if (setToken) tokenSetter = setToken;
  configureHttp({ getToken: () => tokenGetter(), setToken: (t, r) => tokenSetter(t, r), unauthorized: () => onUnauthorized() });
}

// Caisse hors ligne : pendant une coupure, certaines requêtes sont servies par la copie locale du poste.
let offline = { active: () => false, available: () => false, handle: null, down: () => {} };
export function configureOffline(o) { offline = { ...offline, ...o }; }
const LOCAL_ONLY = /^\/(auth|offline|health|scanner)\b/;

async function request(method, url, body) {
  if (offline.active() && offline.handle && !LOCAL_ONLY.test(url)) return offline.handle(method, url, body);
  try {
    return await dispatch(method, url, body);
  } catch (e) {
    if (e instanceof NetworkError) {
      // réseau coupé ou serveur en panne : le poste bascule hors ligne et répond depuis sa copie (relue si besoin)
      await offline.down();
      if (offline.available() && offline.handle && !LOCAL_ONLY.test(url)) return offline.handle(method, url, body);
    }
    throw e;
  }
}

/** Le serveur et sa base répondent-ils ? (testé toutes les 15 s par la caisse hors ligne) */
export const health = javaHealth;

export const api = {
  get: (url, query) => request('GET', url + qs(query)),
  post: (url, body = {}) => request('POST', url, body),
  put: (url, body = {}) => request('PUT', url, body),
  del: (url) => request('DELETE', url)
};

/** Accès direct au backend Java (écrans réécrits pour v2). */
export { java };

/** Téléchargement authentifié d'un fichier du backend Java (chemin /api/v1/...). */
/** Fichier du backend Java en mémoire (PDF à joindre à un message WhatsApp, par exemple). */
export async function fetchBlob(path) {
  const res = await call('GET', path, undefined, { raw: true, timeout: 120000 });
  return res.blob();
}

export async function download(path, fileName) {
  const res = await call('GET', path, undefined, { raw: true });
  const blob = await res.blob();
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = fileName;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}
