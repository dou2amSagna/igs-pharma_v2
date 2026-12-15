// Aiguillage des appels du front (format de l'ancien backend Node : « /modules/products », réponses { ok, ... })
// vers le backend Java. Chaque fichier de ./routes déclare ses traductions avec route().
//
//   route('GET', '/modules/products', async ({ query, body, params }) => ({ rows: [...] }))
//
// La réponse renvoyée est complétée par { ok: true } comme le faisait le backend Node.
// Un appel sans traduction lève NotConnectedError : l'écran affiche un message clair au lieu de planter.

import { realId } from './mappers.js';

const ROUTES = [];
// rappels après une écriture réussie (POST, PUT, DELETE) : caches à vider (catalogue…)
const MUTATION_HOOKS = [];
export function onMutation(fn) { MUTATION_HOOKS.push(fn); }

export class NotConnectedError extends Error {
  constructor(method, url) {
    super('Cette fonction n\'est pas encore disponible sur le serveur IGS Pharma v2.');
    this.notConnected = true;
    this.method = method;
    this.url = url;
  }
}

function compile(pattern) {
  const keys = [];
  const rx = pattern.replace(/[.+?^${}()|[\]\\]/g, '\\$&').replace(/\/:(\w+)/g, (_, k) => { keys.push(k); return '/([^/]+)'; });
  return { rx: new RegExp('^' + rx + '/?$'), keys };
}

export function route(method, pattern, handler) {
  const { rx, keys } = compile(pattern);
  ROUTES.push({ method, pattern, rx, keys, handler });
}

/** Routes déclarées : utilisé par la page « Raccordement » de l'aide et par les tests. */
export function declaredRoutes() {
  return ROUTES.map((r) => r.method + ' ' + r.pattern);
}

export function resolve(method, url) {
  const [path, search = ''] = url.split('?');
  const query = Object.fromEntries(new URLSearchParams(search));
  // la route la plus précise l'emporte (le moins de paramètres), quel que soit l'ordre de déclaration :
  // « /purchases/invoices » ne doit pas être prise pour « /purchases/:id » avec id = invoices
  let best = null;
  for (const r of ROUTES) {
    if (r.method !== method || (best && r.keys.length >= best.r.keys.length)) continue;
    const m = path.match(r.rx);
    if (m) best = { r, m };
  }
  if (!best) return null;
  const params = {};
  best.r.keys.forEach((k, i) => { params[k] = realId(decodeURIComponent(best.m[i + 1])); });
  return { handler: best.r.handler, params, query, path };
}

export async function dispatch(method, url, body) {
  const hit = resolve(method, url);
  if (!hit) {
    if (import.meta.env && import.meta.env.DEV) console.warn('[IGS v2] appel non raccordé :', method, url);
    throw new NotConnectedError(method, url);
  }
  const out = await hit.handler({ params: hit.params, query: hit.query, body: body || {}, path: hit.path });
  if (method !== 'GET') MUTATION_HOOKS.forEach((fn) => { try { fn(method, hit.path); } catch (e) { /* cache seulement */ } });
  return { ok: true, ...(Array.isArray(out) ? { rows: out } : out || {}) };
}
