<template>
  <PageHead title="Gardes de la pharmacie" sub="Tour de garde de jour, de nuit et du dimanche, rappel avant chaque garde et affiche à partager sur WhatsApp.">
    <button v-if="canEdit" class="btn primary" @click="openForm()"><AppIcon name="plus" :size="15" />Nouvelle garde</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div v-if="up && (up.soon.length || up.current.length)" class="dutyAlerts">
    <div v-for="x in up.current" :key="'c' + x.DutyID" class="dutyAlert now"><AppIcon name="clock" :size="18" /><span><b>De garde en ce moment</b> · {{ x.Kind }} jusqu'au {{ fmtDate(x.DateTo) }} ({{ hours(x) }})</span><button class="btn secondary sm" @click="openPoster(x)">Affiche</button></div>
    <div v-for="x in up.soon" :key="'s' + x.DutyID" class="dutyAlert"><AppIcon name="alert" :size="18" /><span><b>{{ x.daysLeft === 1 ? 'Demain' : 'Dans ' + x.daysLeft + ' jours' }}</b> · {{ x.Kind }} du {{ fmtDate(x.DateFrom) }} au {{ fmtDate(x.DateTo) }}{{ x.SharedAt ? ' · affiche partagée' : ' · affiche pas encore partagée' }}</span><button class="btn primary sm" @click="openPoster(x)"><AppIcon name="whatsapp" :size="14" />Préparer l'affiche</button></div>
  </div>

  <div class="card mb14"><div class="cardBody rowFlex" style="gap:8px;flex-wrap:wrap">
    <button class="btn ghost sm" @click="year--; load()">◀</button><b>{{ year }}</b><button class="btn ghost sm" @click="year++; load()">▶</button>
    <select v-model="fKind" style="width:auto"><option value="">Toutes les gardes</option><option v-for="k in kinds" :key="k">{{ k }}</option></select>
    <span class="spacer"></span>
    <span class="fHint" style="margin:0">Rappel {{ up ? up.alertDays : 2 }} jours avant chaque garde.</span>
  </div></div>

  <div class="dutyGrid">
    <div class="card"><div class="cardHead"><h3>Calendrier {{ year }}</h3></div><div class="cardBody">
      <div class="calYear">
        <div v-for="mo in 12" :key="mo" class="calMonth"><b>{{ MONTHS[mo - 1] }}</b>
          <div class="calGrid"><span v-for="(dn, i) in ['L', 'M', 'M', 'J', 'V', 'S', 'D']" :key="i" class="dn">{{ dn }}</span>
            <span v-for="c in cells(mo)" :key="c.key" class="cd" :class="[c.cls, { today: c.date === todayStr() }]" :title="c.title" @click="c.duty ? openPoster(c.duty) : (canEdit && c.date ? openForm(null, c.date) : null)">{{ c.day }}</span></div></div>
      </div>
      <div class="legend"><span class="cd k-jour">1</span> Jour · <span class="cd k-nuit">1</span> Nuit · <span class="cd k-dim">1</span> Dimanche · <span class="cd k-24">1</span> 24 h / 24 · <span class="cd k-sem">1</span> Semaine</div>
    </div></div>
    <div class="card"><div class="cardHead"><h3>Gardes</h3></div>
      <p v-if="!shown.length" class="fHint" style="padding:12px">Aucune garde enregistrée{{ fKind ? ' de ce type' : '' }} en {{ year }}.</p>
      <div v-for="x in shown" :key="x.DutyID" class="dutyRow" :class="{ past: x.DateTo < todayStr() }">
        <span class="kindTag" :class="kindCls(x.Kind)">{{ x.Kind.replace('Garde ', '') }}</span>
        <div style="flex:1"><b>{{ x.DateFrom === x.DateTo ? fmtDate(x.DateFrom) : fmtDate(x.DateFrom) + ' → ' + fmtDate(x.DateTo) }}</b><small style="display:block;color:var(--muted)">{{ hours(x) }}{{ team(x).length ? ' · ' + team(x).join(', ') : '' }}{{ x.Notes ? ' · ' + x.Notes : '' }}{{ x.SharedAt ? ' · partagée le ' + fmtDate(x.SharedAt) : '' }}</small></div>
        <button class="rowBtn" title="Affiche WhatsApp" @click="openPoster(x)"><AppIcon name="whatsapp" :size="14" /></button>
        <template v-if="canEdit"><button class="rowBtn" title="Modifier" @click="openForm(x)"><AppIcon name="edit" :size="14" /></button><button class="rowBtn del" title="Supprimer" @click="remove(x)"><AppIcon name="trash" :size="14" /></button></template>
      </div>
    </div>
  </div>

  <!-- saisie d'une garde -->
  <AppModal v-if="form" :title="form.DutyID ? 'Modifier la garde' : 'Nouvelle garde'" icon="calendar" @close="form = null">
    <div class="fGrid">
      <div class="field full"><label>Type de garde</label><div class="kindPick"><button v-for="k in kinds" :key="k" :class="[{ on: form.Kind === k }, kindCls(k)]" @click="setKind(k)">{{ k.replace('Garde ', '') }}</button></div></div>
      <div class="field"><label>Du *</label><input v-model="form.DateFrom" type="date" @change="autoTo"></div>
      <div class="field"><label>Au</label><input v-model="form.DateTo" type="date"></div>
      <div class="field"><label>De</label><input v-model="form.StartTime" type="time"></div>
      <div class="field"><label>À</label><input v-model="form.EndTime" type="time"><small class="fHint">Une heure de fin plus tôt que le début : le lendemain matin. 00:00 → 00:00 : 24 h / 24.</small></div>
      <div class="field full"><label>Équipe de garde (facultatif)</label>
        <div class="teamPick"><label v-for="e in staff" :key="e" class="chk"><input v-model="form.Team" type="checkbox" :value="e"> {{ e }}</label><small v-if="!staff.length" class="fHint">Les fiches de l'espace RH apparaissent ici.</small></div></div>
      <div class="field full"><label>Note (affichée seulement dans le logiciel)</label><input v-model="form.Notes" type="text" placeholder="ex. tour de garde fixé par le syndicat des pharmaciens"></div>
    </div>
    <template #footer><button class="btn secondary" @click="form = null">Annuler</button><button class="btn primary" @click="save">Enregistrer</button></template>
  </AppModal>

  <!-- affiche à partager -->
  <AppModal v-if="poster" title="Affiche « Pharmacie de garde »" icon="whatsapp" size="xl" @close="poster = null">
    <div class="posterWrap">
      <div class="posterPrev"><img v-if="poster.url" :src="poster.url" alt="Affiche de garde"><div v-else class="skel" style="height:520px"></div></div>
      <div class="posterOpts">
        <div class="field"><label>Format</label><select v-model="poster.format" @change="render"><option value="status">Statut WhatsApp (1080 × 1920)</option><option value="poster">Affiche / message (A4)</option></select></div>
        <div class="field"><label>Couleurs</label><select v-model="poster.theme" @change="render"><option value="vert">Vert pharmacie</option><option value="igs">Couleurs IGS Pharma</option><option value="bleu">Bleu</option></select></div>
        <div class="field"><label>Nom affiché</label><input v-model="poster.name" @change="render"></div>
        <div class="field"><label>Adresse</label><input v-model="poster.address" @change="render"></div>
        <div class="field"><label>Téléphone</label><input v-model="poster.phone" @change="render"></div>
        <div class="field"><label>QR code</label><select v-model="poster.qrMode" @change="render"><option value="maps">Itinéraire (Google Maps)</option><option value="tel">Appeler la pharmacie</option><option value="wa">Écrire sur WhatsApp</option><option value="">Pas de QR code</option></select></div>
        <div class="field"><label>Photo de la pharmacie</label><div class="rowFlex" style="gap:6px"><button class="btn secondary sm" @click="photoEl.click()">{{ poster.photo ? 'Changer' : 'Choisir' }}</button><button v-if="poster.photo" class="btn ghost sm" @click="poster.photo = ''; render()">Retirer</button></div>
          <input ref="photoEl" type="file" accept="image/*" style="display:none" @change="pickPhoto"><small v-if="canEdit" class="fHint">La photo est gardée pour les prochaines affiches.</small></div>
        <label class="chk"><input v-model="poster.withTeam" type="checkbox" @change="render"> Afficher l'équipe de garde</label>
        <div class="shareBtns">
          <button class="btn primary" :disabled="!poster.blob" @click="share"><AppIcon name="whatsapp" :size="16" />Partager (WhatsApp, statut…)</button>
          <button class="btn secondary" :disabled="!poster.blob" @click="download"><AppIcon name="download" :size="15" />Télécharger l'image</button>
          <button class="btn ghost" @click="sendText"><AppIcon name="whatsapp" :size="15" />Message WhatsApp (texte)</button>
        </div>
        <p class="fHint">Sur téléphone, « Partager » ouvre WhatsApp : choisissez « Mon statut » ou une discussion. Sur ordinateur, téléchargez l'image puis ajoutez-la dans WhatsApp (Web ou application).</p>
      </div>
    </div>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useRoute } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { fmtDate, todayStr, assetUrl, fileToBase64 } from '../utils/format.js';
import { drawDutyPoster, canvasToBlob, dutyDates, dutyHours } from '../utils/dutyPoster.js';

const MONTHS = ['Janvier', 'Février', 'Mars', 'Avril', 'Mai', 'Juin', 'Juillet', 'Août', 'Septembre', 'Octobre', 'Novembre', 'Décembre'];
const session = useSession();
const ui = useUi();
const route = useRoute();
const canEdit = computed(() => session.isAdmin || session.user.role === 'Manager');
const year = ref(new Date().getFullYear());
const rows = ref([]), kinds = ref([]), defHours = ref({}), up = ref(null), staff = ref([]);
const fKind = ref('');
const form = ref(null), poster = ref(null), photoEl = ref(null);
const shown = computed(() => rows.value.filter((x) => !fKind.value || x.Kind === fKind.value));
const team = (x) => { try { return JSON.parse(x.Team || '[]'); } catch (e) { return []; } };
const hours = (x) => dutyHours(x).toLowerCase().replace('de ', 'de ').replace(' h', ' h');
const KCLS = { 'Garde de jour': 'k-jour', 'Garde de nuit': 'k-nuit', 'Garde du dimanche': 'k-dim', 'Garde 24 h / 24': 'k-24', 'Garde de la semaine': 'k-sem' };
const kindCls = (k) => KCLS[k] || '';

async function load() {
  const [r, u] = await Promise.all([api.get('/duties', { year: year.value }), api.get('/duties/upcoming').catch(() => null)]);
  rows.value = r.rows; kinds.value = r.kinds; defHours.value = r.hours; up.value = u;
}
function cells(mo) {
  const y = year.value, first = new Date(Date.UTC(y, mo - 1, 1)), lead = (first.getUTCDay() + 6) % 7, n = new Date(Date.UTC(y, mo, 0)).getUTCDate();
  const out = [];
  for (let i = 0; i < lead; i++) out.push({ key: 'b' + i, day: '' });
  for (let d = 1; d <= n; d++) {
    const date = `${y}-${String(mo).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
    const duty = rows.value.find((x) => x.DateFrom <= date && x.DateTo >= date);
    out.push({ key: date, day: d, date, duty, cls: duty ? kindCls(duty.Kind) : '', title: duty ? duty.Kind + ' · ' + dutyHours(duty).toLowerCase() : '' });
  }
  return out;
}
async function loadStaff() { if (staff.value.length) return; const r = await api.get('/hr/employees').catch(() => null); staff.value = r ? r.rows.map((e) => e.Name || [e.FirstName, e.LastName].join(' ')) : []; }
async function openForm(x, date) {
  await loadStaff();
  const k = x ? x.Kind : 'Garde de nuit';
  const [s0, e0] = defHours.value[k] || ['20:00', '08:00'];
  form.value = x ? { ...x, Team: team(x) } : { Kind: k, DateFrom: date || todayStr(), DateTo: date || todayStr(), StartTime: s0, EndTime: e0, Team: [], Notes: '' };
}
function setKind(k) {
  form.value.Kind = k; const [s0, e0] = defHours.value[k] || [form.value.StartTime, form.value.EndTime]; form.value.StartTime = s0; form.value.EndTime = e0;
  if (k === 'Garde du dimanche' && form.value.DateFrom) { const d = new Date(form.value.DateFrom + 'T12:00:00'); d.setDate(d.getDate() + ((7 - d.getDay()) % 7)); form.value.DateFrom = form.value.DateTo = d.toISOString().slice(0, 10); }
  autoTo();
}
function autoTo() { const f = form.value; if (f.Kind === 'Garde de la semaine' && f.DateFrom && (!f.DateTo || f.DateTo <= f.DateFrom)) { const d = new Date(f.DateFrom + 'T12:00:00'); d.setDate(d.getDate() + 7); f.DateTo = d.toISOString().slice(0, 10); } else if (!f.DateTo || f.DateTo < f.DateFrom) f.DateTo = f.DateFrom; }
async function save() { const r = await ui.run('Enregistrement...', () => api.post('/duties', form.value)); if (r) { form.value = null; ui.toast('Garde enregistrée.'); load(); } }
async function remove(x) { if (!(await ui.confirm('Supprimer', `Supprimer la ${x.Kind.toLowerCase()} du ${fmtDate(x.DateFrom)} ?`, 'Supprimer', true))) return; if (await ui.run('...', async () => { await api.del('/duties/' + encodeURIComponent(x.DutyID)); return true; })) load(); }

/* affiche */
const absUrl = (u) => (u ? (u.startsWith('data:') || /^https?:/.test(u) ? u : new URL(assetUrl(u), location.href).href) : '');
function qrText(p) {
  if (p.qrMode === 'tel') return 'tel:' + p.phone.replace(/[^\d+]/g, '');
  if (p.qrMode === 'wa') return 'https://wa.me/' + p.phone.replace(/[^\d]/g, '').replace(/^(\d{9})$/, '221$1');
  if (p.qrMode === 'maps') return 'https://www.google.com/maps/search/?api=1&query=' + encodeURIComponent(p.name + ' ' + p.address);
  return '';
}
async function openPoster(x) {
  const s = session.settings;
  poster.value = { duty: x, format: 'status', theme: 'vert', name: s.BusinessName || 'Pharmacie', address: s.Address || '', phone: s.Phone || '', qrMode: 'maps', photo: s.DutyPhotoURL || '', withTeam: false, url: '', blob: null };
  render();
}
let renderToken = 0;
async function render() {
  const p = poster.value; if (!p) return;
  const tk = ++renderToken;
  try {
    const c = await drawDutyPoster({ duty: p.duty, name: p.name, address: p.address, phone: p.phone, logo: absUrl(session.settings.LogoImageURL || '/logo.png'), photo: absUrl(p.photo), qrText: qrText(p), theme: p.theme, format: p.format, team: p.withTeam ? team(p.duty) : [] });
    if (tk !== renderToken) return;
    const blob = await canvasToBlob(c);
    if (p.url) URL.revokeObjectURL(p.url);
    p.blob = blob; p.url = URL.createObjectURL(blob);
  } catch (e) { ui.toast('Affiche impossible : ' + e.message, true); }
}
async function pickPhoto(e) {
  const f = e.target.files[0]; e.target.value = ''; if (!f) return;
  const b = await fileToBase64(f);
  poster.value.photo = 'data:' + f.type + ';base64,' + b.base64; render();
  if (canEdit.value) { try { const up0 = await api.post('/uploads', { name: b.name, type: b.type, base64: b.base64 }); await api.put('/settings', { DutyPhotoURL: up0.url }); session.settings.DutyPhotoURL = up0.url; } catch (err) { /* photo gardée pour cette affiche seulement */ } }
}
const fileName = () => `garde_${poster.value.duty.DateFrom}${poster.value.format === 'status' ? '_statut' : ''}.png`;
const shareText = () => { const p = poster.value; return `${p.name.toUpperCase()} · PHARMACIE DE GARDE\n${dutyDates(p.duty).join('\n')}\n${dutyHours(p.duty)}\n📍 ${p.address}\n📞 ${p.phone}`; };
function download() { const a = document.createElement('a'); a.href = poster.value.url; a.download = fileName(); a.click(); api.post('/duties/' + encodeURIComponent(poster.value.duty.DutyID) + '/shared', { channel: 'téléchargement' }).catch(() => {}); }
async function share() {
  const file = new File([poster.value.blob], fileName(), { type: 'image/png' });
  if (navigator.canShare && navigator.canShare({ files: [file] })) {
    try { await navigator.share({ files: [file], text: shareText(), title: 'Pharmacie de garde' }); await api.post('/duties/' + encodeURIComponent(poster.value.duty.DutyID) + '/shared', { channel: 'partage' }).catch(() => {}); load(); return; }
    catch (e) { if (e.name === 'AbortError') return; }
  }
  download();
  ui.toast('Image téléchargée : ajoutez-la à votre statut ou à une discussion WhatsApp.');
  window.open('https://web.whatsapp.com/', '_blank', 'noopener');
}
function sendText() { window.open('https://wa.me/?text=' + encodeURIComponent(shareText()), '_blank', 'noopener'); }

onMounted(async () => { await load(); if (route.query.duty) { const x = rows.value.find((r) => r.DutyID === route.query.duty); if (x) openPoster(x); } });
</script>

<style scoped>
.dutyAlerts { display: grid; gap: 8px; margin-bottom: 12px; }
.dutyAlert { display: flex; align-items: center; gap: 10px; padding: 10px 14px; border-radius: 12px; background: #FDF0D5; border: 1px solid #E9B449; color: #5A3E00; }
.dutyAlert span { flex: 1; } .dutyAlert.now { background: #E6F4EC; border-color: #8EBD9D; color: #1F5E3A; }
.dutyGrid { display: grid; grid-template-columns: 1.4fr 1fr; gap: 12px; align-items: start; }
@media (max-width: 1000px) { .dutyGrid { grid-template-columns: 1fr; } }
.calYear { display: grid; grid-template-columns: repeat(auto-fill, minmax(175px, 1fr)); gap: 12px; }
.calMonth b { font-size: 12.5px; }
.calGrid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 2px; margin-top: 4px; font-size: 11px; text-align: center; }
.calGrid .dn { color: var(--muted); font-weight: 700; }
.cd { padding: 3px 0; border-radius: 5px; cursor: pointer; }
.cd.today { outline: 2px solid var(--brand); }
.k-jour { background: #FFF3C4; color: #6B4E00; font-weight: 800; } .k-nuit { background: #1B475D; color: #fff; font-weight: 800; }
.k-dim { background: #E6F4EC; color: #1F5E3A; font-weight: 800; } .k-24 { background: #F8D7DA; color: #7A1E2B; font-weight: 800; } .k-sem { background: #DCE9F9; color: #0D3C61; font-weight: 800; }
.legend { margin-top: 10px; font-size: 11.5px; color: var(--muted); display: flex; gap: 4px; align-items: center; flex-wrap: wrap; }
.legend .cd { display: inline-block; width: 18px; cursor: default; }
.dutyRow { display: flex; gap: 10px; align-items: center; padding: 10px 14px; border-top: 1px solid var(--line); }
.dutyRow.past { opacity: .55; }
.kindTag { font-size: 11px; font-weight: 800; border-radius: 99px; padding: 3px 10px; white-space: nowrap; }
.kindPick { display: flex; gap: 6px; flex-wrap: wrap; }
.kindPick button { border: 2px solid transparent; border-radius: 99px; padding: 6px 12px; font-weight: 800; cursor: pointer; opacity: .55; }
.kindPick button.on { opacity: 1; border-color: var(--ink); }
.teamPick { display: flex; flex-wrap: wrap; gap: 4px 14px; }
.posterWrap { display: grid; grid-template-columns: minmax(260px, 360px) 1fr; gap: 16px; align-items: start; }
@media (max-width: 800px) { .posterWrap { grid-template-columns: 1fr; } }
.posterPrev img { width: 100%; border-radius: 12px; box-shadow: var(--shadow); display: block; }
.posterOpts { display: grid; gap: 8px; }
.shareBtns { display: grid; gap: 8px; margin-top: 6px; }
.shareBtns .btn :deep(.ic) { color: inherit; }
</style>
