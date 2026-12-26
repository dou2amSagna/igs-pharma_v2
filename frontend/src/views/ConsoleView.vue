<template>
  <div class="cx">
    <!-- connexion -->
    <div v-if="!dev" class="cxLogin">
      <form class="cxLoginCard" @submit.prevent="login">
        <h1><AppIcon name="shield" :size="20" />Console développeurs</h1>
        <p class="cxMuted">Accès réservé à l'équipe {{ brand }}. Les pharmacies se connectent sur la page habituelle.</p>
        <div v-if="err" class="cxAlert bad">{{ err }}</div>
        <template v-if="!needCode">
          <div class="field"><label>Adresse e-mail</label><input v-model="lf.email" type="email" autocomplete="username" required></div>
          <div class="field"><label>Mot de passe</label><input v-model="lf.password" type="password" autocomplete="current-password" required></div>
        </template>
        <div v-else class="field"><label for="cxCode">Code à 6 chiffres de votre application Authenticator</label><input id="cxCode" v-model="lf.code" inputmode="numeric" maxlength="6" autocomplete="one-time-code" required autofocus>
          <p class="cxMuted" style="margin-top:6px">Pas d'application ou téléphone changé ? Tapez un des <b>4 codes par défaut</b> (un administrateur les trouve dans la console, onglet Équipe IGS) : le QR code vous sera ensuite proposé pour enrôler votre téléphone.</p></div>
        <button class="cxBtn primary full" :disabled="busy">{{ busy ? 'Connexion…' : needCode ? 'Valider' : 'Se connecter' }}</button>
        <button v-if="needCode" type="button" class="cxLink" @click="needCode = false; lf.code = ''">Retour</button>
      </form>
    </div>

    <!-- mot de passe provisoire -->
    <div v-else-if="dev.mustChange" class="cxLogin">
      <form class="cxLoginCard" @submit.prevent="changePw">
        <h1><AppIcon name="lock" :size="20" />Nouveau mot de passe</h1>
        <p class="cxMuted">Votre mot de passe provisoire doit être remplacé avant d'utiliser la console.</p>
        <div v-if="err" class="cxAlert bad">{{ err }}</div>
        <div class="field"><label>Mot de passe actuel</label><input v-model="pw.old" type="password" required></div>
        <div class="field"><label>Nouveau mot de passe (10 caractères minimum)</label><input v-model="pw.n1" type="password" minlength="10" required></div>
        <div class="field"><label>Confirmer</label><input v-model="pw.n2" type="password" required></div>
        <button class="cxBtn primary full">Enregistrer</button>
      </form>
    </div>

    <!-- première connexion (ou connexion avec un code par défaut) : QR code pour enrôler l'application Authenticator -->
    <div v-else-if="dev.totpSetupRequired || propose" class="cxLogin">
      <div class="cxLoginCard">
        <h1><AppIcon name="shield" :size="20" />{{ dev.totp ? 'Enrôler votre téléphone' : 'Votre application Authenticator' }}</h1>
        <p class="cxMuted">{{ dev.totp ? 'Vous êtes entré avec un code par défaut. Enrôlez votre téléphone actuel : il remplacera l\'ancien appareil.'
          : dev.totpSetupRequired ? 'Première connexion : enrôlez votre téléphone. Le code de l\'application vous sera demandé aux prochaines connexions.'
            : 'Protégez votre compte : le code de l\'application vous sera demandé aux prochaines connexions.' }}</p>
        <div v-if="err" class="cxAlert bad" role="alert">{{ err }}</div>
        <CTotpEnroll :need-password="dev.totp" :password="enrollPw" @done="enrolled" />
        <template v-if="dev.totpSetupRequired">
          <button v-if="!byCode" type="button" class="cxLink" @click="byCode = true">Continuer avec un code par défaut</button>
          <form v-else class="cxByCode" @submit.prevent="useDefault">
            <div class="field"><label for="cxDefCode">Code par défaut (donné par un administrateur)</label><input id="cxDefCode" v-model="defCode" inputmode="numeric" maxlength="6" required></div>
            <button class="cxBtn full" :disabled="busy">Continuer sans enrôler</button>
          </form>
        </template>
        <button v-else type="button" class="cxLink" @click="endEnroll(); refreshBadges()">Plus tard</button>
        <button type="button" class="cxLink" @click="logout">Se déconnecter</button>
      </div>
    </div>

    <template v-else>
      <header class="cxHead">
        <div class="cxBrand"><AppIcon name="shield" :size="17" />{{ brand }} · Console développeurs</div>
        <nav class="cxNav">
          <button v-for="t in TABS" :key="t.k" :class="{ on: tab === t.k }" @click="go(t.k)"><AppIcon :name="t.i" :size="15" />{{ t.l }}<span v-if="badge(t.k)" class="cxBadge">{{ badge(t.k) }}</span></button>
        </nav>
        <div class="cxWho">{{ dev.name }}<button title="Se déconnecter" @click="logout"><AppIcon name="out" :size="15" /></button></div>
      </header>
      <main class="cxMain">
        <CPharmacies v-if="tab === 'pharmacies'" :key="'ph' + nonce" :open="openCode" @changed="refreshBadges" />
        <CCommercial v-else-if="tab === 'commercial'" :me="dev" />
        <CProfiles v-else-if="tab === 'profils'" :me="dev" />
        <CStats v-else-if="tab === 'stats'" />
        <CMail v-else-if="tab === 'mail'" />
        <CWhatsApp v-else-if="tab === 'whatsapp'" />
        <CAi v-else-if="tab === 'ai'" />
        <CFinances v-else-if="tab === 'finances'" />
        <CSupport v-else-if="tab === 'support'" @changed="refreshBadges" @open="openPharmacy" />
        <CSupervision v-else-if="tab === 'supervision'" @changed="refreshBadges" @open="openPharmacy" />
        <CAnnonces v-else-if="tab === 'annonces'" />
        <CConditions v-else-if="tab === 'conditions'" />
        <CCatalogue v-else-if="tab === 'catalogue'" />
        <CDico v-else-if="tab === 'dico'" :me="dev" />
        <CDevs v-else-if="tab === 'devs'" :me="dev" @me="dev = { ...dev, ...$event }" />
        <CJournal v-else-if="tab === 'journal'" />
        <CSettings v-else-if="tab === 'settings'" @brand="brand = $event" />
      </main>
    </template>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import { capi, consoleToken, onConsoleExpired } from '../utils/consoleApi.js';
import CPharmacies from './console/CPharmacies.vue';
import CStats from './console/CStats.vue';
import CProfiles from './console/CProfiles.vue';
import CMail from './console/CMail.vue';
import CWhatsApp from './console/CWhatsApp.vue';
import CAi from './console/CAi.vue';
import CFinances from './console/CFinances.vue';
import CSupport from './console/CSupport.vue';
import CSupervision from './console/CSupervision.vue';
import CAnnonces from './console/CAnnonces.vue';
import CConditions from './console/CConditions.vue';
import CCatalogue from './console/CCatalogue.vue';
import CTotpEnroll from './console/CTotpEnroll.vue';
import CDevs from './console/CDevs.vue';
import CJournal from './console/CJournal.vue';
import CDico from './console/CDico.vue';
import CCommercial from './console/CCommercial.vue';
import CSettings from './console/CSettings.vue';

const TABS = [
  { k: 'pharmacies', l: 'Pharmacies', i: 'store' }, { k: 'commercial', l: 'Commercial', i: 'brief' }, { k: 'profils', l: 'Profils types', i: 'shield' }, { k: 'catalogue', l: 'Catalogue', i: 'layers' },
  { k: 'dico', l: 'IGS Dico', i: 'book' }, { k: 'stats', l: 'Statistiques', i: 'chart' }, { k: 'mail', l: 'Messagerie', i: 'mail' }, { k: 'whatsapp', l: 'WhatsApp', i: 'whatsapp' }, { k: 'ai', l: 'Assistant IA', i: 'sparkle' },
  { k: 'devs', l: 'Équipe IGS', i: 'users' }, { k: 'journal', l: 'Journal', i: 'list' }
];
const dev = ref(null), err = ref(''), busy = ref(false), needCode = ref(false), brand = ref('IGS Pharma');
const lf = ref({ email: '', password: '', code: '' }), pw = ref({ old: '', n1: '', n2: '' });
const savedTab = sessionStorage.getItem('igs-console-tab');
const tab = ref(TABS.some((t) => t.k === savedTab) ? savedTab : 'pharmacies'), badges = ref({}), openCode = ref(''), nonce = ref(0);
// pastille d'un onglet : abonnements échus (Pharmacies), conflits de synchronisation (Supervision), demandes (Support)
const badge = (k) => (['pharmacies', 'supervision', 'support'].includes(k) ? badges.value[k] : 0) || 0;

async function login() {
  busy.value = true; err.value = '';
  try {
    const r = await capi.post('/login', lf.value);
    if (r.needCode) { needCode.value = true; return; }
    consoleToken.set(r.token); dev.value = r.dev;
    // pas encore enrôlé, ou connecté avec un code par défaut : on propose tout de suite le QR code
    enrollPw.value = r.dev.totp ? lf.value.password : ''; propose.value = !r.dev.totpSetupRequired && (!r.dev.totp || r.dev.defaultCode);
    lf.value = { email: lf.value.email, password: '', code: '' }; needCode.value = false;
    refreshBadges();
  } catch (e) { err.value = e.message; } finally { busy.value = false; }
}
async function changePw() {
  err.value = '';
  if (pw.value.n1 !== pw.value.n2) { err.value = 'Les deux mots de passe ne correspondent pas.'; return; }
  try { await capi.post('/password', { oldPassword: pw.value.old, newPassword: pw.value.n1 }); dev.value = { ...dev.value, mustChange: false }; pw.value = { old: '', n1: '', n2: '' }; refreshBadges(); } catch (e) { err.value = e.message; }
}
/** Enrôlement proposé (facultatif), mot de passe tapé à la connexion (changement d'appareil), code par défaut. */
const propose = ref(false), enrollPw = ref(''), byCode = ref(false), defCode = ref('');
function endEnroll() { propose.value = false; enrollPw.value = ''; byCode.value = false; defCode.value = ''; err.value = ''; }
async function enrolled(r) {
  if (!r.renewed) { await logout(); err.value = 'Téléphone enrôlé : reconnectez-vous avec le code de l\'application.'; return; }
  endEnroll();
  dev.value = { ...dev.value, totp: true, totpSetupRequired: false };
  refreshBadges();
}
async function useDefault() {
  busy.value = true; err.value = '';
  try {
    const r = await capi.post('/totp/default-code', { code: defCode.value.trim() });
    if (!r.renewed) { await logout(); err.value = 'Session expirée : reconnectez-vous.'; return; }
    endEnroll(); dev.value = { ...dev.value, totpSetupRequired: false }; refreshBadges();
  } catch (e) { err.value = e.message; } finally { busy.value = false; }
}
async function logout() { try { await capi.post('/logout'); } catch (e) { /* déjà expirée */ } consoleToken.set(''); dev.value = null; endEnroll(); }
function go(k) { tab.value = k; openCode.value = ''; nonce.value++; sessionStorage.setItem('igs-console-tab', k); refreshBadges(); }
function openPharmacy(code) { tab.value = 'pharmacies'; openCode.value = code; nonce.value++; }
async function refreshBadges() { try { const r = await capi.get('/me'); badges.value = r.badges || {}; brand.value = r.brand || brand.value; dev.value = { ...dev.value, ...r.dev }; } catch (e) { /* expirée : gérée par onConsoleExpired */ } }
onConsoleExpired(() => { dev.value = null; endEnroll(); err.value = 'Session expirée (inactivité). Reconnectez-vous.'; });
let timer = null;
onMounted(async () => {
  document.title = 'Console développeurs';
  timer = setInterval(() => { if (dev.value && !dev.value.mustChange) refreshBadges(); }, 120000);
  if (!consoleToken.get()) return;
  try { const r = await capi.get('/me'); dev.value = r.dev; badges.value = r.badges || {}; brand.value = r.brand || brand.value; } catch (e) { dev.value = null; }
});
onBeforeUnmount(() => clearInterval(timer));
</script>

<style>
/* styles communs de la console (partagés par les sections) */
.cx { --cx-dark: #0e2a30; --cx-teal: #0f766e; --cx-teal2: #11897f; --cx-bg: #f2f6f7; min-height: 100vh; background: var(--cx-bg); color: #18292e; font-size: 13.5px; }
.cxLogin { min-height: 100vh; display: grid; place-items: center; background: var(--cx-dark); padding: 20px; }
.cxLoginCard { width: min(380px, 100%); background: #fff; border-radius: 12px; padding: 22px; display: grid; gap: 12px; box-shadow: 0 20px 50px rgba(0,0,0,.35); }
.cxLoginCard h1 { font-size: 19px; margin: 0; display: flex; gap: 8px; align-items: center; }
.cxByCode { display: grid; gap: 8px; }
.cxMuted { color: #6b7c82; font-size: 12.5px; margin: 0; }
.cxHead { background: var(--cx-dark); color: #dfe9eb; padding: 10px 22px 8px; display: flex; flex-wrap: wrap; align-items: center; gap: 8px 18px; position: sticky; top: 0; z-index: 30; }
.cxBrand { color: #45d39b; font-weight: 800; display: flex; gap: 7px; align-items: center; width: 100%; }
.cxNav { display: flex; gap: 2px; flex-wrap: wrap; flex: 1; }
.cxNav button { display: flex; align-items: center; gap: 6px; background: none; border: 0; color: #d4e1e4; padding: 6px 10px; border-radius: 8px; cursor: pointer; font-size: 12.5px; font-weight: 600; }
.cxNav button:hover { background: rgba(255,255,255,.07); } .cxNav button.on { background: rgba(255,255,255,.13); color: #fff; }
.cxBadge { background: #e5484d; color: #fff; border-radius: 99px; font-size: 10.5px; font-weight: 800; padding: 1px 6px; }
.cxWho { display: flex; align-items: center; gap: 8px; font-size: 12.5px; } .cxWho button { background: none; border: 0; color: inherit; cursor: pointer; padding: 4px; }
.cxMain { max-width: 1060px; margin: 0 auto; padding: 22px 20px 50px; }
.cxPage h1 { font-size: 22px; margin: 0; }
.cxTop { display: flex; align-items: center; gap: 12px; margin-bottom: 6px; flex-wrap: wrap; } .cxTop h1 { flex: 1; }
.cxSub { color: #6b7c82; font-size: 12.5px; margin: 0 0 14px; }
.cxCard { background: #fff; border: 1px solid #e3eaec; border-radius: 12px; padding: 16px 18px; margin-bottom: 14px; }
.cxCard > h2, .cxCard > .cxCardHead h2 { font-size: 15.5px; margin: 0 0 10px; }
.cxCardHead { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; } .cxCardHead h2 { flex: 1; margin: 0 !important; }
.cxKpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 12px; margin-bottom: 14px; }
.cxKpi { background: #fff; border: 1px solid #e3eaec; border-radius: 12px; padding: 13px 16px; display: grid; gap: 3px; }
.cxKpi small { color: #6b7c82; font-size: 12px; display: flex; gap: 5px; align-items: center; } .cxKpi b { font-size: 22px; } .cxKpi span { color: #6b7c82; font-size: 11.5px; }
.cxKpi.bad { border-color: #f1b8bb; background: #fff5f5; } .cxKpi.bad b { color: #b4232a; } .cxKpi.warn { border-color: #f0d08c; background: #fffaf0; }
.cxTabs { display: flex; gap: 6px; flex-wrap: wrap; margin: 4px 0 14px; }
.cxTabs button { border: 1px solid #dfe7e9; background: #fff; border-radius: 9px; padding: 8px 16px; font-weight: 700; font-size: 12.5px; cursor: pointer; color: inherit; }
.cxTabs button.on { background: var(--cx-teal); border-color: var(--cx-teal); color: #fff; }
.cxBtn { display: inline-flex; align-items: center; gap: 6px; border: 1px solid #d5dfe2; background: #fff; border-radius: 9px; padding: 8px 14px; font-weight: 700; font-size: 12.5px; cursor: pointer; color: inherit; white-space: nowrap; }
.cxBtn.primary { background: var(--cx-teal); border-color: var(--cx-teal); color: #fff; } .cxBtn.primary:hover { background: var(--cx-teal2); }
.cxBtn.danger { color: #b4232a; border-color: #f1b8bb; } .cxBtn.sm { padding: 5px 10px; font-size: 12px; } .cxBtn.full { width: 100%; justify-content: center; }
.cxBtn:disabled { opacity: .5; cursor: default; }
.cxLink { background: none; border: 0; color: var(--cx-teal); font-weight: 700; cursor: pointer; padding: 2px 4px; font-size: 12.5px; } .cxLink.bad { color: #b4232a; }
.cxFilters { display: flex; gap: 10px; flex-wrap: wrap; margin-bottom: 12px; align-items: center; } .cxFilters > input[type=search], .cxFilters > .cxSearch { flex: 1; min-width: 220px; }
.cxFilters select, .cxFilters input { width: auto; }
.cxTable { width: 100%; border-collapse: collapse; font-size: 12.8px; }
.cxTable th { text-align: left; font-size: 10.5px; text-transform: uppercase; letter-spacing: .03em; color: #7a8b90; background: #f4f7f8; padding: 9px 10px; font-weight: 700; }
.cxTable td { padding: 10px; border-bottom: 1px solid #eef2f3; vertical-align: top; } .cxTable small { display: block; color: #7a8b90; font-size: 11.5px; } .cxTable .r { text-align: right; }
.cxTable tr.click { cursor: pointer; } .cxTable tr.click:hover td { background: #f7fafa; }
.cxScroll { overflow-x: auto; }
.cxPill { display: inline-block; font-size: 11px; font-weight: 700; border-radius: 99px; padding: 2px 9px; background: #e9eef0; color: #4b5d62; white-space: nowrap; }
.cxPill.ok { background: #dff3ea; color: #1b6b47; } .cxPill.warn { background: #fdf0d9; color: #8a5a00; } .cxPill.bad { background: #fde4e5; color: #a1242b; } .cxPill.info { background: #e3eefb; color: #1b4f8a; } .cxPill.demo { background: #f0e6fb; color: #6b3aa0; }
.cxAlert { border-radius: 10px; padding: 9px 13px; font-size: 12.8px; margin-bottom: 12px; display: flex; gap: 8px; align-items: center; background: #eef4f5; }
.cxAlert.bad { background: #fde8e9; color: #8f1d24; border: 1px solid #f4c1c4; } .cxAlert.warn { background: #fdf3df; color: #6e4a00; border: 1px solid #f0d699; } .cxAlert.ok { background: #e3f4ec; color: #1b5e3f; }
.cxGrid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; } @media (max-width: 860px) { .cxGrid2 { grid-template-columns: 1fr; } }
.cxForm { display: grid; grid-template-columns: 1fr 1fr; gap: 10px 16px; } .cxForm .full { grid-column: 1 / -1; } @media (max-width: 700px) { .cxForm { grid-template-columns: 1fr; } }
.cx .field label { font-size: 11.5px; font-weight: 700; color: #3f5257; }
.cx .field input, .cx .field select, .cx .field textarea { background: #f6f9fa; }
.cxEmpty { text-align: center; color: #7a8b90; padding: 26px 10px; font-size: 12.5px; }
.cxMono { font-family: ui-monospace, Menlo, Consolas, monospace; font-size: 11.5px; }
.cxBack { margin-bottom: 12px; }
.cxSpark { display: inline-flex; gap: 2px; align-items: flex-end; height: 18px; } .cxSpark i { width: 5px; border-radius: 1px; background: #d7e2e4; } .cxSpark i.on { background: #11a37f; }
.cxRowBtns { display: flex; gap: 6px; flex-wrap: wrap; justify-content: flex-end; }
.cxModalBack { position: fixed; inset: 0; background: rgba(8,24,28,.5); display: grid; place-items: center; z-index: 80; padding: 20px; }
.cxModal { background: #fff; border-radius: 14px; width: min(720px, 100%); max-height: 90vh; overflow: auto; padding: 18px 20px; }
.cxModal h2 { margin: 0 0 12px; font-size: 17px; } .cxModalFoot { display: flex; justify-content: flex-end; gap: 8px; margin-top: 14px; }
.cxChk { display: flex; gap: 7px; align-items: center; font-size: 12.8px; cursor: pointer; }
</style>
