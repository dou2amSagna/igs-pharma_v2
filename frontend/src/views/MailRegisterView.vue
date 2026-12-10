<template>
  <PageHead title="Registre du courrier" sub="Courriers reçus et envoyés (Ordre, inspection, fournisseurs, assurances, impôts...) : numéro d'ordre, scan, personne en charge et échéance de réponse.">
    <button class="btn primary" @click="edit(null, 'IN')"><AppIcon name="download" :size="15" />Courrier reçu</button>
    <button class="btn secondary" @click="edit(null, 'OUT')"><AppIcon name="upload" :size="15" />Courrier envoyé</button>
    <button class="btn secondary" @click="print"><AppIcon name="print" :size="15" />Imprimer</button>
  </PageHead>

  <div class="mrBar">
    <div class="tabs">
      <button v-for="t in DIRS" :key="t[0]" :class="{ on: dir === t[0] }" @click="dir = t[0]; load()">{{ t[1] }}</button>
    </div>
    <div class="field" style="margin:0"><label>Du</label><input v-model="from" type="date" @change="load"></div>
    <div class="field" style="margin:0"><label>Au</label><input v-model="to" type="date" @change="load"></div>
    <label class="chk" style="margin:0"><input v-model="onlyOpen" type="checkbox"> À traiter seulement</label>
  </div>

  <div v-if="rows" class="kpis">
    <div class="kpi"><small>Reçus</small><b>{{ rows.filter((r) => r.direction === 'IN').length }}</b></div>
    <div class="kpi"><small>Envoyés</small><b>{{ rows.filter((r) => r.direction === 'OUT').length }}</b></div>
    <div class="kpi"><small>À traiter</small><b>{{ rows.filter((r) => ['OPEN', 'IN_PROGRESS'].includes(r.status)).length }}</b></div>
    <div class="kpi" :class="{ bad: lateN }"><small>En retard</small><b>{{ lateN }}</b></div>
  </div>

  <div v-if="!rows" class="skel" style="height:320px"></div>
  <DataTable v-else :rows="shown" :columns="cols" export-name="Registre_courrier" empty-icon="mail" row-key="id" :per="25" empty-text="Aucun courrier enregistré sur la période.">
    <template #cell-number="{ row }"><b>{{ row.number }}</b></template>
    <template #cell-dirLabel="{ row }"><span class="pill" :class="row.direction === 'IN' ? 'info' : 'ok'">{{ row.dirLabel }}</span></template>
    <template #cell-subject="{ row }"><span>{{ row.subject }}</span><small v-if="row.reference" style="display:block;color:var(--muted)">Réf. {{ row.reference }}</small></template>
    <template #cell-dueDate="{ row }"><span v-if="row.dueDate" :style="{ color: row.late ? 'var(--danger)' : '', fontWeight: row.late ? 700 : 400 }">{{ fmtD(row.dueDate) }}{{ row.late ? ' (en retard)' : '' }}</span></template>
    <template #cell-statusLabel="{ row }"><span class="pill" :class="{ warn: row.status === 'OPEN', info: row.status === 'IN_PROGRESS', ok: row.status === 'DONE' }">{{ row.statusLabel }}</span></template>
    <template #actions="{ row }">
      <button v-if="row.mediaId" class="rowBtn" title="Voir le scan" @click="openScan(row)"><AppIcon name="eye" :size="14" /></button>
      <button v-if="row.status === 'OPEN' || row.status === 'IN_PROGRESS'" class="rowBtn" title="Marquer traité" @click="quick(row, 'DONE')"><AppIcon name="check" :size="14" /></button>
      <button class="rowBtn" title="Modifier" @click="edit(row)"><AppIcon name="edit" :size="14" /></button>
      <button class="rowBtn del" title="Supprimer" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="f" :title="(f.id ? 'Courrier ' + f.number : f.direction === 'IN' ? 'Nouveau courrier reçu' : 'Nouveau courrier envoyé')" icon="mail" size="lg" @close="f = null">
    <div class="fGrid">
      <div class="field"><label>Sens</label><select v-model="f.direction"><option value="IN">Arrivée (reçu)</option><option value="OUT">Départ (envoyé)</option></select></div>
      <div class="field"><label>Date</label><input v-model="f.mailDate" type="date"></div>
      <div class="field" style="grid-column:1/-1"><label>{{ f.direction === 'IN' ? 'Expéditeur' : 'Destinataire' }} *</label><input v-model="f.correspondent" list="mrCorr" maxlength="200"><datalist id="mrCorr"><option v-for="c in corrList" :key="c">{{ c }}</option></datalist></div>
      <div class="field" style="grid-column:1/-1"><label>Objet *</label><input v-model="f.subject" maxlength="300"></div>
      <div class="field"><label>Référence du courrier</label><input v-model="f.reference" maxlength="120"></div>
      <div class="field"><label>Catégorie</label><input v-model="f.category" list="mrCat" maxlength="60"><datalist id="mrCat"><option v-for="c in CATS" :key="c">{{ c }}</option></datalist></div>
      <div class="field"><label>Canal</label><select v-model="f.channel"><option v-for="c in CHANNELS" :key="c">{{ c }}</option></select></div>
      <div class="field"><label>Suivi par</label><select v-model="f.assignedTo"><option :value="null">-</option><option v-for="u in users" :key="u.userId" :value="u.userId">{{ u.name }}</option></select></div>
      <div class="field"><label>Réponse attendue avant le</label><input v-model="f.dueDate" type="date"></div>
      <div class="field"><label>État</label><select v-model="f.status"><option value="OPEN">À traiter</option><option value="IN_PROGRESS">En cours</option><option value="DONE">Traité</option><option value="ARCHIVED">Archivé</option></select></div>
      <div class="field" style="grid-column:1/-1"><label>Notes</label><textarea v-model="f.notes" rows="3" maxlength="2000"></textarea></div>
      <div class="field" style="grid-column:1/-1"><label>Scan (PDF ou photo)</label>
        <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
          <label class="btn secondary sm" style="cursor:pointer"><AppIcon name="upload" :size="14" />{{ f.mediaId ? 'Remplacer' : 'Joindre' }}<input type="file" accept="application/pdf,image/*" hidden @change="upload"></label>
          <span v-if="uploading" style="color:var(--muted)">Envoi...</span>
          <template v-else-if="f.mediaId"><button class="btn ghost sm" type="button" @click="openScan(f)">Voir</button><button class="btn ghost sm" type="button" @click="f.mediaId = null">Retirer</button></template>
        </div>
      </div>
    </div>
    <template #footer>
      <button class="btn secondary" @click="f = null">Annuler</button>
      <button class="btn primary" :disabled="saving || uploading" @click="save">{{ saving ? 'Enregistrement...' : 'Enregistrer' }}</button>
    </template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import { java } from '../api.js';
import { call } from '../backend/http.js';
import { useUi } from '../stores/ui.js';
import { useSession } from '../stores/session.js';
import { printList } from '../utils/print.js';

const ui = useUi();
const session = useSession();
const DIRS = [['', 'Tous'], ['IN', 'Arrivée'], ['OUT', 'Départ']];
const STATUS = { OPEN: 'À traiter', IN_PROGRESS: 'En cours', DONE: 'Traité', ARCHIVED: 'Archivé' };
const CATS = ['Ordre des pharmaciens', 'Inspection / Ministère', 'Fournisseur', 'Assurance / IPM', 'Impôts', 'Banque', 'Personnel', 'Client', 'Autre'];
const CHANNELS = ['Courrier', 'Remis en main propre', 'E-mail', 'WhatsApp', 'Fax', 'Autre'];
const today = () => new Date().toISOString().slice(0, 10);
const dir = ref('');
const from = ref(new Date(new Date().getFullYear(), 0, 1).toISOString().slice(0, 10));
const to = ref('');
const onlyOpen = ref(false);
const rows = ref(null);
const users = ref([]);
const f = ref(null);
const saving = ref(false);
const uploading = ref(false);
const fmtD = (v) => (v ? String(v).split('-').reverse().join('/') : '');
const lateN = computed(() => (rows.value || []).filter((r) => r.late).length);
const shown = computed(() => (rows.value || []).filter((r) => !onlyOpen.value || ['OPEN', 'IN_PROGRESS'].includes(r.status)));
const corrList = computed(() => [...new Set((rows.value || []).map((r) => r.correspondent))].slice(0, 200));
const cols = [
  { key: 'number', label: 'N°' }, { key: 'mailDate', label: 'Date', format: (v) => fmtD(v) }, { key: 'dirLabel', label: 'Sens' },
  { key: 'correspondent', label: 'Correspondant' }, { key: 'subject', label: 'Objet' }, { key: 'category', label: 'Catégorie' },
  { key: 'channel', label: 'Canal' }, { key: 'assignedName', label: 'Suivi par' }, { key: 'dueDate', label: 'Échéance' }, { key: 'statusLabel', label: 'État' }
];

async function load() {
  const r = await ui.run('Chargement...', () => java.get('/mail-register', { direction: dir.value || undefined, from: from.value || undefined, to: to.value || undefined }));
  if (r) rows.value = r.map((x) => ({ ...x, dirLabel: x.direction === 'IN' ? 'Arrivée' : 'Départ', statusLabel: STATUS[x.status] || x.status }));
}
function edit(row, direction) {
  f.value = row
    ? { ...row }
    : { direction, mailDate: today(), correspondent: '', subject: '', reference: '', category: '', channel: 'Courrier', assignedTo: null, dueDate: '', status: direction === 'IN' ? 'OPEN' : 'DONE', mediaId: null, notes: '' };
}
const body = (x) => ({ direction: x.direction, mailDate: x.mailDate || null, correspondent: String(x.correspondent || '').trim(), subject: String(x.subject || '').trim(), reference: x.reference || null, category: x.category || null, channel: x.channel || null, assignedTo: x.assignedTo || null, dueDate: x.dueDate || null, status: x.status || 'OPEN', mediaId: x.mediaId || null, notes: x.notes || null });
async function save() {
  const x = f.value;
  if (!String(x.correspondent || '').trim() || !String(x.subject || '').trim()) { ui.toast('Correspondant et objet obligatoires.', true); return; }
  saving.value = true;
  try {
    const r = x.id ? await java.put('/mail-register/' + x.id, body(x)) : await java.post('/mail-register', body(x));
    ui.toast((x.id ? 'Courrier modifié : ' : 'Courrier enregistré sous le n° ') + r.number + '.');
    f.value = null;
    load();
  } catch (e) { ui.error(e); } finally { saving.value = false; }
}
async function quick(row, status) {
  const r = await ui.run('Mise à jour...', () => java.put('/mail-register/' + row.id, body({ ...row, status })));
  if (r) load();
}
async function remove(row) {
  if (!(await ui.confirm('Supprimer ce courrier ?', row.number + ' : ' + row.subject, 'Supprimer', true))) return;
  const r = await ui.run('Suppression...', () => java.del('/mail-register/' + row.id));
  if (r) { ui.toast('Courrier supprimé.'); load(); }
}
async function upload(e) {
  const file = e.target.files && e.target.files[0];
  e.target.value = '';
  if (!file) return;
  if (file.size > 10 * 1024 * 1024) { ui.toast('Fichier trop lourd (10 Mo au plus).', true); return; }
  uploading.value = true;
  try {
    const fd = new FormData();
    fd.append('file', file, file.name);
    const m = await call('POST', '/mail-register/scans', undefined, { form: fd, timeout: 120000 });
    f.value.mediaId = m.id;
  } catch (err) { ui.error(err); } finally { uploading.value = false; }
}
async function openScan(x) {
  const w = window.open('', '_blank');
  try {
    const res = await call('GET', '/media/' + x.mediaId + '/content', undefined, { raw: true });
    const url = URL.createObjectURL(await res.blob());
    if (w) w.location.href = url; else window.open(url, '_blank');
  } catch (e) { if (w) w.close(); ui.error(e); }
}
function print() {
  const list = shown.value;
  const sub = (dir.value ? DIRS.find((d) => d[0] === dir.value)[1] + ' · ' : '') + (from.value ? 'du ' + fmtD(from.value) : '') + (to.value ? ' au ' + fmtD(to.value) : '');
  printList('Registre du courrier', sub, ['N°', 'Date', 'Sens', 'Correspondant', 'Objet', 'Catégorie', 'Suivi par', 'Échéance', 'État'],
    list.map((r) => [r.number, fmtD(r.mailDate), r.dirLabel, r.correspondent, r.subject + (r.reference ? ' (réf. ' + r.reference + ')' : ''), r.category || '', r.assignedName || '', fmtD(r.dueDate), r.statusLabel]),
    session.settings || {}, { landscape: true });
}
onMounted(() => {
  load();
  java.get('/cards').then((l) => { users.value = l; }).catch(() => {});
});
</script>

<style scoped>
.mrBar { display: flex; gap: 12px; align-items: end; flex-wrap: wrap; margin-bottom: 12px; }
.mrBar .field input { width: 150px; }
.tabs { display: flex; gap: 6px; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
.kpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 10px; margin-bottom: 12px; }
.kpi { background: var(--card); border: 1px solid var(--line); border-radius: 12px; padding: 10px 14px; }
.kpi small { color: var(--muted); display: block; }
.kpi b { font-size: 22px; }
.kpi.bad b { color: var(--danger); }
</style>
