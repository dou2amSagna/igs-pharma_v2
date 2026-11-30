// Client HTTP du backend Java IGS Pharma v2 (Spring Boot, /api/v1).
// - jeton d'accès JWT (15 min) en mémoire et dans sessionStorage, renouvelé par le cookie HttpOnly « igs_rt »
//   (POST /api/v1/auth/refresh) au premier 401 ;
// - erreurs au format ProblemDetail (RFC 9457) : { code, detail, errors: [{ field, message }] }.
import { API_ORIGIN } from '../utils/format.js';

const BASE = API_ORIGIN + '/api/v1';

let tokenGetter = () => null;
let tokenSetter = () => {};
let onUnauthorized = () => {};

// jeton tout juste reçu (connexion) : utilisé avant que la session ne l'enregistre
let pendingToken = null;
export async function withToken(token, fn) {
  pendingToken = token;
  try { return await fn(); } finally { pendingToken = null; }
}

export function configureHttp({ getToken, setToken, unauthorized }) {
  if (getToken) tokenGetter = getToken;
  if (setToken) tokenSetter = setToken;
  if (unauthorized) onUnauthorized = unauthorized;
}

/** Erreur renvoyée par le serveur Java (code métier conservé pour les écrans qui en ont besoin). */
export class ApiError extends Error {
  constructor(message, status, code, details) {
    super(message);
    this.status = status;
    this.code = code;
    this.details = details || {};
  }
}

/** Erreur réseau (serveur injoignable) : déclenche la bascule hors ligne. */
export class NetworkError extends Error {}

function deviceId() {
  try {
    let d = localStorage.getItem('igs-device-id');
    if (!d) { d = crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random().toString(36).slice(2); localStorage.setItem('igs-device-id', d); }
    return d;
  } catch (e) { return ''; }
}

/** Appareil enregistré auprès du serveur (QR de la caisse, Paramètres → Appareils) : identifiant UUID. */
export function registeredDeviceId() {
  try { return localStorage.getItem('igs-registered-device') || null; } catch (e) { return null; }
}

export const qs = (q) => {
  if (!q) return '';
  const p = new URLSearchParams();
  Object.entries(q).forEach(([k, v]) => {
    if (v === undefined || v === null || v === '') return;
    if (Array.isArray(v)) v.forEach((x) => p.append(k, x)); else p.set(k, v);
  });
  const s = p.toString();
  return s ? '?' + s : '';
};

async function problem(res) {
  let body = null;
  try { body = await res.json(); } catch (e) { /* pas de corps JSON */ }
  const first = body && Array.isArray(body.errors) && body.errors[0];
  const msg = (first && first.message ? (first.field ? first.field + ' : ' : '') + first.message : null)
    || (body && (body.detail || body.title)) || `Erreur du serveur (${res.status}).`;
  return new ApiError(msg, res.status, body && body.code, body);
}

let refreshing = null;
/** Renouvelle le jeton d'accès avec le cookie de renouvellement (une seule requête à la fois). */
export function refreshToken() {
  if (!refreshing) {
    refreshing = fetch(BASE + '/auth/refresh', { method: 'POST', credentials: 'include' })
      .then(async (r) => {
        if (!r.ok) return null;
        const t = await r.json();
        tokenSetter(t.accessToken, t);
        return t.accessToken;
      })
      .catch(() => null)
      .finally(() => { setTimeout(() => { refreshing = null; }, 0); });
  }
  return refreshing;
}

/**
 * Appel du backend Java. `opts.raw` : renvoie la Response (téléchargements) ; `opts.form` : FormData (envoi de fichiers) ;
 * `opts.headers` : en-têtes en plus (ex. X-Idempotency-Key).
 */
export async function call(method, path, body, opts = {}) {
  const url = (path.startsWith('http') ? path : BASE + path);
  const send = async (token) => {
    const headers = { ...(opts.headers || {}) };
    if (token) headers.Authorization = 'Bearer ' + token;
    const dev = registeredDeviceId();
    if (dev) headers['X-Device-Id'] = dev;
    let payload;
    if (opts.form) payload = opts.form;
    else if (body !== undefined && body !== null) { headers['Content-Type'] = 'application/json'; payload = JSON.stringify(body); }
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), opts.timeout || 30000);
    try {
      return await fetch(url, { method, headers, body: payload, credentials: 'include', signal: ctrl.signal });
    } catch (e) {
      throw new NetworkError('Impossible de joindre le serveur. Vérifiez la connexion.');
    } finally {
      clearTimeout(timer);
    }
  };
  let token = pendingToken || tokenGetter();
  let res = await send(token && token !== 'offline' ? token : null);
  if (res.status === 401 && !opts.noRefresh && token && token !== 'offline') {
    const fresh = await refreshToken();
    if (fresh) res = await send(fresh);
    if (res.status === 401) { onUnauthorized(); throw await problem(res); }
  }
  if ([502, 503, 504].includes(res.status)) throw new NetworkError('Le serveur ne répond pas (' + res.status + ').');
  if (!res.ok) throw await problem(res);
  if (opts.raw) return res;
  if (res.status === 204) return null;
  const type = res.headers.get('content-type') || '';
  return type.includes('json') ? res.json() : res.text();
}

export const java = {
  get: (path, query, opts) => call('GET', path + qs(query), undefined, opts),
  post: (path, body, opts) => call('POST', path, body === undefined ? {} : body, opts),
  put: (path, body, opts) => call('PUT', path, body === undefined ? {} : body, opts),
  patch: (path, body, opts) => call('PATCH', path, body, opts),
  del: (path, opts) => call('DELETE', path, undefined, opts),
  /** Toutes les pages d'une liste paginée (PageResponse { content, totalPages }). */
  async all(path, query = {}, size = 500, maxPages = 40) {
    const out = [];
    for (let page = 0; page < maxPages; page++) {
      const r = await call('GET', path + qs({ ...query, page, size }));
      const items = Array.isArray(r) ? r : (r && r.content) || [];
      out.push(...items);
      if (Array.isArray(r) || !r || page + 1 >= (r.totalPages || 0)) break;
    }
    return out;
  }
};

export const currentDeviceId = deviceId;

/** Santé du serveur Java (testée par la caisse hors ligne). */
export async function javaHealth() {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), 6000);
  try {
    const r = await fetch(API_ORIGIN + '/actuator/health/readiness', { cache: 'no-store', signal: ctrl.signal });
    return r.ok;
  } catch (e) {
    return false;
  } finally {
    clearTimeout(timer);
  }
}
