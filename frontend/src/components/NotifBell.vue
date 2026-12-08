<template>
  <div v-if="list.length || unread" ref="root" class="nbWrap">
    <button type="button" class="tbBtn bell" :aria-label="'Notifications' + (unread ? ' : ' + unread + ' non lue' + (unread > 1 ? 's' : '') : '')" :aria-expanded="open ? 'true' : 'false'" aria-controls="nb-menu" title="Notifications" @click="toggle">
      <AppIcon name="mail" /><span v-if="unread" class="bellN">{{ unread > 99 ? '99+' : unread }}</span>
    </button>
    <div v-if="open" id="nb-menu" class="nbMenu" role="region" aria-label="Notifications">
      <div class="nbHead">
        <span>Notifications</span>
        <button v-if="unread" type="button" class="nbAll" @click="readAll">Tout marquer comme lu</button>
      </div>
      <p v-if="!list.length" class="nbEmpty">Aucune notification.</p>
      <ul v-else class="nbList">
        <li v-for="n in list" :key="n.id">
          <button type="button" class="nbItem" :class="{ unread: !n.read }" @click="go(n)">
            <span class="nbTitle"><span v-if="!n.read" class="nbDot" aria-hidden="true"></span><span v-if="!n.read" class="srOnly">Non lue : </span>{{ n.title }}</span>
            <span v-if="n.body" class="nbBody">{{ n.body }}</span>
            <span class="nbAt">{{ fmtDate(n.at) }}</span>
          </button>
        </li>
      </ul>
    </div>
  </div>
</template>

<script setup>
// Notifications du serveur pour l'utilisateur connecté (prix modifié en caisse, écart de caisse...) : cloche de la
// barre du haut, relevée toutes les minutes ; un clic ouvre l'écran concerné et marque la notification comme lue.
import { ref, onMounted, onBeforeUnmount } from 'vue';
import { useRouter } from 'vue-router';
import AppIcon from './AppIcon.vue';
import { api } from '../api.js';
import { useUi } from '../stores/ui.js';
import { useOffline } from '../stores/offline.js';
import { fmtDate } from '../utils/format.js';

const router = useRouter();
const ui = useUi();
const off = useOffline();
const root = ref(null);
const open = ref(false);
const list = ref([]);
const unread = ref(0);
let timer = null;
let lastTop = null;

async function load() {
  if (!off.online) return;
  try {
    const r = await api.get('/notifications/list');
    const top = r.rows.find((n) => !n.read);
    // nouvelle notification depuis le dernier relevé : message discret
    if (lastTop !== null && top && top.id !== lastTop && r.unread > unread.value) ui.toast(top.title);
    lastTop = top ? top.id : '';
    list.value = r.rows;
    unread.value = r.unread;
  } catch (e) { /* notifications indisponibles : la cloche reste cachée */ }
}

function toggle() { open.value = !open.value; if (open.value) load(); }

/** Lien du serveur → écran du poste. */
function target(link) {
  if (!link) return null;
  if (link.startsWith('/caisse/sessions')) return '/shifts';
  const [p, hash] = link.split('#');
  const r = router.resolve(p);
  return r.matched.length ? { path: p, hash: hash ? '#' + hash : '' } : null;
}

async function go(n) {
  open.value = false;
  if (!n.read) {
    n.read = true;
    unread.value = Math.max(0, unread.value - 1);
    api.post('/notifications/' + encodeURIComponent(n.id) + '/read').catch(() => {});
  }
  const to = target(n.link);
  if (to) router.push(to);
}

async function readAll() {
  try { await api.post('/notifications/read-all'); list.value.forEach((n) => { n.read = true; }); unread.value = 0; } catch (e) { ui.error(e); }
}

const onDoc = (e) => { if (open.value && root.value && !root.value.contains(e.target)) open.value = false; };
const onKey = (e) => { if (e.key === 'Escape' && open.value) open.value = false; };
onMounted(() => {
  load();
  timer = setInterval(load, 60000);
  document.addEventListener('mousedown', onDoc);
  document.addEventListener('keydown', onKey);
});
onBeforeUnmount(() => {
  clearInterval(timer);
  document.removeEventListener('mousedown', onDoc);
  document.removeEventListener('keydown', onKey);
});
</script>

<style scoped>
.nbWrap { position: relative; }
.bell { position: relative; }
.bellN { position: absolute; top: 2px; right: 2px; background: var(--danger); color: #fff; font-size: 9.5px; font-weight: 800; min-width: 16px; height: 16px; padding: 0 3px; border-radius: 99px; display: flex; align-items: center; justify-content: center; }
.nbMenu { position: absolute; right: 0; top: 44px; z-index: 45; width: min(360px, 92vw); max-height: 70vh; overflow: auto; background: var(--card); border: 1px solid var(--line); border-radius: 12px; box-shadow: 0 14px 30px rgba(0, 0, 0, .15); padding: 6px; }
.nbHead { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 6px 8px; font-size: 11px; font-weight: 800; color: var(--muted); text-transform: uppercase; }
.nbAll { border: none; background: none; color: var(--brand); font: inherit; font-size: 11px; font-weight: 700; text-transform: none; cursor: pointer; text-decoration: underline; }
.nbEmpty { margin: 8px; color: var(--muted); font-size: 13px; }
.nbList { list-style: none; margin: 0; padding: 0; display: grid; gap: 2px; }
.nbItem { display: grid; gap: 2px; width: 100%; text-align: left; padding: 8px; border: none; border-radius: 8px; background: none; color: var(--ink); font: inherit; cursor: pointer; }
.nbItem:hover, .nbItem:focus-visible { background: var(--softer); }
.nbItem.unread { background: var(--warn-bg); }
.nbTitle { display: flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 700; }
.nbDot { width: 8px; height: 8px; border-radius: 50%; background: var(--danger); flex: none; }
.nbBody { font-size: 12px; color: var(--ink); line-height: 1.35; }
.nbAt { font-size: 11px; color: var(--muted); }
</style>
