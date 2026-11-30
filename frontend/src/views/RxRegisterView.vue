<template>
  <PageHead title="Ordonnancier" sub="Registre numéroté et non modifiable des délivrances de médicaments sur liste I, II et stupéfiants.">
    <button v-if="tab === 'pr' && session.canWrite('rxregister')" class="btn primary" @click="edit = { Status: 'Active' }"><AppIcon name="plus" :size="15" />Nouveau prescripteur</button>
    <button v-if="tab === 'reg' && rows" class="btn secondary" @click="print"><AppIcon name="print" :size="15" />Imprimer</button>
  </PageHead>
  <div class="tabs">
    <button :class="{ on: tab === 'reg' }" @click="tab = 'reg'">Registre</button>
    <button :class="{ on: tab === 'pr' }" @click="tab = 'pr'; loadPr()">Prescripteurs</button>
  </div>
  <template v-if="tab === 'reg'">
    <div class="rowFlex" style="margin-bottom:10px;gap:8px;flex-wrap:wrap">
      <input v-model="f.from" type="date" style="width:auto"><input v-model="f.to" type="date" style="width:auto">
      <input v-model="f.q" type="text" placeholder="N°, patient, prescripteur, médicament..." style="max-width:280px" @keydown.enter="load">
      <button class="btn secondary" @click="load"><AppIcon name="search" :size="15" />Rechercher</button>
    </div>
    <div v-if="!rows" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="rows" :columns="cols" export-name="Ordonnancier" empty-icon="list">
      <template #cell-RegisterNo="{ row }"><b>{{ row.RegisterNo }}</b><span v-if="row.Imported === 'YES'" class="pill" style="margin-left:5px">Importée</span></template>
      <template #cell-DrugList="{ value }"><span class="pill bad">{{ value }}</span></template>
    </DataTable>
  </template>
  <template v-if="tab === 'pr'">
    <DataTable :rows="prescribers || []" :columns="prCols" export-name="Prescripteurs" empty-icon="users">
      <template #cell-Name="{ value }"><b>{{ value }}</b></template>
      <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
      <template #actions="{ row }"><button v-if="session.canWrite('rxregister')" class="rowBtn" title="Modifier" @click="edit = { ...row }"><AppIcon name="edit" :size="14" /></button></template>
    </DataTable>
  </template>
  <AppModal v-if="edit" :title="(edit.PrescriberID ? 'Modifier' : 'Nouveau') + ' prescripteur'" icon="users" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Nom *</label><input v-model="edit.Name" type="text" placeholder="Dr ..."></div>
      <div class="field"><label>Spécialité ou structure</label><input v-model="edit.Specialty" type="text"></div>
      <div class="field"><label>N° d'ordre</label><input v-model="edit.OrderNo" type="text"></div>
      <div class="field"><label>Téléphone</label><input v-model="edit.Phone" type="text"></div>
      <div class="field"><label>Statut</label><select v-model="edit.Status"><option value="Active">Actif</option><option value="Inactive">Inactif</option></select></div>
    </div>
    <template #footer><button class="btn primary" @click="savePr"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { fmtDate } from '../utils/format.js';
import { printReport } from '../utils/print.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const tab = ref('reg');
const rows = ref(null);
const prescribers = ref(null);
const edit = ref(null);
const f = reactive({ from: '', to: '', q: '' });
const cols = [
  { key: 'RegisterNo', label: 'N° ordonnancier' }, { key: 'DateTime', label: 'Délivrance', format: fmtDate }, { key: 'PatientName', label: 'Patient' },
  { key: 'PatientAddress', label: 'Adresse' }, { key: 'PrescriberName', label: 'Prescripteur' }, { key: 'Specialty', label: 'Spécialité' },
  { key: 'RxDate', label: 'Ordonnance du', format: fmtDate }, { key: 'RxRef', label: 'Réf.' }, { key: 'ProductName', label: 'Médicament' },
  { key: 'Qty', label: 'Qté', num: true }, { key: 'DrugList', label: 'Liste' }, { key: 'LotNo', label: 'Lot' }, { key: 'BillNo', label: 'Vente' }, { key: 'DispensedBy', label: 'Délivré par' }
];
const prCols = [{ key: 'PrescriberID', label: 'ID' }, { key: 'Name', label: 'Prescripteur' }, { key: 'Specialty', label: 'Spécialité' }, { key: 'OrderNo', label: 'N° d\'ordre' }, { key: 'Phone', label: 'Téléphone' }, { key: 'Status', label: 'Statut' }];
async function load() {
  const q = new URLSearchParams(Object.entries(f).filter(([, v]) => v)).toString();
  const r = await ui.run('Chargement...', () => api.get('/rx-register' + (q ? '?' + q : '')));
  if (r) rows.value = r.rows;
}
async function loadPr() { const r = await ui.run('Chargement...', () => api.get('/modules/prescribers')); if (r) prescribers.value = r.rows; }
async function savePr() {
  if (!String(edit.value.Name || '').trim()) { ui.toast('Le nom est obligatoire.', true); return; }
  const ok = await ui.run('Enregistrement...', () => api.post('/modules/prescribers', edit.value));
  if (ok) { edit.value = null; pos.invalidate(); loadPr(); }
}
function print() {
  const c = ['RegisterNo', 'DateTime', 'PatientName', 'PrescriberName', 'RxDate', 'ProductName', 'Qty', 'DrugList', 'LotNo', 'DispensedBy'];
  printReport('Ordonnancier', { from: f.from || (rows.value.length ? rows.value[rows.value.length - 1].DateTime : ''), to: f.to || '', columns: c, rows: rows.value, summary: [['Délivrances', rows.value.length]] }, session.settings, (k) => (cols.find((x) => x.key === k) || {}).label || k);
}
onMounted(load);
</script>
