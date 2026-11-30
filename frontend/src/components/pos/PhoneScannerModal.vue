<template>
  <AppModal title="Scanner avec un téléphone" icon="pos" @close="$emit('close')">
    <!-- Téléphones déjà reliés -->
    <div v-if="sc.phones.length" class="phones">
      <div class="phTitle">Téléphones connectés ({{ sc.phones.length }})</div>
      <div v-for="(ph, i) in sc.phones" :key="ph.id" class="phRow">
        <span class="phNum">{{ i + 1 }}</span>
        <div class="phTxt"><b>{{ ph.label }}</b><small>{{ ph.scans }} scan{{ ph.scans > 1 ? 's' : '' }} · actif {{ ago(ph.lastSeen) }}</small></div>
        <button class="btn ghost sm" @click="removePhone(ph)"><AppIcon name="x" :size="13" />Déconnecter</button>
      </div>
    </div>
    <div class="addTitle">{{ sc.phones.length ? 'Connecter un autre téléphone' : 'Connecter un téléphone' }}</div>
    <p v-if="sc.phones.length" class="fHint" style="margin:-4px 0 10px">Scannez ce même QR code avec chaque téléphone supplémentaire : les téléphones déjà reliés restent connectés.</p>

    <div class="tabs" role="tablist">
      <button role="tab" :aria-selected="tab === 'qr'" :class="{ on: tab === 'qr' }" @click="tab = 'qr'"><AppIcon name="pos" :size="15" />QR code</button>
      <button role="tab" :aria-selected="tab === 'link'" :class="{ on: tab === 'link' }" @click="tab = 'link'"><AppIcon name="transfer" :size="15" />Lien ou code</button>
    </div>

    <div v-if="!sc.qr" class="skel" style="height:300px"></div>
    <template v-else>
      <!-- 1. QR code -->
      <div v-if="tab === 'qr'" class="pair">
        <div class="qrBox"><img :src="sc.qr" alt="QR code d'appairage" width="220" height="220"></div>
        <ol class="steps">
          <li>Ouvrez l'appareil photo du téléphone (ou Google Lens / l'appli de lecture QR).</li>
          <li>Visez ce QR code et touchez le lien proposé.</li>
          <li>Sur le téléphone, touchez « Démarrer la caméra » et visez le code-barres des boîtes.</li>
        </ol>
      </div>

      <!-- 2. Lien ou code à 6 chiffres -->
      <div v-else class="pair">
        <div class="codeBox">
          <div class="fHint" style="margin:0">Sur le téléphone, ouvrez cette adresse :</div>
          <div class="addr">{{ shortBase }}</div>
          <div class="fHint" style="margin:6px 0 0">puis saisissez le code :</div>
          <div class="bigCode" aria-label="Code d'appairage">{{ sc.code.slice(0, 3) }} {{ sc.code.slice(3) }}</div>
          <div v-if="minutesLeft > 0" class="fHint" style="margin:0">Code valable {{ minutesLeft }} min · utilisable par plusieurs téléphones</div>
          <button v-else class="btn primary sm" style="margin-top:6px" @click="newCode"><AppIcon name="refresh" :size="13" />Nouveau code à 6 chiffres</button>
        </div>
        <div class="fHint" style="margin:4px 0 6px;font-weight:700;color:var(--ink)">Ou envoyez le lien direct au téléphone (aucun code à saisir) :</div>
        <div class="linkRow">
          <input :value="sc.url" readonly @focus="$event.target.select()">
          <button class="btn secondary" @click="copy"><AppIcon :name="copied ? 'check' : 'bill'" :size="15" />{{ copied ? 'Copié' : 'Copier' }}</button>
        </div>
        <div class="shareRow">
          <a class="btn secondary" :href="waHref" target="_blank" rel="noopener"><AppIcon name="whatsapp" :size="15" />WhatsApp</a>
          <a class="btn secondary" :href="smsHref"><AppIcon name="mail" :size="15" />SMS</a>
          <a class="btn secondary" :href="mailHref"><AppIcon name="mail" :size="15" />E-mail</a>
          <button v-if="canShare" class="btn secondary" @click="share"><AppIcon name="upload" :size="15" />Partager</button>
        </div>
      </div>

      <div class="pairState" :class="{ ok: sc.phoneConnected }"><span class="dot"></span>{{ sc.phoneConnected ? sc.phones.length + ' téléphone' + (sc.phones.length > 1 ? 's' : '') + ' connecté' + (sc.phones.length > 1 ? 's' : '') + ' · en attente d\'un autre...' : 'En attente du téléphone...' }}</div>
      <details class="compat">
        <summary>Téléphones compatibles</summary>
        <ul>
          <li><b>Android</b> 8 ou plus récent : Chrome, Edge, Samsung Internet ou Firefox.</li>
          <li><b>iPhone / iPad</b> iOS 15 ou plus récent : Safari (ou Chrome). Autorisez l'accès à la caméra quand Safari le demande.</li>
          <li>Le téléphone doit être sur le <b>même Wi-Fi</b> que ce poste (sauf si l'application est en ligne).</li>
          <li v-if="isHttp">Connexion <b>http</b> : la caméra en direct peut être bloquée (surtout sur iPhone). La page propose alors « Photo du code-barres », qui fonctionne sur tous les téléphones.</li>
        </ul>
      </details>
    </template>

    <template #footer>
      <button v-if="sc.active" class="btn danger" style="margin-right:auto" @click="disconnect"><AppIcon name="x" :size="14" />Tout déconnecter</button>
      <button class="btn secondary" title="Nouveau QR code, lien et code : tous les téléphones sont déconnectés" @click="reset"><AppIcon name="refresh" :size="14" />Nouveau QR</button>
      <button class="btn primary" @click="$emit('close')">{{ sc.phoneConnected ? 'Continuer la vente' : 'Fermer' }}</button>
    </template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { useScanner } from '../../stores/scanner.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';

const emit = defineEmits(['close']);
const sc = useScanner();
const session = useSession();
const ui = useUi();
const tab = ref('qr');
const copied = ref(false);
const now = ref(Date.now());
const timer = setInterval(() => { now.value = Date.now(); }, 10000);
onBeforeUnmount(() => clearInterval(timer));

const isHttp = computed(() => sc.url.startsWith('http://'));
const shortBase = computed(() => sc.base.replace(/^https?:\/\//, ''));
const minutesLeft = computed(() => Math.max(0, Math.round((sc.codeExpiresAt - now.value) / 60000)));
const message = computed(() => `Scanner pour la caisse de ${session.settings.BusinessName || 'la pharmacie'} : ouvrez ce lien sur le téléphone ${sc.url}`);
const waHref = computed(() => 'https://wa.me/?text=' + encodeURIComponent(message.value));
// iPhone attend « sms:&body= », Android « sms:?body= » : la forme « sms:?&body= » est comprise par les deux
const smsHref = computed(() => 'sms:?&body=' + encodeURIComponent(message.value));
const mailHref = computed(() => 'mailto:?subject=' + encodeURIComponent('Lien scanner caisse') + '&body=' + encodeURIComponent(message.value));
const canShare = typeof navigator !== 'undefined' && !!navigator.share;

// on garde l'appairage existant : rouvrir la fenêtre ne doit pas déconnecter les téléphones
onMounted(() => { if (!sc.active) regen(); });
async function regen() { await ui.run('Création du QR code...', () => sc.pair()); now.value = Date.now(); }
async function newCode() { await ui.run('Nouveau code...', () => sc.refreshCode()); now.value = Date.now(); }
async function reset() {
  if (sc.phones.length && !(await ui.confirm('Nouveau QR code', `Les ${sc.phones.length} téléphone(s) connecté(s) seront déconnectés et devront scanner le nouveau QR code.`, 'Générer'))) return;
  await regen();
}
async function removePhone(ph) {
  const ok = await ui.run('Déconnexion...', async () => { await sc.removePhone(ph.id); return true; });
  if (ok) ui.toast(ph.label + ' déconnecté.');
}
async function disconnect() {
  if (sc.phones.length > 1 && !(await ui.confirm('Tout déconnecter', `Déconnecter les ${sc.phones.length} téléphones ?`, 'Déconnecter', true))) return;
  sc.stop(); ui.toast('Téléphones déconnectés.'); emit('close');
}
function ago(t) {
  const sec = Math.max(0, Math.round((now.value - t) / 1000));
  return sec < 60 ? 'à l\'instant' : sec < 3600 ? 'il y a ' + Math.round(sec / 60) + ' min' : 'il y a ' + Math.round(sec / 3600) + ' h';
}

async function copy() {
  try { await navigator.clipboard.writeText(sc.url); }
  catch (e) { // navigateur ancien ou page non sécurisée : copie manuelle
    const i = document.createElement('textarea'); i.value = sc.url; document.body.appendChild(i); i.select();
    try { document.execCommand('copy'); } catch (err) { /* ignoré */ }
    i.remove();
  }
  copied.value = true;
  setTimeout(() => { copied.value = false; }, 2000);
}
async function share() {
  try { await navigator.share({ title: 'Scanner caisse', text: message.value, url: sc.url }); } catch (e) { /* partage annulé */ }
}
</script>

<style scoped>
.phones { background: var(--ok-bg); border-radius: 14px; padding: 10px 12px; margin-bottom: 14px; }
.phTitle { font-weight: 800; font-size: 13px; color: var(--ok-ink); margin-bottom: 6px; }
.phRow { display: flex; align-items: center; gap: 10px; padding: 7px 0; border-top: 1px solid rgba(0, 0, 0, .06); }
.phRow:first-of-type { border-top: none; }
.phNum { width: 26px; height: 26px; border-radius: 50%; background: var(--card); color: var(--price); font-weight: 800; display: flex; align-items: center; justify-content: center; flex: none; font-size: 13px; }
.phTxt { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.phTxt b { font-size: 13.5px; color: var(--ink); }
.phTxt small { font-size: 11.5px; color: var(--muted); }
.addTitle { font-weight: 800; font-size: 14px; margin-bottom: 8px; }
.tabs { display: grid; grid-template-columns: 1fr 1fr; gap: 6px; background: var(--soft); padding: 4px; border-radius: 12px; margin-bottom: 14px; }
.tabs button { display: flex; align-items: center; justify-content: center; gap: 7px; border: none; background: none; border-radius: 9px; padding: 9px; font-weight: 700; font-size: 13px; color: var(--muted); min-height: 40px; }
.tabs button.on { background: var(--card); color: var(--price); box-shadow: var(--shadow-sm); }
.pair { display: grid; gap: 12px; }
.qrBox { display: flex; justify-content: center; padding: 14px; background: var(--softer); border-radius: 14px; }
.qrBox img { border-radius: 10px; background: #fff; padding: 8px; box-shadow: var(--shadow-sm); }
.steps { padding-left: 20px; line-height: 1.6; font-size: 13.5px; }
.codeBox { text-align: center; padding: 16px; background: var(--softer); border-radius: 14px; }
.addr { font-weight: 800; font-size: 17px; color: var(--price); word-break: break-all; margin-top: 4px; }
.bigCode { font-family: 'Sora', sans-serif; font-weight: 800; font-size: clamp(34px, 8vw, 46px); letter-spacing: 4px; color: var(--ink); margin: 4px 0; }
.linkRow { display: flex; gap: 8px; }
.linkRow input { font-size: 12.5px; color: var(--muted); }
.shareRow { display: flex; gap: 8px; flex-wrap: wrap; }
.shareRow .btn { flex: 1; min-width: 110px; min-height: 42px; text-decoration: none; }
.pairState { display: flex; align-items: center; justify-content: center; gap: 8px; font-weight: 700; font-size: 13px; color: var(--muted); margin-top: 14px; text-align: center; }
.pairState .dot { width: 9px; height: 9px; border-radius: 50%; background: var(--warnc); animation: pulse 1.4s infinite; flex: none; }
.pairState.ok { color: var(--ok-ink); }
.pairState.ok .dot { background: var(--okc); animation: none; }
.compat { margin-top: 12px; font-size: 12.5px; color: var(--muted); }
.compat summary { cursor: pointer; font-weight: 700; }
.compat ul { padding-left: 18px; margin-top: 6px; line-height: 1.6; }
@keyframes pulse { 50% { opacity: .3; } }
@media (prefers-reduced-motion: reduce) { .pairState .dot { animation: none; } }
</style>
