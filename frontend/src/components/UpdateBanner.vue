<template>
  <div v-if="stale" class="updBar" role="status">
    <AppIcon name="refresh" :size="15" />
    <span>Une nouvelle version d'IGS Pharma est en ligne.<template v-if="busy"> Rechargez une fois la vente en cours encaissée.</template></span>
    <button type="button" class="btn primary sm" :disabled="busy" @click="reload">Recharger</button>
  </div>
</template>

<script setup>
// Onglet resté ouvert après une mise en production : il garde l'ancienne version de l'application en mémoire
// (contrôles déjà retirés côté serveur, écrans pas à jour). On compare le script principal de la page en ligne
// avec celui chargé ; s'il a changé, un bandeau propose de recharger (jamais pendant une vente en cours).
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from './AppIcon.vue';
import { usePos } from '../stores/pos.js';

const SCRIPT = /\/assets\/index-[\w-]+\.js/;
const EVERY = 5 * 60 * 1000;
const pos = usePos();
const stale = ref(false);
const busy = computed(() => (pos.cart || []).length > 0);
const loaded = [...document.scripts].map((s) => (s.getAttribute('src') || '').match(SCRIPT)).find(Boolean);
let timer = null;

async function check() {
  if (!loaded || stale.value || !navigator.onLine) return;
  try {
    // paramètre unique : ni le service worker ni le navigateur ne répondent avec une copie gardée
    const res = await fetch('/index.html?v=' + Date.now(), { cache: 'no-store' });
    if (!res.ok) return;
    const m = (await res.text()).match(SCRIPT);
    if (m && m[0] !== loaded[0]) stale.value = true;
  } catch (e) { /* réseau coupé : nouvel essai au prochain passage */ }
}
function onVisible() { if (document.visibilityState === 'visible') check(); }
function reload() { if (!busy.value) location.reload(); }

onMounted(() => {
  if (!import.meta.env.PROD) return;
  check();
  timer = setInterval(check, EVERY);
  document.addEventListener('visibilitychange', onVisible);
});
onBeforeUnmount(() => { clearInterval(timer); document.removeEventListener('visibilitychange', onVisible); });
</script>

<style scoped>
.updBar { position: fixed; left: 50%; bottom: 14px; transform: translateX(-50%); z-index: 80; display: flex; align-items: center; gap: 10px;
  max-width: calc(100vw - 24px); padding: 8px 10px 8px 14px; border-radius: 12px; background: var(--card); color: var(--ink);
  border: 1.5px solid var(--brand); box-shadow: 0 6px 24px rgba(0, 0, 0, .18); font-size: 13px; font-weight: 600; }
.updBar .ic { flex: none; color: var(--brand); }
</style>
