<template>
  <!-- IGS Dico (public/igs-dico) dans un cadre de même origine : chargé une fois, puis piloté par le menu -->
  <section class="dicoPage">
    <iframe ref="frame" class="dicoFrame" :src="src" title="IGS Dico" @load="loaded = true"></iframe>
    <div v-if="!loaded" class="dicoWait"><span class="spin"></span>Ouverture d'IGS Dico…</div>
  </section>
</template>

<script setup>
// Menu déroulant « IGS Dico » : une page du menu = /dico/<page> (accueil, médicaments, substitution, pathologies,
// cours, dictionnaire des langues, anatomie, bibliothèque). L'administration d'IGS Dico (abonnés, paiements, contenus,
// formules), l'abonnement et les produits WinPharm de démonstration n'y sont pas (voir public/igs-dico/embed.js).
// Changer de page dans le menu n'ouvre pas IGS Dico à nouveau : AppLayout garde cette vue sur toutes les /dico/…
// et la page demandée est envoyée au cadre ; une page ouverte dans IGS Dico met à jour l'adresse et le menu.
import { ref, watch, onMounted, onBeforeUnmount } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useSession } from '../stores/session.js';

const PAGES = ['home', 'meds', 'subst', 'patho', 'cours', 'lang', 'anat', 'lib'];
const route = useRoute();
const router = useRouter();
const session = useSession();
const frame = ref(null);
const loaded = ref(false);

const pageOf = (path) => { const k = String(path).split('/')[2]; return PAGES.includes(k) ? k : 'home'; };
// lu par embed.js depuis le cadre (même origine) : le nom n'apparaît pas dans l'adresse
window.IGS_DICO_HOST = { userId: session.user && session.user.id, name: session.user && (session.user.name || session.user.username) };
const src = '/igs-dico/index.html#' + pageOf(route.path);

function onMessage(ev) {
  const w = frame.value && frame.value.contentWindow;
  if (!w || ev.source !== w || ev.origin !== location.origin) return;
  const d = ev.data;
  if (!d || d.type !== 'igs-dico:view' || !PAGES.includes(d.view)) return;
  if (route.path.startsWith('/dico/') && d.view !== pageOf(route.path)) router.push('/dico/' + d.view);
}

watch(() => route.path, (p) => {
  const w = frame.value && frame.value.contentWindow;
  if (w && p.startsWith('/dico/')) w.postMessage({ type: 'igs-dico:go', view: pageOf(p) }, location.origin);
});

onMounted(() => window.addEventListener('message', onMessage));
onBeforeUnmount(() => window.removeEventListener('message', onMessage));
</script>

<style scoped>
/* plein cadre sous la barre du haut : annule la marge intérieure de .main */
.dicoPage { position: relative; margin: -20px -22px -90px; height: calc(100vh - 58px); height: calc(100dvh - 58px); min-height: 420px; }
.dicoFrame { display: block; width: 100%; height: 100%; border: 0; background: #fbf8ea; }
.dicoWait { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; gap: 10px; color: var(--muted); font-weight: 600; background: var(--bg); }
.spin { width: 18px; height: 18px; border: 2px solid var(--line); border-top-color: var(--brand); border-radius: 50%; animation: dicoSpin .8s linear infinite; }
@keyframes dicoSpin { to { transform: rotate(360deg); } }
@media (max-width: 900px) { .dicoPage { margin: -14px -12px -130px; } }
</style>
