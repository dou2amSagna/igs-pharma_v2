<template>
  <div class="enr">
    <div v-if="err" class="cxAlert bad" role="alert">{{ err }}</div>
    <form v-if="askPw" class="enrPw" @submit.prevent="start">
      <div class="field"><label for="cxEnrPw">Votre mot de passe</label><input id="cxEnrPw" v-model="pw" type="password" autocomplete="current-password" required></div>
      <button class="cxBtn primary" :disabled="busy">Afficher le QR code</button>
    </form>
    <p v-else-if="!setup && busy" class="cxMuted">Préparation du QR code…</p>
    <button v-else-if="!setup" type="button" class="cxBtn primary" @click="start">Afficher le QR code</button>
    <form v-else @submit.prevent="confirm">
      <p>1. Ouvrez l'application sur votre téléphone (Google Authenticator, Microsoft Authenticator, Authy…) et scannez ce QR code.</p>
      <canvas ref="qrEl" aria-label="QR code à scanner avec l'application Authenticator"></canvas>
      <p class="cxMuted">Sans appareil photo, saisissez cette clé dans l'application : <span class="cxMono">{{ setup.secret }}</span></p>
      <div class="field"><label for="cxEnrCode">2. Tapez le code à 6 chiffres que l'application affiche alors</label>
        <input id="cxEnrCode" v-model="code" inputmode="numeric" maxlength="6" autocomplete="one-time-code" required></div>
      <button class="cxBtn primary" :disabled="busy">{{ busy ? 'Vérification…' : 'Enregistrer cet appareil' }}</button>
    </form>
  </div>
</template>
<script setup>
// Enrôlement de l'application Authenticator (première connexion ou changement d'appareil) : QR code, puis premier code.
import { ref, nextTick, onMounted } from 'vue';
import { capi } from '../../utils/consoleApi.js';
/** needPassword : compte déjà enrôlé (le serveur redemande le mot de passe) ; password : celui tapé à la connexion. */
const props = defineProps({ needPassword: Boolean, password: { type: String, default: '' } });
const emit = defineEmits(['done']);
const pw = ref(props.password), askPw = ref(props.needPassword && !props.password), setup = ref(null), code = ref(''), err = ref(''), busy = ref(false), qrEl = ref(null);
async function start() {
  busy.value = true; err.value = '';
  try {
    setup.value = await capi.post('/totp/setup', { password: pw.value || null });
    askPw.value = false; await nextTick();
    try { const QR = await import('qrcode'); await QR.toCanvas(qrEl.value, setup.value.url, { width: 200, margin: 1 }); } catch (e) { /* la clé reste affichée */ }
  } catch (e) { err.value = e.message; } finally { busy.value = false; }
}
async function confirm() {
  busy.value = true; err.value = '';
  try { const r = await capi.post('/totp/enable', { code: code.value.trim() }); emit('done', r); } catch (e) { err.value = e.message; } finally { busy.value = false; }
}
onMounted(() => { if (!askPw.value) start(); });
</script>
<style scoped>
.enr, .enr form { display: grid; gap: 10px; justify-items: start; } .enr p { margin: 0; } .enr .field { width: 100%; max-width: 340px; }
.enr canvas { display: block; margin: 0 auto; } .enr .cxMono { word-break: break-all; } .enr .cxAlert { margin: 0; width: 100%; }
</style>
