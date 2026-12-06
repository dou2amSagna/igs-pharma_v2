// Téléphone utilisé comme scanner : appairage par QR code et réception des codes en temps réel.
import { defineStore } from 'pinia';
import { markRaw } from 'vue';
import { api } from '../api.js';
import { usePos } from './pos.js';
import { useUi } from './ui.js';
import { API_ORIGIN } from '../utils/format.js';

const LOCAL = /^(localhost|127\.|\[?::1\]?$)/;

export const useScanner = defineStore('scanner', {
  state: () => ({ token: '', streamKey: '', url: '', base: '', code: '', codeExpiresAt: 0, qr: '', phones: [], phoneConnected: false, live: false, count: 0, last: null, unknown: [], _es: null }),
  getters: { active: (st) => !!st.token },
  actions: {
    /** Crée un appairage, calcule l'adresse joignable depuis le téléphone et génère le QR code. */
    async pair() {
      this.stop(false);
      const r = await api.post('/scanner/pair');
      this.token = r.token;
      this.streamKey = r.streamKey;
      this.code = r.code;
      this.codeExpiresAt = r.codeExpiresAt;
      this.base = this.phoneUrl(r.lanUrls) + '/scan';
      this.url = this.base + '?t=' + r.token;
      const QR = await import('qrcode');
      this.qr = await QR.toDataURL(this.url, { margin: 1, width: 260, color: { dark: '#1B475D', light: '#FFFFFF' } });
      this.listen();
    },
    phoneUrl(lanUrls) {
      // Ouvert sur « localhost » : le téléphone ne peut pas joindre cette adresse, on prend l'IP du PC sur le Wi-Fi.
      if (API_ORIGIN && !LOCAL.test(new URL(API_ORIGIN).hostname)) return location.origin;
      if (!LOCAL.test(location.hostname)) return location.origin;
      const lan = (lanUrls || [])[0];
      if (!lan) return location.origin;
      const u = new URL(lan);
      u.protocol = location.protocol; // même protocole que la page (https en « npm run dev:phone »)
      if (location.port && location.port !== u.port) u.port = location.port; // dev Vite (5173) : même port que la page
      return u.origin;
    },
    listen() {
      if (this._es) this._es.close();
      // markRaw : un objet natif (EventSource) ne doit pas être enveloppé par la réactivité de Vue.
      // Le flux est protégé par la clé reçue à l'appairage : le jeton de connexion ne passe jamais dans une adresse.
      const es = markRaw(new EventSource(`${API_ORIGIN}/api/v1/public/scanner/${encodeURIComponent(this.token)}/events?k=${encodeURIComponent(this.streamKey)}`));
      this._es = es;
      es.addEventListener('ready', (e) => { this.live = true; this.setPhones(JSON.parse(e.data).phones); });
      es.addEventListener('phones', (e) => {
        const d = JSON.parse(e.data);
        this.setPhones(d.phones);
        if (d.joined) useUi().toast(`${d.joined} connecté (${this.phones.length} téléphone${this.phones.length > 1 ? 's' : ''}) : scannez une boîte, elle s'ajoute au panier.`);
      });
      es.addEventListener('scan', (e) => this.onScan(JSON.parse(e.data)));
      es.addEventListener('closed', () => this.stop(false));
      es.onerror = () => { this.live = false; }; // EventSource se reconnecte tout seul
    },
    setPhones(list) { this.phones = list || []; this.phoneConnected = this.phones.length > 0; },
    async removePhone(id) {
      const r = await api.del('/scanner/' + this.token + '/phones/' + encodeURIComponent(id));
      this.setPhones(r.phones);
    },
    /** Nouveau code à 6 chiffres pour un téléphone supplémentaire (les téléphones déjà reliés restent connectés). */
    async refreshCode() {
      const r = await api.post('/scanner/' + this.token + '/code');
      this.code = r.code;
      this.codeExpiresAt = r.codeExpiresAt;
    },
    async onScan(d) {
      const ui = useUi();
      const pos = usePos();
      this.last = d;
      if (d.state === 'unknown') {
        if (!this.unknown.includes(d.code)) this.unknown.unshift(d.code);
        ui.toast('Code inconnu : ' + d.code + '. Vous pouvez créer le produit.', true);
        return;
      }
      if (!pos.loaded) await pos.load();
      const before = pos.qtyInCart[d.productId] || 0;
      await pos.addToCart(d.productId); // applique les mêmes contrôles qu'un clic : péremption, stock
      if ((pos.qtyInCart[d.productId] || 0) > before) { this.count++; ui.toast(`Ajouté depuis ${this.phones.length > 1 ? d.phone : 'le téléphone'} : ${d.name}`); }
    },
    dismissUnknown(code) { this.unknown = this.unknown.filter((c) => c !== code); },
    stop(notifyServer = true) {
      if (this._es) { this._es.close(); this._es = null; }
      if (notifyServer && this.token) api.del('/scanner/' + this.token).catch(() => {});
      Object.assign(this, { token: '', streamKey: '', url: '', base: '', code: '', codeExpiresAt: 0, qr: '', phones: [], phoneConnected: false, live: false, count: 0, last: null });
    }
  }
});
