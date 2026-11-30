<template>
  <div class="scanPage">
    <header class="scanHead">
      <div>
        <div class="scanTitle">{{ info ? info.pharmacy : 'Scanner pharmacie' }}</div>
        <div class="scanSub">{{ info ? 'Relié à la caisse de ' + info.cashier + ' · téléphone n° ' + info.phoneNumber : 'Non relié' }}</div>
      </div>
      <span class="scanDot" :class="{ ok: info && !error }"></span>
    </header>

    <div v-if="error" class="scanErr"><AppIcon name="alert" :size="18" /><span>{{ error }}</span></div>

    <!-- Appairage par code à 6 chiffres (téléphone sans lecteur de QR code, ou lien expiré) -->
    <form v-if="!info" class="joinBox" @submit.prevent="join">
      <AppIcon name="pos" :size="34" />
      <h3>Relier ce téléphone à la caisse</h3>
      <p>Sur la caisse : bouton <b>Téléphone</b> → onglet <b>Lien ou code</b>. Saisissez les 6 chiffres affichés.</p>
      <input v-model="joinCode" class="codeInput" inputmode="numeric" autocomplete="one-time-code" maxlength="7" placeholder="000 000" aria-label="Code à 6 chiffres">
      <button class="btn primary big" type="submit" :disabled="joining || joinCode.replace(/\D/g, '').length !== 6">{{ joining ? 'Connexion...' : 'Relier le téléphone' }}</button>
    </form>

    <template v-if="info">
      <div class="readerWrap" :class="{ on: running }">
        <div id="reader"></div>
        <div v-if="!running" class="readerIdle">
          <AppIcon name="search" :size="40" />
          <p>Visez le code-barres d'une boîte : le produit s'ajoute au panier de la caisse.</p>
        </div>
        <div v-if="flash" class="flash" :class="flash.state">{{ flash.text }}</div>
      </div>

      <div v-if="!secure" class="warnBox">
        <b>Caméra en direct indisponible</b>
        <p>Cette page est ouverte en <b>http</b> : Android et iPhone n'autorisent la caméra en direct qu'en <b>https</b>.
          Utilisez le bouton <b>Prendre une photo</b> : l'appareil photo s'ouvre, photographiez le code-barres, il est lu automatiquement.</p>
        <p class="small">Pour la caméra en direct : sur le PC, mettez HTTPS=YES dans backend/.env (ou lancez « npm run dev:phone »), puis générez un nouveau QR code.</p>
      </div>
      <div class="scanBtns">
        <label class="btn big" :class="secure ? 'secondary' : 'primary'"><AppIcon name="upload" :size="17" />Prendre une photo du code-barres
          <input type="file" accept="image/*" capture="environment" style="display:none" @change="scanPhoto"></label>
        <template v-if="secure">
          <button v-if="!running" class="btn primary big" @click="startCamera"><AppIcon name="play" :size="17" />Démarrer la caméra</button>
          <button v-else class="btn secondary big" @click="stopCamera"><AppIcon name="pause" :size="17" />Arrêter la caméra</button>
        </template>
      </div>
      <div v-if="camHint" class="warnBox" style="margin-top:10px"><b>Caméra bloquée</b><p v-for="(l, i) in camHint.split('\n')" :key="i">{{ l }}</p></div>

      <form class="manual" @submit.prevent="sendManual">
        <input v-model="manual" inputmode="numeric" placeholder="Ou saisir le code-barres" autocomplete="off">
        <button class="btn primary" type="submit"><AppIcon name="check" :size="16" /></button>
      </form>

      <h4 class="histTitle">Scans envoyés ({{ okCount }})</h4>
      <div v-if="!history.length" class="fHint" style="text-align:center">Aucun scan pour le moment.</div>
      <div v-for="(h, i) in history" :key="i" class="hist" :class="h.state">
        <span class="hIc"><AppIcon :name="h.state === 'ok' ? 'check' : 'alert'" :size="15" /></span>
        <div class="hTxt"><b>{{ h.name || h.code }}</b><small>{{ LABEL[h.state] }}{{ h.name ? ' · ' + h.code : '' }}</small></div>
        <span v-if="h.price" class="hPrice">{{ money(h.price) }}</span>
      </div>
    </template>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, nextTick } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import AppIcon from '../components/AppIcon.vue';
import { api } from '../api.js';
import { money as fmtMoney } from '../utils/format.js';

const LABEL = { ok: 'Ajouté au panier', expired: 'PÉRIMÉ : refusé à la caisse', out: 'Rupture de stock', unknown: 'Code inconnu : à créer sur la caisse', error: 'Erreur d\'envoi' };
const route = useRoute();
const router = useRouter();
let token = String(route.query.t || '');
const joinCode = ref('');
const joining = ref(false);
const info = ref(null);
const error = ref('');
const running = ref(false);
const camHint = ref('');
const manual = ref('');
const history = ref([]);
const flash = ref(null);
const secure = typeof window !== 'undefined' && window.isSecureContext;
const ua = typeof navigator !== 'undefined' ? navigator.userAgent : '';
const isIOS = /iPhone|iPad|iPod/i.test(ua) || (/Macintosh/.test(ua) && 'ontouchend' in document);
// identifiant propre à ce téléphone : plusieurs téléphones peuvent être reliés à la même caisse
function deviceInfo() {
  let id = '';
  try { id = localStorage.getItem('pharmpos_device') || ''; } catch (e) { /* navigation privée */ }
  if (!id) {
    id = 'd' + Math.random().toString(36).slice(2, 10) + Date.now().toString(36);
    try { localStorage.setItem('pharmpos_device', id); } catch (e) { /* navigation privée */ }
  }
  const os = isIOS ? (/iPad/.test(ua) ? 'iPad' : 'iPhone') : /Android/i.test(ua) ? ((ua.match(/;\s*([^;)]+?)\s+Build\//) || [])[1] || 'Android') : 'Téléphone';
  const br = /SamsungBrowser/.test(ua) ? 'Samsung Internet' : /EdgA|Edg\//.test(ua) ? 'Edge' : /Firefox|FxiOS/.test(ua) ? 'Firefox' : /CriOS|Chrome/.test(ua) ? 'Chrome' : /Safari/.test(ua) ? 'Safari' : 'Navigateur';
  return { deviceId: id, label: `${os} · ${br}` };
}
const device = deviceInfo();
const okCount = computed(() => history.value.filter((h) => h.state === 'ok').length);
const money = (v) => fmtMoney(v, { CurrencySymbol: 'FCFA', CurrencyDecimals: 0 });
let reader = null;
let lib = null;
let audio = null;
let flashTimer = null;

onMounted(async () => {
  document.title = 'Scanner - Pharmacie POS';
  if (token) await hello();
});

async function hello() {
  try { info.value = await api.post('/scanner/' + token + '/hello', device); error.value = ''; } catch (e) { info.value = null; error.value = e.message; return; }
  if (secure) { await nextTick(); startCamera(true); } // ouvre la caméra directement (le navigateur demande l'autorisation)
}

/** Message d'aide selon l'erreur et le téléphone. */
function cameraHelp(e) {
  const m = String((e && (e.name || e.message)) || e);
  if (/NotAllowed|Permission|denied/i.test(m)) {
    return isIOS
      ? 'L\'accès à la caméra a été refusé.\niPhone : touchez « aA » dans la barre d\'adresse > Réglages du site web > Caméra > Autoriser, puis rechargez la page.\nOu : Réglages > Safari > Caméra > Autoriser.'
      : 'L\'accès à la caméra a été refusé.\nAndroid (Chrome) : touchez le cadenas à gauche de l\'adresse > Autorisations > Caméra > Autoriser, puis rechargez la page.';
  }
  if (/NotFound|Overconstrained|no camera/i.test(m)) return 'Aucune caméra arrière détectée sur cet appareil. Utilisez « Prendre une photo ».';
  if (/NotReadable|in use|Could not start/i.test(m)) return 'La caméra est utilisée par une autre application. Fermez-la (appareil photo, WhatsApp...) puis réessayez.';
  return 'Caméra indisponible (' + m + '). Utilisez « Prendre une photo » ou la saisie du code.';
}
async function join() {
  joining.value = true;
  try {
    const r = await api.post('/scanner/join', { code: joinCode.value });
    token = r.token;
    router.replace({ query: { t: token } }); // l'adresse contient désormais le lien direct (rechargement possible)
    await hello();
  } catch (e) { error.value = e.message; }
  joining.value = false;
}
onBeforeUnmount(() => { stopCamera(); });

/** Les boîtes de médicaments portent souvent un DataMatrix GS1 : on en extrait le GTIN (code EAN). */
function normalize(text) {
  const t = String(text || '').replace(/[\x1d\s]/g, '').replace(/^\]d2|^\]C1|^\]Q3/, '');
  const m = t.match(/^01(\d{14})/);
  if (m) return m[1].startsWith('0') ? m[1].slice(1) : m[1];
  return t;
}

function beep(ok) {
  try {
    audio = audio || new (window.AudioContext || window.webkitAudioContext)();
    const o = audio.createOscillator(); const g = audio.createGain();
    o.frequency.value = ok ? 1250 : 330; g.gain.value = 0.08;
    o.connect(g); g.connect(audio.destination); o.start(); o.stop(audio.currentTime + (ok ? 0.09 : 0.25));
  } catch (e) { /* son indisponible */ }
  if (navigator.vibrate) navigator.vibrate(ok ? 60 : [80, 60, 80]);
}

let lastCode = '';
let lastAt = 0;
async function send(raw) {
  const code = normalize(raw);
  if (!code) return;
  if (code === lastCode && Date.now() - lastAt < 2000) return; // même boîte encore dans le viseur
  lastCode = code; lastAt = Date.now();
  try {
    const r = await api.post('/scanner/' + token + '/scan', { code, deviceId: device.deviceId });
    if (r.duplicate) return;
    history.value.unshift({ code, state: r.state, name: r.name, price: r.price });
    showFlash(r.state, r.state === 'ok' ? '✓ ' + r.name : LABEL[r.state]);
    beep(r.state === 'ok');
  } catch (e) {
    history.value.unshift({ code, state: 'error', name: '' });
    showFlash('error', e.message);
    beep(false);
    if (/expiré|inconnu|déconnecté/i.test(e.message)) { error.value = e.message; info.value = null; stopCamera(); }
  }
  history.value = history.value.slice(0, 30);
}
function showFlash(state, text) {
  flash.value = { state, text };
  clearTimeout(flashTimer);
  flashTimer = setTimeout(() => { flash.value = null; }, 1600);
}

async function loadLib() {
  if (!lib) lib = await import('html5-qrcode');
  const F = lib.Html5QrcodeSupportedFormats;
  return new lib.Html5Qrcode('reader', {
    verbose: false,
    formatsToSupport: [F.EAN_13, F.EAN_8, F.UPC_A, F.UPC_E, F.CODE_128, F.CODE_39, F.ITF, F.DATA_MATRIX, F.QR_CODE],
    experimentalFeatures: { useBarCodeDetectorIfSupported: true }
  });
}

async function startCamera(auto) {
  camHint.value = '';
  if (auto !== true) beep(true); // débloque le son sur iPhone (doit partir d'un geste de l'utilisateur)
  if (!secure) return;
  try {
    reader = reader || await loadLib();
    await reader.start({ facingMode: 'environment' },
      { fps: 12, qrbox: (w, h) => ({ width: Math.floor(Math.min(w * 0.88, 340)), height: Math.floor(Math.min(h * 0.55, 190)) }), aspectRatio: 1.333 },
      (text) => send(text), () => {});
    running.value = true;
  } catch (e) {
    running.value = false;
    // au démarrage automatique, un refus silencieux d'iOS (geste requis) n'est pas une erreur : le bouton reste là
    if (auto === true && !/NotAllowed|Permission|denied/i.test(String((e && (e.name || e.message)) || e))) return;
    camHint.value = cameraHelp(e);
  }
}
async function stopCamera() {
  if (reader && running.value) { try { await reader.stop(); } catch (e) { /* déjà arrêtée */ } }
  running.value = false;
}
async function scanPhoto(e) {
  const f = e.target.files[0];
  e.target.value = '';
  if (!f) return;
  try {
    if (running.value) await stopCamera();
    reader = reader || await loadLib();
    const text = await reader.scanFile(f, false);
    lastCode = ''; // une photo est toujours volontaire
    await send(text);
  } catch (err) {
    showFlash('error', 'Aucun code-barres lisible sur la photo. Rapprochez-vous et évitez les reflets.');
    beep(false);
  }
}
async function sendManual() {
  if (!manual.value.trim()) return;
  lastCode = '';
  await send(manual.value);
  manual.value = '';
}
</script>

<style scoped>
.scanPage { max-width: 520px; margin: 0 auto; min-height: 100vh; padding: 0 14px calc(24px + env(safe-area-inset-bottom)); }
.scanHead { position: sticky; top: 0; z-index: 2; display: flex; align-items: center; justify-content: space-between; gap: 10px; margin: 0 -14px 14px; padding: calc(12px + env(safe-area-inset-top)) 16px 12px; background: var(--head-bg); color: var(--head-ink); }
.scanTitle { font-family: 'Sora', sans-serif; font-weight: 700; font-size: 16px; }
.scanSub { font-size: 12px; opacity: .85; }
.scanDot { width: 12px; height: 12px; border-radius: 50%; background: #ccc; flex: none; }
.scanDot.ok { background: var(--lime); box-shadow: 0 0 0 4px rgba(250, 213, 100, .3); }
.joinBox { display: flex; flex-direction: column; align-items: center; gap: 10px; text-align: center; background: var(--card); border: 1px solid var(--line); border-radius: 16px; padding: 22px 18px; color: var(--muted); }
.joinBox h3 { font-family: 'Sora', sans-serif; color: var(--ink); font-size: 18px; }
.joinBox p { line-height: 1.55; font-size: 14px; }
.codeInput { text-align: center; font-family: 'Sora', sans-serif; font-size: 30px !important; font-weight: 800; letter-spacing: 6px; max-width: 240px; min-height: 60px; }
.joinBox .btn { width: 100%; min-height: 50px; }
.warnBox { background: var(--warn-bg); color: var(--warn-ink); border-radius: 12px; padding: 12px 14px; margin-bottom: 12px; line-height: 1.5; font-size: 13.5px; }
.warnBox p { margin-top: 4px; }
.warnBox .small { font-size: 12px; opacity: .9; }
.scanErr { display: flex; gap: 8px; align-items: flex-start; background: var(--bad-bg); color: var(--bad-ink); border-radius: 12px; padding: 12px 14px; margin-bottom: 14px; line-height: 1.5; }
.readerWrap { position: relative; border-radius: 16px; overflow: hidden; background: #0C1A20; min-height: 240px; margin-bottom: 12px; }
#reader { width: 100%; }
#reader :deep(video) { width: 100% !important; display: block; }
.readerIdle { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; color: #DCE7E4; text-align: center; padding: 20px; line-height: 1.5; }
.readerWrap.on .readerIdle { display: none; }
.flash { position: absolute; left: 10px; right: 10px; bottom: 10px; padding: 11px 13px; border-radius: 11px; font-weight: 700; font-size: 14px; background: var(--ok-bg); color: var(--ok-ink); box-shadow: var(--shadow); }
.flash.expired, .flash.error, .flash.unknown { background: var(--bad-bg); color: var(--bad-ink); }
.flash.out { background: var(--warn-bg); color: var(--warn-ink); }
.scanBtns { display: grid; gap: 9px; }
.scanBtns .btn { min-height: 50px; }
.manual { display: flex; gap: 8px; margin: 14px 0 6px; }
.manual input { font-size: 16px; min-height: 48px; }
.manual .btn { min-width: 52px; }
.histTitle { margin: 18px 0 8px; font-size: 14px; }
.hist { display: flex; align-items: center; gap: 10px; padding: 10px 12px; border-radius: 12px; background: var(--card); border: 1px solid var(--line); margin-bottom: 7px; }
.hIc { width: 28px; height: 28px; border-radius: 50%; display: flex; align-items: center; justify-content: center; flex: none; background: var(--ok-bg); color: var(--ok-ink); }
.hist.expired .hIc, .hist.unknown .hIc, .hist.error .hIc { background: var(--bad-bg); color: var(--bad-ink); }
.hist.out .hIc { background: var(--warn-bg); color: var(--warn-ink); }
.hTxt { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.hTxt b { font-size: 13.5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hTxt small { color: var(--muted); font-size: 11.5px; }
.hPrice { font-weight: 800; color: var(--price); white-space: nowrap; font-size: 13px; }
</style>
