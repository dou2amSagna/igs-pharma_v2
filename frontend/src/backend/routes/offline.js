// Caisse, BL et avoirs clients hors ligne. Le mécanisme du poste (copie chiffrée, connexion par code PIN, journal des ventes) est celui
// du template ; seul le dialogue avec le serveur change :
//  - poste autorisé = appareil enregistré côté Java (/devices/enrollments puis /devices/enroll) ;
//  - code PIN = PIN du compte (PUT /auth/pin) ;
//  - copie des données = données de la caisse (/pos/bootstrap, même source que /sync/catalog) ;
//  - envoi du journal = POST /sync/push (le serveur revalide chaque opération : stock, prix, droits, plafonds) ;
//  - BL saisis ou chargés et avoirs clients faits pendant la coupure : rejoués dans l'ordre du journal (V70).
// Les clés de chiffrement de la copie sont générées sur le poste (le serveur v2 ne les distribue pas).
import { route, dispatch } from '../registry.js';
import { java, registeredDeviceId, NetworkError } from '../http.js';
import { dt, realId } from '../mappers.js';
import { buildSale } from './pos.js';
import { counts } from './shifts.js';
import { entryRequest, deliveryRequest } from './purchases.js';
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
    featureEnabled: true, device, hasPin: pinSet(me.id), canSell: session.has('pos') || session.has('purchases') || session.has('avoirs'), sellers: session.settings.OfflineSellers || 'all',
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
  const session = useSession();
  const none = () => null;
  const [readingTypes, suppliers, accounts, avoirs, avoirSettings, credits] = await Promise.all([
    dispatch('GET', '/shifts/reading-types').then((r) => r.rows || []).catch(() => []),
    // BL pendant une coupure : fournisseurs, et comptes de paiement (titulaire, gérant)
    session.has('purchases') ? dispatch('GET', '/modules/suppliers').then((r) => r.rows || []).catch(none) : null,
    session.has('purchases') ? dispatch('GET', '/finance/accounts').then((r) => r.rows || []).catch(none) : null,
    // avoirs clients pendant une coupure : liste, réglages, avoirs en argent
    session.has('avoirs') ? java.get('/customer-avoirs').catch(none) : null,
    session.has('avoirs') ? java.get('/customer-avoirs/settings').catch(none) : null,
    session.has('avoirs') ? java.get('/customer-credits').catch(none) : null
  ]);
  return {
    takenAt: dt(new Date().toISOString()), products: b.products, categories: b.categories, tables: [], customers: b.customers,
    heldOrders: b.heldOrders, orderItems: [], openShifts: b.openShift ? [b.openShift] : [], lists, settings: b.settings, insurers: b.insurers, prescribers: [],
    readingTypes, suppliers, accounts, avoirs, avoirSettings, credits
  };
});

const cleanReadings = (list) => (list || []).filter((r) => r && r.typeCode && r.value !== '' && r.value !== null && r.value !== undefined && Number.isFinite(Number(r.value)))
  .map((r) => ({ typeCode: r.typeCode, value: Number(r.value), comment: r.comment || null }));

/** Avoir visé par une opération du journal : créé en ligne (orderId) ou pendant la même coupure (son opération de création). */
const UUID_RX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
async function avoirLink(l) {
  if (!l) return null;
  const orderId = l.orderId ? realId(l.orderId) : null;
  if (orderId) return UUID_RX.test(orderId) ? { orderId, createOperation: null } : null;
  const createOperation = l.createUuid || (l.createRef ? await uuidFrom(l.createRef) : null);
  return createOperation ? { orderId: null, createOperation } : null;
}
const AVOIR_ACTION = { DEPOSIT: 'deposit', CONTACT: 'contact', DELIVERY: 'delivery', CANCEL: 'cancel' };

/** BL et avoirs du journal → opérations du serveur ; null si le type n'en fait pas partie. */
async function backOffice(e) {
  const base = { clientUuid: e.uuid || await uuidFrom(e.id), offlineNumber: e.id, offlineAt: new Date(e.at).toISOString() };
  const p = e.payload || {};
  if (e.type === 'purchase') return { ...base, type: 'PURCHASE_ENTRY', purchase: { mode: 'ENTRY', entry: entryRequest(p), storeMode: p.storeMode || null } };
  if (e.type === 'blImport') return { ...base, type: 'PURCHASE_ENTRY', purchase: { mode: 'IMPORT', delivery: deliveryRequest(p), storeMode: p.storeMode || null } };
  if (e.type === 'avoir') return { ...base, type: 'AVOIR_CREATE', avoir: p };
  if (e.type === 'avoirMoney') return { ...base, type: 'AVOIR_MONEY', moneyAvoir: p };
  if (e.type === 'avoirAction') {
    const key = AVOIR_ACTION[p.action];
    if (!key) throw new Error('Action d\'avoir inconnue.');
    return { ...base, type: 'AVOIR_ACTION', avoirAction: { ...(await avoirLink(p.link)), action: p.action, [key]: p.body } };
  }
  return null;
}

// retour du réseau : chaque opération du journal est rejouée côté serveur, dans l'ordre (idempotente) :
// caisse ouverte pendant la coupure, puis ses ventes, ses BL et ses avoirs, puis sa clôture
route('POST', '/offline/sync', async ({ body }) => {
  const results = [];
  const operations = [];
  const index = [];
  for (const op of body.ops || []) {
    let e;
    try { e = JSON.parse(op.body); } catch (x) { results.push({ id: '?', status: 'failed', issues: ['Opération illisible.'] }); continue; }
    if (['purchase', 'blImport', 'avoir', 'avoirMoney', 'avoirAction'].includes(e.type)) {
      try {
        operations.push(await backOffice(e));
        index.push(e.id);
      } catch (x) {
        if (x instanceof NetworkError) throw x;
        results.push({ id: e.id, status: 'failed', issues: [x.message] });
      }
    } else if (e.type === 'sale') {
      try {
        const clientUuid = e.uuid || await uuidFrom(e.id);
        const sale = await buildSale(e.payload, clientUuid);
        // remise d'un avoir client : le serveur rattache la vente à l'avoir (produits remis, avoir soldé)
        operations.push({ clientUuid, type: 'SALE', offlineNumber: e.id, offlineAt: new Date(e.at).toISOString(), sale, customerOrder: await avoirLink(e.payload.custOrderLink) });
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
      // vente enregistrée mais avoir non rattaché : signalé, la vente reste faite
      if (x.outcome === 'APPLIED' || x.outcome === 'DUPLICATE') results.push({ id, status: 'ok', ref: x.number, issues: x.message ? [x.message] : [] });
      else if (x.outcome === 'CONFLICT') results.push({ id, status: 'review', ref: x.number || '', issues: [x.message || x.errorCode] });
      else results.push({ id, status: 'failed', issues: [x.message || x.errorCode] });
    });
  }
  return { results, deviceOffline: true };
});

/* ------------------------------------------- opérations à vérifier (conflits de synchronisation) */
const OP_FR = { APPLIED: 'Appliquée', CONFLICT: 'À vérifier', REJECTED: 'Refusée', DISCARDED: 'Abandonnée' };
const TYPE_FR = { SALE: 'Vente', INVENTORY_COUNTS: 'Comptage', CASH_SESSION_OPEN: 'Ouverture de caisse', CASH_SESSION_CLOSE: 'Clôture de caisse',
  PURCHASE_ENTRY: 'BL fournisseur', AVOIR_CREATE: 'Avoir client', AVOIR_MONEY: 'Avoir en argent', AVOIR_ACTION: 'Suivi d\'avoir' };
route('GET', '/offline/operations', async ({ query }) => {
  const status = ['todo', 'review'].includes(query.status) ? 'CONFLICT' : undefined;
  const rows = await java.all('/sync/operations', { status }, 100, 5);
  return {
    rows: rows.map((o) => ({ OpID: o.id, Ref: o.offlineNumber, Type: TYPE_FR[o.type] || o.type, Username: o.userName, DeviceName: '', ClientTime: dt(o.offlineAt), ReceivedAt: dt(o.receivedAt), Status: OP_FR[o.status] || o.status, Issues: o.errorMessage || o.errorCode || '', ResultRef: o.resultNumber || '', Total: (o.payload && o.payload.total) || '', ReviewedBy: o.resolvedBy || '', ReviewedAt: dt(o.resolvedAt) }))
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
