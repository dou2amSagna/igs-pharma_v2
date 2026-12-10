<template>
  <AppModal title="Recherche par image" icon="camera" @close="close">
    <p class="fHint" style="margin-top:0">Présentez le code-barres (ou le Data Matrix) de la boîte devant la caméra : le produit est cherché aussitôt.</p>
    <div id="posCamReader" class="camBox"></div>
    <p v-if="error" class="fHint" style="color:var(--danger)">{{ error }}</p>
    <template #footer><button class="btn secondary" @click="close">Fermer</button></template>
  </AppModal>
</template>

<script setup>
// Caméra du poste (webcam ou téléphone) : lecture du code-barres de la boîte, comme le lecteur de la caisse.
import { ref, onMounted, onBeforeUnmount } from 'vue';
import AppModal from '../AppModal.vue';

const emit = defineEmits(['close', 'code']);
const error = ref('');
let reader = null;
let done = false;

async function stop() { if (reader) { try { await reader.stop(); } catch (e) { /* déjà arrêtée */ } try { reader.clear(); } catch (e) { /* rien */ } reader = null; } }
async function close() { await stop(); emit('close'); }

onMounted(async () => {
  try {
    const lib = await import('html5-qrcode');
    const F = lib.Html5QrcodeSupportedFormats;
    reader = new lib.Html5Qrcode('posCamReader', { verbose: false, formatsToSupport: [F.EAN_13, F.EAN_8, F.UPC_A, F.CODE_128, F.CODE_39, F.ITF, F.DATA_MATRIX, F.QR_CODE], experimentalFeatures: { useBarCodeDetectorIfSupported: true } });
    await reader.start({ facingMode: 'environment' }, { fps: 10, qrbox: (w, h) => ({ width: Math.floor(Math.min(w * 0.85, 340)), height: Math.floor(Math.min(h * 0.55, 210)) }) }, async (text) => {
      if (done) return;
      done = true;
      await stop();
      emit('code', String(text || '').trim());
    }, () => {});
  } catch (e) {
    error.value = 'Caméra indisponible : autorisez l\'accès à la caméra dans le navigateur (ou branchez une webcam).';
  }
});
onBeforeUnmount(stop);
</script>

<style scoped>
.camBox { width: 100%; min-height: 260px; border-radius: 14px; overflow: hidden; background: #111; }
</style>
