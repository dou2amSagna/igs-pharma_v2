// Messagerie de l'équipe et appels audio / vidéo.
//
// Temps réel : flux SSE /api/v1/public/chat/events ouvert avec un ticket à usage unique (EventSource n'envoie pas
// l'en-tête Authorization). Quand le flux tombe, on redemande un ticket et on se reconnecte (attente croissante).
// Appels : WebRTC pair à pair (maillage pour les groupes) ; le serveur relaie seulement offre / réponse / ICE et
// l'état de l'appel (sonnerie, décroché, raccroché).
import { defineStore } from 'pinia';
import { markRaw } from 'vue';
import { java } from '../api.js';
import { call as httpCall } from '../backend/http.js';
import { API_ORIGIN } from '../utils/format.js';
import { useSession } from './session.js';
import { useUi } from './ui.js';

let es = null;
let retry = 0;
let retryTimer = null;
let unreadTimer = null;
const listeners = new Set();
const pcs = new Map(); // userId -> RTCPeerConnection
const pendingIce = new Map(); // userId -> candidats reçus avant la description distante
let localStream = null;
let ring = null; // sonnerie (WebAudio)
const blobs = new Map(); // mediaId -> URL blob (fichiers de la messagerie, servis avec authentification)

function ringStart(kind) {
  ringStop();
  try {
    const Ctx = window.AudioContext || window.webkitAudioContext;
    if (!Ctx) return;
    const ctx = new Ctx();
    let on = true;
    const beep = () => {
      if (!on) return;
      const o = ctx.createOscillator();
      const g = ctx.createGain();
      o.type = 'sine';
      o.frequency.value = kind === 'out' ? 440 : 660;
      g.gain.setValueAtTime(0.0001, ctx.currentTime);
      g.gain.exponentialRampToValueAtTime(0.18, ctx.currentTime + 0.05);
      g.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + (kind === 'out' ? 1.2 : 0.6));
      o.connect(g).connect(ctx.destination);
      o.start();
      o.stop(ctx.currentTime + 1.3);
    };
    beep();
    const t = setInterval(beep, kind === 'out' ? 3000 : 1500);
    ring = { stop: () => { on = false; clearInterval(t); ctx.close().catch(() => {}); } };
  } catch (e) { ring = null; }
}
function ringStop() { if (ring) { ring.stop(); ring = null; } }

export const useChat = defineStore('chat', {
  state: () => ({
    connected: false,
    online: {}, // userId -> true
    unread: 0,
    threads: [],
    contacts: [],
    typing: {}, // threadId -> { name, until }
    ice: null,
    // appel : { id, threadId, title, video, group, status: 'out'|'in'|'active', peers: { [userId]: { name, stream, muted } }, startedAt, muted, camOff }
    call: null,
    incoming: null, // { call, title }
    localStream: null
  }),
  getters: {
    me: () => { const s = useSession(); return s.user ? s.user.id : null; }
  },
  actions: {
    /* ------------------------------------------------------------ connexion temps réel */
    async start() {
      if (es || !useSession().loggedIn || !window.EventSource) return;
      clearTimeout(retryTimer);
      try {
        const { ticket } = await java.post('/chat/stream-ticket', {});
        es = new EventSource(API_ORIGIN + '/api/v1/public/chat/events?k=' + encodeURIComponent(ticket));
        const on = (name) => es.addEventListener(name, (ev) => { let d = null; try { d = JSON.parse(ev.data); } catch (e) { d = ev.data; } this.dispatch(name, d); });
        ['hello', 'presence', 'message', 'read', 'typing', 'deleted', 'thread', 'call', 'signal'].forEach(on);
        es.onopen = () => { this.connected = true; retry = 0; };
        es.onerror = () => { this.reconnect(); };
        this.refreshUnread();
      } catch (e) {
        this.reconnect();
      }
    },
    reconnect() {
      if (es) { es.close(); es = null; }
      this.connected = false;
      if (!useSession().loggedIn) return;
      clearTimeout(retryTimer);
      retry = Math.min(retry + 1, 6);
      retryTimer = setTimeout(() => this.start(), Math.min(30000, 1500 * 2 ** (retry - 1)));
    },
    stop() {
      clearTimeout(retryTimer);
      if (es) { es.close(); es = null; }
      this.connected = false;
      this.hangupLocal();
      this.$reset();
      blobs.forEach((u) => URL.revokeObjectURL(u));
      blobs.clear();
    },
    /** Abonnement aux événements (écran Messages) ; renvoie la fonction de désabonnement. */
    subscribe(fn) { listeners.add(fn); return () => listeners.delete(fn); },
    dispatch(name, d) {
      if (name === 'hello') { this.online = Object.fromEntries((d.online || []).map((id) => [id, true])); this.connected = true; }
      else if (name === 'presence') { if (d.online) this.online[d.userId] = true; else delete this.online[d.userId]; }
      else if (name === 'message') { if (d.senderId !== this.me) this.notifyMessage(d); this.refreshUnreadSoon(); }
      else if (name === 'read') this.refreshUnreadSoon();
      else if (name === 'typing') this.typing[d.threadId] = { name: d.name, until: Date.now() + 4000 };
      else if (name === 'call') this.onCall(d);
      else if (name === 'signal') this.onSignal(d);
      listeners.forEach((fn) => { try { fn(name, d); } catch (e) { /* écran fermé */ } });
    },
    async refreshUnread() {
      try { const r = await java.get('/chat/unread'); this.unread = r.unread || 0; } catch (e) { /* hors ligne */ }
    },
    refreshUnreadSoon() { clearTimeout(unreadTimer); unreadTimer = setTimeout(() => this.refreshUnread(), 400); },
    notifyMessage(m) {
      // l'écran Messages ouvert sur la conversation gère lui-même la lecture
      if (window.__chatOpenThread === m.threadId && document.visibilityState === 'visible') return;
      const txt = m.kind === 'TEXT' ? m.body : m.kind === 'IMAGE' ? '📷 Photo' : m.kind === 'VOICE' ? '🎤 Message vocal' : m.kind === 'CALL' ? '📞 ' + (m.body || 'Appel') : '📎 ' + (m.fileName || 'Fichier');
      if (m.kind === 'SYSTEM') return;
      useUi().toast('💬 ' + (m.senderName || 'Message') + ' : ' + String(txt || '').slice(0, 90));
      try {
        if (document.visibilityState !== 'visible' && 'Notification' in window && Notification.permission === 'granted') {
          new Notification(m.senderName || 'Nouveau message', { body: String(txt || '').slice(0, 140), tag: 'chat-' + m.threadId });
        }
      } catch (e) { /* notifications indisponibles */ }
    },

    /* ------------------------------------------------------------ fichiers */
    async mediaUrl(mediaId) {
      if (!mediaId) return '';
      if (blobs.has(mediaId)) return blobs.get(mediaId);
      const res = await httpCall('GET', '/media/' + mediaId + '/content', undefined, { raw: true });
      const u = URL.createObjectURL(await res.blob());
      blobs.set(mediaId, u);
      return u;
    },

    /* ------------------------------------------------------------ appels */
    async iceServers() {
      if (!this.ice) { try { this.ice = await java.get('/chat/ice'); } catch (e) { this.ice = { iceServers: [{ urls: ['stun:stun.l.google.com:19302'] }] }; } }
      return this.ice.iceServers;
    },
    async media(video) {
      if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) throw new Error('Ce navigateur ne permet pas les appels (micro / caméra). Utilisez Chrome, Edge ou Firefox en HTTPS.');
      try {
        localStream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true }, video: video ? { width: { ideal: 640 }, height: { ideal: 480 } } : false });
      } catch (e) {
        if (video) {
          // pas de caméra : on bascule en audio plutôt que d'échouer
          localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
          useUi().toast('Caméra indisponible : appel en audio.', true);
        } else throw new Error('Micro inaccessible : autorisez le micro pour ce site (icône à gauche de l\'adresse).');
      }
      this.localStream = markRaw(localStream);
      return localStream;
    },
    async startCall(threadId, video, title) {
      const ui = useUi();
      if (this.call) { ui.toast('Un appel est déjà en cours.', true); return; }
      try {
        await this.media(video);
        const c = await java.post('/chat/calls', { threadId, video });
        this.call = { id: c.id, threadId, title, video, group: c.group, status: 'out', peers: {}, startedAt: null, muted: false, camOff: false };
        ringStart('out');
      } catch (e) {
        this.releaseMedia();
        ui.error(e);
      }
    },
    async joinCall(c, title) {
      // rejoindre un appel de groupe en cours (sonnerie manquée)
      this.incoming = { call: c, title, joining: true };
      await this.accept();
    },
    async accept() {
      const inc = this.incoming;
      if (!inc) return;
      ringStop();
      const ui = useUi();
      try {
        await this.media(inc.call.video);
        this.call = { id: inc.call.id, threadId: inc.call.threadId, title: inc.title, video: inc.call.video, group: inc.call.group, status: 'active', peers: {}, startedAt: Date.now(), muted: false, camOff: false };
        this.incoming = null;
        await java.post('/chat/calls/' + inc.call.id + '/signal', { type: inc.call.group && inc.joining ? 'join' : 'accept' });
      } catch (e) {
        this.incoming = null;
        this.hangupLocal();
        ui.error(e);
      }
    },
    async reject() {
      const inc = this.incoming;
      this.incoming = null;
      ringStop();
      if (inc) java.post('/chat/calls/' + inc.call.id + '/signal', { type: 'reject' }).catch(() => {});
    },
    async hangup() {
      const c = this.call;
      this.hangupLocal();
      if (c) java.post('/chat/calls/' + c.id + '/signal', { type: 'hangup' }).catch(() => {});
    },
    toggleMute() {
      if (!this.call || !localStream) return;
      this.call.muted = !this.call.muted;
      localStream.getAudioTracks().forEach((t) => { t.enabled = !this.call.muted; });
    },
    toggleCam() {
      if (!this.call || !localStream) return;
      this.call.camOff = !this.call.camOff;
      localStream.getVideoTracks().forEach((t) => { t.enabled = !this.call.camOff; });
    },
    releaseMedia() {
      if (localStream) localStream.getTracks().forEach((t) => t.stop());
      localStream = null;
      this.localStream = null;
    },
    hangupLocal() {
      ringStop();
      pcs.forEach((pc) => { try { pc.close(); } catch (e) { /* déjà fermée */ } });
      pcs.clear();
      pendingIce.clear();
      this.releaseMedia();
      this.call = null;
    },
    async peer(userId, name) {
      if (pcs.has(userId)) return pcs.get(userId);
      const pc = new RTCPeerConnection({ iceServers: await this.iceServers() });
      pcs.set(userId, pc);
      if (this.call && !this.call.peers[userId]) this.call.peers[userId] = { name: name || '', stream: null, state: 'connexion' };
      if (localStream) localStream.getTracks().forEach((t) => pc.addTrack(t, localStream));
      pc.onicecandidate = (e) => {
        if (e.candidate && this.call) java.post('/chat/calls/' + this.call.id + '/signal', { type: 'ice', to: userId, payload: e.candidate.toJSON() }).catch(() => {});
      };
      pc.ontrack = (e) => {
        const p = this.call && this.call.peers[userId];
        if (p) p.stream = markRaw(e.streams[0]);
      };
      pc.onconnectionstatechange = () => {
        const p = this.call && this.call.peers[userId];
        if (!p) return;
        p.state = { connected: 'en ligne', connecting: 'connexion', disconnected: 'coupé', failed: 'échec', closed: 'fermé' }[pc.connectionState] || pc.connectionState;
        if (pc.connectionState === 'failed') useUi().toast('Connexion impossible avec ' + (p.name || 'le correspondant') + ' (réseau filtré : un serveur TURN est nécessaire).', true);
      };
      return pc;
    },
    async flushIce(userId) {
      const pc = pcs.get(userId);
      const list = pendingIce.get(userId) || [];
      pendingIce.delete(userId);
      for (const c of list) { try { await pc.addIceCandidate(c); } catch (e) { /* candidat périmé */ } }
    },
    async onCall(d) {
      const ui = useUi();
      const me = this.me;
      if (d.type === 'ring') {
        if (this.call || this.incoming) { java.post('/chat/calls/' + d.call.id + '/signal', { type: 'busy' }).catch(() => {}); return; }
        this.incoming = { call: d.call, title: d.threadTitle || d.call.callerName };
        ringStart('in');
        try {
          if (document.visibilityState !== 'visible' && 'Notification' in window && Notification.permission === 'granted') {
            new Notification((d.call.video ? 'Appel vidéo' : 'Appel') + ' de ' + d.call.callerName, { tag: 'call-' + d.call.id, requireInteraction: true });
          }
        } catch (e) { /* notifications indisponibles */ }
        return;
      }
      if (d.type === 'answered-elsewhere') { if (this.incoming && this.incoming.call.id === d.callId && !this.call) { this.incoming = null; ringStop(); } return; }
      const cid = d.callId || (d.call && d.call.id);
      if (this.incoming && this.incoming.call.id === cid && (d.type === 'ended' || (d.type === 'left' && d.userId === this.incoming.call.callerId))) {
        this.incoming = null; ringStop();
        if (d.type === 'ended') ui.toast('Appel manqué.');
        return;
      }
      if (!this.call || this.call.id !== cid) return;
      if (d.type === 'joined') {
        ringStop();
        if (this.call.status !== 'active') { this.call.status = 'active'; this.call.startedAt = Date.now(); }
        if (d.userId === me) {
          // je viens d'entrer : j'envoie une offre à chacun des présents
          for (const pid of d.peers || []) {
            if (pid === me) continue;
            const pc = await this.peer(pid, '');
            const offer = await pc.createOffer();
            await pc.setLocalDescription(offer);
            await java.post('/chat/calls/' + this.call.id + '/signal', { type: 'offer', to: pid, payload: { type: offer.type, sdp: offer.sdp } });
          }
        } else if (!this.call.peers[d.userId]) this.call.peers[d.userId] = { name: d.name, stream: null, state: 'connexion' };
        else this.call.peers[d.userId].name = d.name;
      } else if (d.type === 'reject' || d.type === 'busy') {
        ui.toast((d.name || 'Le correspondant') + (d.type === 'busy' ? ' est déjà en communication.' : ' a refusé l\'appel.'), true);
      } else if (d.type === 'left') {
        const pc = pcs.get(d.userId);
        if (pc) { pc.close(); pcs.delete(d.userId); }
        delete this.call.peers[d.userId];
        if (d.userId !== me) ui.toast((d.name || 'Un participant') + ' a raccroché.');
      } else if (d.type === 'ended') {
        const unanswered = this.call.status === 'out';
        this.hangupLocal();
        if (d.reason) ui.toast('Appel terminé : ' + d.reason.toLowerCase() + '.', true);
        else if (unanswered) ui.toast('Pas de réponse.', true);
      }
    },
    async onSignal(d) {
      if (!this.call || this.call.id !== d.callId) return;
      const from = d.from;
      if (d.type === 'offer') {
        const pc = await this.peer(from, d.fromName);
        if (this.call.peers[from]) this.call.peers[from].name = d.fromName;
        await pc.setRemoteDescription(d.payload);
        await this.flushIce(from);
        const ans = await pc.createAnswer();
        await pc.setLocalDescription(ans);
        await java.post('/chat/calls/' + this.call.id + '/signal', { type: 'answer', to: from, payload: { type: ans.type, sdp: ans.sdp } });
      } else if (d.type === 'answer') {
        const pc = pcs.get(from);
        if (pc) { await pc.setRemoteDescription(d.payload); await this.flushIce(from); }
        if (this.call.peers[from] && d.fromName) this.call.peers[from].name = d.fromName;
      } else if (d.type === 'ice') {
        const pc = pcs.get(from);
        if (pc && pc.remoteDescription) { try { await pc.addIceCandidate(d.payload); } catch (e) { /* candidat périmé */ } }
        else { if (!pendingIce.has(from)) pendingIce.set(from, []); pendingIce.get(from).push(d.payload); }
      }
    }
  }
});
