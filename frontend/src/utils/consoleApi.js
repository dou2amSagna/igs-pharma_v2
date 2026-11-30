// Client de la console IGS : même interface que la version Node (capi.get / post / put / del, réponses { ok, ... }),
// traduite vers /api/console/v1 du backend Java par ../backend/console.js.
import { consoleDispatch, consoleToken, onConsoleExpired } from '../backend/console.js';

export { consoleToken, onConsoleExpired };

const qs = (q) => { const p = new URLSearchParams(); Object.entries(q || {}).forEach(([k, v]) => { if (v !== undefined && v !== null && v !== '') p.set(k, v); }); const s = p.toString(); return s ? '?' + s : ''; };
export const capi = {
  get: (u, q) => consoleDispatch('GET', u + qs(q)),
  post: (u, b = {}) => consoleDispatch('POST', u, b),
  put: (u, b = {}) => consoleDispatch('PUT', u, b),
  del: (u) => consoleDispatch('DELETE', u)
};

/** Téléchargements de la console (sauvegardes d'une pharmacie) : non disponibles sur le serveur v2. */
export async function cdownload() {
  throw new Error('Ce téléchargement n\'est pas disponible sur le serveur IGS Pharma v2.');
}
