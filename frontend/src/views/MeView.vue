<template>
  <PageHead title="Mon espace" :sub="d && d.linked ? d.employee.Name + ' · ' + (d.employee.Position || '') : 'Votre espace personnel.'" />
  <div v-if="!d" class="skel" style="height:300px"></div>
  <div v-else-if="!d.linked" class="card"><div class="cardBody empty">
    <div class="eIc"><AppIcon name="users" :size="34" /></div>
    Votre compte n'a pas encore de fiche du personnel.<br><small>Le titulaire la crée ou la relie à votre compte dans RH › Employés (« Compte IGS Pharma »). Ensuite, le pointage et votre planning apparaissent ici.</small>
  </div></div>
  <template v-else>
    <div class="meGrid">
      <div class="card clockCard"><div class="cardBody">
        <div class="clockNow">{{ now }}</div>
        <div class="clockDate">{{ longDate }}</div>
        <template v-if="d.clock.enabled">
          <div class="stateTag" :class="isIn ? 'in' : 'out'"><span class="dot"></span>{{ isIn ? 'Présent(e) depuis ' + lastTime : d.today.punches.length ? 'Parti(e) à ' + lastTime : 'Pas encore pointé aujourd\'hui' }}</div>
          <!-- deux façons de pointer, toujours depuis la pharmacie (rayon contrôlé par le serveur) -->
          <button class="punchBtn" :class="isIn ? 'out' : 'in'" :disabled="busy" @click="punch"><AppIcon name="qr" :size="24" /><span>{{ busy === 'qr' ? 'Pointage...' : isIn ? 'Pointer mon départ' : 'Pointer mon arrivée' }}<small>QR code de la caisse principale</small></span></button>
          <button class="gpsBtn" type="button" :disabled="busy || d.clock.reference === 'NONE'" @click="punchGps"><AppIcon name="pin" :size="19" /><span>{{ busy === 'gps' ? gpsStep : (isIn ? 'Départ' : 'Arrivée') + ' avec ma position' }}<small>{{ d.clock.reference === 'NONE' ? 'Indisponible : position de la pharmacie non enregistrée' : 'Sans QR, à ' + d.clock.radiusM + ' m au plus de la pharmacie' }}</small></span></button>
          <p class="srOnly" role="status" aria-live="polite">{{ punchResult }}</p>
          <p v-if="punchError" class="punchErr" role="alert"><AppIcon name="alert" :size="15" />{{ punchError }}</p>
          <p class="fHint">Le pointage n'est possible qu'à {{ d.clock.radiusM }} m au plus de la pharmacie : autorisez la localisation quand le téléphone la demande. Elle n'est lue qu'au moment du pointage ; seule la distance à la pharmacie est gardée.</p>
        </template>
        <div class="todayLine">Aujourd'hui : <b>{{ fmtH(d.today.minutes) }}</b><template v-if="d.today.plan.length"> · prévu {{ d.today.plan.join(', ') }}</template><template v-if="d.today.late"> · retard {{ d.today.late }} min</template></div>
        <div class="punchList"><span v-for="p in d.today.punches" :key="p.id" class="pill" :class="p.kind === 'in' ? 'ok' : ''">{{ p.kind === 'in' ? 'Arrivée' : 'Départ' }} {{ p.time }}</span></div>
      </div></div>
      <div class="kpiGrid" style="margin:0;align-content:start">
        <div class="kpi"><span>Solde de congés</span><b>{{ d.employee.LeaveBalance ?? '-' }} j</b><small>2 jours ouvrables par mois</small></div>
        <div class="kpi"><span>Heures en {{ periodLabel(d.month) }}</span><b>{{ fmtH(d.attendance.minutes) }}</b><small>{{ d.attendance.daysPresent }} jour(s)</small></div>
        <div class="kpi"><span>Mon épargne</span><b>{{ m(d.savings.balance) }}</b><small v-if="d.savings.monthly">{{ m(d.savings.monthly) }} retenus par mois</small></div>
        <div class="kpi"><span>Dernier bulletin</span><b>{{ d.payslips[0] ? m(d.payslips[0].NetToPay) : '-' }}</b><small>{{ d.payslips[0] ? periodLabel(d.payslips[0].Period) : '' }}</small></div>
      </div>
    </div>

    <div class="tabs" style="margin-top:16px"><button v-for="(l, k) in TABS" :key="k" :class="{ on: tab === k }" @click="tab = k">{{ l }}<span v-if="k === 'desk' && deskUnread" class="pill info" style="margin-left:5px">{{ deskUnread }}</span></button></div>

    <div v-if="tab === 'plan'" class="card"><div class="cardBody">
      <div class="viewSw"><button :class="{ on: planMode === 'list' }" @click="planMode = 'list'">Deux semaines</button><button :class="{ on: planMode === 'month' }" @click="loadMyMonth()">Mois</button></div>
      <template v-if="planMode === 'month' && myMonth">
        <div class="rowFlex" style="gap:8px;margin:6px 0 10px;align-items:center"><button class="btn ghost sm" @click="loadMyMonth(mShift(myMonth.month, -1))">◀</button><b style="text-transform:capitalize;min-width:140px;text-align:center">{{ new Date(myMonth.month + '-15').toLocaleDateString('fr-FR', { month: 'long', year: 'numeric' }) }}</b><button class="btn ghost sm" @click="loadMyMonth(mShift(myMonth.month, 1))">▶</button>
          <span class="spacer"></span><small class="fHint" style="margin:0">{{ myMonthHours }} prévues · {{ myMonth.rows.filter((r) => r.Guard === 'YES').length }} garde(s)</small></div>
        <div class="myCal"><span v-for="dn in ['Lun', 'Mar', 'Mer', 'Jeu', 'Ven', 'Sam', 'Dim']" :key="dn" class="mcH">{{ dn }}</span>
          <div v-for="c in myCells" :key="c.key" class="mcD" :class="{ empty: !c.date, today: c.date === todayStr(), hol: c.hol, sun: c.sun }">
            <template v-if="c.date"><b>{{ c.day }}</b>
              <small v-if="c.hol" class="mcHol">{{ c.hol }}</small>
              <small v-if="c.leave" class="mcLeave">{{ c.leave }}</small>
              <span v-for="(r, i) in c.rows" :key="i" class="mcSlot" :class="{ guard: r.Guard === 'YES' }">{{ r.Start }}–{{ r.End }}</span></template>
          </div></div>
        <p class="fHint">Ocre : garde. Le planning est fait par le responsable ; vos disponibilités l'aident à le préparer.</p>
      </template>
      <template v-if="planMode === 'list'">
      <div v-if="!d.planning.length" class="empty">Aucun horaire prévu ces deux semaines.</div>
      <div v-for="p in d.planning" :key="p.Date + p.Start" class="dayRow"><b style="width:130px;text-transform:capitalize">{{ dayLong(p.Date) }}</b><span class="pill" :class="p.Guard === 'YES' ? 'warn' : 'ok'">{{ p.Start }} – {{ p.End }}{{ p.Guard === 'YES' ? ' · garde' : '' }}</span></div>
      <div v-if="d.holidays.length" class="fHint" style="margin-top:10px">Prochains jours fériés : {{ d.holidays.map((h) => h.Name + ' (' + fmtDate(h.Date) + ')').join(', ') }}</div>
      </template>
      <button class="btn ghost sm" style="margin-top:10px" @click="availability">Indiquer mes disponibilités</button>
    </div></div>

    <div v-if="tab === 'leaves'" class="card"><div class="cardBody">
      <button class="btn primary" @click="askLeave"><AppIcon name="plus" :size="15" />Demander un congé</button>
      <table class="miniTable" style="margin-top:12px"><thead><tr><th>Type</th><th>Du</th><th>Au</th><th class="num">Jours</th><th>État</th></tr></thead>
        <tbody><tr v-for="l in d.leaves" :key="l.LeaveID"><td>{{ l.Type }}</td><td>{{ fmtDate(l.DateFrom) }}</td><td>{{ fmtDate(l.DateTo) }}</td><td class="num">{{ l.Days }}</td>
          <td><span class="pill" :class="{ ok: l.Status === 'Approved', warn: l.Status === 'Pending', bad: l.Status === 'Rejected' }">{{ LS[l.Status] }}</span><small v-if="l.DecisionNote" style="display:block;color:var(--muted)">{{ l.DecisionNote }}</small></td></tr>
          <tr v-if="!d.leaves.length"><td colspan="5"><div class="empty">Aucune demande.</div></td></tr></tbody></table>
    </div></div>

    <div v-if="tab === 'slips'" class="card"><div class="cardBody">
      <table class="miniTable"><thead><tr><th>Mois</th><th class="num">Brut</th><th class="num">Net à payer</th><th>État</th><th></th></tr></thead>
        <tbody><tr v-for="s in d.payslips" :key="s.SlipID"><td><b>{{ periodLabel(s.Period) }}</b></td><td class="num">{{ m(s.Gross) }}</td><td class="num"><b>{{ m(s.NetToPay) }}</b></td>
          <td><span class="pill" :class="s.Status === 'Paid' ? 'ok' : ''">{{ s.Status === 'Paid' ? 'Payé' : 'Validé' }}</span></td>
          <td><button class="btn secondary sm" @click="openSlip(s)"><AppIcon name="print" :size="14" />Voir et imprimer</button></td></tr>
          <tr v-if="!d.payslips.length"><td colspan="5"><div class="empty">Vos bulletins apparaissent ici une fois la paie validée.</div></td></tr></tbody></table>
    </div></div>

    <div v-if="tab === 'money'" class="card"><div class="cardBody">
      <button class="btn primary" @click="askAdvance"><AppIcon name="plus" :size="15" />Demander une avance</button>
      <h4>Mes avances</h4>
      <table class="miniTable"><tbody><tr v-for="a in d.advances" :key="a.AdvID"><td>{{ fmtDate(a.CreatedAt) }}</td><td class="num">{{ m(a.Amount) }}</td><td>{{ a.Reason }}</td><td><span class="pill" :class="{ ok: a.Status === 'Paid', warn: a.Status === 'Requested' }">{{ AS[a.Status] }}{{ a.SlipID ? ' · retenue sur bulletin' : '' }}</span></td></tr>
        <tr v-if="!d.advances.length"><td><div class="empty">Aucune avance.</div></td></tr></tbody></table>
      <h4>Mon épargne : {{ m(d.savings.balance) }}</h4>
      <table class="miniTable"><tbody><tr v-for="x in d.savings.moves" :key="x.SavID"><td>{{ fmtDate(x.Date) }}</td><td>{{ x.Kind === 'deposit' ? 'Retenue sur la paie' : 'Remise' }}</td><td class="num">{{ x.Kind === 'deposit' ? '+' : '−' }}{{ m(x.Amount) }}</td></tr></tbody></table>
      <p class="fHint">Pour récupérer votre épargne, demandez-la au responsable.</p>
    </div></div>

    <div v-if="tab === 'hours'" class="card"><div class="cardBody">
      <div class="rowFlex" style="margin-bottom:10px"><input v-model="month" type="month" @change="load"></div>
      <div v-for="x in d.attendance.days" :key="x.date" class="dayRow"><b style="width:110px">{{ fmtDate(x.date) }}</b>
        <span v-for="p in x.punches" :key="p.id" class="pill" :class="p.kind === 'in' ? 'ok' : ''">{{ p.kind === 'in' ? '▶' : '■' }} {{ p.time }}</span>
        <span class="spacer"></span><span>{{ fmtH(x.minutes) }}</span><span class="pill">{{ x.state }}</span></div>
      <div v-if="!d.attendance.days.length" class="empty">Rien ce mois-ci.</div>
    </div></div>
    <MeDesk v-if="tab === 'profile'" mode="profile" />
    <MeDesk v-if="tab === 'desk'" mode="desk" @unread="(n) => (deskUnread = n)" />
  </template>
  <!-- sans fiche du personnel : coordonnées et demandes à la direction restent disponibles -->
  <MeDesk v-if="d && !d.linked" mode="desk" style="margin-top:14px" />

  <AppModal v-if="codeOpen" title="Choisissez votre code" icon="lock" @close="() => {}">
    <p>Pour votre première connexion, choisissez votre propre code à 6 chiffres (ni six fois le même chiffre, ni une suite comme 123456). Personne d'autre ne le connaîtra.</p>
    <div class="field"><label>Nouveau code</label><input v-model="code1" type="password" inputmode="numeric" maxlength="6" class="pinIn"></div>
    <div class="field"><label>Confirmez</label><input v-model="code2" type="password" inputmode="numeric" maxlength="6" class="pinIn"></div>
    <template #footer><button class="btn primary" :disabled="code1.length !== 6 || code1 !== code2" @click="saveCode">Enregistrer mon code</button></template>
  </AppModal>
  <AppModal v-if="avail" title="Mes disponibilités" icon="calendar" size="lg" @close="avail = null">
    <p class="fHint" style="margin-top:0">Dites quand vous préférez travailler et quand c'est difficile : le responsable s'en sert pour proposer le planning. Ce sont des préférences, pas une demande de congé.</p>
    <div class="tScroll"><table class="dt avT"><thead><tr><th>Jour</th><th>Repos</th><th v-for="sl in SLOTS" :key="sl[0]">{{ sl[1] }}</th></tr></thead>
      <tbody><tr v-for="(dn, i) in DAYS_FR" :key="dn"><td>{{ dn }}</td><td><input type="checkbox" :checked="(avail.a.off || []).includes(i + 1)" style="width:auto" @change="toggleOff(i + 1)"></td>
        <td v-for="sl in SLOTS" :key="sl[0]"><button class="avBtn" :class="slotPref(i + 1, sl[0])" :disabled="(avail.a.off || []).includes(i + 1)" @click="cycleSlot(i + 1, sl[0])">{{ { prefer: 'Préféré', avoid: 'À éviter' }[slotPref(i + 1, sl[0])] || '—' }}</button></td></tr></tbody></table></div>
    <p class="fHint">Un clic : préféré, deux clics : à éviter, trois : sans préférence. Le planning en tient compte autant qu'il peut.</p>
    <div class="field"><label>Dates où vous ne pouvez pas travailler (un rendez-vous, un événement familial…)</label>
      <div class="rowFlex" style="gap:6px"><input v-model="avail.newDate" type="date"><button class="btn secondary sm" :disabled="!avail.newDate" @click="addImpossible">Ajouter</button></div>
      <div style="margin-top:4px"><span v-for="d in (avail.a.impossible || [])" :key="d" class="pill" style="margin:2px">{{ d.split('-').reverse().join('/') }} <a href="#" @click.prevent="avail.a.impossible = avail.a.impossible.filter((x) => x !== d)">×</a></span><small v-if="!(avail.a.impossible || []).length" class="fHint">Aucune.</small></div></div>
    <p class="fHint">Pour un congé, faites plutôt une demande de congé : elle passe par le responsable.</p>
    <template #footer><button class="btn secondary" @click="avail = null">Annuler</button><button class="btn primary" @click="saveAvail">Enregistrer</button></template>
  </AppModal>
  <PunchScanModal v-if="punchOpen" :kind="isIn ? 'OUT' : 'IN'" @code="punchWith" @close="punchOpen = false" />
</template>

<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue';
import { useRoute } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import MeDesk from '../components/me/MeDesk.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import PunchScanModal from '../components/PunchScanModal.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtDate, todayStr } from '../utils/format.js';
import { printPayslip, periodLabel } from '../utils/print.js';

const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const route = useRoute();
const TABS = { plan: 'Mon planning', leaves: 'Mes congés', slips: 'Mes bulletins de paie', money: 'Avances et épargne', hours: 'Mes heures', profile: 'Mon profil', desk: 'Communications' };
const deskUnread = ref(0);
const LS = { Pending: 'En attente', Approved: 'Accordé', Rejected: 'Refusé', Cancelled: 'Annulé' };
const AS = { Requested: 'Demandée', Paid: 'Versée', Refused: 'Refusée', Cancelled: 'Annulée' };
const d = ref(null), tab = ref(Object.keys(TABS).includes(String(route.query.tab)) ? String(route.query.tab) : 'plan'), busy = ref(false), month = ref(todayStr().slice(0, 7));
const now = ref(''), longDate = ref('');
const codeOpen = ref(false), code1 = ref(''), code2 = ref('');
const fmtH = (min) => `${Math.floor(num(min) / 60)} h ${String(Math.round(num(min) % 60)).padStart(2, '0')}`;
const dayLong = (s) => new Date(s + 'T00:00:00').toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'short' });
const isIn = computed(() => d.value && d.value.today.open);
// le menu « Mon espace » change d'onglet par l'adresse (?tab=) ; « Pointer et aujourd'hui » remonte en haut de la page
watch(() => route.query.tab, (t) => {
  if (t && Object.keys(TABS).includes(String(t))) tab.value = String(t);
  else if (!t) { tab.value = 'plan'; document.getElementById('contenu')?.scrollTo({ top: 0, behavior: 'smooth' }); }
});
const lastTime = computed(() => { const p = d.value && d.value.today.punches; return p && p.length ? p[p.length - 1].time : ''; });
let timer = null;
function tick() { const t = new Date(); now.value = t.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit', second: '2-digit' }); longDate.value = t.toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' }); }
async function load() { const r = await ui.run('Chargement...', () => api.get('/me', { month: month.value })); if (r) { d.value = r; codeOpen.value = !!r.mustChangeCode; } }
onMounted(() => { tick(); timer = setInterval(tick, 1000); load(); });
onBeforeUnmount(() => clearInterval(timer));
/**
 * Position du téléphone au moment du pointage : la meilleure lue en quelques secondes (le premier relevé est souvent
 * flou en intérieur). Rend null si la localisation est refusée ou indisponible, avec la raison dans geoDenied.
 */
const geoDenied = ref('');
function position(maxMs = 9000) {
  geoDenied.value = '';
  return new Promise((resolve) => {
    if (!navigator.geolocation) { geoDenied.value = 'Ce navigateur ne donne pas la position.'; return resolve(null); }
    let best = null;
    let id = null;
    const done = () => { if (id !== null) navigator.geolocation.clearWatch(id); clearTimeout(t); resolve(best); };
    const t = setTimeout(done, maxMs);
    id = navigator.geolocation.watchPosition((p) => {
      if (!best || p.coords.accuracy < best.accuracy) best = { lat: p.coords.latitude, lng: p.coords.longitude, accuracy: p.coords.accuracy };
      if (best.accuracy <= 40) done();
    }, (e) => {
      geoDenied.value = e && e.code === 1 ? 'Localisation refusée : autorisez-la pour ce site dans le navigateur (et activez la localisation du téléphone).' : 'Position introuvable : activez la localisation (GPS) du téléphone.';
      done();
    }, { enableHighAccuracy: true, timeout: maxMs, maximumAge: 0 });
  });
}
// Pointage : QR de la caisse principale (ou son code à 6 chiffres), ou position seule ; toujours dans le rayon
const punchOpen = ref(false);
const punchResult = ref('');
const punchError = ref('');
const gpsStep = ref('');
function punch() { punchResult.value = ''; punchError.value = ''; punchOpen.value = true; }
async function sendPunch(mode, url, body) {
  busy.value = mode;
  punchError.value = '';
  try {
    const r = await api.post(url, body);
    punchResult.value = `${r.kind === 'in' ? 'Arrivée' : 'Départ'} enregistré(e) à ${r.at.slice(11, 16)} : ${r.where}.`;
    ui.toast(punchResult.value, !!r.flag);
    load();
  } catch (e) {
    punchError.value = e.message || 'Pointage impossible.';
    punchResult.value = punchError.value;
  } finally { busy.value = false; }
}
async function punchWith(qrPayload) {
  punchOpen.value = false;
  busy.value = 'qr';
  const geo = await position();
  if (!geo) { busy.value = false; punchError.value = geoDenied.value + ' Le pointage n\'est possible qu\'à la pharmacie.'; return; }
  await sendPunch('qr', '/me/punch', { geo, qrPayload, kind: isIn.value ? 'OUT' : 'IN' });
}
async function punchGps() {
  punchResult.value = '';
  punchError.value = '';
  busy.value = 'gps';
  gpsStep.value = 'Recherche de votre position...';
  const geo = await position();
  if (!geo) { busy.value = false; punchError.value = geoDenied.value + ' Ou scannez le QR de la caisse principale.'; return; }
  gpsStep.value = 'Pointage...';
  await sendPunch('gps', '/me/punch-position', { geo, kind: isIn.value ? 'OUT' : 'IN' });
}
async function askLeave() {
  const f = await ui.form({ title: 'Demander un congé', icon: 'clock', message: `Solde : <b>${d.value.employee.LeaveBalance ?? '-'} jour(s)</b>. Les dimanches et jours fériés ne comptent pas.`, fields: [
    { key: 'type', label: 'Type', type: 'select', value: 'Congé payé', options: d.value.leaveTypes }, { key: 'from', label: 'Du', type: 'date', value: todayStr() }, { key: 'to', label: 'Au (inclus)', type: 'date', value: todayStr() }, { key: 'reason', label: 'Motif' }], okLabel: 'Envoyer' });
  if (!f) return;
  const r = await ui.run('Envoi...', () => api.post('/me/leaves', f));
  if (r) { ui.toast(`Demande envoyée : ${r.days} jour(s) ouvrable(s).`); tab.value = 'leaves'; load(); }
}
async function askAdvance() {
  const f = await ui.form({ title: 'Demander une avance', icon: 'wallet', message: 'Elle sera retenue sur votre prochain bulletin.', fields: [{ key: 'amount', label: 'Montant', type: 'number' }, { key: 'reason', label: 'Motif' }], okLabel: 'Envoyer' });
  if (f && await ui.run('Envoi...', () => api.post('/me/advances', f))) { ui.toast('Demande envoyée au responsable.'); load(); }
}
const planMode = ref('list');
const myMonth = ref(null);
const mShift = (m, k) => new Date(Date.UTC(Number(m.slice(0, 4)), Number(m.slice(5, 7)) - 1 + k, 1)).toISOString().slice(0, 7);
async function loadMyMonth(m) { planMode.value = 'month'; const r = await ui.run('Planning...', () => api.get('/me/planning-month', { month: m || (myMonth.value ? myMonth.value.month : new Date().toISOString().slice(0, 7)) })); if (r) myMonth.value = r; }
const myCells = computed(() => {
  if (!myMonth.value) return [];
  const m = myMonth.value.month, y = Number(m.slice(0, 4)), mo = Number(m.slice(5, 7));
  const first = new Date(Date.UTC(y, mo - 1, 1)), lead = (first.getUTCDay() + 6) % 7, n = new Date(Date.UTC(y, mo, 0)).getUTCDate();
  const out = [];
  for (let i = 0; i < lead; i++) out.push({ key: 'b' + i });
  for (let dd = 1; dd <= n; dd++) {
    const date = `${m}-${String(dd).padStart(2, '0')}`;
    const lv = myMonth.value.leaves.find((l) => l.DateFrom <= date && l.DateTo >= date);
    out.push({ key: date, date, day: dd, sun: (lead + dd - 1) % 7 === 6, hol: (myMonth.value.holidays.find((h) => h.Date === date) || {}).Name || '', leave: lv ? lv.Type + (lv.Status === 'Pending' ? ' (demandé)' : '') : '', rows: myMonth.value.rows.filter((r) => r.Date === date) });
  }
  return out;
});
const myMonthHours = computed(() => { if (!myMonth.value) return ''; const mi = myMonth.value.rows.reduce((a, r) => { const [h1, m1] = r.Start.split(':').map(Number), [h2, m2] = r.End.split(':').map(Number); let d0 = (h2 * 60 + m2) - (h1 * 60 + m1); if (d0 <= 0) d0 += 1440; return a + d0; }, 0); return Math.floor(mi / 60) + ' h ' + String(mi % 60).padStart(2, '0'); });
const SLOTS = [['morning', 'Matin'], ['afternoon', 'Après-midi'], ['evening', 'Soir'], ['night', 'Nuit']];
const DAYS_FR = ['Lundi', 'Mardi', 'Mercredi', 'Jeudi', 'Vendredi', 'Samedi', 'Dimanche'];
const avail = ref(null);
async function availability() { const r = await ui.run('Chargement...', () => api.get('/me/availability')); if (r) avail.value = { a: { slots: {}, ...r.availability }, newDate: '' }; }
const slotPref = (d, sl) => ((avail.value.a.slots || {})[d] || {})[sl] || '';
function cycleSlot(d, sl) {
  const a = avail.value.a; a.slots = a.slots || {}; a.slots[d] = { ...(a.slots[d] || {}) };
  const cur = a.slots[d][sl] || ''; a.slots[d][sl] = cur === '' ? 'prefer' : cur === 'prefer' ? 'avoid' : '';
  const prefs = (x) => Object.entries(a.slots).filter(([, v]) => Object.values(v).includes(x)).map(([k]) => Number(k));
  a.prefer = prefs('prefer'); a.avoid = prefs('avoid').filter((x) => !a.prefer.includes(x));
}
function toggleOff(d) { const a = avail.value.a; a.off = (a.off || []).includes(d) ? a.off.filter((x) => x !== d) : [...(a.off || []), d]; }
function addImpossible() { const a = avail.value.a; a.impossible = [...new Set([...(a.impossible || []), avail.value.newDate])].sort(); avail.value.newDate = ''; }
async function saveAvail() { if (await ui.run('Envoi...', async () => { await api.post('/me/availability', { availability: avail.value.a }); return true; })) { ui.toast('Disponibilités enregistrées.'); avail.value = null; } }
async function openSlip(s) { const r = await ui.run('Bulletin...', () => api.get('/me/slips/' + s.SlipID)); if (r) printPayslip(r.slip, session.settings); }
async function saveCode() { if (await ui.run('Enregistrement...', () => api.post('/me/code', { code: code1.value }))) { codeOpen.value = false; ui.toast('Votre code est enregistré.'); } }
</script>

<style scoped>
.viewSw { display: inline-flex; gap: 4px; padding: 3px; border-radius: 10px; background: var(--softer); border: 1px solid var(--line); margin-bottom: 8px; }
.viewSw button { border: none; background: transparent; padding: 5px 14px; border-radius: 8px; font-weight: 700; cursor: pointer; color: var(--ink); }
.viewSw button.on { background: var(--brand); color: #fff; }
.myCal { display: grid; grid-template-columns: repeat(7, 1fr); gap: 4px; }
.mcH { text-align: center; font-size: 11px; font-weight: 700; color: var(--muted); }
.mcD { min-height: 74px; border: 1px solid var(--line); border-radius: 8px; padding: 4px; display: flex; flex-direction: column; gap: 2px; font-size: 11px; background: var(--card); }
.mcD.empty { border: none; background: transparent; } .mcD.sun { background: var(--softer); } .mcD.hol { background: #EEF3F1; }
.mcD.today { outline: 2px solid var(--brand); }
.mcSlot { background: #E6F4EC; color: #1F5E3A; border-radius: 5px; padding: 1px 4px; font-weight: 700; font-size: 10.5px; }
.mcSlot.guard { background: #FBE7C6; color: #7A5200; }
.mcHol { color: var(--price); font-weight: 700; } .mcLeave { color: #7A5200; font-weight: 700; }
@media (max-width: 600px) { .mcD { min-height: 58px; font-size: 10px; } .mcSlot { font-size: 9.5px; padding: 0 2px; } }

.avT td, .avT th { text-align: center; } .avT td:first-child { text-align: left; }
.avBtn { min-width: 80px; border: 1px solid var(--line2); background: var(--card); border-radius: 8px; padding: 5px 8px; font-size: 12.5px; font-weight: 700; cursor: pointer; color: var(--muted); }
.avBtn.prefer { background: #E6F4EC; border-color: #8EBD9D; color: #1F5E3A; }
.avBtn.avoid { background: #FDF0D5; border-color: #E9B449; color: #7A5200; }
.avBtn:disabled { opacity: .35; }

.meGrid { display: grid; grid-template-columns: minmax(280px, 1fr) 1.3fr; gap: 14px; }
@media (max-width: 900px) { .meGrid { grid-template-columns: 1fr; } }
.clockCard { text-align: center; background: radial-gradient(80% 60% at 100% 0%, rgba(250, 213, 100, .14), transparent 70%), radial-gradient(70% 60% at 0% 100%, rgba(142, 189, 157, .16), transparent 70%), var(--card); }
.clockNow { font-family: 'Sora', sans-serif; font-size: 42px; font-weight: 800; letter-spacing: -1px; color: var(--brand); font-variant-numeric: tabular-nums; }
.clockDate { color: var(--muted); text-transform: capitalize; margin-bottom: 12px; }
.stateTag { display: inline-flex; align-items: center; gap: 8px; border-radius: 99px; padding: 5px 12px; font-size: 12.5px; font-weight: 700; background: var(--softer); }
.stateTag .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--muted); }
.stateTag.in .dot { background: #3E8A86; animation: ping 1.8s infinite; }
@keyframes ping { 0% { box-shadow: 0 0 0 0 rgba(62, 138, 134, .6); } 80%, 100% { box-shadow: 0 0 0 9px rgba(62, 138, 134, 0); } }
.punchBtn { margin: 16px auto 8px; width: 100%; max-width: 320px; display: flex; align-items: center; justify-content: center; gap: 12px; border: 0; border-radius: 16px; padding: 16px 18px; font-size: 17px; font-weight: 800; color: #fff; cursor: pointer; }
.punchBtn span, .gpsBtn span { display: flex; flex-direction: column; align-items: flex-start; text-align: left; }
.punchBtn small, .gpsBtn small { font-size: 11.5px; font-weight: 600; opacity: .85; }
.gpsBtn { margin: 0 auto 10px; width: 100%; max-width: 320px; display: flex; align-items: center; justify-content: center; gap: 10px; border: 1.5px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 14px; padding: 11px 16px; font-size: 14.5px; font-weight: 800; cursor: pointer; }
.gpsBtn:disabled, .punchBtn:disabled { opacity: .6; cursor: default; }
.punchErr { display: flex; gap: 7px; align-items: flex-start; text-align: left; max-width: 360px; margin: 4px auto 8px; padding: 9px 12px; border-radius: 10px; background: var(--bad-bg); color: var(--bad-ink); font-size: 13px; }
.punchBtn.in { background: linear-gradient(120deg, #1B475D, #2E6E7E); box-shadow: 0 12px 26px rgba(27, 71, 93, .3); }
.punchBtn.out { background: linear-gradient(120deg, #B45309, #D97706); }
.todayLine { font-size: 13.5px; }
.punchList { display: flex; gap: 5px; justify-content: center; flex-wrap: wrap; margin-top: 8px; }
.dayRow { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; padding: 7px 0; border-bottom: 1px solid var(--line); font-size: 13px; }
.pinIn { text-align: center; font-size: 22px !important; letter-spacing: 8px; }
h4 { margin: 16px 0 6px; font-size: 13px; }
</style>
