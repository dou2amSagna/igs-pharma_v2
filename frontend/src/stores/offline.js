// Caisse hors ligne côté navigateur : détection de coupure, copie chiffrée, journal signé, envoi au retour du réseau.
// Le poste est prêt tout seul : chaque connexion en ligne d'une personne de la caisse met à jour la copie des données
// et garde 30 jours l'empreinte de son mot de passe (connexion pendant une coupure). Pendant la coupure : ventes,
// ouverture et clôture de caisse, saisie et chargement des BL, avoirs clients (offline/backOffice.js) ; au retour du
// réseau, le journal part dans l'ordre (ouverture, ventes, BL, avoirs, clôture).
import { unitInfo } from '../utils/packaging.js';
import { defineStore } from 'pinia';
import { markRaw } from 'vue';
import { api, health } from '../api.js';
import { currentDeviceId } from '../backend/http.js';
import { useSession } from './session.js';
import { useUi } from './ui.js';
import { idbGet, idbSet, idbDel } from '../offline/idb.js';
import { pinKey, newSalt, aesKey, hmacKey, encryptJson, decryptJson, sign } from '../offline/crypto.js';
import { computeTotals } from '../utils/calc.js';
import { denomTotal } from '../utils/cash.js';
import { num, yes, roundTo, COUNTER_ORDER_TYPE, CASH_MODE } from '../utils/format.js';
import { payMethod } from '../backend/mappers.js';
import { backOffice, pushDrafts, pendingFiles, takePendingFile, avoirLinkFor, serveAvoir, chargeCustomer } from '../offline/backOffice.js';

const H72 = 72 * 3600 * 1000;
const D30 = 30 * 86400000;
const CHECK_MS = 15000;
const SNAPSHOT_MS = 5 * 60 * 1000;
const pad = (n, w = 2) => String(n).padStart(w, '0');
const stamp = (d = new Date()) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
const DEV_KEY = 'pharmpos_device_id';
/** Empreintes de connexion hors ligne : une par pharmacie et identifiant. */
const loginKey = (tenant, username) => String(tenant || '').trim().toUpperCase() + '|' + String(username || '').trim().toLowerCase();
const uuid = () => (globalThis.crypto && crypto.randomUUID ? crypto.randomUUID() : null);
/** Caisse ouverte par la personne connectée (copie du poste ou caisse ouverte pendant la coupure). */
const mine = (sh, user) => !!sh && !!user && (sh.CashierID ? sh.CashierID === user.id : sh.Username === user.username || sh.Username === user.name);
/** Travail hors ligne possible pour la personne : caisse, achats (BL) ou avoirs clients. */
export const offlineEligible = (session) => session.has('pos') || session.has('purchases') || session.has('avoirs');

let checkTimer = null;
let snapTimer = null;
let unlocking = null;
let unlockRun = null;
let watching = false;

export const useOffline = defineStore('offline', {
  state: () => ({
    online: true, since: null, syncing: false, ready: false, canSign: false, offlineSession: false,
    deviceId: '', deviceName: '', users: [], logins: [], pending: 0, others: 0, journal: [], lastSync: null, snapshotAt: '',
    meta: { lastServerContact: 0, maxClientTime: 0, failedPins: 0 }, status: null, reviewCount: 0,
    _keys: null, _snap: null
  }),
  getters: {
    /** Le poste peut répondre à la place du serveur (copie + clés en mémoire). */
    available: (st) => st.ready && !!st._snap && !!st._keys && st.canSign,
    /** Requêtes servies par le poste : pendant la coupure, et jusqu'à la reconnexion d'une session ouverte hors ligne
     *  (son jeton local n'est pas reconnu par le serveur). */
    active: (st) => (!st.online || st.offlineSession) && st.ready && !!st._snap,
    isPrepared: (st) => (userId) => st.users.some((u) => u.id === userId),
    displayJournal: (st) => st.journal.slice().sort((a, b) => b.seq - a.seq)
  },
  actions: {
    /* ================= démarrage et surveillance du réseau ================= */
    async init() {
      // identifiant du poste : celui déclaré par le titulaire, sinon celui du navigateur (aucune déclaration requise)
      try { this.deviceId = localStorage.getItem(DEV_KEY) || currentDeviceId(); } catch (e) { this.deviceId = currentDeviceId(); }
      try {
        const dev = await idbGet('device');
        if (dev && dev.id && dev.id === this.deviceId) this.deviceName = dev.name;
        this.users = ((await idbGet('users')) || []).map(({ id, name, role, username }) => ({ id, name, role, username }));
        this.logins = ((await idbGet('logins')) || []).filter((u) => u.until > Date.now()).map(({ key, name, username }) => ({ key, name, username }));
        this.meta = { ...this.meta, ...((await idbGet('meta')) || {}) };
        this.pending = (await idbGet('journalCount')) || 0;
      } catch (e) { /* IndexedDB indisponible : pas de mode hors ligne sur ce navigateur */ }
      // session restaurée après un rechargement (en ligne ou hors ligne) : clés, copie et journal relus sans réseau
      unlocking = this.unlockOnce();
      await unlocking;
      if (!watching && typeof window !== 'undefined') {
        watching = true;
        // coupure signalée par le navigateur (Wi-Fi, câble) : bascule immédiate ; retour confirmé par le serveur
        window.addEventListener('offline', () => { if (this.online) this.goOffline(); });
        window.addEventListener('online', () => { this.check(); });
      }
      await this.check();
      clearInterval(checkTimer);
      checkTimer = setInterval(() => this.check(), CHECK_MS);
    },
    /** Attendu par les appels coupés en plein vol : la copie du poste est peut-être encore en cours de lecture. */
    async whenUnlocked() { try { await unlocking; } catch (e) { /* ignoré */ } },
    /** Une seule lecture de la copie à la fois. Au rechargement pendant une coupure, plusieurs appels échouent ensemble
     *  (caisse, notifications, gardes) : tous attendent la même lecture. Avant, ceux arrivés pendant la lecture voyaient
     *  les clés déjà là, n'attendaient pas la copie et répondaient « serveur injoignable » (caisse restée vide). */
    unlockOnce() {
      if (!unlockRun) unlockRun = this.unlock().finally(() => { unlockRun = null; });
      return unlockRun;
    },
    async saveMeta() { try { await idbSet('meta', this.meta); } catch (e) { /* ignoré */ } },

    /** Teste le serveur et sa base : en cas d'échec, le poste passe hors ligne tout seul. */
    async check() {
      const ok = await health();
      const now = Date.now();
      if (now > this.meta.maxClientTime) this.meta.maxClientTime = now;
      if (ok) {
        this.meta.lastServerContact = now;
        this.meta.failedPins = 0;
        if (!this.online) await this.goOnline();
      } else if (this.online) {
        this.goOffline();
      }
      this.saveMeta();
      return ok;
    },
    goOffline() {
      this.online = false;
      this.since = Date.now();
      const ui = useUi();
      if (this.available) ui.toast('Connexion perdue : le travail continue hors ligne (ventes et caisse, saisie et chargement des BL en CSV ou Excel, avoirs clients). Tout sera envoyé au retour du réseau.', true);
      else if (useSession().loggedIn) ui.toast('Connexion au serveur perdue. Ce poste n\'a pas encore de copie des données : travail hors ligne impossible.', true);
    },
    async goOnline() {
      this.online = true;
      this.since = null;
      const session = useSession();
      const ui = useUi();
      if (this.offlineSession) {
        ui.toast(`Réseau revenu : reconnectez-vous avec votre mot de passe pour envoyer ${this.pending} opération(s).`);
        return;
      }
      if (session.token) { ui.toast('Réseau revenu.'); await this.sync(); }
    },

    /* ================= clés et copie du poste ================= */
    /** Clés du poste, copie des données et journal relus sur le poste, sans réseau, pour la personne connectée. */
    async unlock() {
      const session = useSession();
      if (!session.loggedIn || !session.user || !offlineEligible(session)) return false;
      try {
        if (!this._keys) await this.setKeys(await api.get('/offline/keys'));
        await this.loadJournal();
        if (!this._snap) { try { await this.loadSnapshot(); } catch (e) { /* pas encore de copie sur ce poste */ } }
        if (session.token === 'offline' && this._snap) {
          this.offlineSession = true;
          session.lists = this._snap.lists || {};
          session.listsLoaded = true;
        }
        return true;
      } catch (e) { return false; }
    },

    /* ================= après une connexion en ligne ================= */
    async afterLogin() {
      const session = useSession();
      if (!session.token || session.token === 'offline' || !offlineEligible(session)) return;
      try {
        // poste déclaré par le titulaire : son nom est affiché ; la caisse hors ligne marche aussi sans déclaration
        try {
          this.status = await api.get('/offline/status', { deviceId: this.deviceId });
          this.reviewCount = this.status.reviewCount || 0;
          if (this.status.device) {
            this.deviceName = this.status.device.name;
            await idbSet('device', { id: this.deviceId, name: this.deviceName });
          }
        } catch (e) { /* statut indisponible : sans conséquence */ }
        await this.setKeys(await api.get('/offline/keys'));
        await this.loadJournal();
        await this.refreshSnapshot();
        if (this.journal.some((e) => e.status === 'pending' && e.userId === session.user.id)) await this.sync();
        else await this.pushDrafts();
        clearInterval(snapTimer);
        snapTimer = setInterval(() => { if (this.online && this.canSign && session.token && session.token !== 'offline') this.refreshSnapshot().catch(() => {}); }, SNAPSHOT_MS);
      } catch (e) { /* hors ligne ou stockage indisponible : rien à faire */ }
    },
    async setKeys(k) {
      this._keys = markRaw({ data: await aesKey(k.dataKey), sign: k.signKey ? await hmacKey(k.signKey) : null, userId: k.user.id });
      this.canSign = !!k.signKey;
    },
    async refreshSnapshot() {
      try {
        const snap = await api.get('/offline/snapshot', { deviceId: this.deviceId });
        // journal pas encore envoyé : caisses ouvertes pendant la coupure gardées, caisses clôturées pendant la coupure retirées
        const pend = this.journal.filter((e) => e.status === 'pending');
        const bodyOf = (e) => { try { return JSON.parse(e.body); } catch (x) { return { payload: {} }; } };
        const openedHere = new Set(pend.filter((e) => e.type === 'shiftOpen').map((e) => e.id));
        const closedHere = new Set(pend.filter((e) => e.type === 'shiftClose').map((e) => bodyOf(e).payload.shiftUuid).filter(Boolean));
        const local = ((this._snap && this._snap.openShifts) || []).filter((x) => x.Offline && openedHere.has(x.OpenRef));
        snap.openShifts = [...(snap.openShifts || []).filter((x) => !closedHere.has(x.ShiftUUID)), ...local];
        snap.closedShifts = pend.length ? ((this._snap && this._snap.closedShifts) || []) : [];
        // avoirs créés pendant la coupure et pas encore envoyés : gardés en tête de liste
        const avoirsHere = new Set(pend.filter((e) => e.type === 'avoir').map((e) => e.id));
        const localAvoirs = ((this._snap && this._snap.avoirs) || []).filter((a) => a.offline && avoirsHere.has(a.createRef));
        if (snap.avoirs && localAvoirs.length) snap.avoirs = [...localAvoirs, ...snap.avoirs];
        await this.storeSnapshot(snap);
        this.meta.lastServerContact = Date.now();
      } catch (e) {
        if (/device_disabled/.test(e.message)) await this.wipeAfterJournal();
        else throw e;
      }
    },
    async storeSnapshot(snap) {
      this._snap = markRaw(snap);
      this.snapshotAt = snap.takenAt;
      this.ready = true;
      await idbSet('snapshot', await encryptJson(this._keys.data, snap));
    },
    async loadSnapshot() {
      const box = await idbGet('snapshot');
      if (!box) throw new Error('Ce poste n\'a pas encore de copie des données : connectez-vous une fois en ligne.');
      const snap = await decryptJson(this._keys.data, box);
      this._snap = markRaw(snap);
      this.snapshotAt = snap.takenAt;
      this.ready = true;
    },
    /** Caisse ouverte ou clôturée en ligne : la copie du poste suit tout de suite (coupure dans les 5 minutes). */
    async noteShift(shift, closedId) {
      if (!this._snap || !this._keys) return;
      // une seule caisse ouverte par pharmacie : celle qui vient d'être ouverte remplace la copie
      this._snap.openShifts = shift ? [shift] : (this._snap.openShifts || []).filter((x) => closedId && x.ShiftUUID !== closedId);
      try { await this.storeSnapshot(this._snap); } catch (e) { /* copie mise à jour au prochain passage */ }
    },
    async loadJournal() {
      const box = await idbGet('journal');
      this.journal = box ? await decryptJson(this._keys.data, box) : [];
      this.countPending();
    },
    countPending() {
      const me = (useSession().user || {}).id;
      const todo = this.journal.filter((e) => e.status === 'pending');
      this.pending = todo.length;
      // opérations d'une autre personne : envoyées à sa prochaine connexion sur ce poste (à son nom, dans sa caisse)
      this.others = todo.filter((e) => e.userId !== me).length;
    },
    async saveJournal() {
      this.countPending();
      await idbSet('journal', await encryptJson(this._keys.data, this.journal));
      await idbSet('journalCount', this.pending);
    },
    /** Poste retiré ou décoché : on efface sa copie une fois le journal envoyé (le compteur HL-… est gardé). */
    async wipeAfterJournal() {
      if (this.journal.some((e) => e.status === 'pending')) return;
      await Promise.all(['snapshot', 'users', 'journal', 'journalCount'].map((k) => idbDel(k)));
      this.users = []; this.journal = []; this.pending = 0; this.others = 0; this.ready = false; this._snap = null;
    },

    /* ================= préparation du poste (code PIN, facultatif) ================= */
    registerDevice(id, name) {
      this.deviceId = id; this.deviceName = name;
      try { localStorage.setItem(DEV_KEY, id); } catch (e) { /* ignoré */ }
      return idbSet('device', { id, name });
    },
    async prepare(pin) {
      const r = await api.post('/offline/prepare', { deviceId: this.deviceId, pin });
      const salt = newSalt();
      const wrapped = await encryptJson(await pinKey(pin, salt), r); // le PIN n'est jamais stocké
      const list = ((await idbGet('users')) || []).filter((u) => u.id !== r.user.id);
      list.push({ id: r.user.id, name: r.user.name || r.user.username, username: r.user.username, role: r.user.role, salt, wrapped });
      await idbSet('users', list);
      this.users = list.map(({ id, name, role, username }) => ({ id, name, role, username }));
      this.deviceName = r.deviceName;
      await this.setKeys(r);
      await this.loadJournal();
      await this.refreshSnapshot();
    },

    /* ================= connexion pendant une coupure ================= */
    guardOfflineLogin() {
      if (this.meta.failedPins >= 5) throw new Error('Connexion hors ligne bloquée après 5 essais faux. Attendez le retour du réseau.');
      if (this.meta.lastServerContact && Date.now() - this.meta.lastServerContact > H72) throw new Error('Plus de 72 h sans le serveur : la connexion hors ligne est refusée. Attendez le retour du réseau.');
      if (Date.now() < this.meta.maxClientTime - 10 * 60 * 1000) throw new Error('L\'horloge de l\'ordinateur a été reculée : connexion hors ligne refusée.');
    },
    async wrongSecret(what) {
      this.meta.failedPins++;
      await this.saveMeta();
      const left = 5 - this.meta.failedPins;
      return new Error(left > 0 ? `${what} incorrect (${left} essai${left > 1 ? 's' : ''} restant${left > 1 ? 's' : ''}).` : `${what} incorrect : connexion hors ligne bloquée jusqu'au retour du réseau.`);
    },
    /** Ouvre la session hors ligne : copie du poste exigée, session gardée si la page est rechargée. */
    async startOfflineSession(k) {
      await this.setKeys(k);
      await this.loadSnapshot();
      await this.loadJournal();
      this.meta.failedPins = 0;
      await this.saveMeta();
      const session = useSession();
      session.token = 'offline';
      session.user = k.user;
      session.permissions = k.permissions;
      session.settings = this._snap.settings;
      session.lists = this._snap.lists || {};
      session.listsLoaded = true;
      session.persist();
      this.offlineSession = true;
      this.countPending();
    },
    async pinLogin(userId, pin) {
      this.guardOfflineLogin();
      const entry = ((await idbGet('users')) || []).find((u) => u.id === userId);
      if (!entry) throw new Error('Cette personne n\'a pas préparé ce poste.');
      let k;
      try {
        k = await decryptJson(await pinKey(pin, entry.salt), entry.wrapped);
      } catch (e) {
        throw await this.wrongSecret('Code PIN');
      }
      await this.startOfflineSession(k);
    },
    /** Après une connexion en ligne : empreinte du mot de passe gardée 30 jours sur le poste (jamais le mot de passe). */
    async rememberLogin(tenantCode, username, password) {
      const session = useSession();
      if (!password || !session.user || !offlineEligible(session)) return;
      try {
        const key = loginKey(tenantCode, username);
        const salt = newSalt();
        const wrapped = await encryptJson(await pinKey(password, salt), { user: session.user, permissions: session.permissions });
        const list = ((await idbGet('logins')) || []).filter((u) => u.key !== key && u.until > Date.now());
        list.push({ key, id: session.user.id, name: session.user.name || session.user.username, username: session.user.username, salt, wrapped, until: Date.now() + D30 });
        await idbSet('logins', list);
        this.logins = list.map(({ key: k, name, username: u }) => ({ key: k, name, username: u }));
      } catch (e) { /* WebCrypto ou IndexedDB indisponible : pas de connexion hors ligne sur ce navigateur */ }
    },
    /** Connexion pendant une coupure avec l'identifiant et le mot de passe habituels (connexion en ligne il y a moins de 30 jours). */
    async passwordLogin(tenantCode, username, password) {
      this.guardOfflineLogin();
      const entry = ((await idbGet('logins')) || []).find((u) => u.key === loginKey(tenantCode, username));
      if (!entry) throw new Error('Le serveur ne répond pas et ce compte ne s\'est jamais connecté en ligne sur ce poste : connexion hors ligne impossible.');
      if (entry.until < Date.now()) throw new Error('Le serveur ne répond pas et votre dernière connexion en ligne sur ce poste date de plus de 30 jours : connexion hors ligne refusée.');
      let w;
      try {
        w = await decryptJson(await pinKey(password, entry.salt), entry.wrapped);
      } catch (e) {
        throw await this.wrongSecret('Mot de passe');
      }
      const k = await api.get('/offline/keys');
      await this.startOfflineSession({ ...k, user: w.user, permissions: w.permissions });
    },

    /* ================= journal ================= */
    async nextId() {
      const seq = ((await idbGet('seq')) || 0) + 1;
      await idbSet('seq', seq);
      return { seq, id: `HL-${this.deviceId.slice(-4)}-${pad(seq, 4)}` };
    },
    async append(type, payload, display) {
      if (!this._keys || !this._keys.sign) throw new Error('Ce poste n\'a pas encore de copie des données : travail hors ligne impossible.');
      const session = useSession();
      const { seq, id } = await this.nextId();
      // identifiant unique de l'opération : renvoyer le journal ne crée jamais de doublon côté serveur
      const body = JSON.stringify({ id, uuid: uuid(), seq, type, at: Date.now(), atLabel: stamp(), payload });
      const entry = { id, seq, type, userId: session.user.id, userName: session.user.name || session.user.username, body, sig: await sign(this._keys.sign, body), status: 'pending', display, createdAt: stamp() };
      this.journal.push(entry);
      await this.saveJournal();
      return entry;
    },

    /* ================= émulation de l'API pendant la coupure ================= */
    snapCheck() {
      if (!this._snap) throw new Error('Copie des données indisponible sur ce poste.');
      if (this.meta.lastServerContact && Date.now() - this.meta.lastServerContact > H72) throw new Error('Plus de 72 h sans le serveur : le travail hors ligne est suspendu jusqu\'au retour du réseau.');
    },
    /** Caisse en cours de la pharmacie : la sienne, sinon celle ouverte par un collègue (toute l'équipe y vend). */
    myShift() {
      const open = (this._snap && this._snap.openShifts) || [];
      return open.find((x) => mine(x, useSession().user)) || open[open.length - 1] || null;
    },
    async handle(method, url, body) {
      this.snapCheck();
      const snap = this._snap;
      const m = (re) => url.match(re);
      if (method === 'GET' && url.startsWith('/pos/bootstrap')) {
        return {
          ok: true, products: snap.products, categories: snap.categories, tables: snap.tables, customers: snap.customers,
          heldOrders: snap.heldOrders, openShift: this.myShift(),
          lists: snap.lists, settings: snap.settings, insurers: snap.insurers || [], prescribers: snap.prescribers || [], countingLots: {}, refreshedAt: snap.takenAt + ' (copie hors ligne)'
        };
      }
      if (method === 'GET' && url.startsWith('/lists')) return { ok: true, rows: [], grouped: snap.lists };
      // sessions de caisse : ouverture, clôture à l'aveugle et résumé, tenus par le poste pendant la coupure
      if (method === 'GET' && url.startsWith('/shifts/current')) return { shift: this.myShift() };
      if (method === 'GET' && url.startsWith('/shifts/my-drawer')) return { drawer: null };
      if (method === 'GET' && url.startsWith('/shifts/reading-types')) return { rows: snap.readingTypes || [] };
      if (method === 'GET' && (url.startsWith('/shifts/list') || url.startsWith('/modules/shifts'))) return { rows: this.myShift() ? [this.myShift()] : [] };
      if (method === 'POST' && url === '/shifts/open') return this.openShift(body);
      let r = m(/^\/shifts\/([^/?]+)\/summary/);
      if (method === 'GET' && r) return this.shiftSummary(decodeURIComponent(r[1]));
      r = m(/^\/shifts\/([^/?]+)\/close$/);
      if (method === 'POST' && r) return this.closeShift(decodeURIComponent(r[1]), body);
      r = m(/^\/orders\/([^/?]+)$/);
      if (method === 'GET' && r) {
        const id = decodeURIComponent(r[1]);
        const order = snap.heldOrders.find((o) => o.OrderID === id);
        if (!order) throw new Error('Commande introuvable sur la copie de ce poste.');
        return { ok: true, order, items: (snap.orderItems || []).filter((i) => i.OrderID === id) };
      }
      r = m(/^\/orders\/([^/?]+)\/cancel$/);
      if (method === 'POST' && r) return this.cancelOrder(decodeURIComponent(r[1]), body.reason);
      if (method === 'POST' && url === '/sales') return this.sale(body);
      if (method === 'POST' && url === '/orders/hold') throw new Error('La mise en attente attend le retour du réseau. Encaissez directement.');
      // BL fournisseurs et avoirs clients
      const bo = await backOffice(this, method, url, body);
      if (bo !== undefined) return bo;
      throw new Error('Cette fonction attend le retour du réseau (hors ligne depuis ' + new Date(this.since || Date.now()).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) + ').');
    },

    /** Ouverture de caisse pendant la coupure : numéro provisoire HL-…, numéro SH définitif au retour du réseau. */
    async openShift(p) {
      const session = useSession();
      const cur = this.myShift();
      if (cur) throw new Error('La caisse ' + cur.ShiftID + ' est déjà ouverte (' + cur.Username + ') : clôturez-la avant d\'en ouvrir une nouvelle.');
      const opening = denomTotal(p.denominations);
      const entry = await this.append('shiftOpen', { team: p.team || null, denominations: p.denominations || {}, notes: p.notes || '' },
        { label: 'Ouverture de caisse (fond ' + opening.toLocaleString('fr-FR') + ')', total: 0 });
      const shift = {
        ShiftID: entry.id, ShiftUUID: '', ShiftNo: entry.id, Team: p.team || '', Username: session.user.name || session.user.username, CashierID: session.user.id,
        OpeningTime: entry.createdAt, ClosingTime: '', OpeningCash: opening, ExpectedCash: '', ClosingCash: '', Difference: '', DifferenceReason: '',
        Status: 'Open', JavaStatus: 'OPEN', Validated: 'NO', ValidatedBy: '', Notes: p.notes || '', TotalSales: 0, CashSales: 0, Summary: {},
        OriginalClosing: '', OriginalOpening: '', Corrections: '', Offline: true, OpenUuid: JSON.parse(entry.body).uuid || '', OpenRef: entry.id
      };
      this._snap.openShifts = [...(this._snap.openShifts || []).filter((x) => !mine(x, session.user)), shift];
      await this.storeSnapshot(this._snap);
      return { ok: true, shift, openingGap: 0 };
    },
    shiftById(id) {
      const all = [...((this._snap && this._snap.openShifts) || []), ...((this._snap && this._snap.closedShifts) || [])];
      return all.find((x) => x.ShiftID === id || x.ShiftUUID === id) || null;
    },
    /** Résumé tenu par le poste : seulement les ventes de la coupure ; l'attendu reste caché (clôture à l'aveugle). */
    shiftSummary(id) {
      const sh = this.shiftById(id);
      if (!sh) throw new Error('Caisse introuvable sur la copie de ce poste.');
      const sales = this.journal.filter((e) => e.type === 'sale' && !(e.display && e.display.voided) && JSON.parse(e.body).payload.shiftId === sh.ShiftID);
      const byMode = {};
      sales.forEach((e) => (JSON.parse(e.body).payload.payments || []).forEach((x) => { if (num(x.amount) > 0) byMode[x.mode] = (byMode[x.mode] || 0) + num(x.amount); }));
      // monnaie rendue : sortie des espèces
      const change = sales.reduce((a, e) => a + num(e.display.bill && e.display.bill.ChangeDue), 0);
      if (byMode[CASH_MODE] !== undefined) byMode[CASH_MODE] = roundTo(byMode[CASH_MODE] - change, 2);
      const electronic = {};
      Object.entries(byMode).forEach(([k, v]) => { if (k !== CASH_MODE) electronic[k] = v; });
      return {
        ok: true,
        shift: { ...sh, ActualCash: sh.ClosingCash === '' ? null : sh.ClosingCash, KeepInDrawer: 'NO' },
        summary: {
          blind: true, offline: true, billCount: sales.length, totalSales: roundTo(sales.reduce((a, e) => a + num(e.display.total), 0), 2), expectedCash: null,
          byMode: Object.entries(byMode).map(([mode, total]) => ({ mode, total, refunded: 0, net: total })), refunds: 0, refundsByMode: [],
          cashOther: 0, cashIn: 0, cashOut: 0, cashExpenses: 0, electronic,
          floatIncluded: sh.FloatIncluded !== false, floatSetAside: num(sh.FloatSetAside), drawerCount: sh.DrawerCount === undefined ? null : sh.DrawerCount
        },
        movements: [], counts: [], readings: []
      };
    },
    /** Clôture à l'aveugle pendant la coupure : le serveur calcule l'écart au retour du réseau (titulaire prévenu). */
    async closeShift(id, p) {
      const session = useSession();
      const sh = this.shiftById(id);
      if (!sh || sh.ClosingTime) throw new Error('Caisse introuvable ou déjà clôturée sur ce poste.');
      if (!mine(sh, session.user) && !session.isAdmin && !((session.permissions || {}).javaPermissions || []).includes('cash:validate')) {
        throw new Error('Seule la personne qui a ouvert cette caisse (' + sh.Username + ') ou le titulaire peut la clôturer.');
      }
      const missing = (this._snap.readingTypes || []).filter((t) => t.requiredAtClose && !(p.readings || []).some((x) => x.typeCode === t.code));
      if (missing.length) throw new Error('Relevé obligatoire à saisir : ' + missing.map((t) => t.label).join(', ') + '.');
      const aside = p.floatIncluded === false ? Math.max(0, num(p.floatSetAside)) : 0;
      const counted = denomTotal(p.denominations) + aside;
      await this.append('shiftClose', {
        shiftUuid: sh.ShiftUUID || '', openUuid: sh.ShiftUUID ? '' : (sh.OpenUuid || ''), openRef: sh.ShiftUUID ? '' : (sh.OpenRef || ''), shiftNo: sh.ShiftID,
        denominations: p.denominations || {}, readings: p.readings || [], notes: p.notes || '', differenceReason: p.differenceReason || '',
        floatIncluded: p.floatIncluded !== false, floatSetAside: p.floatIncluded === false ? aside : null
      }, { label: 'Clôture de la caisse ' + sh.ShiftID + ' (' + counted.toLocaleString('fr-FR') + ' comptés)', total: 0 });
      const closed = { ...sh, Status: 'Closed', JavaStatus: 'CLOSED', ClosingTime: stamp(), ClosingCash: counted,
        FloatIncluded: p.floatIncluded !== false, FloatSetAside: aside, DrawerCount: denomTotal(p.denominations) };
      this._snap.openShifts = (this._snap.openShifts || []).filter((x) => x !== sh && x.ShiftID !== sh.ShiftID);
      this._snap.closedShifts = [...(this._snap.closedShifts || []).filter((x) => x.ShiftID !== sh.ShiftID), closed].slice(-10);
      await this.storeSnapshot(this._snap);
      return { ok: true, blind: true, counted, difference: null, shift: closed };
    },

    /** Vente pendant la coupure : ticket provisoire HL-…, numéro définitif au retour du réseau. */
    async sale(p) {
      const snap = this._snap;
      const s = snap.settings;
      const session = useSession();
      if (session.user.role === 'Cashier' && s.OfflineSellers === 'pharmacists' && !p.sourceOrderId) {
        throw new Error('Pendant une coupure, le caissier encaisse seulement les paniers reçus avant la coupure (Commandes en attente).');
      }
      const lines = p.items.map((it) => {
        const prod = snap.products.find((x) => x.ProductID === it.productId) || {};
        return { ...it, product: prod, name: prod.ProductName || it.productId, taxRate: prod.TaxRate, reimbursable: prod.Reimbursable !== 'NO' };
      });
      // tiers payant : l'assureur doit figurer sur la copie du poste
      const ins = p.insurerId ? (snap.insurers || []).find((i) => i.InsurerID === p.insurerId) : null;
      if (p.insurerId && !ins) throw new Error('Assureur inconnu sur la copie de ce poste.');
      if (ins && !String(p.memberNo || '').trim()) throw new Error('Matricule du patient obligatoire pour le tiers payant.');
      if (ins && ins.RequireRef === 'YES' && !String(p.coverageRef || '').trim()) throw new Error(ins.Name + ' exige le numéro de bon de prise en charge.');
      const t = computeTotals(lines, s, { ...p, insurerId: ins ? ins.InsurerID : '', coverageRate: ins ? num(p.coverageRate) : 0 });
      const dec = num(s.CurrencyDecimals ?? 2);
      const tendered = roundTo((p.payments || []).reduce((a, x) => a + num(x.amount), 0), dec);
      if (tendered + 0.0001 < t.patientShare) throw new Error(ins ? 'Le montant payé est inférieur à la part patient.' : 'Le montant payé est inférieur au total dû.');
      const modes = [...new Set((p.payments || []).filter((x) => num(x.amount) > 0).map((x) => x.mode))];
      const shift = this.myShift();
      // remise d'un avoir client : lien vers l'avoir (en ligne, ou créé pendant la coupure) envoyé avec la vente
      const payload = { ...p, shiftId: shift ? shift.ShiftID : '', custOrderLink: p.custOrderId ? avoirLinkFor(snap, p.custOrderId) : null };
      const taxOn = yes(s.TaxEnabled);
      const items = lines.map((l) => {
        const rate = taxOn ? (l.taxRate === null || l.taxRate === undefined || l.taxRate === '' ? num(s.DefaultTaxRate) : num(l.taxRate)) : 0;
        const gross = num(l.qty) * num(l.price) - num(l.itemDiscount);
        const ui = unitInfo(l.product, l.unit) || unitInfo(l.product, 'box');
        const stockQty = Math.round((num(l.qty) / ui.perBox) * 1000000) / 1000000;
        return { ProductID: l.productId, ProductName: l.name + (ui.key !== 'box' ? ' (' + ui.name + ')' : ''), Qty: l.qty, StockQty: stockQty, SaleUnit: l.unit || 'box', Price: l.price, ListPrice: num(l.product.SellingPrice), PriceEdited: l.priceEdited ? 'YES' : 'NO', Reimbursable: l.reimbursable ? 'YES' : 'NO', ItemDiscount: num(l.itemDiscount), TaxRate: rate, TaxAmount: roundTo(String(s.PricesIncludeTax ?? 'YES').toUpperCase() !== 'NO' ? gross * rate / (100 + rate) : gross * rate / 100, 2), LineTotal: roundTo(gross, 2), BatchNo: l.product.BatchNo || '', ExpiryDate: l.product.ExpiryDate || '', PrescriptionRequired: l.product.PrescriptionRequired || 'NO' };
      });
      // comme une facture du serveur : sous-total avant toute remise, remise des lignes et remise globale ensemble
      const lineDisc = roundTo(items.reduce((a, it) => a + num(it.ItemDiscount), 0), dec);
      const bill = {
        BillID: '', BillNo: '', DateTime: stamp(), OrderType: p.orderType, TableNumber: p.orderType === COUNTER_ORDER_TYPE ? p.tableNumber : '',
        CustomerName: p.customerName || 'Client de passage', Mobile: p.customerMobile || '', Cashier: session.user.username,
        ItemCount: t.items, Subtotal: roundTo(t.subtotal + lineDisc, dec), DiscountAmount: roundTo(t.discount + lineDisc, dec), TaxAmount: t.tax, ServiceCharge: t.serviceCharge, Tip: t.tip, GrandTotal: t.total,
        PaidAmount: tendered, ChangeDue: roundTo(tendered - t.patientShare, dec), PaymentMode: modes.length > 1 ? 'Split' : (modes[0] || (t.patientShare <= 0 && ins ? 'Tiers payant' : CASH_MODE)),
        InsurerID: ins ? ins.InsurerID : '', InsurerName: ins ? ins.Name : '', MemberNo: p.memberNo || '', CoverageRate: ins ? num(p.coverageRate) : 0, CoverageRef: p.coverageRef || '',
        InsurerShare: t.insurerShare, PatientShare: t.patientShare, InsurerStatus: t.insurerShare > 0 ? 'Pending' : '',
        Status: 'Completed', RxVerified: p.rxVerified ? 'YES' : 'NO', PrescriptionRef: p.prescriptionRef || '', PrescriberName: p.prescriberName || '',
        Notes: p.notes || '', Provisional: true
      };
      const entry = await this.append('sale', payload, { bill, items, total: t.total });
      bill.BillNo = entry.id;
      // la copie locale suit les ventes : stock et paniers en attente
      items.forEach((it) => { const prod = snap.products.find((x) => x.ProductID === it.ProductID); if (prod && yes(prod.StockTracking)) prod.CurrentStock = num(prod.CurrentStock) - num(it.StockQty); });
      if (p.sourceOrderId) snap.heldOrders = snap.heldOrders.filter((o) => o.OrderID !== p.sourceOrderId);
      // avoir remis et solde du client payé avec son avoir (ou à crédit) : suivis sur le poste
      if (p.custOrderId) serveAvoir(snap, p.custOrderId, items);
      chargeCustomer(snap, p.customerId, (p.payments || []).filter((x) => payMethod(x.mode) === 'CREDIT').reduce((a, x) => a + num(x.amount), 0));
      await this.storeSnapshot(snap);
      return { ok: true, bill, items, kotNumbers: [], offline: true };
    },
    async cancelOrder(orderId, reason) {
      const snap = this._snap;
      await this.append('cancelOrder', { orderId, reason }, { label: 'Annulation du panier ' + orderId, total: 0 });
      snap.heldOrders = snap.heldOrders.filter((o) => o.OrderID !== orderId);
      await this.storeSnapshot(snap);
      return { ok: true, heldOrders: snap.heldOrders };
    },
    /** Annuler, sur ce poste, une vente faite pendant la coupure. */
    async voidSale(entryId, reason) {
      const e = this.journal.find((x) => x.id === entryId && x.type === 'sale');
      if (!e || e.display.voided) throw new Error('Vente introuvable ou déjà annulée.');
      await this.append('void', { ref: entryId, reason }, { label: 'Annulation de ' + entryId, total: -num(e.display.total) });
      e.display.voided = true;
      if (this._snap) {
        e.display.items.forEach((it) => { const prod = this._snap.products.find((x) => x.ProductID === it.ProductID); if (prod && yes(prod.StockTracking)) prod.CurrentStock = num(prod.CurrentStock) + (num(it.StockQty) || num(it.Qty)); });
        await this.storeSnapshot(this._snap);
      }
      await this.saveJournal();
    },

    /* ================= retour du réseau : envoi du journal ================= */
    async sync() {
      const session = useSession();
      if (!this.online || this.syncing || !session.token || session.token === 'offline' || !this.deviceId) return null;
      if (!this._keys) { try { await this.afterLogin(); } catch (e) { return null; } if (!this._keys) return null; }
      // brouillons de BL gardés sur le poste pendant la coupure : envoyés au serveur
      await this.pushDrafts();
      // chacun envoie ses propres opérations : ventes et caisse restent au nom de celui qui les a faites
      const todo = this.journal.filter((e) => e.status === 'pending' && e.userId === session.user.id);
      if (!todo.length) return null;
      this.syncing = true;
      const ui = useUi();
      try {
        const r = await api.post('/offline/sync', { deviceId: this.deviceId, ops: todo.map((e) => ({ userId: e.userId, body: e.body, sig: e.sig })) });
        const byId = Object.fromEntries(r.results.map((x) => [x.id, x]));
        todo.forEach((e) => {
          const x = byId[e.id];
          if (!x) return;
          e.status = x.status === 'ok' ? 'sent' : x.status;
          e.ref = x.ref || '';
          e.issues = x.issues || [];
          e.syncedAt = stamp();
        });
        // on garde les opérations envoyées 3 jours pour consultation, puis on les retire du poste
        const limit = Date.now() - 3 * 86400000;
        this.journal = this.journal.filter((e) => e.status === 'pending' || !e.syncedAt || new Date(e.syncedAt.replace(' ', 'T')).getTime() > limit);
        await this.saveJournal();
        const review = r.results.filter((x) => x.status === 'review').length;
        const failed = r.results.filter((x) => x.status === 'failed').length;
        this.lastSync = { sent: r.results.length, review, failed, at: Date.now() };
        ui.toast(`Coupure : ${r.results.length} opération(s) envoyée(s)${review ? ` (${review} à vérifier)` : ''}${failed ? `, ${failed} à refaire` : ''}.`, failed > 0);
        if (this.canSign) await this.refreshSnapshot().catch(() => {});
        try { const { usePos } = await import('./pos.js'); const pos = usePos(); if (pos.loaded) pos.load(true); } catch (e) { /* caisse pas ouverte */ }
        return this.lastSync;
      } catch (e) {
        ui.toast(/joindre/.test(e.message) ? 'La connexion a été coupée pendant l\'envoi. Vérifiez si le ticket est sorti avant de refaire une vente.' : 'Envoi du journal impossible : ' + e.message, true);
        return null;
      } finally {
        this.syncing = false;
      }
    },
    /** Brouillons de BL saisis pendant la coupure : envoyés au serveur une fois reconnecté. */
    async pushDrafts() {
      const session = useSession();
      if (!this.online || !session.token || session.token === 'offline' || !this._keys) return 0;
      try {
        const n = await pushDrafts(this);
        if (n) useUi().toast(n + ' brouillon(s) de BL de la coupure envoyé(s) : reprenez-les dans Achat - BL › Brouillons.');
        return n;
      } catch (e) { return 0; }
    },
    /** PDF et photos de BL chargés pendant la coupure, à lire maintenant (Chargement BL). */
    async pendingFiles() { try { return this._keys ? await pendingFiles(this) : []; } catch (e) { return []; } },
    async takePendingFile(id) { return this._keys ? takePendingFile(this, id) : null; },
    endOfflineSession() {
      this.offlineSession = false;
      this._keys = null;
    }
  }
});
