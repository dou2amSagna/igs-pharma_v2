// Caisse hors ligne côté navigateur : détection de coupure, copie chiffrée, journal signé, envoi au retour du réseau.
import { unitInfo } from '../utils/packaging.js';
import { defineStore } from 'pinia';
import { markRaw } from 'vue';
import { api, health } from '../api.js';
import { useSession } from './session.js';
import { useUi } from './ui.js';
import { idbGet, idbSet, idbDel } from '../offline/idb.js';
import { pinKey, newSalt, aesKey, hmacKey, encryptJson, decryptJson, sign } from '../offline/crypto.js';
import { computeTotals } from '../utils/calc.js';
import { num, yes, roundTo, COUNTER_ORDER_TYPE, CASH_MODE } from '../utils/format.js';

const H72 = 72 * 3600 * 1000;
const CHECK_MS = 15000;
const SNAPSHOT_MS = 5 * 60 * 1000;
const pad = (n, w = 2) => String(n).padStart(w, '0');
const stamp = (d = new Date()) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
const DEV_KEY = 'pharmpos_device_id';

let checkTimer = null;
let snapTimer = null;

export const useOffline = defineStore('offline', {
  state: () => ({
    online: true, since: null, syncing: false, ready: false, canSign: false, offlineSession: false,
    deviceId: '', deviceName: '', users: [], pending: 0, journal: [], lastSync: null, snapshotAt: '',
    meta: { lastServerContact: 0, maxClientTime: 0, failedPins: 0 }, status: null, reviewCount: 0,
    _keys: null, _snap: null
  }),
  getters: {
    /** Le poste peut répondre à la place du serveur (copie + clés en mémoire). */
    available: (st) => st.ready && !!st._snap && !!st._keys && st.canSign,
    active: (st) => !st.online && st.ready && !!st._snap,
    isPrepared: (st) => (userId) => st.users.some((u) => u.id === userId),
    displayJournal: (st) => st.journal.slice().sort((a, b) => b.seq - a.seq)
  },
  actions: {
    /* ================= démarrage et surveillance du réseau ================= */
    async init() {
      try {
        this.deviceId = localStorage.getItem(DEV_KEY) || '';
      } catch (e) { /* stockage indisponible */ }
      try {
        const dev = await idbGet('device');
        if (dev && dev.id) { this.deviceId = this.deviceId || dev.id; this.deviceName = dev.name; }
        this.users = ((await idbGet('users')) || []).map(({ id, name, role, username }) => ({ id, name, role, username }));
        this.meta = { ...this.meta, ...((await idbGet('meta')) || {}) };
        this.pending = (await idbGet('journalCount')) || 0;
      } catch (e) { /* IndexedDB indisponible : pas de mode hors ligne sur ce navigateur */ }
      await this.check();
      clearInterval(checkTimer);
      checkTimer = setInterval(() => this.check(), CHECK_MS);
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
    },
    goOffline() {
      this.online = false;
      this.since = Date.now();
      const ui = useUi();
      if (this.available) ui.toast('Connexion perdue : la caisse continue hors ligne. Les ventes seront envoyées au retour du réseau.', true);
      else if (useSession().loggedIn) ui.toast('Connexion au serveur perdue. Ce poste n\'est pas préparé pour vendre hors ligne.', true);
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

    /* ================= après une connexion en ligne ================= */
    async afterLogin() {
      if (!this.deviceId) return;
      const session = useSession();
      try {
        this.status = await api.get('/offline/status', { deviceId: this.deviceId });
        this.reviewCount = this.status.reviewCount || 0;
        if (!this.status.device) {
          // poste retiré par le propriétaire : on efface la copie s'il ne reste rien à envoyer
          if (!this.pending) { await this.wipeAfterJournal(); try { localStorage.removeItem(DEV_KEY); } catch (e) { /* ignoré */ } await idbDel('device'); this.deviceId = ''; }
          return;
        }
        this.deviceName = this.status.device.name;
        await idbSet('device', { id: this.deviceId, name: this.deviceName });
        const k = await api.get('/offline/keys', { deviceId: this.deviceId });
        await this.setKeys(k);
        await this.loadJournal();
        if (this.canSign) await this.refreshSnapshot();
        else if (!this.status.device.offlineEnabled || !this.status.featureEnabled) await this.wipeAfterJournal();
        if (this.journal.some((e) => e.status === 'pending')) await this.sync();
        clearInterval(snapTimer);
        snapTimer = setInterval(() => { if (this.online && this.canSign && session.token && session.token !== 'offline') this.refreshSnapshot().catch(() => {}); }, SNAPSHOT_MS);
      } catch (e) { /* poste inconnu ou hors ligne : rien à faire */ }
    },
    async setKeys(k) {
      this._keys = markRaw({ data: await aesKey(k.dataKey), sign: k.signKey ? await hmacKey(k.signKey) : null, userId: k.user.id });
      this.canSign = !!k.signKey;
    },
    async refreshSnapshot() {
      try {
        const snap = await api.get('/offline/snapshot', { deviceId: this.deviceId });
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
      if (!box) throw new Error('Ce poste n\'a pas encore de copie des données : préparez-le en ligne.');
      const snap = await decryptJson(this._keys.data, box);
      this._snap = markRaw(snap);
      this.snapshotAt = snap.takenAt;
      this.ready = true;
    },
    async loadJournal() {
      const box = await idbGet('journal');
      this.journal = box ? await decryptJson(this._keys.data, box) : [];
      this.pending = this.journal.filter((e) => e.status === 'pending').length;
    },
    async saveJournal() {
      this.pending = this.journal.filter((e) => e.status === 'pending').length;
      await idbSet('journal', await encryptJson(this._keys.data, this.journal));
      await idbSet('journalCount', this.pending);
    },
    /** Poste retiré ou décoché : on efface sa copie une fois le journal envoyé. */
    async wipeAfterJournal() {
      if (this.journal.some((e) => e.status === 'pending')) return;
      await Promise.all(['snapshot', 'users', 'journal', 'journalCount', 'seq'].map((k) => idbDel(k)));
      this.users = []; this.journal = []; this.pending = 0; this.ready = false; this._snap = null;
    },

    /* ================= préparation du poste (code PIN) ================= */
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

    /* ================= connexion hors ligne par code PIN ================= */
    async pinLogin(userId, pin) {
      if (this.meta.failedPins >= 5) throw new Error('Connexion hors ligne bloquée après 5 codes PIN faux. Attendez le retour du réseau.');
      if (this.meta.lastServerContact && Date.now() - this.meta.lastServerContact > H72) throw new Error('Plus de 72 h sans le serveur : la connexion hors ligne est refusée. Attendez le retour du réseau.');
      if (Date.now() < this.meta.maxClientTime - 10 * 60 * 1000) throw new Error('L\'horloge de l\'ordinateur a été reculée : connexion hors ligne refusée.');
      const entry = ((await idbGet('users')) || []).find((u) => u.id === userId);
      if (!entry) throw new Error('Cette personne n\'a pas préparé ce poste.');
      let k;
      try {
        k = await decryptJson(await pinKey(pin, entry.salt), entry.wrapped);
      } catch (e) {
        this.meta.failedPins++;
        await this.saveMeta();
        const left = 5 - this.meta.failedPins;
        throw new Error(left > 0 ? `Code PIN incorrect (${left} essai${left > 1 ? 's' : ''} restant${left > 1 ? 's' : ''}).` : 'Code PIN incorrect : connexion hors ligne bloquée jusqu\'au retour du réseau.');
      }
      this.meta.failedPins = 0;
      await this.saveMeta();
      await this.setKeys(k);
      await this.loadSnapshot();
      await this.loadJournal();
      const session = useSession();
      session.token = 'offline';
      session.user = k.user;
      session.permissions = k.permissions;
      session.settings = this._snap.settings;
      session.lists = this._snap.lists;
      session.listsLoaded = true;
      this.offlineSession = true;
    },

    /* ================= journal ================= */
    async nextId() {
      const seq = ((await idbGet('seq')) || 0) + 1;
      await idbSet('seq', seq);
      return { seq, id: `HL-${this.deviceId.slice(-4)}-${pad(seq, 4)}` };
    },
    async append(type, payload, display) {
      if (!this._keys || !this._keys.sign) throw new Error('Ce poste n\'est pas préparé pour vous : vente hors ligne impossible.');
      const session = useSession();
      const { seq, id } = await this.nextId();
      const body = JSON.stringify({ id, seq, type, at: Date.now(), atLabel: stamp(), payload });
      const entry = { id, seq, type, userId: session.user.id, userName: session.user.name || session.user.username, body, sig: await sign(this._keys.sign, body), status: 'pending', display, createdAt: stamp() };
      this.journal.push(entry);
      await this.saveJournal();
      return entry;
    },

    /* ================= émulation de l'API pendant la coupure ================= */
    snapCheck() {
      if (!this._snap) throw new Error('Copie des données indisponible sur ce poste.');
      if (this.meta.lastServerContact && Date.now() - this.meta.lastServerContact > H72) throw new Error('Plus de 72 h sans le serveur : la vente hors ligne est suspendue jusqu\'au retour du réseau.');
    },
    async handle(method, url, body) {
      this.snapCheck();
      const snap = this._snap;
      const session = useSession();
      const m = (re) => url.match(re);
      if (method === 'GET' && url.startsWith('/pos/bootstrap')) {
        return {
          ok: true, products: snap.products, categories: snap.categories, tables: snap.tables, customers: snap.customers,
          heldOrders: snap.heldOrders, openShift: (snap.openShifts || []).find((x) => x.Username === session.user.username) || null,
          lists: snap.lists, settings: snap.settings, insurers: snap.insurers || [], prescribers: snap.prescribers || [], countingLots: {}, refreshedAt: snap.takenAt + ' (copie hors ligne)'
        };
      }
      if (method === 'GET' && url.startsWith('/lists')) return { ok: true, rows: [], grouped: snap.lists };
      let r = m(/^\/orders\/([^/?]+)$/);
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
      throw new Error('Cette fonction attend le retour du réseau (hors ligne depuis ' + new Date(this.since || Date.now()).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) + ').');
    },

    /** Vente pendant la coupure : ticket provisoire HL-…, numéro définitif au retour du réseau. */
    async sale(p) {
      const snap = this._snap;
      const s = snap.settings;
      const session = useSession();
      if (session.user.role === 'Cashier' && s.OfflineSellers !== 'all' && !p.sourceOrderId) {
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
      const shift = (snap.openShifts || []).find((x) => x.Username === session.user.username);
      const payload = { ...p, shiftId: shift ? shift.ShiftID : '' };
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
      const todo = this.journal.filter((e) => e.status === 'pending');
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
        if (!r.deviceOffline) await this.wipeAfterJournal();
        else if (this.canSign) this.refreshSnapshot().catch(() => {});
        try { const { usePos } = await import('./pos.js'); const pos = usePos(); if (pos.loaded) pos.load(true); } catch (e) { /* caisse pas ouverte */ }
        return this.lastSync;
      } catch (e) {
        ui.toast(/joindre/.test(e.message) ? 'La connexion a été coupée pendant l\'envoi. Vérifiez si le ticket est sorti avant de refaire une vente.' : 'Envoi du journal impossible : ' + e.message, true);
        return null;
      } finally {
        this.syncing = false;
      }
    },
    endOfflineSession() {
      this.offlineSession = false;
      this._keys = null;
    }
  }
});
