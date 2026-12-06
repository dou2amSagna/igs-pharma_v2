// Client de la console IGS : même interface que la version Node (capi.get / post / put / del, réponses { ok, ... }),
// traduite vers /api/console/v1 du backend Java par ../backend/console.js.
import { consoleDispatch, consoleToken, onConsoleExpired, cj, cdownload } from '../backend/console.js';

export { consoleToken, onConsoleExpired, cj, cdownload };

const qs = (q) => { const p = new URLSearchParams(); Object.entries(q || {}).forEach(([k, v]) => { if (v !== undefined && v !== null && v !== '') p.set(k, v); }); const s = p.toString(); return s ? '?' + s : ''; };
export const capi = {
  get: (u, q) => consoleDispatch('GET', u + qs(q)),
  post: (u, b = {}) => consoleDispatch('POST', u, b),
  put: (u, b = {}) => consoleDispatch('PUT', u, b),
  del: (u) => consoleDispatch('DELETE', u)
};

