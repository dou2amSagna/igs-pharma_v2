<template>
  <PageHead title="Messages de l'équipe" sub="Conversations individuelles et de groupe : texte, photos (ordonnance, boîte), documents, notes vocales, appel audio, vidéo ou visio du groupe.">
    <button class="btn secondary" @click="teamGroup"><AppIcon name="users" :size="15" />Toute l'équipe</button>
    <button class="btn primary" @click="newGroup"><AppIcon name="plus" :size="15" />Nouveau groupe</button>
  </PageHead>

  <div v-if="!chat.connected" class="annBar info" style="margin-bottom:10px"><AppIcon name="refresh" :size="15" /><span>Connexion au temps réel... Les messages restent envoyés et lus normalement ; ils s'afficheront dès la reconnexion.</span></div>

  <div class="ch" :class="{ conv: !!cur }">
    <aside class="chSide">
      <div class="chFlt">
        <button v-for="f in FILTERS" :key="f[0]" type="button" class="chChip" :class="{ on: filter === f[0] }" @click="filter = f[0]">{{ f[1] }}<i v-if="unreadOf(f[0])">{{ unreadOf(f[0]) }}</i></button>
      </div>
      <div class="chQ"><input v-model="q" type="search" placeholder="Rechercher un collègue ou une conversation..."></div>
      <div class="chList">
        <button v-for="t in shownThreads" :key="t.id" type="button" class="chRow" :class="{ sel: cur && cur.id === t.id }" @click="open(t)">
          <span class="chAv" :class="{ g: t.kind === 'GROUP', on: t.kind === 'DIRECT' && isOnline(other(t)) }">{{ t.kind === 'GROUP' ? '#' : ini(titleOf(t)) }}</span>
          <span class="chTx"><b>{{ titleOf(t) }}</b><small>{{ lastOf(t) }}</small></span>
          <span class="chMeta"><small>{{ t.lastMessageAt ? hm(t.lastMessageAt) : '' }}</small><i v-if="t.unread" class="chBadge">{{ t.unread }}</i><span v-if="t.muted" title="Notifications coupées">🔕</span></span>
        </button>
        <div v-if="!shownThreads.length" class="chNone">Aucune conversation.</div>
        <div class="chSec">Écrire à un collègue</div>
        <button v-for="u in shownContacts" :key="u.id" type="button" class="chRow sm" @click="direct(u.id)">
          <span class="chAv sm" :class="{ on: isOnline(u.id) }">{{ ini(u.name) }}</span>
          <span class="chTx"><b>{{ u.name }}</b><small>{{ isOnline(u.id) ? 'en ligne' : (u.jobTitle || 'hors ligne') }}</small></span>
        </button>
      </div>
    </aside>

    <section class="chConv">
      <template v-if="cur">
        <header class="chHead">
          <button class="btn ghost sm chBack" type="button" title="Retour" @click="close">←</button>
          <span class="chAv" :class="{ g: cur.kind === 'GROUP', on: cur.kind === 'DIRECT' && isOnline(other(cur)) }">{{ cur.kind === 'GROUP' ? '#' : ini(titleOf(cur)) }}</span>
          <div class="chTx" :style="cur.kind === 'GROUP' ? 'cursor:pointer' : ''" @click="cur.kind === 'GROUP' && (info = true)">
            <b>{{ titleOf(cur) }}</b>
            <small>{{ cur.kind === 'GROUP' ? members(cur) : (isOnline(other(cur)) ? 'en ligne' : 'hors ligne') }}</small>
          </div>
          <button v-if="activeCall" class="btn primary sm" type="button" @click="joinActive"><AppIcon name="users" :size="14" />Rejoindre l'appel</button>
          <template v-else-if="cur.kind === 'DIRECT'">
            <button class="btn secondary sm" type="button" :disabled="!!chat.call" @click="callNow(false)">📞 Appeler</button>
            <button class="btn secondary sm" type="button" :disabled="!!chat.call" @click="callNow(true)">🎥 Vidéo</button>
          </template>
          <template v-else>
            <button class="btn secondary sm" type="button" :disabled="!!chat.call" title="Tous les membres sont appelés" @click="callNow(false)">📞 Audio</button>
            <button class="btn secondary sm" type="button" :disabled="!!chat.call" title="Tous les membres sont invités" @click="callNow(true)">🎥 Visio du groupe</button>
          </template>
          <button class="btn ghost sm" type="button" title="Infos de la conversation" @click="info = true"><AppIcon name="gear" :size="15" /></button>
        </header>

        <div ref="box" class="chMsgs" @scroll="onScroll">
          <div v-if="more" class="chMore"><button class="btn ghost sm" type="button" :disabled="loadingMore" @click="older">Messages précédents</button></div>
          <template v-for="(mm, i) in msgs" :key="mm.id">
            <div v-if="dayBreak(i)" class="chDay">{{ dayLabel(mm.createdAt) }}</div>
            <div v-if="mm.kind === 'SYSTEM'" class="chSys">{{ mm.body }}</div>
            <div v-else-if="mm.kind === 'CALL'" class="chSys call">{{ mm.mime === 'video' ? '🎥' : '📞' }} {{ mm.body }} · {{ hm(mm.createdAt) }}</div>
            <div v-else-if="mm.deleted" class="chB del" :class="{ me: mine(mm) }"><span class="bd">🚫 Message supprimé</span><small class="tm">{{ hm(mm.createdAt) }}</small></div>
            <div v-else class="chB" :class="{ me: mine(mm) }">
              <small v-if="!mine(mm) && cur.kind === 'GROUP' && (i === 0 || msgs[i - 1].senderId !== mm.senderId)" class="w">{{ mm.senderName }}</small>
              <button v-if="mine(mm)" class="x" type="button" title="Supprimer ce message" @click="del(mm)">×</button>
              <audio v-if="mm.kind === 'VOICE'" :src="urls[mm.mediaId] || ''" controls preload="none" class="vn" @play="ensure(mm)"></audio>
              <a v-else-if="mm.kind === 'IMAGE'" href="#" class="chImg" @click.prevent="openFile(mm)"><img v-if="urls[mm.mediaId]" :src="urls[mm.mediaId]" :alt="mm.fileName || 'photo'"><span v-else class="imgPh">📷 {{ mm.fileName || 'Photo' }}</span></a>
              <a v-else-if="mm.kind === 'FILE'" href="#" class="chFile" @click.prevent="openFile(mm)"><AppIcon name="download" :size="16" /><span><b>{{ mm.fileName || 'Fichier' }}</b><small>{{ size(mm.fileSize) }}</small></span></a>
              <span v-if="mm.body && mm.kind !== 'VOICE'" class="bd">{{ mm.body }}</span>
              <small class="tm">{{ hm(mm.createdAt) }}<template v-if="mine(mm)"> {{ seen(mm) ? '✓✓' : '✓' }}</template><template v-if="mm.kind === 'VOICE' && mm.durationSec"> · {{ sec(mm.durationSec) }}</template></small>
            </div>
          </template>
          <div v-if="typingTxt" class="chTyping">{{ typingTxt }} écrit...</div>
        </div>

        <div v-if="pend" class="chPend">
          <img v-if="pend.preview" :src="pend.preview" alt="">
          <span style="flex:1"><b>{{ pend.file.name }}</b><br><small style="color:var(--muted)">{{ size(pend.file.size) }} · ajoutez une légende si besoin</small></span>
          <button class="btn ghost sm" type="button" @click="clearPend">Retirer</button>
        </div>
        <footer v-if="rec" class="chComp rec">
          <button class="btn ghost sm" type="button" title="Annuler" @click="recStop(false)"><AppIcon name="trash" :size="16" /></button>
          <span class="recDot"></span><b class="recT">{{ sec(rec.sec) }}</b>
          <span class="recBars"><i v-for="(h, j) in rec.levels" :key="j" :style="{ height: h + '%' }"></i></span>
          <button class="btn primary" type="button" title="Envoyer le message vocal" @click="recStop(true)">➤</button>
        </footer>
        <footer v-else class="chComp">
          <input ref="fileEl" type="file" hidden accept="image/*,application/pdf,.txt,.csv,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.zip,audio/*,video/mp4,video/webm" @change="pick">
          <button class="btn ghost sm" type="button" title="Joindre une photo ou un document" @click="fileEl.click()">📎</button>
          <textarea ref="draftEl" v-model="draft" rows="1" placeholder="Votre message... (Entrée pour envoyer, Maj+Entrée pour aller à la ligne)" @keydown.enter.exact.prevent="send" @input="onType" @paste="onPaste"></textarea>
          <button v-if="!draft.trim() && !pend" class="btn secondary" type="button" title="Enregistrer un message vocal" @click="recStart">🎤</button>
          <button v-else class="btn primary" type="button" :disabled="sending" @click="send">➤</button>
        </footer>
      </template>
      <div v-else class="chEmpty"><b>Messages de l'équipe</b><span>Choisissez une conversation, écrivez à un collègue ou créez un groupe.</span>
        <button v-if="notifAsk" class="btn secondary sm" type="button" @click="askNotif">Recevoir une notification quand l'application est en arrière-plan</button>
      </div>
    </section>
  </div>

  <!-- infos d'une conversation : membres, renommer, ajouter, quitter, sourdine -->
  <AppModal v-if="info && cur" :title="titleOf(cur)" icon="users" @close="info = false">
    <div v-if="cur.kind === 'GROUP'" class="field"><label>Nom du groupe</label>
      <div class="rowFlex" style="gap:6px"><input v-model="rename" type="text" maxlength="120"><button class="btn secondary sm" type="button" :disabled="!rename.trim() || rename === cur.title" @click="saveRename">Renommer</button></div>
    </div>
    <h4 style="margin:10px 0 6px">Membres ({{ cur.members.length }})</h4>
    <div v-for="mb in cur.members" :key="mb.userId" class="tRow">
      <span class="tl"><span class="dot" :class="{ on: isOnline(mb.userId) }"></span>{{ mb.name }}<small v-if="mb.role === 'ADMIN'" style="color:var(--muted)"> · administrateur</small></span>
      <button v-if="cur.kind === 'GROUP' && mb.userId !== chat.me" class="btn ghost sm" type="button" @click="removeMember(mb)">Retirer</button>
    </div>
    <div v-if="cur.kind === 'GROUP' && addable.length" class="field" style="margin-top:10px"><label>Ajouter un collègue</label>
      <div class="rowFlex" style="gap:6px"><select v-model="addId"><option value="">Choisir...</option><option v-for="u in addable" :key="u.id" :value="u.id">{{ u.name }}</option></select>
        <button class="btn secondary sm" type="button" :disabled="!addId" @click="addMember">Ajouter</button></div>
    </div>
    <label class="chk" style="margin-top:12px"><input type="checkbox" :checked="cur.muted" @change="mute($event.target.checked)"> Couper les notifications de cette conversation</label>
    <template #footer>
      <button v-if="cur.kind === 'GROUP'" class="btn danger" type="button" @click="leave">Quitter le groupe</button>
      <button class="btn primary" type="button" @click="info = false">Fermer</button>
    </template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, nextTick, watch, reactive } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import { java } from '../api.js';
import { call as httpCall } from '../backend/http.js';
import { useChat } from '../stores/chat.js';
import { useUi } from '../stores/ui.js';
import { fold, searchWords, matchesAll } from '../utils/search.js';

const chat = useChat();
const ui = useUi();
const route = useRoute();
const router = useRouter();
const FILTERS = [['all', 'Toutes'], ['DIRECT', 'Individuel'], ['GROUP', 'Groupes']];
const filter = ref('all');
const q = ref('');
const cur = ref(null);
const msgs = ref([]);
const more = ref(false);
const loadingMore = ref(false);
const draft = ref('');
const pend = ref(null);
const sending = ref(false);
const rec = ref(null);
const box = ref(null);
const fileEl = ref(null);
const draftEl = ref(null);
const info = ref(false);
const rename = ref('');
const addId = ref('');
const calls = ref([]);
const urls = reactive({});
const now = ref(Date.now());
const notifAsk = ref('Notification' in window && Notification.permission === 'default');
let tick = null;
let typingSent = 0;

const ini = (n) => String(n || '?').split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0].toUpperCase()).join('');
const hm = (v) => (v ? new Date(v).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) : '');
const sec = (s) => Math.floor((s || 0) / 60) + ':' + String(Math.round(s || 0) % 60).padStart(2, '0');
const size = (b) => (!b ? '' : b > 1048576 ? (b / 1048576).toFixed(1) + ' Mo' : Math.max(1, Math.round(b / 1024)) + ' Ko');
const isOnline = (id) => !!chat.online[id];
const mine = (mm) => mm.senderId === chat.me;
const other = (t) => { const o = (t.members || []).find((x) => x.userId !== chat.me); return o ? o.userId : null; };
const titleOf = (t) => { if (t.kind === 'GROUP') return t.title || 'Groupe'; const o = (t.members || []).find((x) => x.userId !== chat.me); return o ? o.name : (t.title || 'Conversation'); };
const members = (t) => (t.members || []).map((x) => (x.userId === chat.me ? 'vous' : x.name)).join(', ');
function lastOf(t) {
  const m = t.last;
  if (!m) return t.kind === 'GROUP' ? members(t) : 'Nouvelle conversation';
  if (m.deleted) return '🚫 Message supprimé';
  const who = m.senderId === chat.me ? 'Vous : ' : t.kind === 'GROUP' && m.senderName ? m.senderName.split(' ')[0] + ' : ' : '';
  const txt = m.kind === 'TEXT' ? m.body : m.kind === 'IMAGE' ? '📷 Photo' : m.kind === 'VOICE' ? '🎤 Message vocal' : m.kind === 'CALL' ? '📞 ' + m.body : m.kind === 'SYSTEM' ? m.body : '📎 ' + (m.fileName || 'Fichier');
  return who + (txt || '');
}
const shownThreads = computed(() => {
  const w = searchWords(q.value);
  return chat.threads.filter((t) => (filter.value === 'all' || t.kind === filter.value) && (!w.length || matchesAll(fold(titleOf(t) + ' ' + members(t)), w)));
});
const directWith = computed(() => new Set(chat.threads.filter((t) => t.kind === 'DIRECT').map(other)));
const shownContacts = computed(() => {
  const w = searchWords(q.value);
  return chat.contacts.filter((u) => u.id !== chat.me && (w.length ? matchesAll(fold(u.name + ' ' + (u.jobTitle || '')), w) : !directWith.value.has(u.id)));
});
const unreadOf = (f) => chat.threads.filter((t) => f === 'all' || t.kind === f).reduce((a, t) => a + (t.unread || 0), 0);
const addable = computed(() => (cur.value ? chat.contacts.filter((u) => u.id !== chat.me && !cur.value.members.some((m) => m.userId === u.id)) : []));
const activeCall = computed(() => (cur.value && !chat.call ? calls.value.find((c) => c.threadId === cur.value.id && c.group && !c.participants.includes(chat.me)) : null));
const typingTxt = computed(() => { const t = cur.value && chat.typing[cur.value.id]; return t && t.until > now.value ? t.name : ''; });
function seen(mm) {
  if (!cur.value) return false;
  const others = cur.value.members.filter((x) => x.userId !== chat.me);
  return others.length > 0 && others.every((x) => x.lastReadAt && new Date(x.lastReadAt) >= new Date(mm.createdAt));
}
function dayBreak(i) { return i === 0 || String(msgs.value[i].createdAt).slice(0, 10) !== String(msgs.value[i - 1].createdAt).slice(0, 10); }
function dayLabel(v) {
  const d = new Date(v); const t = new Date();
  const y = new Date(); y.setDate(t.getDate() - 1);
  if (d.toDateString() === t.toDateString()) return 'Aujourd\'hui';
  if (d.toDateString() === y.toDateString()) return 'Hier';
  return d.toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long' });
}

async function loadThreads() {
  try {
    const [t, c] = await Promise.all([java.get('/chat/threads'), chat.contacts.length ? Promise.resolve(chat.contacts) : java.get('/chat/contacts')]);
    chat.threads = t;
    chat.contacts = c;
    if (cur.value) { const n = t.find((x) => x.id === cur.value.id); if (n) cur.value = n; }
  } catch (e) { ui.error(e); }
}
async function loadCalls() { try { calls.value = await java.get('/chat/calls'); } catch (e) { calls.value = []; } }
function scrollEnd() { nextTick(() => { if (box.value) box.value.scrollTop = box.value.scrollHeight; }); }
async function open(t) {
  cur.value = t;
  rename.value = t.title || '';
  window.__chatOpenThread = t.id;
  msgs.value = [];
  more.value = false;
  clearPend();
  if (route.query.t !== t.id) router.replace({ query: { ...route.query, t: t.id, with: undefined } });
  try {
    const list = await java.get('/chat/threads/' + t.id + '/messages', { limit: 50 });
    msgs.value = list;
    more.value = list.length >= 50;
    list.filter((m) => m.kind === 'IMAGE' || m.kind === 'VOICE').forEach(ensure);
    scrollEnd();
    markRead();
    loadCalls();
  } catch (e) { ui.error(e); }
}
function close() { cur.value = null; window.__chatOpenThread = null; router.replace({ query: {} }); }
async function older() {
  if (!msgs.value.length) return;
  loadingMore.value = true;
  const h = box.value ? box.value.scrollHeight : 0;
  try {
    const list = await java.get('/chat/threads/' + cur.value.id + '/messages', { before: msgs.value[0].createdAt, limit: 50 });
    msgs.value = [...list, ...msgs.value];
    more.value = list.length >= 50;
    list.filter((m) => m.kind === 'IMAGE' || m.kind === 'VOICE').forEach(ensure);
    nextTick(() => { if (box.value) box.value.scrollTop = box.value.scrollHeight - h; });
  } finally { loadingMore.value = false; }
}
function onScroll() { if (box.value && box.value.scrollTop < 40 && more.value && !loadingMore.value) older(); }
async function markRead() {
  if (!cur.value || document.visibilityState !== 'visible') return;
  const t = chat.threads.find((x) => x.id === cur.value.id);
  if (t) t.unread = 0;
  try { await java.post('/chat/threads/' + cur.value.id + '/read', {}); chat.refreshUnreadSoon(); } catch (e) { /* réessayé au prochain message */ }
}
async function direct(userId) {
  const t = await ui.run('Ouverture...', () => java.post('/chat/direct/' + userId, {}));
  if (!t) return;
  if (!chat.threads.some((x) => x.id === t.id)) chat.threads.unshift(t);
  open(t);
}
async function newGroup() {
  if (!chat.contacts.length) chat.contacts = await java.get('/chat/contacts');
  const f = await ui.form({ title: 'Nouveau groupe', icon: 'users', okLabel: 'Créer', message: 'Choisissez les membres ensuite dans les infos du groupe (roue dentée), ou créez « Toute l\'équipe ».',
    fields: [{ key: 'title', label: 'Nom du groupe', required: true, placeholder: 'ex. Équipe de garde' }] });
  if (!f || !f.title.trim()) return;
  const t = await ui.run('Création...', () => java.post('/chat/groups', { title: f.title.trim(), members: [] }));
  if (t) { chat.threads.unshift(t); open(t); info.value = true; }
}
async function teamGroup() {
  if (!chat.contacts.length) chat.contacts = await java.get('/chat/contacts');
  const existing = chat.threads.find((t) => t.kind === 'GROUP' && t.title === 'Toute l\'équipe');
  if (existing) { open(existing); return; }
  const t = await ui.run('Création...', () => java.post('/chat/groups', { title: 'Toute l\'équipe', members: chat.contacts.filter((u) => u.id !== chat.me).map((u) => u.id) }));
  if (t) { chat.threads.unshift(t); open(t); }
}
async function saveRename() { const t = await ui.run('Enregistrement...', () => java.put('/chat/groups/' + cur.value.id, { title: rename.value.trim() })); if (t) { cur.value = t; loadThreads(); } }
async function addMember() { const t = await ui.run('Ajout...', () => java.put('/chat/groups/' + cur.value.id, { add: [addId.value] })); if (t) { cur.value = t; addId.value = ''; loadThreads(); } }
async function removeMember(mb) {
  if (!(await ui.confirm('Retirer du groupe', 'Retirer <b>' + mb.name + '</b> du groupe ?', 'Retirer', true))) return;
  const t = await ui.run('Mise à jour...', () => java.put('/chat/groups/' + cur.value.id, { remove: [mb.userId] }));
  if (t) { cur.value = t; loadThreads(); }
}
async function leave() {
  if (!(await ui.confirm('Quitter le groupe', 'Vous ne recevrez plus les messages de « ' + titleOf(cur.value) + ' ».', 'Quitter', true))) return;
  const r = await ui.run('...', () => java.post('/chat/threads/' + cur.value.id + '/leave', {}));
  if (r) { info.value = false; close(); loadThreads(); }
}
async function mute(on) { await ui.run('...', () => java.post('/chat/threads/' + cur.value.id + '/mute?muted=' + on, {})); cur.value.muted = on; loadThreads(); }

/* ---------- envoi ---------- */
async function send() {
  if (sending.value || !cur.value) return;
  const body = draft.value.trim();
  if (!body && !pend.value) return;
  sending.value = true;
  try {
    let m;
    if (pend.value) {
      const fd = new FormData();
      fd.append('file', pend.value.file, pend.value.file.name);
      if (body) fd.append('body', body);
      m = await httpCall('POST', '/chat/threads/' + cur.value.id + '/files', undefined, { form: fd, timeout: 120000 });
      clearPend();
    } else {
      m = await java.post('/chat/threads/' + cur.value.id + '/messages', { kind: 'TEXT', body });
    }
    draft.value = '';
    addMsg(m);
  } catch (e) { ui.error(e); } finally { sending.value = false; nextTick(() => draftEl.value && draftEl.value.focus()); }
}
function addMsg(m) {
  if (!cur.value || m.threadId !== cur.value.id || msgs.value.some((x) => x.id === m.id)) return;
  msgs.value.push(m);
  if (m.kind === 'IMAGE' || m.kind === 'VOICE') ensure(m);
  scrollEnd();
}
function setPend(file) {
  if (file.size > 20 * 1024 * 1024) { ui.toast('Fichier trop lourd (20 Mo au plus).', true); return; }
  clearPend();
  pend.value = { file, preview: file.type.startsWith('image/') ? URL.createObjectURL(file) : '' };
  nextTick(() => draftEl.value && draftEl.value.focus());
}
function pick(e) { const f = e.target.files && e.target.files[0]; e.target.value = ''; if (f) setPend(f); }
function onPaste(e) { const f = [...(e.clipboardData ? e.clipboardData.files : [])][0]; if (f) { e.preventDefault(); setPend(f); } }
function clearPend() { if (pend.value && pend.value.preview) URL.revokeObjectURL(pend.value.preview); pend.value = null; }
function onType() {
  if (!cur.value || Date.now() - typingSent < 3000) return;
  typingSent = Date.now();
  java.post('/chat/threads/' + cur.value.id + '/typing', {}).catch(() => {});
}
async function del(mm) {
  if (!(await ui.confirm('Supprimer le message', 'Le message sera remplacé par « Message supprimé » chez tout le monde.', 'Supprimer', true))) return;
  const r = await ui.run('Suppression...', () => java.del('/chat/messages/' + mm.id));
  if (r) Object.assign(mm, r);
}

/* ---------- fichiers (servis avec authentification) ---------- */
async function ensure(mm) { if (mm.mediaId && !urls[mm.mediaId]) { try { urls[mm.mediaId] = await chat.mediaUrl(mm.mediaId); } catch (e) { /* fichier indisponible */ } } }
async function openFile(mm) {
  await ensure(mm);
  const u = urls[mm.mediaId];
  if (!u) { ui.toast('Fichier indisponible.', true); return; }
  const a = document.createElement('a');
  a.href = u;
  if (mm.kind === 'IMAGE' || (mm.mime || '').includes('pdf')) a.target = '_blank'; else a.download = mm.fileName || 'fichier';
  a.rel = 'noopener';
  document.body.appendChild(a); a.click(); a.remove();
}

/* ---------- note vocale ---------- */
let recorder = null;
let recChunks = [];
let recTimer = null;
let recCtx = null;
async function recStart() {
  if (!window.MediaRecorder || !navigator.mediaDevices) { ui.toast('Enregistrement vocal indisponible sur ce navigateur.', true); return; }
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    const type = ['audio/webm;codecs=opus', 'audio/webm', 'audio/ogg;codecs=opus', 'audio/mp4'].find((t) => MediaRecorder.isTypeSupported(t)) || '';
    recorder = new MediaRecorder(stream, type ? { mimeType: type } : undefined);
    recChunks = [];
    recorder.ondataavailable = (e) => { if (e.data.size) recChunks.push(e.data); };
    recorder.start(250);
    rec.value = { sec: 0, levels: Array(24).fill(8), start: Date.now(), stream };
    const Ctx = window.AudioContext || window.webkitAudioContext;
    let an = null;
    if (Ctx) { recCtx = new Ctx(); an = recCtx.createAnalyser(); an.fftSize = 64; recCtx.createMediaStreamSource(stream).connect(an); }
    const buf = an ? new Uint8Array(an.frequencyBinCount) : null;
    recTimer = setInterval(() => {
      if (!rec.value) return;
      rec.value.sec = Math.floor((Date.now() - rec.value.start) / 1000);
      if (an) { an.getByteFrequencyData(buf); const v = buf.reduce((a, x) => a + x, 0) / buf.length; rec.value.levels = [...rec.value.levels.slice(1), Math.max(8, Math.min(100, v / 1.6))]; }
      if (rec.value.sec >= 300) recStop(true);
    }, 120);
  } catch (e) { ui.toast('Micro inaccessible : autorisez le micro pour ce site.', true); }
}
function recStop(sendIt) {
  if (!recorder || !rec.value) return;
  const r = rec.value;
  clearInterval(recTimer);
  recorder.onstop = async () => {
    r.stream.getTracks().forEach((t) => t.stop());
    if (recCtx) { recCtx.close().catch(() => {}); recCtx = null; }
    const dur = Math.max(1, Math.round((Date.now() - r.start) / 1000));
    if (!sendIt || !recChunks.length || !cur.value) return;
    const type = (recorder.mimeType || 'audio/webm').split(';')[0];
    const ext = type.includes('ogg') ? 'ogg' : type.includes('mp4') ? 'm4a' : 'webm';
    const fd = new FormData();
    fd.append('file', new File(recChunks, 'note-vocale.' + ext, { type }), 'note-vocale.' + ext);
    fd.append('kind', 'VOICE');
    fd.append('durationSec', String(dur));
    try { addMsg(await httpCall('POST', '/chat/threads/' + cur.value.id + '/files', undefined, { form: fd, timeout: 120000 })); } catch (e) { ui.error(e); }
  };
  recorder.stop();
  rec.value = null;
}

/* ---------- appels ---------- */
function callNow(video) { chat.startCall(cur.value.id, video, titleOf(cur.value)); }
function joinActive() { const c = activeCall.value; if (c) chat.joinCall(c, titleOf(cur.value)); }
async function askNotif() { try { await Notification.requestPermission(); } catch (e) { /* refusé */ } notifAsk.value = false; }

/* ---------- temps réel ---------- */
let unsub = null;
function onEvent(name, d) {
  if (name === 'message') {
    const t = chat.threads.find((x) => x.id === d.threadId);
    if (t) {
      t.last = d; t.lastMessageAt = d.createdAt;
      if (!(cur.value && cur.value.id === d.threadId) && d.senderId !== chat.me) t.unread = (t.unread || 0) + 1;
      chat.threads = [t, ...chat.threads.filter((x) => x !== t)];
    } else loadThreads();
    if (cur.value && cur.value.id === d.threadId) { addMsg(d); if (d.senderId !== chat.me) markRead(); }
    if (chat.typing[d.threadId]) delete chat.typing[d.threadId];
  } else if (name === 'read' && cur.value && cur.value.id === d.threadId) {
    const mb = cur.value.members.find((x) => x.userId === d.userId);
    if (mb) mb.lastReadAt = d.at;
  } else if (name === 'deleted' && cur.value && cur.value.id === d.threadId) {
    const mm = msgs.value.find((x) => x.id === d.messageId);
    if (mm) mm.deleted = true;
  } else if (name === 'thread') loadThreads();
  else if (name === 'call') loadCalls();
}
function onVisible() { if (document.visibilityState === 'visible') markRead(); }
watch(() => chat.connected, (v) => { if (v) { loadThreads(); if (cur.value) open(cur.value); } });
onMounted(async () => {
  chat.start();
  unsub = chat.subscribe(onEvent);
  tick = setInterval(() => { now.value = Date.now(); }, 1000);
  document.addEventListener('visibilitychange', onVisible);
  await loadThreads();
  loadCalls();
  if (route.query.with) direct(String(route.query.with));
  else if (route.query.t) { const t = chat.threads.find((x) => x.id === route.query.t); if (t) open(t); }
});
onBeforeUnmount(() => {
  if (unsub) unsub();
  clearInterval(tick);
  document.removeEventListener('visibilitychange', onVisible);
  window.__chatOpenThread = null;
  if (rec.value) recStop(false);
  clearPend();
});
</script>

<style scoped>
.ch { display: grid; grid-template-columns: 300px 1fr; height: calc(100vh - 190px); min-height: 460px; border: 1px solid var(--line2); border-radius: 16px; overflow: hidden; background: var(--card); }
.chSide { border-right: 1px solid var(--line); display: flex; flex-direction: column; min-height: 0; }
.chFlt { display: flex; gap: 5px; padding: 9px 10px; border-bottom: 1px solid var(--line); }
.chChip { border: 1px solid var(--line2); background: var(--card); border-radius: 999px; padding: 4px 10px; font: inherit; font-size: 12px; font-weight: 700; cursor: pointer; color: var(--ink); }
.chChip.on { background: var(--brand); border-color: var(--brand); color: #fff; }
.chChip i { font-style: normal; margin-left: 5px; background: var(--danger); color: #fff; border-radius: 999px; padding: 0 6px; font-size: 10.5px; }
.chQ { padding: 8px 10px; border-bottom: 1px solid var(--line); }
.chList { overflow-y: auto; flex: 1; }
.chRow { display: flex; align-items: center; gap: 9px; width: 100%; padding: 9px 12px; border: none; background: none; text-align: left; font: inherit; cursor: pointer; color: var(--ink); }
.chRow.sm { padding: 6px 12px; }
.chRow:hover { background: var(--softer); }
.chRow.sel { background: var(--softer); box-shadow: inset 3px 0 0 var(--brand); }
.chAv { flex: none; width: 38px; height: 38px; border-radius: 50%; background: var(--brand); color: #fff; display: grid; place-items: center; font-weight: 800; font-size: 13px; position: relative; }
.chAv.sm { width: 30px; height: 30px; font-size: 11px; }
.chAv.g { background: #8EBD9D; color: #10313f; }
.chAv.on::after { content: ''; position: absolute; right: 0; bottom: 0; width: 10px; height: 10px; border-radius: 50%; background: #2f9e5b; border: 2px solid var(--card); }
.chTx { flex: 1; min-width: 0; display: grid; }
.chTx b { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 13.5px; }
.chTx small { color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 12px; }
.chMeta { display: grid; justify-items: end; gap: 3px; }
.chMeta small { color: var(--muted); font-size: 11px; }
.chBadge { font-style: normal; background: var(--danger); color: #fff; border-radius: 999px; padding: 0 6px; font-size: 11px; font-weight: 800; }
.chNone { padding: 12px; color: var(--muted); font-size: 12.5px; }
.chSec { font-size: 11px; text-transform: uppercase; color: var(--muted); padding: 10px 12px 4px; font-weight: 700; }
.chConv { display: flex; flex-direction: column; min-width: 0; min-height: 0; }
.chHead { display: flex; align-items: center; gap: 8px; padding: 9px 12px; border-bottom: 1px solid var(--line); flex-wrap: wrap; }
.chBack { display: none; }
.chMsgs { flex: 1; overflow-y: auto; padding: 12px 14px; display: flex; flex-direction: column; gap: 5px; background: var(--bg, #f6f8f8); }
.chMore { text-align: center; }
.chDay { align-self: center; font-size: 11.5px; color: var(--muted); background: var(--card); border: 1px solid var(--line); border-radius: 999px; padding: 2px 10px; margin: 6px 0; text-transform: capitalize; }
.chSys { align-self: center; font-size: 12px; color: var(--muted); padding: 3px 10px; }
.chSys.call { background: var(--card); border: 1px solid var(--line); border-radius: 10px; }
.chB { position: relative; align-self: flex-start; max-width: min(72%, 520px); background: var(--card); border: 1px solid var(--line); border-radius: 14px 14px 14px 4px; padding: 7px 10px 5px; display: grid; gap: 3px; }
.chB.me { align-self: flex-end; background: #dff1e6; border-color: #c4e3cf; border-radius: 14px 14px 4px 14px; }
.chB.del .bd { color: var(--muted); font-style: italic; }
.chB .w { color: var(--brand); font-weight: 800; font-size: 11.5px; }
.chB .bd { white-space: pre-wrap; word-break: break-word; font-size: 13.5px; }
.chB .tm { justify-self: end; color: var(--muted); font-size: 10.5px; }
.chB .x { position: absolute; top: -8px; right: -8px; width: 20px; height: 20px; border-radius: 50%; border: 1px solid var(--line2); background: var(--card); color: var(--muted); cursor: pointer; display: none; line-height: 1; }
.chB:hover .x { display: block; }
.chImg img { max-width: 260px; max-height: 260px; border-radius: 10px; display: block; }
.imgPh { display: inline-block; padding: 18px 22px; background: var(--softer); border-radius: 10px; color: var(--muted); }
.chFile { display: flex; gap: 8px; align-items: center; text-decoration: none; color: var(--ink); background: var(--softer); border-radius: 10px; padding: 7px 10px; }
.chFile span { display: grid; }
.chFile small { color: var(--muted); }
.vn { width: 240px; height: 36px; }
.chTyping { color: var(--muted); font-size: 12px; font-style: italic; }
.chPend { display: flex; align-items: center; gap: 10px; padding: 8px 12px; border-top: 1px solid var(--line); background: var(--softer); }
.chPend img { width: 54px; height: 54px; object-fit: cover; border-radius: 8px; }
.chComp { display: flex; align-items: flex-end; gap: 6px; padding: 9px 12px; border-top: 1px solid var(--line); }
.chComp textarea { flex: 1; resize: none; min-height: 40px; max-height: 140px; }
.chComp.rec { align-items: center; background: #fdf3f3; }
.recDot { width: 10px; height: 10px; border-radius: 50%; background: #d64545; animation: blink 1s infinite; }
@keyframes blink { 50% { opacity: .3; } }
.recT { min-width: 38px; font-variant-numeric: tabular-nums; }
.recBars { flex: 1; display: flex; align-items: center; gap: 2px; height: 32px; }
.recBars i { flex: 1; background: #d64545; border-radius: 2px; min-height: 3px; }
.chEmpty { flex: 1; display: grid; place-items: center; align-content: center; gap: 8px; text-align: center; padding: 20px; color: var(--muted); }
.chEmpty b { color: var(--ink); }
.dot { display: inline-block; width: 8px; height: 8px; border-radius: 50%; background: var(--line2); margin-right: 6px; }
.dot.on { background: #2f9e5b; }
@media (max-width: 860px) {
  .ch { grid-template-columns: 1fr; height: calc(100vh - 160px); }
  .ch.conv .chSide { display: none; }
  .ch:not(.conv) .chConv { display: none; }
  .chBack { display: inline-flex; }
}
</style>
