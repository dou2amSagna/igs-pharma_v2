import { defineStore } from 'pinia';
import { api } from '../api.js';

const KEY = 'pharmpos_session';
// une session hors ligne (code PIN) n'est jamais restaurée : ses clés ne vivent qu'en mémoire
const load = () => { try { const s = JSON.parse(sessionStorage.getItem(KEY) || 'null'); return s && s.token !== 'offline' ? s : null; } catch (e) { return null; } };

export const useSession = defineStore('session', {
  state: () => {
    const s = load();
    return {
      token: s ? s.token : null,
      user: s ? s.user : null,
      permissions: s ? s.permissions : { admin: false, modules: [], writes: [] },
      settings: s ? s.settings : {},
      lists: {},
      listsLoaded: false
    };
  },
  getters: {
    loggedIn: (st) => !!st.token,
    isAdmin: (st) => !!st.permissions.admin
  },
  actions: {
    // options coupées pour la pharmacie (console IGS) : cachées même au propriétaire
    off(m) { return (this.permissions.disabled || []).includes(m); },
    /** Entrée du menu visible : droit sur son module et option incluse dans l'abonnement. */
    sees(n) { return this.has(n.module) && !(n.option && this.off(n.option)); },
    has(m) { if (this.off(m)) return false; if (m === 'hrspace') return this.has('hr') || this.has('hrstaff') || this.has('payview'); return this.permissions.admin || (this.permissions.modules || []).includes(m); },
    canWrite(m) { const w = this.permissions.writes || []; return this.permissions.admin || w.includes('*') || w.includes(m); },
    persist() { if (this.token === 'offline') return; sessionStorage.setItem(KEY, JSON.stringify({ token: this.token, user: this.user, permissions: this.permissions, settings: this.settings })); },
    /** Connexion IGS v2 : identifiant pharmacie (code donné par IGS) + identifiant + mot de passe. */
    async login(tenantCode, username, password) {
      const r = await api.post('/auth/login', { tenantCode, username, password });
      this.token = r.token; this.user = r.user; this.permissions = r.permissions; this.settings = r.settings;
      this.persist();
      this.loadLists();
    },
    /** Changement de mot de passe (obligatoire après un mot de passe provisoire) : la session reçoit ensuite ses droits. */
    async changePassword(oldPassword, newPassword) {
      const r = await api.post('/password', { oldPassword, newPassword });
      if (r.token) this.token = r.token;
      if (r.user) this.user = r.user;
      if (r.permissions) this.permissions = { ...r.permissions, disabled: this.permissions.disabled || [] };
      this.persist();
      this.loadLists(true);
    },
    /** Nouveau jeton d'accès (renouvellement automatique par le cookie du serveur). */
    setToken(token) { if (!token || this.token === 'offline') return; this.token = token; this.persist(); },
    /** Paramètres de la pharmacie relus après une modification. */
    async reloadSettings() { try { const r = await api.get('/settings'); this.setSettings(r.data); } catch (e) { /* non bloquant */ } },
    /** Onglet « Personnel » : numéro de téléphone + code à 6 chiffres (Mon espace seulement). */
    async staffLogin(phone, code) {
      const r = await api.post('/auth/staff-login', { phone, code });
      this.token = r.token; this.user = r.user; this.permissions = r.permissions; this.settings = r.settings;
      this.persist();
      return r;
    },
    async logout() {
      try { await api.post('/auth/logout'); } catch (e) { /* session déjà expirée */ }
      this.clear();
    },
    clear() {
      this.token = null; this.user = null; this.permissions = { admin: false, modules: [], writes: [] };
      this.lists = {}; this.listsLoaded = false;
      sessionStorage.removeItem(KEY);
    },
    setSettings(s) { this.settings = s; this.persist(); },
    async loadLists(force = false) {
      if (this.listsLoaded && !force) return;
      try { const r = await api.get('/lists'); this.lists = r.grouped || {}; this.listsLoaded = true; } catch (e) { /* non bloquant */ }
    },
    /** Valeurs d'une liste paramétrable, avec valeurs de secours si la liste est vide. */
    listOpts(type, fallback = []) {
      const arr = (this.lists[type] || []).slice();
      return arr.length ? arr : fallback.slice();
    }
  }
});
