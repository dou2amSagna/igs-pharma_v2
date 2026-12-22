<template>
  <img v-if="src" :src="src" :alt="alt" @error="$emit('error')">
  <span v-else ref="spot" aria-hidden="true" class="aiSpot"></span>
</template>

<script setup>
/**
 * Image du serveur : /api/v1/media/… exige la connexion, qu'une balise <img> ne transmet pas. Elle est donc téléchargée avec
 * le jeton, au moment où elle devient visible, puis gardée en mémoire. Les autres adresses (http, data:) passent telles quelles.
 */
import { ref, watch, onMounted, onBeforeUnmount } from 'vue';
import { fetchBlob } from '../api.js';
import { assetUrl } from '../utils/format.js';
import { loadMedia } from '../utils/mediaCache.js';

const props = defineProps({ url: { type: String, default: '' }, alt: { type: String, default: '' } });
const emit = defineEmits(['error']);
const src = ref(''), spot = ref(null);
let watcher = null;
const isMedia = (u) => u.startsWith('/api/v1/media/');
async function load() {
  const u = props.url;
  try { const s = await loadMedia(u, () => fetchBlob(u.slice('/api/v1'.length))); if (u === props.url) src.value = s; } catch (e) { if (u === props.url) emit('error'); }
}
function start() {
  if (watcher) { watcher.disconnect(); watcher = null; }
  const u = props.url || '';
  if (!isMedia(u)) { src.value = u ? assetUrl(u) : ''; return; }
  if (!spot.value || typeof IntersectionObserver === 'undefined') { load(); return; } // image remplacée : déjà à l'écran
  watcher = new IntersectionObserver((x) => { if (x.some((e) => e.isIntersecting)) { watcher.disconnect(); watcher = null; load(); } }, { rootMargin: '200px' });
  watcher.observe(spot.value);
}
if (props.url && !isMedia(props.url)) src.value = assetUrl(props.url);
onMounted(start);
watch(() => props.url, start);
onBeforeUnmount(() => { if (watcher) watcher.disconnect(); });
</script>

<style scoped>
.aiSpot { display: block; width: 100%; height: 100%; min-height: 1px; }
</style>
