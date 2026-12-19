<template>
  <AppModal title="Ajuster le stock avec un téléphone" icon="phone" size="lg" @close="$emit('close')">
    <p class="fHint" style="margin-top:0">Scannez ce QR code avec un téléphone : on y cherche un produit, on saisit ce qu'on compte au rayon, on vérifie l'écart puis on valide. <b>Le stock du logiciel devient tout de suite ce compte.</b> Chaque ajustement est gardé ci-dessous, au nom de la personne.</p>
    <div class="adjGrid">
      <div class="qrBox">
        <template v-if="qr && st && st.open">
          <img :src="qr.img" alt="QR code à scanner pour ajuster le stock avec son téléphone" width="200" height="200">
          <small>Valable jusqu'à {{ time(st.expiresAt) }}</small>
          <button class="btn ghost sm" @click="copyUrl"><AppIcon name="copy" :size="13" />Copier le lien</button>
          <button class="btn secondary sm" :disabled="busy" @click="closeLink"><AppIcon name="x" :size="13" />Fermer le QR code</button>
        </template>
        <template v-else>
          <p class="fHint">{{ st && st.open ? 'Un QR code est ouvert sur un autre poste : affichez-en un nouveau ici (l\'autre sera fermé).' : 'Aucun QR code ouvert.' }}</p>
          <button class="btn primary" :disabled="busy" @click="openLink"><AppIcon name="qr" :size="15" />Afficher le QR code</button>
        </template>
      </div>
      <div class="adjList">
        <div class="sideT">Ajustements reçus{{ st && st.entries.length ? ' (' + st.entries.length + ')' : '' }}</div>
        <div v-if="!st || !st.entries.length" class="fHint">Rien pour le moment : les ajustements des téléphones s'affichent ici.</div>
        <div v-for="e in (st ? st.entries : [])" :key="e.id" class="adjRow">
          <span class="nm"><b>{{ e.productName }}</b><small>{{ e.phoneName }} · {{ time(e.at) }} · {{ e.reason }}</small></span>
          <span class="qt">{{ qtyTxt(e.beforeUnits, e.unitsPerBox) }} → <b>{{ qtyTxt(e.afterUnits, e.unitsPerBox) }}</b>
            <span class="pill" :class="e.deltaUnits < 0 ? 'bad' : e.deltaUnits > 0 ? 'ok' : ''">{{ e.deltaUnits > 0 ? '+' : '' }}{{ qtyTxt(e.deltaUnits, e.unitsPerBox) }}</span></span>
        </div>
      </div>
    </div>
    <template #footer>
      <button class="btn secondary" @click="$emit('close')">Fermer</button>
    </template>
  </AppModal>
</template>

<script setup>
// Gestion des stocks › Ajuster le stock : QR code pour un téléphone sans compte (4 h), suivi en direct des ajustements.
import { ref, onMounted, onBeforeUnmount } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';
import { useScanner } from '../../stores/scanner.js';
import { usePos } from '../../stores/pos.js';

const emit = defineEmits(['close', 'changed']);
const ui = useUi();
const scanner = useScanner();
const pos = usePos();
const st = ref(null);
const qr = ref(null);
const busy = ref(false);
let timer = null;
let seen = 0;

const time = (v) => (v ? new Date(v).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) : '');
/** Unités (boîtes sans vente au détail) en « 3 boîtes + 2 » ; signe gardé pour l'écart. */
function qtyTxt(units, upb) {
  const neg = units < 0;
  const a = Math.abs(units);
  const k = upb > 1 ? upb : 1;
  const b = Math.floor(a / k);
  const u = a % k;
  const t = b + ' bte' + (b > 1 ? 's' : '') + (u ? ' + ' + u : '');
  return (neg ? '-' : '') + t;
}
async function load() {
  try {
    st.value = await java.get('/stock/adjust-phone/current');
    const n = st.value ? st.value.entries.length : 0;
    // nouveaux ajustements : le stock affiché à l'écran est relu
    if (n > seen) { if (seen) { pos.invalidate(); emit('changed'); } seen = n; }
  } catch (e) { /* suivi : on réessaie au prochain tour */ }
}
async function openLink() {
  busy.value = true;
  try {
    const r = await java.post('/stock/adjust-phone/open', {});
    const url = scanner.phoneUrl(r.lanUrls) + '/ajuster?t=' + r.token;
    const QR = await import('qrcode');
    qr.value = { url, img: await QR.toDataURL(url, { margin: 1, width: 260, color: { dark: '#1B475D', light: '#FFFFFF' } }) };
    seen = 0;
    await load();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function closeLink() {
  if (!(await ui.confirm('Fermer le QR code', 'Les téléphones reliés ne pourront plus ajuster le stock. Les ajustements déjà faits restent.', 'Fermer', true))) return;
  busy.value = true;
  try { st.value = await java.post('/stock/adjust-phone/' + st.value.id + '/close', {}); qr.value = null; } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function copyUrl() {
  try { await navigator.clipboard.writeText(qr.value.url); ui.toast('Lien copié.'); } catch (e) { ui.toast('Copie impossible : sélectionnez le lien.', true); }
}
onMounted(async () => {
  await load();
  seen = st.value ? st.value.entries.length : 0;
  timer = setInterval(load, 5000);
});
onBeforeUnmount(() => clearInterval(timer));
</script>

<style scoped>
.adjGrid { display: grid; grid-template-columns: 240px minmax(0, 1fr); gap: 16px; }
@media (max-width: 720px) { .adjGrid { grid-template-columns: 1fr; } }
.qrBox { display: grid; gap: 8px; justify-items: center; align-content: start; padding: 12px; border: 1px solid var(--line); border-radius: 12px; background: var(--softer); text-align: center; }
.qrBox img { border-radius: 10px; background: #fff; }
.qrBox small { color: var(--muted); }
.sideT { font-size: 12px; font-weight: 800; color: var(--muted); margin-bottom: 6px; }
.adjList { max-height: 52vh; overflow-y: auto; }
.adjRow { display: flex; justify-content: space-between; align-items: center; gap: 10px; padding: 8px 10px; border-bottom: 1px solid var(--line); }
.adjRow .nm { min-width: 0; display: grid; }
.adjRow .nm b { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 13px; }
.adjRow .nm small { color: var(--muted); font-size: 11.5px; }
.adjRow .qt { white-space: nowrap; font-size: 12.5px; display: flex; gap: 6px; align-items: center; }
</style>
