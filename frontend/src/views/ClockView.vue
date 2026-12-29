<template>
  <!-- Borne de pointage : écran de la caisse principale. Le QR (et son code à 6 chiffres) change toutes les 30 s ;
       chaque salarié le scanne depuis son téléphone (Mon espace → Pointer), sa position est contrôlée. -->
  <div class="borne">
    <header class="bHead">
      <img src="/logo-tuile.png" alt="">
      <div><b>{{ session.settings.BusinessName || 'IGS Pharma' }}</b><small>Pointage</small></div>
      <span class="spacer"></span>
      <div class="bClock" aria-live="off"><b>{{ now }}</b><small>{{ longDate }}</small></div>
      <button class="btn ghost sm" type="button" @click="router.back()"><AppIcon name="x" :size="15" />Quitter</button>
    </header>

    <!-- borne prête : QR tournant -->
    <div v-if="qr" class="kiosk">
      <section class="qrPanel" aria-labelledby="qrTitle">
        <h2 id="qrTitle">Pointez votre arrivée ou votre départ</h2>
        <p class="bHint">Sur votre téléphone : <b>Mon espace → Pointer mon arrivée / mon départ</b>, puis visez ce code. Localisation obligatoire : {{ radius }} m au plus de la pharmacie.</p>
        <div class="qrFrame" :class="{ fading: secondsLeft <= 3 }">
          <img :src="qr.image" width="300" height="300" alt="QR code de pointage, renouvelé toutes les 30 secondes">
          <svg class="ring" viewBox="0 0 36 36" aria-hidden="true"><circle cx="18" cy="18" r="16" pathLength="100" :style="{ strokeDashoffset: 100 - (secondsLeft / qr.period) * 100 }" /></svg>
        </div>
        <div class="codeLine">
          <span>Pas de caméra ? Saisissez le code :</span>
          <b class="bigCode" :aria-label="'Code ' + qr.shortCode.split('').join(' ')">{{ qr.shortCode.slice(0, 3) }} {{ qr.shortCode.slice(3) }}</b>
          <small>Nouveau code dans {{ secondsLeft }} s</small>
        </div>
      </section>

      <section v-if="canSeePresence" class="presence" aria-labelledby="presTitle">
        <h3 id="presTitle">Présents aujourd'hui <span class="pill ok">{{ present.length }}</span></h3>
        <ul v-if="rows.length" class="people" aria-live="polite">
          <li v-for="e in rows" :key="e.EmployeeID" class="person" :class="e.State === 'IN' ? 'in' : 'out'">
            <span class="av" aria-hidden="true">{{ initials(e.Name) }}</span>
            <span class="pTxt"><b>{{ e.Name }}</b>
              <small>{{ e.State === 'IN' ? 'Présent(e) depuis ' + e.FirstIn.slice(11, 16) : 'Parti(e) à ' + e.Since.slice(11, 16) }} · {{ fmtH(e.WorkedMinutes) }}</small></span>
            <span v-if="e.Anomalies" class="pill warn" :title="e.Anomalies + ' pointage(s) à vérifier'"><AppIcon name="alert" :size="12" /> {{ e.Anomalies }}</span>
          </li>
        </ul>
        <div v-else class="empty">Personne n'a encore pointé aujourd'hui.</div>
      </section>
    </div>

    <!-- borne à configurer -->
    <div v-else-if="setup" class="pad wide">
      <div class="setupBox" role="alert">
        <AppIcon name="fingerprint" :size="40" />
        <h2>Ce poste n'affiche pas encore le QR de pointage</h2>
        <p>{{ setup.message }}</p>
        <template v-if="session.isAdmin">
          <p>Faites de <b>ce poste</b> (la caisse principale, qui reste dans la pharmacie) le poste de pointage. Sa position sert de repère :
            un pointage à plus de {{ radius }} m est refusé, qu'il soit fait avec le QR ou avec la seule position du téléphone.</p>
          <button class="btn primary big" type="button" :disabled="busy" @click="makeReference"><AppIcon name="check" :size="16" />{{ busy ? 'Configuration...' : 'Utiliser ce poste pour le pointage' }}</button>
        </template>
        <p v-else class="fHint">Demandez au titulaire d'ouvrir cette page sur la caisse principale pour la configurer.</p>
        <router-link class="btn ghost" to="/me">Pointer depuis mon téléphone</router-link>
      </div>
    </div>

    <div v-else-if="!loading" class="pad wide">
      <div class="setupBox">
        <AppIcon name="clock" :size="40" />
        <h2>Le pointage se fait depuis votre téléphone</h2>
        <p>Ouvrez <b>Mon espace</b> sur votre téléphone, touchez <b>Pointer mon arrivée</b>, puis scannez le QR code affiché sur la caisse principale
          (ou tapez le code à 6 chiffres affiché dessous).</p>
        <router-link class="btn primary big" to="/me">Ouvrir Mon espace</router-link>
      </div>
    </div>
    <div v-else class="skel" style="height:320px;max-width:600px;margin:40px auto" aria-busy="true"></div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import { useRouter } from 'vue-router';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api, java } from '../api.js';
import { num } from '../utils/format.js';

const router = useRouter();
const session = useSession();
const ui = useUi();
const rows = ref([]);
const qr = ref(null);
const setup = ref(null);
const loading = ref(true);
const busy = ref(false);
const secondsLeft = ref(30);
const canSeePresence = session.has('hr') || session.has('hrstaff') || session.isAdmin;
const canShowQr = session.isAdmin || session.has('shifts') || session.has('offline');
const now = ref('');
const longDate = ref('');
const present = computed(() => rows.value.filter((e) => e.State === 'IN'));
// rayon du pointage (300 m au plus), réglé dans RH › Présences › Cadre du pointage
const radius = computed(() => Math.min(300, Number(session.settings.AttendanceRadiusM) || 300));
const fmtH = (min) => `${Math.floor(num(min) / 60)} h ${String(Math.round(num(min) % 60)).padStart(2, '0')}`;
const initials = (n) => String(n || '?').split(/\s+/).map((x) => x[0]).slice(0, 2).join('').toUpperCase();
let tClock = null;
let tQr = null;
let tPresence = null;

function tick() {
  const t = new Date();
  now.value = t.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });
  longDate.value = t.toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long' });
  if (qr.value) {
    secondsLeft.value = Math.max(0, Math.ceil((qr.value.expiresAt - Date.now()) / 1000));
    if (secondsLeft.value <= 0) refreshQr();
  }
}

async function refreshQr() {
  clearTimeout(tQr);
  try {
    const c = await java.get('/attendance/qr');
    const QR = await import('qrcode');
    const image = await QR.toDataURL(c.payload, { margin: 1, width: 300, errorCorrectionLevel: 'M', color: { dark: '#10303F', light: '#FFFFFF' } });
    qr.value = { image, shortCode: c.shortCode, period: c.periodSeconds, expiresAt: Date.parse(c.expiresAt) };
    setup.value = null;
    secondsLeft.value = Math.max(0, Math.ceil((qr.value.expiresAt - Date.now()) / 1000));
    // sécurité : nouvel essai même si l'horloge du poste dérive
    tQr = setTimeout(refreshQr, Math.max(5, secondsLeft.value + 1) * 1000);
  } catch (e) {
    qr.value = null;
    if (e.code === 'ATTENDANCE_DEVICE_NOT_REFERENCE' || e.status === 409 || e.status === 403) {
      setup.value = { message: e.code === 'ATTENDANCE_DEVICE_NOT_REFERENCE' ? 'Ce poste n\'est pas la caisse principale enregistrée pour le pointage.' : (e.message || 'Aucun poste de pointage n\'est défini.') };
    } else if (e.status) {
      ui.error(e);
    } else {
      tQr = setTimeout(refreshQr, 10000); // réseau coupé : nouvel essai
    }
  }
}

async function loadPresence() {
  if (!canSeePresence) return;
  try { rows.value = (await api.get('/clock/employees')).rows; } catch (e) { /* lecture des présences facultative */ }
}

function position() {
  return new Promise((resolve) => {
    if (!navigator.geolocation) return resolve(null);
    navigator.geolocation.getCurrentPosition((p) => resolve({ latitude: p.coords.latitude, longitude: p.coords.longitude }), () => resolve(null), { enableHighAccuracy: true, timeout: 15000 });
  });
}

/** Enregistre ce poste (si besoin), l'approuve et en fait le repère du pointage, à sa position actuelle. */
async function makeReference() {
  busy.value = true;
  try {
    let id = null;
    try { id = localStorage.getItem('igs-registered-device'); } catch (e) { /* stockage indisponible */ }
    const known = id ? (await java.get('/devices')).find((x) => x.id === id) : null;
    if (!known) {
      const name = 'Caisse principale (pointage)';
      const en = await java.post('/devices/enrollments?kind=POS', {});
      const r = await java.post('/devices/enroll', { token: en.token, name });
      id = r.deviceId;
      try { localStorage.setItem('igs-registered-device', id); } catch (e) { /* stockage indisponible */ }
    }
    await java.post('/devices/' + id + '/approve', {});
    let pos = await position();
    if (!pos) {
      const f = await ui.form({
        title: 'Position de la pharmacie', icon: 'alert',
        message: 'Le navigateur n\'a pas donné la position de ce poste. Saisissez les coordonnées GPS de la pharmacie (Google Maps : appui long sur la pharmacie).',
        fields: [{ key: 'latitude', label: 'Latitude (ex. 14.7167)', type: 'number', required: true }, { key: 'longitude', label: 'Longitude (ex. -17.4677)', type: 'number', required: true }]
      });
      if (!f) return;
      pos = { latitude: Number(f.latitude), longitude: Number(f.longitude) };
    }
    await java.put('/devices/' + id + '/reference', pos);
    ui.toast('Ce poste affiche désormais le QR de pointage.');
    await refreshQr();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}

onMounted(async () => {
  tick();
  tClock = setInterval(tick, 1000);
  if (canShowQr) await refreshQr();
  loading.value = false;
  await loadPresence();
  tPresence = setInterval(loadPresence, 30000);
});
onBeforeUnmount(() => { clearInterval(tClock); clearTimeout(tQr); clearInterval(tPresence); });
</script>

<style scoped>
.borne { position: fixed; inset: 0; z-index: 60; overflow-y: auto; padding: 18px 22px 30px; color: var(--ink);
  background: radial-gradient(70% 50% at 100% 0%, rgba(250, 213, 100, .16), transparent 70%), radial-gradient(60% 50% at 0% 100%, rgba(142, 189, 157, .2), transparent 70%), var(--page); }
.bHead { display: flex; align-items: center; gap: 12px; margin-bottom: 18px; }
.bHead img { width: 48px; height: 48px; border-radius: 14px; }
.bHead b { display: block; font-family: 'Sora', sans-serif; font-size: 18px; }
.bHead small { color: var(--muted); }
.bClock { text-align: right; } .bClock b { font-family: 'Sora', sans-serif; font-size: 30px; color: var(--brand); } .bClock small { display: block; text-transform: capitalize; }
.bHint { text-align: center; color: var(--muted); font-size: 15px; margin: 6px 0 18px; }
.kiosk { display: grid; grid-template-columns: minmax(320px, 1.2fr) minmax(260px, 1fr); gap: 22px; max-width: 1150px; margin: 0 auto; align-items: start; }
.qrPanel { background: var(--card); border-radius: 24px; padding: 24px; text-align: center; box-shadow: 0 20px 40px rgba(27, 71, 93, .12); }
.qrPanel h2 { font-family: 'Sora', sans-serif; margin: 0; font-size: 22px; }
.qrFrame { position: relative; width: 340px; height: 340px; margin: 0 auto; display: grid; place-items: center; transition: opacity .3s; }
.qrFrame.fading { opacity: .55; }
.qrFrame img { border-radius: 14px; background: #fff; padding: 6px; width: 300px; height: 300px; }
.ring { position: absolute; inset: 0; width: 100%; height: 100%; transform: rotate(-90deg); pointer-events: none; }
.ring circle { fill: none; stroke: var(--brand); stroke-width: 1.2; stroke-dasharray: 100; transition: stroke-dashoffset 1s linear; stroke-linecap: round; opacity: .55; }
.codeLine { display: grid; gap: 4px; margin-top: 14px; color: var(--muted); }
.bigCode { font-family: 'Sora', sans-serif; font-size: 40px; letter-spacing: 6px; color: var(--ink); font-variant-numeric: tabular-nums; }
.presence { background: var(--card); border-radius: 20px; padding: 18px; box-shadow: var(--shadow-sm); }
.presence h3 { margin: 0 0 12px; display: flex; gap: 8px; align-items: center; font-family: 'Sora', sans-serif; }
.people { list-style: none; display: grid; gap: 8px; }
.person { display: flex; align-items: center; gap: 10px; padding: 9px 10px; border-radius: 14px; border: 1.5px solid var(--line2); }
.person.in { border-color: #3E8A86; }
.person.out { opacity: .75; }
.person .av { width: 40px; height: 40px; border-radius: 50%; display: grid; place-items: center; font-weight: 800; color: #1B475D; background: linear-gradient(135deg, #8EBD9D, #FAD564); flex: none; }
.pTxt { flex: 1; min-width: 0; } .pTxt b { display: block; } .pTxt small { color: var(--muted); }
.pad { max-width: 360px; margin: 10px auto; text-align: center; }
.pad.wide { max-width: 620px; }
.setupBox { background: var(--card); border-radius: 24px; padding: 30px 24px; display: grid; gap: 12px; justify-items: center; box-shadow: 0 20px 40px rgba(27, 71, 93, .12); }
.setupBox h2 { font-family: 'Sora', sans-serif; margin: 0; }
.setupBox p { margin: 0; color: var(--muted); line-height: 1.5; }
@media (max-width: 860px) { .kiosk { grid-template-columns: 1fr; } .qrFrame { width: 300px; height: 300px; } .qrFrame img { width: 260px; height: 260px; } }
</style>
