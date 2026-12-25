// Caisse hors ligne. Le mécanisme du poste (copie chiffrée, connexion par code PIN, journal des ventes) est celui
// du template ; seul le dialogue avec le serveur change :
//  - poste autorisé = appareil enregistré côté Java (/devices/enrollments puis /devices/enroll) ;
//  - code PIN = PIN du compte (PUT /auth/pin) ;
//  - copie des données = données de la caisse (/pos/bootstrap, même source que /sync/catalog) ;
//  - envoi du journal = POST /sync/push (le serveur revalide chaque vente : stock, prix, droits, plafonds).
// Les clés de chiffrement de la copie sont générées sur le poste (le serveur v2 ne les distribue pas).
import { route, dispatch } from '../registry.js';
import { java, registeredDeviceId, NetworkError } from '../http.js';
import { dt } from '../mappers.js';
import { buildSale } from './pos.js';
import { counts } from './shifts.js';
import { useSession } from '../../stores/session.js';

const KEYS = 'igs-offline-keys';
const PIN_SET = 'igs-pin-set';
const b64 = (n) => { const a = new Uint8Array(n); crypto.getRandomValues(a); let s = ''; a.forEach((x) => { s += String.fromCharCode(x); }); return btoa(s); };

function localKeys() {
  let k = null;
  try { k = JSON.parse(localStorage.getItem(KEYS) || 'null'); } catch (e) { k = null; }
  if (!k) { k = { dataKey: b64(32), signKey: b64(32) }; try { localStorage.setItem(KEYS, JSON.stringify(k)); } catch (e) { /* stockage indisponible */ } }
  return k;
}
const pinSet = (userId) => { try { return JSON.parse(localStorage.getItem(PIN_SET) || '[]').includes(userId); } catch (e) { return false; } };
const markPin = (userId) => { try { const s = new Set(JSON.parse(localStorage.getItem(PIN_SET) || '[]')); s.add(userId); localStorage.setItem(PIN_SET, JSON.stringify([...s])); } catch (e) { /* ignoré */ } };

/** UUID stable tiré du numéro provisoire (HL-…) : renvoyer le journal ne crée jamais de doublon. */
async function uuidFrom(text) {
  const h = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode('igs-offline:' + text)));
  h[6] = (h[6] & 0x0f) | 0x50; h[8] = (h[8] & 0x3f) | 0x80;
  const x = [...h.slice(0, 16)].map((b) => b.toString(16).padStart(2, '0')).join('');
  return `${x.slice(0, 8)}-${x.slice(8, 12)}-${x.slice(12, 16)}-${x.slice(16, 20)}-${x.slice(20, 32)}`;
}

async function devices() { return java.get('/devices').catch(() => null); }

route('GET', '/offline/status', async ({ query }) => {
  const session = useSession();
  const me = session.user || {};
  const id = query.deviceId || registeredDeviceId();
  const list = await devices();
  let device = null;
  if (id && list) { const d = list.find((x) => x.id === id); if (d) device = { id: d.id, name: d.name, offlineEnabled: d.approved }; }
  else if (id && id === registeredDeviceId()) device = { id, name: 'Ce poste', offlineEnabled: true };
  const ops = await java.get('/sync/operations', { status: 'CONFLICT', size: 1 }).catch(() => null);
  return {
    featureEnabled: true, device, hasPin: pinSet(me.id), canSell: session.has('pos'), sellers: session.settings.OfflineSellers || 'all',
    reviewCount: ops ? (ops.totalElements || 0) : 0, offlineMaxHours: Number(session.settings.OfflineMaxHours) || 72
  };
});

route('GET', '/offline/devices', async () => ({
  rows: ((await devices()) || []).filter((d) => d.kind === 'POS').map((d) => ({ DeviceID: d.id, Name: d.name, Offline: d.approved ? 'YES' : 'NO', LastSeen: dt(d.lastSeenAt), CreatedAt: dt(d.createdAt), Reference: d.reference ? 'YES' : 'NO' }))
}));

// autoriser ce navigateur comme poste de caisse (titulaire) : enregistrement immédiat de l'appareil
route('POST', '/offline/devices', async ({ body }) => {
  const name = String(body.name || '').trim() || 'Poste de caisse';
  const e = await java.post('/devices/enrollments?kind=POS', {});
  const r = await java.post('/devices/enroll', { token: e.token, name });
  try { localStorage.setItem('igs-registered-device', r.deviceId); } catch (x) { /* ignoré */ }
  return { deviceId: r.deviceId, name };
});
route('POST', '/offline/devices/:id/offline', async ({ params, body }) => {
  await java.post('/devices/' + params.id + (body.enabled ? '/approve' : '/block'), {});
  return {};
});
route('DELETE', '/offline/devices/:id', async ({ params }) => { await java.post('/devices/' + params.id + '/block', {}); return {}; });

// code PIN de l'utilisateur (6 chiffres) : enregistré par le serveur, demandé pour se connecter pendant une coupure
route('POST', '/offline/pin', async ({ body }) => {
  await java.put('/auth/pin', { currentPassword: body.password, pin: body.pin });
  markPin(useSession().user.id);
  return {};
});

function keysFor() {
  const session = useSession();
  const k = localKeys();
  return { ...k, user: session.user, permissions: session.permissions };
}
route('GET', '/offline/keys', async () => keysFor());
route('POST', '/offline/prepare', async ({ body }) => {
  const session = useSession();
  if (!pinSet(session.user.id)) throw new Error('Enregistrez d\'abord votre code PIN (Caisse hors ligne → Mon code PIN).');
  if (!/^\d{6}$/.test(String(body.pin || ''))) throw new Error('Le code PIN doit contenir 6 chiffres.');
  const list = await devices();
  const d = list && list.find((x) => x.id === body.deviceId);
  return { ...keysFor(), deviceName: d ? d.name : 'Ce poste' };
});

route('GET', '/offline/snapshot', async () => {
  const b = await dispatch('GET', '/pos/bootstrap');
  const lists = useSession().lists || {};
  // relevés demandés à la clôture (températures, Woyofal…) : la caisse se clôture aussi pendant une coupure
  const readingTypes = await dispatch('GET', '/shifts/reading-types').then((r) => r.rows || []).catch(() => []);
  return {
    takenAt: dt(new Date().toISOString()), products: b.products, categories: b.categories, tables: [], customers: b.customers,
    heldOrders: b.heldOrders, orderItems: [], openShifts: b.openShift ? [b.openShift] : [], lists, settings: b.settings, insurers: b.insurers, prescribers: [],
    readingTypes
  };
});

const cleanReadings = (list) => (list || []).filter((r) => r && r.typeCode && r.value !== '' && r.value !== null && r.value !== undefined && Number.isFinite(Number(r.value)))
  .map((r) => ({ typeCode: r.typeCode, value: Number(r.value), comment: r.comment || null }));

// retour du réseau : chaque opération du journal est rejouée côté serveur, dans l'ordre (idempotente) :
// caisse ouverte pendant la coupure, puis ses ventes, puis sa clôture
route('POST', '/offline/sync', async ({ body }) => {
  const results = [];
  const operations = [];
  const index = [];
  for (const op of body.ops || []) {
    let e;
    try { e = JSON.parse(op.body); } catch (x) { results.push({ id: '?', status: 'failed', issues: ['Opération illisible.'] }); continue; }
    if (e.type === 'sale') {
      try {
        const clientUuid = e.uuid || await uuidFrom(e.id);
        const sale = await buildSale(e.payload, clientUuid);
        operations.push({ clientUuid, type: 'SALE', offlineNumber: e.id, offlineAt: new Date(e.at).toISOString(), sale });
        index.push(e.id);
      } catch (x) {
        // réseau coupé pendant l'envoi : rien n'est marqué, tout repart au prochain envoi
        if (x instanceof NetworkError) throw x;
        results.push({ id: e.id, status: 'review', issues: [x.message] });
      }
    } else if (e.type === 'shiftOpen') {
      try {
        operations.push({ clientUuid: e.uuid || await uuidFrom(e.id), type: 'CASH_SESSION_OPEN', offlineNumber: e.id, offlineAt: new Date(e.at).toISOString(),
          sessionOpen: { team: e.payload.team || null, counts: await counts(e.payload.denominations) } });
        index.push(e.id);
      } catch (x) {
        if (x instanceof NetworkError) throw x;
        results.push({ id: e.id, status: 'failed', issues: [x.message] });
      }
    } else if (e.type === 'shiftClose') {
      const p = e.payload;
      try {
        operations.push({ clientUuid: e.uuid || await uuidFrom(e.id), type: 'CASH_SESSION_CLOSE', offlineNumber: e.id, offlineAt: new Date(e.at).toISOString(),
          sessionClose: {
            sessionId: p.shiftUuid || null, openOperation: p.shiftUuid ? null : (p.openUuid || (p.openRef ? await uuidFrom(p.openRef) : null)),
            counts: await counts(p.denominations), readings: cleanReadings(p.readings), differenceReason: p.differenceReason || null, notes: p.notes || null,
            floatIncluded: p.floatIncluded !== false, floatSetAside: p.floatIncluded === false && p.floatSetAside !== null && p.floatSetAside !== undefined ? Math.max(0, Math.round(Number(p.floatSetAside) || 0)) : null
          } });
        index.push(e.id);
      } catch (x) {
        if (x instanceof NetworkError) throw x;
        results.push({ id: e.id, status: 'failed', issues: [x.message] });
      }
    } else if (e.type === 'cancelOrder') {
      try { await java.del('/sales/held/' + e.payload.orderId); results.push({ id: e.id, status: 'ok' }); } catch (x) { results.push({ id: e.id, status: 'ok', issues: [x.message] }); }
    } else {
      results.push({ id: e.id, status: 'review', issues: ['Annulation faite pendant la coupure : annulez la facture correspondante depuis Factures.'] });
    }
  }
  if (operations.length) {
    const r = await java.post('/sync/push', { operations });
    r.results.forEach((x, i) => {
      const id = x.offlineNumber || index[i];
      if (x.outcome === 'APPLIED' || x.outcome === 'DUPLICATE') results.push({ id, status: 'ok', ref: x.number });
      else if (x.outcome === 'CONFLICT') results.push({ id, status: 'review', ref: x.number || '', issues: [x.message || x.errorCode] });
      else results.push({ id, status: 'failed', issues: [x.message || x.errorCode] });
    });
  }
  return { results, deviceOffline: true };
});

/* ------------------------------------------- opérations à vérifier (conflits de synchronisation) */
const OP_FR = { APPLIED: 'Appliquée', CONFLICT: 'À vérifier', REJECTED: 'Refusée', DISCARDED: 'Abandonnée' };
route('GET', '/offline/operations', async ({ query }) => {
  const status = ['todo', 'review'].includes(query.status) ? 'CONFLICT' : undefined;
  const rows = await java.all('/sync/operations', { status }, 100, 5);
  return {
    rows: rows.map((o) => ({ OpID: o.id, Ref: o.offlineNumber, Type: o.type === 'SALE' ? 'Vente' : 'Comptage', Username: o.userName, DeviceName: '', ClientTime: dt(o.offlineAt), ReceivedAt: dt(o.receivedAt), Status: OP_FR[o.status] || o.status, Issues: o.errorMessage || o.errorCode || '', ResultRef: o.resultNumber || '', Total: (o.payload && o.payload.total) || '', ReviewedBy: o.resolvedBy || '', ReviewedAt: dt(o.resolvedAt) }))
  };
});
route('POST', '/offline/operations/:id/reviewed', async ({ params }) => {
  await java.post('/sync/operations/' + params.id + '/discard', { reason: 'Vérifiée par le responsable' });
  return {};
});
// option de la pharmacie (qui vend pendant une coupure) : réglage du poste ; la durée maximale (72 h) vient de la console
route('PUT', '/offline/settings', async ({ body }) => {
  const s = {};
  if (body.sellers) s.OfflineSellers = body.sellers === 'pharmacists' ? 'pharmacists' : 'all';
  if (Object.keys(s).length) { await dispatch('PUT', '/settings', s); await useSession().reloadSettings(); }
  return {};
});
