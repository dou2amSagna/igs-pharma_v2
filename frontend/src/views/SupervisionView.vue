<template>
  <PageHead title="Supervision" sub="État des ordinateurs de la pharmacie dans IGS Pharma et vidéosurveillance des locaux, depuis le logiciel.">
    <button class="btn secondary" @click="loadAll"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div class="seg mb14" role="tablist">
    <button role="tab" :class="{ on: tab === 'postes' }" @click="setTab('postes')"><AppIcon name="monitor" :size="15" />Postes ({{ onlineCount }}/{{ stations.length }} en ligne)</button>
    <button role="tab" :class="{ on: tab === 'cams' }" @click="setTab('cams')"><AppIcon name="video" :size="15" />Caméras ({{ cams.length }})</button>
  </div>

  <!-- ============================================================ postes -->
  <template v-if="tab === 'postes'">
    <div v-if="!loaded" class="skel" style="height:260px"></div>
    <div v-else-if="!stations.length" class="card"><div class="cardBody empty">Aucun poste n'a encore signalé sa présence. Chaque ordinateur connecté à IGS Pharma apparaît ici en moins d'une minute.</div></div>
    <div v-else class="supGrid">
      <div v-for="p in stations" :key="p.id" class="card supP" :class="{ off: !p.online }">
        <div class="cardBody">
          <div class="supH">
            <span class="supDot" :title="p.online ? 'En ligne' : 'Hors ligne'"></span><b>{{ p.name }}</b>
            <small v-if="p.id === me" class="pill">ce poste</small>
            <span class="sp"></span><small class="ip">{{ p.ip || '' }}</small>
            <button class="rowBtn" title="Renommer le poste" @click="rename(p)"><AppIcon name="edit" :size="13" /></button>
          </div>
          <div class="tRow"><span>État</span><b>{{ p.online ? 'En ligne' : 'Hors ligne' }}</b></div>
          <div class="tRow"><span>Utilisateur</span><b>{{ p.online ? (p.userName || '—') : '—' }}</b></div>
          <div class="tRow"><span>Écran IGS ouvert</span><b>{{ p.online ? (p.page || '—') : '—' }}</b></div>
          <div class="tRow"><span>Dernière activité</span><b>{{ ago(p.lastSeenAt) }}<template v-if="!p.online && p.userName"> · {{ p.userName }}</template></b></div>
          <div class="tRow"><span>Caisse</span><b>{{ p.cash || '—' }}</b></div>
          <div class="tRow"><span>Impression</span><b>{{ p.printer || '—' }}</b></div>
          <div class="tRow"><span>Tiroir-caisse</span><b>{{ p.drawer || '—' }}</b></div>
          <div class="tRow"><span>Navigateur</span><b :title="p.userAgent">{{ browser(p.userAgent) }}</b></div>
          <div class="tRow"><span>Version IGS</span><b>{{ p.version || '—' }}</b></div>
          <div class="supRdp">
            <AppIcon name="pos" :size="15" /><span class="sp">Bureau à distance</span>
            <a v-if="p.remoteUrl && p.online" class="btn primary sm" :href="p.remoteUrl" target="_blank" rel="noopener" @click="remoteLog(p)">Prendre la main</a>
            <span v-else-if="!p.online" class="pill">poste éteint</span>
            <button class="btn ghost sm" @click="remoteEdit(p)">{{ p.remoteUrl ? 'Lien' : 'Configurer' }}</button>
          </div>
          <div class="supActs">
            <template v-if="p.online">
              <button class="btn secondary sm" @click="command(p, 'MESSAGE')"><AppIcon name="chat" :size="13" />Message</button>
              <button v-if="p.id !== me && p.userName" class="btn ghost sm" @click="command(p, 'LOGOUT')">Fermer la session</button>
              <button v-if="p.id !== me" class="btn ghost sm" @click="command(p, 'LOCK')"><AppIcon name="lock" :size="13" />Verrouiller</button>
              <span v-if="p.commandPending" class="pill warn">ordre en cours d'envoi</span>
            </template>
            <button v-else class="btn ghost sm" @click="removeStation(p)"><AppIcon name="trash" :size="13" />Retirer</button>
          </div>
        </div>
      </div>
    </div>
    <div class="card mt14"><div class="cardBody"><b>Bureau à distance en direct avec Chrome Remote Desktop</b>
      <ol class="supLaw">
        <li>Sur chaque ordinateur de la pharmacie, ouvrez Chrome sur <b>remotedesktop.google.com/access</b>, connectez-vous avec le compte Google de la pharmacie, installez « Chrome Remote Desktop » et choisissez un code PIN (6 chiffres ou plus).</li>
        <li>Depuis votre téléphone ou votre PC, sur la même page, cliquez sur l'ordinateur : copiez l'adresse affichée et collez-la ici avec « Configurer ».</li>
        <li>« Prendre la main » ouvre l'écran du poste en direct dans un nouvel onglet ; tapez le PIN. Sur téléphone, l'application Chrome Remote Desktop s'ouvre.</li>
        <li>Prévenez le personnel par écrit : chaque prise en main, message, fermeture de session et verrouillage est noté dans le journal d'audit.</li>
      </ol></div></div>
    <p class="fHint">Les cartes suivent l'activité dans IGS Pharma (signal du poste toutes les 20 secondes, une fois par minute si l'onglet est en arrière-plan). L'écran du poste passe par Chrome Remote Desktop, qui ne peut pas s'afficher à l'intérieur d'une autre page (sécurité de Google). Le code PIN reste dans Chrome Remote Desktop, jamais dans IGS.</p>
  </template>

  <!-- ============================================================ caméras -->
  <template v-if="tab === 'cams'">
    <div class="camBar">
      <button class="btn primary" @click="kit"><AppIcon name="layers" :size="15" />Kit 8 caméras</button>
      <button class="btn secondary" @click="editCam()"><AppIcon name="plus" :size="15" />Ajouter une caméra</button>
      <span v-if="cams.length" class="camLive"><i></i>EN DIRECT</span>
      <span class="sp"></span>
      <span class="fHint" style="margin:0">Mosaïque</span>
      <button v-for="n in [2, 3, 4]" :key="n" class="btn sm" :class="cols === n && !big ? 'primary' : 'secondary'" @click="cols = n; big = ''">{{ n === 4 ? '2 × 4' : n + ' × ' + n }}</button>
    </div>
    <div v-if="!cams.length" class="card"><div class="cardBody empty">Aucune caméra. « Kit 8 caméras » crée les 8 emplacements types (entrée, vitrine, comptoirs, caisse, réserve, réfrigérateur, arrière-boutique), en simulation ou sur les 8 voies de votre enregistreur.</div></div>
    <div v-else class="camGrid" :class="{ big: !!big }" :style="big ? '' : { gridTemplateColumns: 'repeat(' + cols + ', minmax(0, 1fr))' }">
      <div v-for="c in cams.filter((x) => !big || x.id === big)" :key="c.id" class="camBox">
        <div class="camView" :title="big ? 'Revenir à la mosaïque' : 'Agrandir'" @click="big = big ? '' : c.id">
          <canvas v-if="c.kind === 'DEMO'" :data-cam="c.id"></canvas>
          <img v-else-if="c.kind === 'MJPEG'" :src="c.url" :alt="c.name" @error="camErr(c)">
          <img v-else-if="c.kind === 'SNAPSHOT'" :src="snap(c)" :alt="c.name" @error="camErr(c)">
          <video v-else-if="c.kind === 'HLS'" :src="c.url" autoplay muted playsinline @error="camErr(c)"></video>
          <div v-else class="camNo"><AppIcon name="cctv" :size="28" /><span>Page de l'enregistreur</span><a class="btn secondary sm" :href="c.url" target="_blank" rel="noopener" @click.stop>Ouvrir</a></div>
          <div v-if="errors[c.id]" class="camErr">Flux indisponible : vérifiez l'adresse, le réseau (même Wi-Fi que l'enregistreur) et qu'elle commence par https:// si IGS est ouvert en https.</div>
        </div>
        <div class="camCap"><span class="camT"><b>{{ c.channel ? c.channel + '. ' : '' }}{{ c.name }}</b><small>{{ c.location ? c.location + ' · ' : '' }}{{ KIND[c.kind] }}</small></span>
          <button class="rowBtn" title="Modifier" @click="editCam(c)"><AppIcon name="edit" :size="14" /></button>
          <button class="rowBtn del" title="Retirer" @click="removeCam(c)"><AppIcon name="trash" :size="14" /></button></div>
      </div>
    </div>
    <div class="card mt14"><div class="cardBody"><b>Avant d'installer des caméras</b>
      <ul class="supLaw">
        <li>Informer le personnel par écrit et afficher un panneau « Établissement placé sous vidéosurveillance » à l'entrée.</li>
        <li>Faire la déclaration auprès de la Commission de protection des données personnelles (CDP) du Sénégal.</li>
        <li>Filmer les zones de vente, de caisse, de stock et l'entrée : jamais les vestiaires, toilettes ou salle de pause ; pas d'enregistrement du son.</li>
        <li>Conserver les images pour une durée limitée et réserver l'accès aux personnes autorisées : chaque ouverture de cette page est notée dans le journal d'audit.</li>
      </ul></div></div>
    <p class="fHint">MJPEG / instantané : adresse HTTP de la caméra IP ou de l'enregistreur (NVR/DVR) ; HLS : flux web de l'enregistreur (lu par Safari et les téléphones) ; « Page de l'enregistreur » : son interface web ou son lien cloud. Le navigateur affiche le flux directement : sur le réseau de la pharmacie une adresse locale (192.168…) suffit ; hors de la pharmacie, il faut l'accès à distance de l'enregistreur (adresse https).</p>
  </template>
</template>

<script setup>
// Supervision (droit « supervision:access », titulaire par défaut) : postes de la pharmacie (état, message, fermeture
// de session, verrouillage, prise en main par Chrome Remote Desktop) et mosaïque des caméras.
import { ref, computed, reactive, onMounted, onBeforeUnmount, nextTick, watch } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { java } from '../api.js';
import { useUi } from '../stores/ui.js';
import { myStationId } from '../utils/workstation.js';

const KIND = { DEMO: 'simulation', MJPEG: 'MJPEG', SNAPSHOT: 'instantané', HLS: 'HLS', LINK: 'page de l\'enregistreur' };
const ui = useUi();
const tab = ref('postes');
const stations = ref([]);
const cams = ref([]);
const loaded = ref(false);
const cols = ref(3);
const big = ref('');
const tick = ref(0);
const errors = reactive({});
const me = ref(myStationId());
const now = ref(Date.now());
const onlineCount = computed(() => stations.value.filter((p) => p.online).length);
let poll = null;
let anim = null;

async function loadStations() { try { stations.value = await java.get('/supervision/stations'); me.value = myStationId(); } catch (e) { ui.error(e); } finally { loaded.value = true; } }
async function loadCams() { try { cams.value = await java.get('/supervision/cameras'); } catch (e) { ui.error(e); } }
function loadAll() { loadStations(); loadCams(); }
function setTab(t) { tab.value = t; java.post('/supervision/log?view=' + (t === 'cams' ? 'cameras' : 'postes')).catch(() => {}); if (t === 'cams') nextTick(draw); }

function ago(t) {
  const s = Math.round((now.value - new Date(t).getTime()) / 1000);
  if (s < 10) return 'à l\'instant';
  if (s < 60) return 'il y a ' + s + ' s';
  if (s < 3600) return 'il y a ' + Math.round(s / 60) + ' min';
  if (s < 86400) return 'il y a ' + Math.round(s / 3600) + ' h';
  return new Date(t).toLocaleString('fr-FR', { dateStyle: 'short', timeStyle: 'short' });
}
function browser(ua) {
  const u = String(ua || '');
  const b = /Edg\//.test(u) ? 'Edge' : /OPR\//.test(u) ? 'Opera' : /Chrome\//.test(u) ? 'Chrome' : /Firefox\//.test(u) ? 'Firefox' : /Safari\//.test(u) ? 'Safari' : '—';
  const os = /Windows/.test(u) ? 'Windows' : /Android/.test(u) ? 'Android' : /iPhone|iPad/.test(u) ? 'iOS' : /Mac OS/.test(u) ? 'macOS' : /Linux/.test(u) ? 'Linux' : '';
  return os ? b + ' · ' + os : b;
}

async function rename(p) {
  const name = await ui.prompt('Nom du poste', 'Nom affiché (ex. Caisse 1, Comptoir 2, Bureau)', p.name, { required: true });
  if (!name || !name.trim()) return;
  const r = await ui.run('Enregistrement...', () => java.put('/supervision/stations/' + p.id, { name: name.trim(), remoteUrl: p.remoteUrl || null }));
  if (r) loadStations();
}
async function remoteEdit(p) {
  const url = await ui.prompt('Accès à distance : ' + p.name, 'Lien Chrome Remote Desktop du poste', p.remoteUrl || 'https://remotedesktop.google.com/access',
    { okLabel: 'Enregistrer', hint: 'remotedesktop.google.com/access, puis l\'ordinateur : copiez l\'adresse. Le code PIN reste dans Chrome Remote Desktop, jamais dans IGS. Laissez vide pour retirer le lien.' });
  if (url === null) return;
  const u = url.trim() === 'https://remotedesktop.google.com/access' ? '' : url.trim();
  if (u && !u.startsWith('https://remotedesktop.google.com/')) { ui.toast('Le lien doit commencer par https://remotedesktop.google.com/', true); return; }
  const r = await ui.run('Enregistrement...', () => java.put('/supervision/stations/' + p.id, { name: p.name, remoteUrl: u || null }));
  if (r) { ui.toast('Lien d\'accès à distance enregistré pour ' + p.name + '.'); loadStations(); }
}
function remoteLog(p) { java.post('/supervision/log?view=remote&stationId=' + p.id).catch(() => {}); }

async function command(p, action) {
  let text = null;
  if (action === 'MESSAGE') {
    text = await ui.prompt('Message à ' + p.name, 'Message affiché sur le poste' + (p.userName ? ' (utilisateur : ' + p.userName + ')' : ''), '', { type: 'textarea', okLabel: 'Envoyer', required: true });
    if (!text || !text.trim()) return;
  } else {
    const choice = await ui.ask({ title: (action === 'LOGOUT' ? 'Fermer la session sur ' : 'Verrouiller ') + p.name, icon: 'lock',
      message: (p.userName ? '<b>' + p.userName.replace(/[<>&]/g, '') + '</b> sera déconnecté(e). ' : '') + 'Le panier en cours est mis en attente, rien n\'est perdu. L\'ordre arrive sur le poste en moins de 20 secondes.',
      buttons: [{ label: 'Annuler', value: false, cls: 'secondary' }, { label: 'Confirmer', value: true, cls: 'danger' }] });
    if (choice !== true) return;
  }
  const r = await ui.run('Envoi...', () => java.post('/supervision/stations/' + p.id + '/command', { action, text }));
  if (r) { ui.toast(action === 'MESSAGE' ? 'Message envoyé à ' + p.name + '.' : 'Ordre envoyé à ' + p.name + '.'); loadStations(); }
}
async function removeStation(p) {
  if (!(await ui.confirm('Retirer le poste', 'Retirer <b>' + p.name.replace(/[<>&]/g, '') + '</b> de la liste ? Il réapparaîtra s\'il se reconnecte.', 'Retirer', true))) return;
  const r = await ui.run('Suppression...', () => java.del('/supervision/stations/' + p.id).then(() => true));
  if (r) loadStations();
}

/* ---------------------------------------------------------------- caméras */
const snap = (c) => c.url + (c.url.includes('?') ? '&' : '?') + 't=' + tick.value;
function camErr(c) { errors[c.id] = true; }
async function editCam(c) {
  const f = await ui.form({ title: c ? 'Modifier la caméra' : 'Ajouter une caméra', icon: 'video',
    message: 'MJPEG / instantané : adresse HTTP de la caméra IP ou de l\'enregistreur ; HLS : flux web de l\'enregistreur (NVR/DVR) ; page de l\'enregistreur : son interface web. L\'adresse n\'est jamais écrite dans le journal.',
    fields: [
      { key: 'name', label: 'Nom', value: c ? c.name : '', required: true },
      { key: 'location', label: 'Emplacement', value: c ? c.location || '' : '' },
      { key: 'kind', label: 'Type de flux', type: 'select', value: c ? c.kind : 'MJPEG', options: Object.entries(KIND).map(([value, label]) => ({ value, label })) },
      { key: 'url', label: 'Adresse du flux (vide pour une simulation)', value: c ? c.url || '' : 'http://192.168.1.50/video.mjpg' },
      { key: 'channel', label: 'Voie / numéro (optionnel)', type: 'number', value: c && c.channel ? c.channel : '' }
    ], okLabel: 'Enregistrer' });
  if (!f) return;
  const body = { name: String(f.name || '').trim(), location: f.location || null, kind: f.kind, url: f.kind === 'DEMO' ? null : String(f.url || '').trim(), channel: f.channel ? Number(f.channel) : null };
  if (!body.name) { ui.toast('Nom obligatoire.', true); return; }
  const r = await ui.run('Enregistrement...', () => (c ? java.put('/supervision/cameras/' + c.id, body) : java.post('/supervision/cameras', body)));
  if (r) { delete errors[r.id]; await loadCams(); nextTick(draw); }
}
async function removeCam(c) {
  if (!(await ui.confirm('Retirer la caméra', 'Retirer <b>' + c.name.replace(/[<>&]/g, '') + '</b> ?', 'Retirer', true))) return;
  const r = await ui.run('Suppression...', () => java.del('/supervision/cameras/' + c.id).then(() => true));
  if (r) { if (big.value === c.id) big.value = ''; loadCams(); }
}
async function kit() {
  const f = await ui.form({ title: 'Installer le kit de 8 caméras', icon: 'layers',
    message: 'Crée les 8 caméras (entrée, vitrine, 2 comptoirs, caisse, réserve, réfrigérateur, arrière-boutique) et les affiche en mosaïque de 8, en direct. Les caméras existantes sont remplacées.',
    fields: [
      { key: 'source', label: 'Source', type: 'select', value: 'DEMO', options: [{ value: 'DEMO', label: 'Caméras simulées (essai)' }, { value: 'NVR', label: 'Enregistreur 8 voies (NVR/DVR)' }] },
      { key: 'template', label: 'Adresse modèle de l\'enregistreur ({n} = voie 1 à 8)', value: 'http://192.168.1.100/cgi-bin/snapshot.cgi?channel={n}' },
      { key: 'kind', label: 'Type de flux', type: 'select', value: 'SNAPSHOT', options: [{ value: 'SNAPSHOT', label: 'Instantané' }, { value: 'MJPEG', label: 'MJPEG' }, { value: 'HLS', label: 'HLS' }] }
    ], okLabel: 'Installer' });
  if (!f) return;
  if (f.source === 'NVR' && !/\{n\}/.test(f.template || '')) { ui.toast('L\'adresse modèle doit contenir {n}.', true); return; }
  const r = await ui.run('Installation...', () => java.post('/supervision/cameras/kit', { source: f.source, template: f.source === 'NVR' ? f.template : null, kind: f.source === 'NVR' ? f.kind : null }));
  if (r) { cams.value = r; cols.value = 4; big.value = ''; Object.keys(errors).forEach((k) => delete errors[k]); ui.toast('Kit 8 caméras installé.'); nextTick(draw); }
}

/** Caméra simulée : image de pharmacie animée (essai sans matériel). */
function draw() {
  document.querySelectorAll('canvas[data-cam]').forEach((cv) => {
    const cam = cams.value.find((x) => x.id === cv.dataset.cam);
    if (!cam) return;
    const W = cv.width = cv.clientWidth || 320; const H = cv.height = Math.round(W * 9 / 16);
    const x = cv.getContext('2d'); const t = Date.now() / 1000; const seed = (cam.channel || cam.name.length) * 1.7;
    const g = x.createLinearGradient(0, 0, 0, H); g.addColorStop(0, '#3a4148'); g.addColorStop(1, '#1d2226'); x.fillStyle = g; x.fillRect(0, 0, W, H);
    x.fillStyle = '#4a535b'; x.fillRect(0, H * 0.62, W, H * 0.38);
    x.fillStyle = '#56606a'; for (let i = 0; i < 4; i++) x.fillRect(W * (0.08 + i * 0.23), H * 0.18, W * 0.17, H * 0.4);
    x.fillStyle = '#6b7680'; for (let i = 0; i < 4; i++) for (let j = 0; j < 3; j++) x.fillRect(W * (0.09 + i * 0.23), H * (0.22 + j * 0.12), W * 0.15, 3);
    x.fillStyle = '#7c6a55'; x.fillRect(W * 0.1, H * 0.6, W * 0.8, H * 0.08);
    const px = (0.5 + 0.35 * Math.sin(t * 0.4 + seed)) * W; const py = H * 0.5;
    x.fillStyle = '#2c3238'; x.beginPath(); x.arc(px, py - H * 0.12, H * 0.05, 0, 7); x.fill(); x.fillRect(px - H * 0.05, py - H * 0.07, H * 0.1, H * 0.16);
    x.fillStyle = 'rgba(0,0,0,.55)'; x.fillRect(0, 0, W, 22); x.fillStyle = '#fff'; x.font = '12px monospace';
    x.fillText(cam.name.toUpperCase() + '  ' + new Date().toLocaleString('fr-FR'), 8, 15);
    if (Math.floor(t) % 2) { x.fillStyle = '#e53935'; x.beginPath(); x.arc(W - 40, 11, 5, 0, 7); x.fill(); x.fillStyle = '#fff'; x.fillText('REC', W - 32, 15); }
  });
}
watch([cols, big], () => nextTick(draw));

onMounted(() => {
  loadAll();
  java.post('/supervision/log?view=postes').catch(() => {});
  poll = setInterval(() => { now.value = Date.now(); if (tab.value === 'postes') loadStations(); }, 10000);
  let n = 0;
  anim = setInterval(() => { if (tab.value !== 'cams') return; if (++n % 3 === 0) tick.value++; draw(); }, 333);
});
onBeforeUnmount(() => { clearInterval(poll); clearInterval(anim); });
</script>

<style scoped>
.seg { display: inline-flex; gap: 4px; padding: 4px; border: 1px solid var(--line); border-radius: 12px; background: var(--card); }
.seg button { display: inline-flex; align-items: center; gap: 6px; border: none; background: none; padding: 8px 14px; border-radius: 9px; font-weight: 700; font-size: 13px; color: var(--muted); cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; }
.mt14 { margin-top: 14px; }
.sp { flex: 1; }
.empty { color: var(--muted); font-size: 13.5px; }
.supGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(290px, 1fr)); gap: 12px; }
.supP .cardBody { display: grid; gap: 5px; }
.supP.off { opacity: .72; }
.supH { display: flex; align-items: center; gap: 7px; margin-bottom: 4px; }
.supH b { font-size: 14.5px; }
.supH .ip { color: var(--muted); font-size: 11.5px; }
.supDot { width: 10px; height: 10px; border-radius: 50%; background: #2fa565; box-shadow: 0 0 0 3px rgba(47, 165, 101, .18); flex: none; }
.supP.off .supDot { background: #9aa3ab; box-shadow: none; }
.tRow { display: flex; justify-content: space-between; gap: 10px; font-size: 12.5px; border-bottom: 1px dashed var(--line); padding: 3px 0; }
.tRow span { color: var(--muted); }
.tRow b { text-align: right; font-weight: 700; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 62%; }
.supRdp { display: flex; align-items: center; gap: 7px; margin-top: 8px; padding: 8px 10px; border-radius: 10px; background: var(--softer); font-size: 12.5px; font-weight: 700; }
.supActs { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 6px; align-items: center; }
.supLaw { margin: 8px 0 0; padding-left: 20px; display: grid; gap: 5px; font-size: 13px; color: var(--ink); }
.camBar { display: flex; gap: 8px; margin-bottom: 12px; flex-wrap: wrap; align-items: center; }
.camLive { display: inline-flex; align-items: center; gap: 6px; font-size: 11.5px; font-weight: 800; color: #d64545; letter-spacing: .05em; }
.camLive i { width: 8px; height: 8px; border-radius: 50%; background: #d64545; animation: blink 1s infinite; }
@keyframes blink { 50% { opacity: .2; } }
.camGrid { display: grid; gap: 10px; }
.camGrid.big { grid-template-columns: 1fr; }
.camBox { background: #11171b; border-radius: 12px; overflow: hidden; border: 1px solid var(--line); }
.camView { position: relative; aspect-ratio: 16 / 9; cursor: zoom-in; background: #1d2226; display: grid; place-items: center; }
.camGrid.big .camView { cursor: zoom-out; }
.camView canvas, .camView img, .camView video { width: 100%; height: 100%; object-fit: cover; display: block; }
.camNo { display: grid; justify-items: center; gap: 8px; color: #cfd8dc; font-size: 12.5px; }
.camErr { position: absolute; inset: auto 8px 8px 8px; background: rgba(214, 69, 69, .92); color: #fff; font-size: 11.5px; padding: 6px 8px; border-radius: 8px; }
.camCap { display: flex; align-items: center; gap: 8px; padding: 7px 10px; background: var(--card); color: var(--ink); }
.camT { flex: 1; min-width: 0; display: flex; flex-direction: column; line-height: 1.25; }
.camT b, .camT small { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.camCap b { font-size: 13px; }
.camCap small { color: var(--muted); font-size: 11.5px; }
</style>
