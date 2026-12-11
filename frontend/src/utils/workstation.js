// Signal du poste pour la Supervision : toutes les 20 s, le navigateur connecté envoie son état (utilisateur, écran
// ouvert, caisse, format des reçus, tiroir) ; la réponse porte l'ordre éventuel du titulaire (message, fermeture de
// session, verrouillage). Rien n'est envoyé sans réseau ni en caisse hors ligne.
import { java } from '../api.js';
import { drawerConfig, DRAWER_MODES } from './drawer.js';

const KEY = 'igs-station-key';
const EVERY = 20000;
const RECEIPT = { '3 inch': 'Reçus 80 mm', '4 inch': 'Reçus 100 mm', A4: 'Factures A4' };

/** Identifiant stable de ce navigateur (un poste = un navigateur). */
export function stationKey() {
  let k = '';
  try { k = localStorage.getItem(KEY) || ''; } catch (e) { /* stockage indisponible */ }
  if (!/^[A-Za-z0-9_-]{8,64}$/.test(k)) {
    k = (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random().toString(16).slice(2)).replace(/[^A-Za-z0-9]/g, '').slice(0, 32);
    try { localStorage.setItem(KEY, k); } catch (e) { /* stockage indisponible */ }
  }
  return k;
}

/** Identifiant serveur de ce poste (pour reconnaître « ce poste » dans la supervision). */
export const myStationId = () => { try { return localStorage.getItem('igs-station-id') || ''; } catch (e) { return ''; } };

const BUILD = typeof __APP_BUILD__ === 'string' ? __APP_BUILD__.slice(0, 16).replace('T', ' ') : 'dev';

/**
 * Démarre le signal. ctx : { session, pos, route, off, onCommand(cmd) } ; renvoie la fonction d'arrêt.
 * Un poste dont l'utilisateur n'a pas le réseau garde le dernier état connu côté serveur (affiché « hors ligne »).
 */
export function startWorkstation(ctx) {
  let stopped = false;
  let busy = false;
  async function beat() {
    if (stopped || busy || !ctx.off.online || !ctx.session.token || ctx.session.token === 'offline') return;
    busy = true;
    try {
      const d = drawerConfig();
      const shift = ctx.pos.openShift;
      const r = await java.post('/workstation/heartbeat', {
        stationKey: stationKey(),
        page: String((ctx.route.meta && ctx.route.meta.title) || ctx.route.path || '').slice(0, 120),
        version: BUILD,
        printer: RECEIPT[ctx.session.settings.ReceiptPaperSize] || 'Reçus 80 mm',
        drawer: d.mode === 'off' ? DRAWER_MODES.off : (d.mode === 'agent' ? 'Agent igs-tiroir' : 'Port USB') + ' · broche ' + d.pin,
        cash: shift ? 'Ouverte · ' + (shift.ShiftID || '') : 'Fermée',
        userAgent: navigator.userAgent.slice(0, 300)
      });
      if (r && r.stationId) { try { localStorage.setItem('igs-station-id', r.stationId); } catch (e) { /* stockage indisponible */ } }
      if (r && r.command) ctx.onCommand(r.command);
    } catch (e) { /* le poste réessaie au prochain signal */ } finally { busy = false; }
  }
  const t = setInterval(beat, EVERY);
  setTimeout(beat, 1500);
  return () => { stopped = true; clearInterval(t); };
}
