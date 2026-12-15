<template>
  <div ref="root" class="tpWrap">
    <button type="button" class="tbBtn bell" :aria-expanded="open ? 'true' : 'false'" aria-controls="tp-menu"
      :title="chat.unread ? chat.unread + ' message(s) non lu(s) · appels et visio' : 'Messages, appels et visio'" @click="toggle">
      <AppIcon name="phone" /><span v-if="chat.unread" class="bellN">{{ chat.unread > 99 ? '99+' : chat.unread }}</span>
    </button>
    <div v-if="open" id="tp-menu" class="tpMenu" role="region" aria-label="Messages, appels et visio">
      <div class="tpHead"><b>Messages, appels et visio</b><small>{{ onlineCount }} collègue(s) en ligne</small></div>
      <input v-model="q" type="search" class="tpSearch" placeholder="Rechercher un collègue" aria-label="Rechercher un collègue">
      <p v-if="loading" class="tpEmpty">Chargement…</p>
      <p v-else-if="!people.length" class="tpEmpty">Aucun collègue{{ q ? ' trouvé' : '' }}.</p>
      <ul v-else class="tpList">
        <li v-for="u in people" :key="u.id" class="tpRow">
          <input v-model="picked" type="checkbox" :value="u.id" :aria-label="'Sélectionner ' + u.name">
          <span class="tpAv" :class="{ on: chat.online[u.id] }">{{ initials(u.name) }}</span>
          <span class="tpWho"><b>{{ u.name }}</b><small>{{ chat.online[u.id] ? 'En ligne' : 'Hors ligne' }}{{ u.jobTitle ? ' · ' + u.jobTitle : '' }}</small></span>
          <span class="tpAct">
            <button type="button" class="tpBtn" :title="'Écrire à ' + u.name" @click="write(u)"><AppIcon name="mail" :size="15" /></button>
            <button type="button" class="tpBtn" :title="'Appeler ' + u.name" :disabled="!!chat.call" @click="callOne(u, false)"><AppIcon name="phone" :size="15" /></button>
            <button type="button" class="tpBtn" :title="'Appel vidéo avec ' + u.name" :disabled="!!chat.call" @click="callOne(u, true)"><AppIcon name="video" :size="15" /></button>
          </span>
        </li>
      </ul>
      <div v-if="picked.length" class="tpPick">
        <span>{{ picked.length }} sélectionné(s)</span>
        <button type="button" class="btn secondary sm" :disabled="!!chat.call" @click="callGroup(false)"><AppIcon name="phone" :size="13" />Appel</button>
        <button type="button" class="btn secondary sm" :disabled="!!chat.call" @click="callGroup(true)"><AppIcon name="video" :size="13" />Vidéo</button>
      </div>
      <div class="tpFoot">
        <button type="button" class="btn ghost sm" @click="go('/messages')"><AppIcon name="mail" :size="13" />Mes conversations<span v-if="chat.unread" class="pill bad" style="margin-left:4px">{{ chat.unread }}</span></button>
        <button type="button" class="btn ghost sm" @click="go('/messages')"><AppIcon name="users" :size="13" />Toute l'équipe</button>
        <button type="button" class="btn ghost sm" @click="go('/messages')"><AppIcon name="plus" :size="13" />Groupe</button>
      </div>
      <button type="button" class="btn primary tpVisio" @click="visio"><AppIcon name="video" :size="15" />Visioconférence maintenant</button>
      <small class="tpNote">La visioconférence s'ouvre dans un nouvel onglet (Jitsi Meet) ; partagez le lien affiché avec les participants.</small>
    </div>
  </div>
</template>

<script setup>
// Barre du haut : collègues (présence), message, appel audio / vidéo (WebRTC de la messagerie), appel de groupe,
// visioconférence instantanée.
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import { useRouter } from 'vue-router';
import AppIcon from '../AppIcon.vue';
import { java } from '../../api.js';
import { useChat } from '../../stores/chat.js';
import { useUi } from '../../stores/ui.js';
import { fold } from '../../utils/search.js';

const router = useRouter();
const chat = useChat();
const ui = useUi();
const root = ref(null);
const open = ref(false);
const loading = ref(false);
const q = ref('');
const picked = ref([]);

const others = computed(() => (chat.contacts || []).filter((u) => u.id !== chat.me));
const onlineCount = computed(() => others.value.filter((u) => chat.online[u.id]).length);
const people = computed(() => {
  const w = fold(q.value || '').trim();
  return others.value.filter((u) => !w || fold(u.name + ' ' + (u.jobTitle || '')).includes(w))
    .sort((a, b) => (!!chat.online[b.id] - !!chat.online[a.id]) || a.name.localeCompare(b.name));
});
const initials = (n) => String(n || '?').split(/\s+/).filter(Boolean).slice(0, 2).map((x) => x[0].toUpperCase()).join('');

async function toggle() {
  open.value = !open.value;
  if (open.value && !chat.contacts.length) {
    loading.value = true;
    try { chat.contacts = await java.get('/chat/contacts'); } catch (e) { ui.error(e); } finally { loading.value = false; }
  }
}
function go(path, query) { open.value = false; router.push({ path, query }); }
function write(u) { go('/messages', { with: u.id }); }
async function callOne(u, video) {
  open.value = false;
  try {
    const t = await java.post('/chat/direct/' + u.id, {});
    await chat.startCall(t.id, video, u.name);
  } catch (e) { ui.error(e); }
}
async function callGroup(video) {
  const members = picked.value.slice();
  const names = others.value.filter((u) => members.includes(u.id)).map((u) => u.name.split(' ')[0]);
  open.value = false;
  try {
    if (members.length === 1) { const t = await java.post('/chat/direct/' + members[0], {}); await chat.startCall(t.id, video, names[0]); }
    else {
      const t = await java.post('/chat/groups', { title: 'Appel : ' + names.join(', ').slice(0, 80), members });
      await chat.startCall(t.id, video, names.join(', '));
    }
    picked.value = [];
  } catch (e) { ui.error(e); }
}
function visio() {
  const room = 'IGS-' + Math.random().toString(36).slice(2, 8).toUpperCase() + '-' + Date.now().toString(36).toUpperCase();
  window.open('https://meet.jit.si/' + room, '_blank', 'noopener');
  open.value = false;
}

const onDoc = (e) => { if (open.value && root.value && !root.value.contains(e.target)) open.value = false; };
const onKey = (e) => { if (e.key === 'Escape' && open.value) open.value = false; };
onMounted(() => { document.addEventListener('mousedown', onDoc); document.addEventListener('keydown', onKey); });
onBeforeUnmount(() => { document.removeEventListener('mousedown', onDoc); document.removeEventListener('keydown', onKey); });
</script>

<style scoped>
.tpWrap { position: relative; }
.bell { position: relative; }
.bellN { position: absolute; top: 2px; right: 2px; background: var(--danger); color: #fff; font-size: 9.5px; font-weight: 800; min-width: 16px; height: 16px; padding: 0 3px; border-radius: 99px; display: flex; align-items: center; justify-content: center; }
.tpMenu { position: absolute; right: 0; top: 44px; z-index: 45; width: min(380px, 94vw); max-height: 78vh; overflow: auto; background: var(--card); color: var(--ink); border: 1px solid var(--line); border-radius: 14px; box-shadow: 0 14px 30px rgba(0, 0, 0, .18); padding: 10px; display: grid; gap: 8px; }
.tpHead { display: flex; justify-content: space-between; align-items: baseline; gap: 8px; }
.tpHead small { color: var(--muted); }
.tpSearch { width: 100%; }
.tpEmpty { margin: 6px 2px; color: var(--muted); font-size: 13px; }
.tpList { list-style: none; margin: 0; padding: 0; display: grid; gap: 2px; max-height: 44vh; overflow: auto; }
.tpRow { display: flex; align-items: center; gap: 8px; padding: 6px 4px; border-radius: 9px; }
.tpRow:hover { background: var(--softer); }
.tpAv { position: relative; width: 32px; height: 32px; flex: none; border-radius: 50%; background: var(--softer); border: 1px solid var(--line); display: flex; align-items: center; justify-content: center; font-size: 12px; font-weight: 800; }
.tpAv::after { content: ''; position: absolute; right: -1px; bottom: -1px; width: 10px; height: 10px; border-radius: 50%; background: #9aa3ad; border: 2px solid var(--card); }
.tpAv.on::after { background: #22a565; }
.tpWho { flex: 1; min-width: 0; display: grid; }
.tpWho b { font-size: 13px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.tpWho small { color: var(--muted); font-size: 11px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.tpAct { display: flex; gap: 3px; }
.tpBtn { width: 30px; height: 30px; border-radius: 8px; border: 1px solid var(--line2); background: var(--card); color: var(--ink); display: flex; align-items: center; justify-content: center; cursor: pointer; }
.tpBtn:hover:not(:disabled) { border-color: var(--brand); color: var(--brand); }
.tpBtn:disabled { opacity: .45; cursor: default; }
.tpPick { display: flex; align-items: center; gap: 6px; padding: 6px 8px; border-radius: 10px; background: var(--softer); font-size: 12px; font-weight: 700; }
.tpPick span { flex: 1; }
.tpFoot { display: flex; gap: 4px; flex-wrap: wrap; border-top: 1px solid var(--line); padding-top: 8px; }
.tpVisio { width: 100%; justify-content: center; }
.tpNote { color: var(--muted); font-size: 11px; text-align: center; }
/* téléphone et tablette : panneau calé sur le bord droit de la fenêtre, au-dessus des onglets du bas */
@media (max-width: 900px) {
  .tpMenu { position: fixed; top: 64px; right: 8px; left: auto; width: min(400px, calc(100vw - 16px)); max-height: calc(100dvh - 64px - 84px); }
}
</style>
