<template>
  <!-- Pointage depuis le téléphone : lecture du QR affiché sur la caisse principale, ou saisie du code à 6 chiffres. -->
  <AppModal :title="kind === 'OUT' ? 'Pointer mon départ' : 'Pointer mon arrivée'" icon="clock" @close="close">
    <p class="fHint" style="margin:0 0 10px">Visez le QR code affiché sur la caisse principale. Il change toutes les 30 secondes : scannez celui qui est affiché maintenant.</p>
    <div class="readerWrap" :class="{ on: running }">
      <div :id="readerId"></div>
      <div v-if="!running" class="readerIdle">
        <AppIcon name="fingerprint" :size="38" />
        <p>{{ secure ? 'Touchez « Ouvrir la caméra ».' : 'Caméra en direct indisponible sur une page http : prenez une photo du QR ou tapez le code.' }}</p>
      </div>
    </div>
    <div v-if="camHint" class="warnBox" role="alert">{{ camHint }}</div>
    <div class="scanBtns">
      <button v-if="secure && !running" class="btn primary big" type="button" @click="start"><AppIcon name="play" :size="16" />Ouvrir la caméra</button>
      <label class="btn secondary big"><AppIcon name="upload" :size="16" />Prendre une photo du QR
        <input type="file" accept="image/*" capture="environment" class="srOnly" @change="photo"></label>
    </div>
    <form class="codeForm" @submit.prevent="submitCode">
      <label :for="codeId">Ou tapez le code à 6 chiffres affiché sous le QR</label>
      <div class="codeRow">
        <input :id="codeId" v-model="code" inputmode="numeric" autocomplete="one-time-code" maxlength="7" placeholder="000 000" class="codeInput">
        <button class="btn primary" type="submit" :disabled="code.replace(/\D/g, '').length !== 6">Valider</button>
      </div>
    </form>
    <p class="fHint" style="margin-top:10px">Votre position est demandée au moment du pointage seulement : seule la distance à la pharmacie est gardée.</p>
  </AppModal>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount, nextTick } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';

defineProps({ kind: { type: String, default: 'IN' } });
const emit = defineEmits(['code', 'close']);
const readerId = 'punchReader' + Math.random().toString(36).slice(2, 8);
const codeId = readerId + 'code';
const secure = typeof window !== 'undefined' && window.isSecureContext;
const running = ref(false);
const camHint = ref('');
const code = ref('');
let reader = null;
let done = false;

async function lib() {
  const L = await import('html5-qrcode');
  return new L.Html5Qrcode(readerId, { verbose: false, formatsToSupport: [L.Html5QrcodeSupportedFormats.QR_CODE], experimentalFeatures: { useBarCodeDetectorIfSupported: true } });
}
function found(text) {
  if (done) return;
  const t = String(text || '').trim();
  if (!t.startsWith('IGS-ATT|')) { camHint.value = 'Ce QR code n\'est pas celui du pointage : visez le QR affiché sur la caisse principale.'; return; }
  done = true;
  if (navigator.vibrate) navigator.vibrate(60);
  stop().then(() => emit('code', t));
}
async function start() {
  camHint.value = '';
  try {
    await nextTick();
    reader = reader || await lib();
    await reader.start({ facingMode: 'environment' }, { fps: 10, qrbox: (w, h) => { const s = Math.floor(Math.min(w, h) * 0.75); return { width: s, height: s }; } }, found, () => {});
    running.value = true;
  } catch (e) {
    running.value = false;
    const m = String((e && (e.name || e.message)) || e);
    camHint.value = /NotAllowed|Permission|denied/i.test(m) ? 'Accès à la caméra refusé : autorisez la caméra pour ce site dans le navigateur, ou tapez le code à 6 chiffres.'
      : 'Caméra indisponible : prenez une photo du QR ou tapez le code à 6 chiffres.';
  }
}
async function stop() {
  if (reader && running.value) { try { await reader.stop(); } catch (e) { /* déjà arrêtée */ } }
  running.value = false;
}
async function photo(e) {
  const f = e.target.files[0];
  e.target.value = '';
  if (!f) return;
  try {
    await stop();
    reader = reader || await lib();
    found(await reader.scanFile(f, false));
  } catch (err) { camHint.value = 'Aucun QR lisible sur la photo : rapprochez-vous de l\'écran, sans reflet, ou tapez le code.'; }
}
function submitCode() {
  const c = code.value.replace(/\D/g, '');
  if (c.length !== 6 || done) return;
  done = true;
  stop().then(() => emit('code', c));
}
function close() { stop(); emit('close'); }
onMounted(() => { if (secure) start(); });
onBeforeUnmount(() => { stop(); });
</script>

<style scoped>
.readerWrap { position: relative; border-radius: 16px; overflow: hidden; background: #0C1A20; min-height: 220px; margin-bottom: 12px; }
.readerWrap :deep(video) { width: 100% !important; display: block; }
.readerIdle { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; color: #DCE7E4; text-align: center; padding: 20px; line-height: 1.5; }
.readerWrap.on .readerIdle { display: none; }
.warnBox { background: var(--warn-bg); color: var(--warn-ink); border-radius: 12px; padding: 11px 13px; margin-bottom: 12px; line-height: 1.5; font-size: 13.5px; }
.scanBtns { display: grid; gap: 9px; }
.scanBtns .btn { min-height: 48px; justify-content: center; }
.codeForm { margin-top: 14px; display: grid; gap: 6px; }
.codeForm label { font-weight: 600; font-size: 13px; }
.codeRow { display: flex; gap: 8px; }
.codeInput { text-align: center; font-family: 'Sora', sans-serif; font-size: 24px !important; font-weight: 800; letter-spacing: 5px; min-height: 52px; flex: 1; }
</style>
