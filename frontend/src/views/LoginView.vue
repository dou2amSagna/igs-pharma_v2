<template>
  <div id="loginScreen" class="igsLogin">
    <!-- panneau de gauche : marque, message et animations (caché sur téléphone) -->
    <aside class="igsLeft" :style="pub.LoginImageURL ? { '--photo': `url('${assetUrl(pub.LoginImageURL)}')` } : {}" :class="{ withPhoto: pub.LoginImageURL }">
      <div class="rings" aria-hidden="true"><span></span><span></span><span></span></div>
      <div class="floaters" aria-hidden="true">
        <span v-for="f in floaters" :key="f.k" class="fl" :class="f.k" :style="f.st" v-html="f.svg"></span>
      </div>
      <svg class="ecg" viewBox="0 0 600 80" preserveAspectRatio="none" aria-hidden="true"><path d="M0 40 H170 L190 40 L200 22 L212 58 L226 6 L240 70 L252 40 H340 L352 32 L362 40 H600" /></svg>

      <div class="igsTop">
        <div class="brandPill"><img src="/logo-tuile.png" alt=""><span><b>IGS</b> Pharma</span></div>
        <div class="tagline"><span class="dot"></span>VOTRE OFFICINE, EN TOUTE CONFIANCE</div>
      </div>

      <div class="igsMsg">
        <h2><span class="w1">Chaque boîte à sa place.</span><span class="w2">Chaque patient bien servi.</span></h2>
        <p>Caisse, stock par péremption, tiers payant et ordonnancier réunis dans un seul outil, pensé pour le comptoir.</p>
        <ul class="feats">
          <li style="--d:.55s"><span class="fi"><AppIcon name="layers" :size="18" /></span><div><b>Péremptions maîtrisées</b><small>Le lot qui périme en premier sort en premier.</small></div></li>
          <li style="--d:.7s"><span class="fi"><AppIcon name="shield" :size="18" /></span><div><b>Tiers payant simplifié</b><small>IPM et assurances calculées dès la caisse.</small></div></li>
          <li style="--d:.85s"><span class="fi"><AppIcon name="pos" :size="18" /></span><div><b>Toujours ouvert</b><small>La caisse continue même sans réseau.</small></div></li>
        </ul>
      </div>

      <div class="igsFoot"><span class="cross" aria-hidden="true"></span>IGS Pharma · Au service de votre officine</div>
    </aside>

    <!-- panneau de droite : connexion -->
    <main class="igsRight">
      <div class="igsCard">
        <div class="mobBrand">
          <img :src="pub.LogoImageURL ? assetUrl(pub.LogoImageURL) : '/logo-tuile.png'" :class="{ appTile: !pub.LogoImageURL }" alt="IGS Pharma">
          <div><b>{{ pub.BusinessName || 'IGS Pharma' }}</b><small>Votre officine, en toute confiance</small></div>
        </div>

        <!-- Connexion hors ligne : seules les personnes qui ont préparé ce poste apparaissent -->
        <template v-if="!off.online && off.users.length && !withPassword">
          <div class="offTag"><AppIcon name="alert" :size="14" />PAS DE RÉSEAU</div>
          <h1>Connexion hors ligne</h1>
          <p class="sub">Le serveur ne répond pas, mais ce poste peut continuer à vendre : choisissez votre nom puis tapez votre code PIN. Tout sera envoyé au retour du réseau.</p>
          <div v-if="error" class="igsErr"><AppIcon name="alert" :size="16" /><span>{{ error }}</span></div>
          <div class="who">
            <button v-for="u in off.users" :key="u.id" type="button" :class="{ on: pinUser === u.id }" @click="pinUser = u.id; pin = ''">
              <span class="avatar">{{ (u.name || u.username || '?').charAt(0).toUpperCase() }}</span>{{ u.name || u.username }}
            </button>
          </div>
          <form autocomplete="off" @submit.prevent="pinSubmit">
            <div class="fld"><label>Code PIN (6 chiffres)</label>
              <div class="inp"><input v-model="pin" type="password" inputmode="numeric" maxlength="6" autocomplete="off" class="pinInput" placeholder="••••••"></div></div>
            <button type="submit" class="go" :disabled="busy || !pinUser || pin.length !== 6"><span>{{ busy ? 'Ouverture...' : 'Se connecter hors ligne' }}</span><span v-if="busy" class="spin"></span><AppIcon v-else name="chevr" :size="18" /></button>
          </form>
          <button class="btn ghost sm" style="margin-top:12px" @click="retry"><AppIcon name="refresh" :size="14" />Réessayer le réseau</button>
          <button class="btn ghost sm" style="margin-top:12px" @click="withPassword = true; error = ''"><AppIcon name="lock" :size="14" />Avec mon mot de passe</button>
          <p class="note">Seules les personnes qui ont préparé ce poste peuvent s'y connecter (Caisse hors ligne → Ce poste).</p>
        </template>

        <template v-else>
          <div class="eyebrow">BIENVENUE SUR {{ (pub.BusinessName || 'IGS Pharma').toUpperCase() }}</div>
          <h1>{{ mode === 'staff' ? 'Accédez à Mon espace' : 'Ouvrez votre comptoir' }}</h1>
          <p class="sub">{{ mode === 'staff' ? 'Pointage, planning, congés, bulletins et avances, depuis votre téléphone. Mêmes identifiants que pour l\'officine.' : 'Identifiez-vous pour reprendre la caisse là où vous l\'aviez laissée.' }}</p>
          <div class="seg" role="tablist" aria-label="Espace"><button type="button" role="tab" :aria-selected="mode === 'office'" :class="{ on: mode === 'office' }" @click="setMode('office')">Officine</button><button type="button" role="tab" :aria-selected="mode === 'staff'" :class="{ on: mode === 'staff' }" @click="setMode('staff')">Personnel</button></div>
          <div v-if="!off.online" class="igsErr warn"><AppIcon name="alert" :size="16" /><span>{{ off.logins.length ? 'Le serveur ne répond pas : connectez-vous avec votre identifiant et votre mot de passe habituels pour vendre hors ligne. Tout part au retour du réseau.' : 'Le serveur ne répond pas. Personne ne s\'est encore connecté en ligne sur ce poste : la caisse hors ligne n\'y est pas encore prête.' }}</span></div>
          <div v-if="off.pending" class="igsErr warn"><AppIcon name="upload" :size="16" /><span>{{ off.pending }} opération{{ off.pending > 1 ? 's' : '' }} de la coupure attend{{ off.pending > 1 ? 'ent' : '' }} sur ce poste : l'envoi part dès que quelqu'un se connecte.</span></div>
          <div v-if="error" :key="shake" class="igsErr shake"><AppIcon name="alert" :size="16" /><span>{{ error }}</span></div>
          <form autocomplete="off" @submit.prevent="submit">
            <div class="fld" style="--d:.1s">
              <label for="tenantCode">Identifiant pharmacie</label>
              <div class="inp"><AppIcon name="store" :size="16" /><input id="tenantCode" v-model="tenantCode" type="text" placeholder="ex. PH-DEMO (donné par IGS)" autocapitalize="characters" autocomplete="organization" spellcheck="false" required @blur="tenantCode = tenantCode.trim().toUpperCase()"></div>
            </div>
            <div class="fld" style="--d:.15s">
              <label for="username">Identifiant</label>
              <div class="inp"><AppIcon name="user" :size="16" /><input id="username" v-model="username" type="text" placeholder="ex. awa.diop" autocomplete="username" required></div>
            </div>
            <div class="fld" style="--d:.25s">
              <label for="password">Mot de passe</label>
              <div class="inp"><AppIcon name="lock" :size="16" /><input id="password" v-model="password" :type="showPw ? 'text' : 'password'" placeholder="Votre mot de passe" autocomplete="current-password" required>
                <button type="button" class="eye" :aria-label="showPw ? 'Masquer le mot de passe' : 'Afficher le mot de passe'" @click="showPw = !showPw"><AppIcon :name="showPw ? 'eyeoff' : 'eye'" :size="17" /></button></div>
            </div>
            <label class="keep" style="--d:.35s"><input v-model="remember" type="checkbox"><span>Mémoriser mon identifiant sur ce poste</span></label>
            <p class="keepHint">{{ mode === 'staff' ? 'À cocher uniquement sur votre propre téléphone.' : 'À cocher uniquement sur un poste de l\'officine.' }}</p>
            <button type="submit" class="go" :disabled="busy" style="--d:.45s"><span>{{ busy ? (mode === 'staff' ? 'Connexion...' : 'Ouverture du comptoir...') : mode === 'staff' ? 'Entrer dans Mon espace' : 'Se connecter' }}</span><span v-if="busy" class="spin"></span><AppIcon v-else name="chevr" :size="18" /></button>
          </form>
          <div class="safe"><AppIcon name="shield" :size="15" />Un espace réservé à votre officine.</div>
          <p class="foot">Les comptes sont créés par le titulaire de la pharmacie.<br>Mot de passe oublié ? Adressez-vous au titulaire.</p>
        </template>
      </div>
    </main>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import { getTenant, setTenant } from '../api.js';
import { NetworkError } from '../backend/http.js';
import { useRouter } from 'vue-router';
import AppIcon from '../components/AppIcon.vue';
import { api } from '../api.js';
import { useSession } from '../stores/session.js';
import { useOffline } from '../stores/offline.js';
import { homeFor } from '../nav.js';
import { assetUrl } from '../utils/format.js';

const session = useSession();
const router = useRouter();
const username = ref('');
const password = ref('');
const showPw = ref(false);
const busy = ref(false);
const error = ref('');
const pub = ref({});
/* identifiant pharmacie (code donné par IGS, ex. PH-DEMO) : mémorisé sur le poste, ou passé par le lien ?pharmacie=code */
const tenantCode = ref(getTenant());
const off = useOffline();
const pinUser = ref('');
// coupure : connexion par le mot de passe habituel au lieu du code PIN
const withPassword = ref(false);
const pin = ref('');
const remember = ref(false);
/* onglet Personnel : mêmes identifiants que l'officine, ouvre Mon espace (pointage, planning, congés…) ; retenu sur le poste */
const savedMode = () => { try { return localStorage.getItem('igs_login_mode') === 'staff' ? 'staff' : 'office'; } catch (e) { return 'office'; } };
const mode = ref(savedMode());
function setMode(m) { mode.value = m; error.value = ''; try { localStorage.setItem('igs_login_mode', m); } catch (e) { /* navigateur privé */ } }
const shake = ref(0);
// gélules et comprimés qui flottent doucement dans le panneau de gauche
const CAPS = '<svg viewBox="0 0 64 28"><rect x="1" y="1" width="62" height="26" rx="13" fill="none" stroke="currentColor" stroke-width="2"/><path d="M32 1v26" stroke="currentColor" stroke-width="2"/><path d="M33 2h17a12 12 0 0 1 0 24H33z" fill="currentColor" opacity=".35"/></svg>';
const TAB = '<svg viewBox="0 0 40 40"><circle cx="20" cy="20" r="18" fill="none" stroke="currentColor" stroke-width="2"/><path d="M8 20h24" stroke="currentColor" stroke-width="2"/></svg>';
const CROSS = '<svg viewBox="0 0 40 40"><path d="M15 3h10v12h12v10H25v12H15V25H3V15h12z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/></svg>';
const floaters = [
  { k: 'a', svg: CAPS, st: 'left:8%;top:22%;width:64px;--r:-25deg;--t:16s' },
  { k: 'b', svg: TAB, st: 'left:72%;top:14%;width:38px;--r:0deg;--t:19s' },
  { k: 'c', svg: CROSS, st: 'left:84%;top:58%;width:42px;--r:0deg;--t:14s' },
  { k: 'a', svg: CAPS, st: 'left:58%;top:78%;width:50px;--r:30deg;--t:21s' },
  { k: 'b', svg: TAB, st: 'left:18%;top:70%;width:28px;--r:0deg;--t:17s' }
];

async function pinSubmit() {
  error.value = '';
  busy.value = true;
  try {
    await off.pinLogin(pinUser.value, pin.value);
    pin.value = '';
    router.push(homeFor(session));
  } catch (e) {
    error.value = e.message;
    pin.value = '';
  }
  busy.value = false;
}
async function retry() { error.value = ''; await off.check(); }

onMounted(async () => {
  const qs = new URLSearchParams(location.search);
  if (qs.get('espace') === 'personnel') setMode('staff');
  const q = qs.get('pharmacie');
  if (q) { setTenant(q); tenantCode.value = getTenant(); }
  try { const u = localStorage.getItem('igs_login_user'); if (u) { username.value = u; remember.value = true; } } catch (e) { /* navigateur privé */ }
  try { const r = await api.get('/public/settings'); pub.value = r.data || {}; document.title = (pub.value.BusinessName ? pub.value.BusinessName + ' | ' : '') + 'IGS Pharma'; } catch (e) { /* hors ligne */ }
});

async function submit() {
  error.value = '';
  busy.value = true;
  const t = tenantCode.value.trim().toUpperCase();
  const u = username.value.trim();
  const pw = password.value;
  const staff = mode.value === 'staff';
  const remembered = () => { try { if (remember.value) localStorage.setItem('igs_login_user', u); else localStorage.removeItem('igs_login_user'); } catch (e) { /* navigateur privé */ } };
  try {
    // coupure déjà constatée : un dernier essai du réseau, sinon connexion hors ligne sans attendre
    const reachable = off.online || (await off.check());
    // Mon espace (pointage, planning…) a besoin du serveur : pas de connexion hors ligne depuis l'onglet Personnel
    if (!reachable && staff) { error.value = 'Mon espace a besoin du réseau : réessayez dès que la connexion revient.'; shake.value++; return; }
    if (!reachable && off.logins.length) {
      try { await offlineLogin(t, u, pw, remembered); } catch (x) { error.value = x.message; shake.value++; }
      return;
    }
    await session.login(t, u, pw);
    setTenant(t);
    remembered();
    password.value = '';
    off.endOfflineSession();
    session.setSpace(staff ? 'me' : 'office');
    // officine : empreinte du mot de passe (30 jours) pour se reconnecter pendant une coupure, puis copie des données
    // (rien de tel pour Mon espace, souvent ouvert sur le téléphone personnel)
    if (!staff) off.rememberLogin(t, u, pw).finally(() => off.afterLogin());
    router.push(staff ? '/me' : homeFor(session));
  } catch (e) {
    // serveur injoignable pendant la connexion : connexion hors ligne avec le même mot de passe
    if ((e instanceof NetworkError || !off.online) && !staff) {
      try { await offlineLogin(t, u, pw, remembered); return; } catch (x) { error.value = x.message; shake.value++; }
    } else {
      error.value = e.message || 'Connexion impossible.';
      shake.value++;
    }
  } finally {
    busy.value = false;
  }
}
async function offlineLogin(t, u, pw, remembered) {
  await off.passwordLogin(t, u, pw);
  remembered();
  password.value = '';
  router.push(homeFor(session));
}
</script>

<style scoped>
/* Couleurs du logo IGS Pharma : bleu pétrole, vert d'eau, jaune */
.igsLogin { --igs-deep: #1B475D; --igs-dark: #10303F; --igs-teal: #8EBD9D; --igs-sun: #FAD564; display: flex; background: var(--page); overflow: hidden; }

/* ---------- panneau gauche ---------- */
.igsLeft { flex: 1.1; position: relative; display: none; flex-direction: column; justify-content: space-between; padding: 40px 48px 32px; color: #F3F7EE; overflow: hidden;
  background: radial-gradient(120% 90% at 85% 100%, #1F5670 0%, transparent 55%), linear-gradient(160deg, var(--igs-deep) 0%, var(--igs-dark) 100%); }
.igsLeft.withPhoto { background: linear-gradient(160deg, rgba(27, 71, 93, .9), rgba(16, 48, 63, .94)), var(--photo) center/cover; }
.igsLeft { display: flex; }

.rings { position: absolute; right: -180px; bottom: -200px; width: 640px; height: 640px; pointer-events: none; }
.rings span { position: absolute; inset: 0; border-radius: 50%; border: 1px solid rgba(142, 189, 157, .16); animation: breathe 9s ease-in-out infinite; }
.rings span:nth-child(1) { background: radial-gradient(circle, rgba(142, 189, 157, .07), transparent 70%); }
.rings span:nth-child(2) { inset: 80px; animation-delay: -3s; border-color: rgba(250, 213, 100, .14); }
.rings span:nth-child(3) { inset: 170px; animation-delay: -6s; }
@keyframes breathe { 0%, 100% { transform: scale(1); opacity: .9; } 50% { transform: scale(1.06); opacity: .55; } }

.floaters { position: absolute; inset: 0; pointer-events: none; }
.fl { position: absolute; display: block; opacity: .22; transform: rotate(var(--r)); animation: drift var(--t) ease-in-out infinite; }
.fl.a { color: var(--igs-sun); } .fl.b { color: var(--igs-teal); } .fl.c { color: #fff; opacity: .14; }
.fl :deep(svg) { width: 100%; height: auto; display: block; }
@keyframes drift { 0%, 100% { transform: translate(0, 0) rotate(var(--r)); } 33% { transform: translate(14px, -22px) rotate(calc(var(--r) + 12deg)); } 66% { transform: translate(-10px, 12px) rotate(calc(var(--r) - 8deg)); } }

.ecg { position: absolute; left: 0; right: 0; top: 46%; width: 100%; height: 70px; opacity: .35; pointer-events: none; }
.ecg path { fill: none; stroke: var(--igs-teal); stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; stroke-dasharray: 900; stroke-dashoffset: 900; animation: beat 4.5s cubic-bezier(.6, .1, .3, 1) infinite; filter: drop-shadow(0 0 6px rgba(142, 189, 157, .6)); }
@keyframes beat { 0% { stroke-dashoffset: 900; opacity: 0; } 10% { opacity: 1; } 60% { stroke-dashoffset: 0; opacity: 1; } 100% { stroke-dashoffset: 0; opacity: 0; } }

.igsTop, .igsMsg, .igsFoot { position: relative; z-index: 2; }
.igsTop { display: flex; flex-direction: column; align-items: flex-start; }
.brandPill { display: inline-flex; align-items: center; gap: 12px; background: rgba(255, 255, 255, .96); color: var(--igs-deep); border-radius: 999px; padding: 6px 22px 6px 6px; box-shadow: 0 10px 30px rgba(0, 0, 0, .18); animation: rise .7s ease both; }
.brandPill img { width: 48px; height: 48px; border-radius: 14px; }
.brandPill span { font-family: 'Sora', sans-serif; font-size: 26px; font-weight: 700; letter-spacing: -.5px; }
.brandPill b { font-weight: 800; background: linear-gradient(120deg, var(--igs-deep), #3E8A86); -webkit-background-clip: text; background-clip: text; color: transparent; }
.tagline { margin-top: 14px; display: inline-flex; align-items: center; gap: 8px; font-size: 10.5px; font-weight: 800; letter-spacing: .8px; background: rgba(255, 255, 255, .08); border: 1px solid rgba(255, 255, 255, .1); border-radius: 99px; padding: 5px 12px; animation: rise .7s .1s ease both; }
.tagline .dot { width: 7px; height: 7px; border-radius: 50%; background: var(--igs-teal); box-shadow: 0 0 0 0 rgba(142, 189, 157, .7); animation: ping 2s infinite; }
@keyframes ping { 0% { box-shadow: 0 0 0 0 rgba(142, 189, 157, .7); } 80%, 100% { box-shadow: 0 0 0 9px rgba(142, 189, 157, 0); } }

.igsMsg h2 { font-family: 'Sora', sans-serif; font-size: clamp(30px, 3.1vw, 42px); line-height: 1.15; letter-spacing: -.8px; margin: 0 0 18px; }
.igsMsg h2 span { display: block; animation: rise .8s ease both; }
.igsMsg .w1 { animation-delay: .2s; }
.igsMsg .w2 { animation-delay: .35s; background: linear-gradient(100deg, var(--igs-teal) 0%, #C9D38A 45%, var(--igs-sun) 100%); background-size: 200% 100%; -webkit-background-clip: text; background-clip: text; color: transparent; animation: rise .8s .35s ease both, shine 6s 1.2s ease-in-out infinite; }
@keyframes shine { 0%, 100% { background-position: 0% 50%; } 50% { background-position: 100% 50%; } }
.igsMsg p { max-width: 440px; line-height: 1.65; color: rgba(243, 247, 238, .78); margin: 0 0 26px; animation: rise .8s .45s ease both; }
.feats { list-style: none; padding: 0; margin: 0; display: grid; gap: 16px; }
.feats li { display: flex; gap: 13px; align-items: flex-start; animation: rise .7s var(--d) ease both; }
.feats .fi { flex: 0 0 auto; width: 36px; height: 36px; border-radius: 11px; display: grid; place-items: center; color: var(--igs-deep); background: linear-gradient(135deg, var(--igs-teal), var(--igs-sun)); box-shadow: 0 6px 16px rgba(0, 0, 0, .18); }
.feats b { display: block; font-size: 14px; }
.feats small { color: rgba(243, 247, 238, .65); font-size: 12.5px; }
.igsFoot { display: flex; align-items: center; gap: 9px; font-size: 12px; color: rgba(243, 247, 238, .6); }
.igsFoot .cross { width: 14px; height: 14px; position: relative; animation: heart 1.6s ease-in-out infinite; }
.igsFoot .cross::before, .igsFoot .cross::after { content: ''; position: absolute; background: var(--igs-teal); border-radius: 2px; }
.igsFoot .cross::before { left: 5px; top: 0; width: 4px; height: 14px; } .igsFoot .cross::after { top: 5px; left: 0; width: 14px; height: 4px; }
@keyframes heart { 0%, 100% { transform: scale(1); } 15% { transform: scale(1.25); } 30% { transform: scale(1); } 45% { transform: scale(1.15); } }

/* ---------- panneau droit ---------- */
.igsRight { flex: 1; display: flex; align-items: center; justify-content: center; padding: 32px 24px; overflow-y: auto; background: radial-gradient(60% 50% at 100% 0%, rgba(250, 213, 100, .10), transparent 70%), radial-gradient(50% 40% at 0% 100%, rgba(142, 189, 157, .12), transparent 70%), var(--card); }
.igsCard { width: 100%; max-width: 400px; animation: rise .7s .1s ease both; }
.mobBrand { display: flex; align-items: center; gap: 12px; margin-bottom: 26px; }
.mobBrand img { width: 50px; height: 50px; border-radius: 14px; object-fit: contain; background: #fff; }
.mobBrand b { display: block; font-family: 'Sora', sans-serif; font-size: 19px; }
.mobBrand small { color: var(--muted); font-size: 12.5px; }
.mobBrand { display: none; }
.seg { display: grid; grid-template-columns: 1fr 1fr; border: 1.5px solid var(--line2); border-radius: 12px; padding: 3px; margin-bottom: 18px; }
.seg button { border: 0; background: none; padding: 9px; border-radius: 9px; font-weight: 800; color: var(--muted); cursor: pointer; }
.seg button.on { background: var(--igs-deep); color: #fff; }
.eyebrow { font-size: 10.5px; font-weight: 800; letter-spacing: 1.2px; color: var(--muted); margin-bottom: 10px; }
.igsCard h1 { font-family: 'Sora', sans-serif; font-size: 27px; letter-spacing: -.5px; margin: 0 0 6px; color: var(--ink); }
.igsCard .sub { color: var(--muted); margin: 0 0 24px; line-height: 1.55; font-size: 14px; }
.fld { margin-bottom: 15px; animation: rise .6s var(--d, 0s) ease both; }
.fld label { display: block; font-size: 12.5px; font-weight: 700; margin-bottom: 6px; color: var(--ink); }
.inp { display: flex; align-items: center; gap: 10px; border: 1.5px solid var(--line2); border-radius: 12px; padding: 0 12px; background: var(--card); color: var(--muted); transition: border-color .2s, box-shadow .2s, transform .2s; }
.inp:focus-within { border-color: var(--igs-deep); box-shadow: 0 0 0 4px rgba(142, 189, 157, .28); color: var(--igs-deep); transform: translateY(-1px); }
.inp input { flex: 1; border: 0 !important; box-shadow: none !important; outline: 0; background: transparent; padding: 13px 0; font-size: 14.5px; color: var(--ink); min-width: 0; }
.eye { border: 0; background: none; color: var(--muted); padding: 6px; border-radius: 8px; cursor: pointer; display: grid; place-items: center; }
.eye:hover { color: var(--igs-deep); background: var(--soft); }
.keep { display: flex; align-items: center; gap: 9px; font-size: 13px; font-weight: 600; margin-top: 4px; cursor: pointer; animation: rise .6s var(--d) ease both; }
.keep input { width: 17px; height: 17px; accent-color: var(--igs-deep); }
.keepHint { font-size: 11.5px; color: var(--muted); margin: 3px 0 18px 26px; }
.go { position: relative; overflow: hidden; width: 100%; display: flex; align-items: center; justify-content: space-between; gap: 10px; border: 0; border-radius: 12px; padding: 15px 18px; font-size: 15px; font-weight: 800; color: #fff; cursor: pointer;
  background: linear-gradient(120deg, var(--igs-deep) 0%, #24617A 100%); box-shadow: 0 10px 24px rgba(27, 71, 93, .28); transition: transform .15s, box-shadow .2s; animation: rise .6s var(--d, 0s) ease both; }
.go::after { content: ''; position: absolute; top: 0; left: -60%; width: 40%; height: 100%; background: linear-gradient(100deg, transparent, rgba(250, 213, 100, .35), transparent); transform: skewX(-20deg); transition: left .6s; }
.go:hover:not(:disabled)::after { left: 120%; }
.go:hover:not(:disabled) { transform: translateY(-2px); box-shadow: 0 14px 28px rgba(27, 71, 93, .35); }
.go:active:not(:disabled) { transform: translateY(0); }
.go:disabled { opacity: .75; cursor: progress; }
.spin { width: 20px; height: 20px; border-radius: 50%; border: 2.5px solid rgba(255, 255, 255, .3); border-top-color: var(--igs-sun); animation: rot .8s linear infinite; }
@keyframes rot { to { transform: rotate(360deg); } }
.safe { display: flex; align-items: center; justify-content: center; gap: 7px; margin-top: 22px; font-size: 12.5px; color: var(--muted); }
.safe :deep(svg) { color: #3E8A86; }
.foot, .note { text-align: center; font-size: 11.5px; color: var(--muted); line-height: 1.6; margin-top: 14px; }
.igsErr { display: flex; gap: 8px; align-items: flex-start; background: var(--bad-bg); color: var(--bad-ink); border-radius: 11px; padding: 10px 13px; font-size: 13px; margin-bottom: 14px; }
.igsErr.warn { background: var(--warn-bg); color: var(--warn-ink); }
.shake { animation: shake .45s ease; }
@keyframes shake { 0%, 100% { transform: translateX(0); } 20%, 60% { transform: translateX(-7px); } 40%, 80% { transform: translateX(7px); } }
@keyframes rise { from { opacity: 0; transform: translateY(14px); } to { opacity: 1; transform: none; } }

.offTag { display: inline-flex; align-items: center; gap: 6px; font-size: 11px; font-weight: 800; letter-spacing: .4px; color: var(--warn-ink); background: var(--warn-bg); border-radius: 99px; padding: 4px 10px; margin-bottom: 12px; }
.who { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 14px; }
.who button { display: flex; align-items: center; gap: 8px; border: 1.5px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 99px; padding: 5px 13px 5px 5px; font-weight: 700; font-size: 13px; min-height: 40px; }
.who button.on { border-color: var(--igs-deep); background: var(--soft); }
.pinInput { text-align: center; font-size: 22px !important; letter-spacing: 8px; }

/* Téléphone : même panneau (animations, message, points forts) en haut, formulaire en carte arrondie dessous */
@media (max-width: 899px) {
  .igsLogin { flex-direction: column; overflow-y: auto; -webkit-overflow-scrolling: touch; }
  .igsLeft { flex: none; justify-content: flex-start; gap: 22px; padding: 26px 22px 70px; min-height: auto; }
  .igsMsg h2 { font-size: 27px; margin-bottom: 12px; }
  .igsMsg p { font-size: 14px; margin-bottom: 18px; }
  .feats { gap: 12px; }
  .feats .fi { width: 32px; height: 32px; border-radius: 10px; }
  .feats b { font-size: 13.5px; } .feats small { font-size: 12px; }
  .brandPill { padding: 5px 18px 5px 5px; } .brandPill img { width: 40px !important; height: 40px !important; border-radius: 12px !important; } .brandPill span { font-size: 21px; }
  .tagline { margin-top: 10px; font-size: 9.5px; }
  .rings { width: 420px; height: 420px; right: -170px; bottom: -150px; }
  .ecg { top: 30%; height: 54px; }
  .igsRight { flex: none; position: relative; z-index: 3; margin-top: -40px; border-radius: 28px 28px 0 0; padding: 30px 22px 34px; align-items: flex-start; box-shadow: 0 -12px 30px rgba(16, 48, 63, .25); overflow: visible; }
  .igsRight::before { content: ''; position: absolute; top: 10px; left: 50%; width: 42px; height: 4px; margin-left: -21px; border-radius: 4px; background: var(--line2); }
}
@media (prefers-reduced-motion: reduce) { .igsLogin *, .igsLogin *::before, .igsLogin *::after { animation: none !important; transition: none !important; } .ecg path { stroke-dashoffset: 0; } }
.tenantRow { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; font-size: 12.5px; color: #5b6b73; margin: -4px 0 12px; }
.tenantRow .lnk { background: none; border: 0; color: #1f7a4d; font-weight: 700; cursor: pointer; padding: 2px 4px; font-size: 12.5px; }
.tForm { display: flex; gap: 4px; align-items: center; flex: 1; }
.tForm input { flex: 1; min-width: 0; padding: 7px 10px; border: 1px solid #cfd8dc; border-radius: 8px; font-size: 13px; }
</style>
