<template>
  <!-- Imports et exports d'une pharmacie : contrôle à blanc puis import réel, historique, modèles, exports -->
  <div class="cxCard">
    <h2>Importer des données</h2>
    <div class="cxForm">
      <div class="field"><label>Quoi</label><select v-model="type">
        <option value="PRODUCTS">Catalogue de la pharmacie (articles, prix, codes)</option>
        <option value="OPENING_STOCK">Inventaire d'ouverture (lots, péremptions, quantités)</option>
        <option value="CATEGORIES">Catégories</option></select></div>
      <div class="field"><label>Fichier (Excel ou CSV)</label><input ref="fileEl" type="file" accept=".xlsx,.xls,.csv,.txt" @change="pick"></div>
    </div>
    <div class="cxRowBtns" style="margin-top:10px">
      <button class="cxBtn" @click="tpl('XLSX')"><AppIcon name="download" :size="14" />Modèle Excel</button>
      <button class="cxBtn" @click="tpl('CSV')"><AppIcon name="download" :size="14" />Modèle CSV</button>
      <span class="spacer"></span>
      <button class="cxBtn" :disabled="!file || busy" @click="run(true)">Contrôler (à blanc)</button>
      <button class="cxBtn primary" :disabled="!file || busy || !checked" :title="checked ? '' : 'Contrôlez d\'abord le fichier'" @click="run(false)">Importer pour de bon</button>
    </div>
    <div v-if="job" class="cxAlert" :class="job.status === 'FAILED' || job.errorCount ? 'bad' : job.status === 'COMPLETED' || job.status === 'VALIDATED' ? 'ok' : ''" style="margin-top:12px">
      <div><b>{{ job.dryRun ? 'Contrôle à blanc' : 'Import' }} : {{ STATUS[job.status] || job.status }}</b> · {{ job.totalRows }} ligne(s) · {{ job.inserted }} ajoutée(s) · {{ job.updated }} mise(s) à jour · {{ job.skipped }} ignorée(s) · {{ job.errorCount }} erreur(s)
        <div v-if="job.message">{{ job.message }}</div>
        <ul v-if="job.errors && job.errors.length" class="errs"><li v-for="(e, i) in job.errors.slice(0, 30)" :key="i">Ligne {{ e.row }} : {{ e.message }}</li></ul></div>
    </div>
  </div>

  <div class="cxCard">
    <h2>Charger le catalogue de référence IGS</h2>
    <p class="cxSub">Crée dans la pharmacie les catégories et les articles du catalogue de référence (codes-barres, CIP, prix publics). Les articles déjà présents ne sont pas dupliqués.</p>
    <button class="cxBtn primary" :disabled="busy" @click="loadRef">Charger le catalogue de référence</button>
    <span v-if="refResult" class="cxSub" style="margin-left:10px">{{ refResult }}</span>
  </div>

  <div class="cxCard">
    <h2>Exporter</h2>
    <div class="cxRowBtns">
      <button class="cxBtn" @click="exp('products', 'XLSX')"><AppIcon name="download" :size="14" />Catalogue (Excel)</button>
      <button class="cxBtn" @click="exp('products', 'CSV')"><AppIcon name="download" :size="14" />Catalogue (CSV)</button>
      <button class="cxBtn" @click="exp('stock', 'XLSX')"><AppIcon name="download" :size="14" />Stock (Excel)</button>
      <button class="cxBtn" @click="exp('stock', 'CSV')"><AppIcon name="download" :size="14" />Stock (CSV)</button>
    </div>
  </div>

  <div class="cxCard">
    <div class="cxCardHead"><h2>Historique des imports</h2><button class="cxBtn sm" @click="history">Actualiser</button></div>
    <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Type</th><th>Fichier</th><th>Mode</th><th>État</th><th class="r">Lignes</th><th class="r">Erreurs</th><th>Par</th></tr></thead>
      <tbody><tr v-for="j in jobs" :key="j.id"><td>{{ fd(j.createdAt) }}</td><td>{{ TYPE[j.type] || j.type }}</td><td>{{ j.fileName }}</td><td>{{ j.dryRun ? 'à blanc' : 'réel' }}</td>
        <td><span class="cxPill" :class="j.status === 'FAILED' ? 'bad' : j.status === 'COMPLETED' ? 'ok' : ''">{{ STATUS[j.status] || j.status }}</span></td>
        <td class="r">{{ j.totalRows }}</td><td class="r">{{ j.errorCount }}</td><td>{{ j.createdBy }}</td></tr>
        <tr v-if="!jobs.length"><td colspan="8" class="cxEmpty">Aucun import.</td></tr></tbody></table></div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { cj, cdownload } from '../../utils/consoleApi.js';
import { fd } from './fmt.js';

const props = defineProps({ tenantId: { type: String, required: true }, code: { type: String, default: '' } });
const ui = useUi();
const TYPE = { PRODUCTS: 'Catalogue', OPENING_STOCK: 'Inventaire d\'ouverture', CATEGORIES: 'Catégories' };
const STATUS = { PENDING: 'en attente', RUNNING: 'en cours', VALIDATED: 'contrôlé sans erreur', COMPLETED: 'terminé', FAILED: 'en échec' };
const base = computed(() => '/tenants/' + props.tenantId);
const type = ref('PRODUCTS'), file = ref(null), fileEl = ref(null), job = ref(null), checked = ref(false), busy = ref(false), jobs = ref([]), refResult = ref('');

function pick(e) { file.value = e.target.files[0] || null; checked.value = false; job.value = null; }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function run(dry) {
  if (!dry && !(await ui.confirm('Importer pour de bon', `Les données de « ${file.value.name} » seront enregistrées dans la pharmacie.`, 'Importer'))) return;
  busy.value = true;
  try {
    const form = new FormData();
    form.append('file', file.value);
    let j = await cj.form(base.value + '/imports?type=' + type.value + '&dryRun=' + dry, form);
    job.value = j;
    for (let i = 0; i < 120 && ['PENDING', 'RUNNING'].includes(j.status); i++) { await sleep(1500); j = await cj.get(base.value + '/imports/' + j.id); job.value = j; }
    checked.value = dry && j.status !== 'FAILED' && !j.errorCount;
    if (!dry && j.status === 'COMPLETED') ui.toast('Import terminé.');
    history();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function tpl(format) { try { await cdownload(base.value + '/imports/templates/' + type.value + '?format=' + format, 'modele.' + format.toLowerCase()); } catch (e) { ui.error(e); } }
async function exp(what, format) { try { await ui.run('Préparation du fichier…', () => cdownload(base.value + '/exports/' + what + '?format=' + format, what + '.' + format.toLowerCase())); } catch (e) { ui.error(e); } }
async function loadRef() {
  if (!(await ui.confirm('Catalogue de référence', 'Charger les catégories et les articles du catalogue de référence dans cette pharmacie ?', 'Charger'))) return;
  busy.value = true;
  const r = await ui.run('Chargement du catalogue (quelques minutes)…', () => cj.post('/tenants/' + props.tenantId + '/catalog/load', {}));
  busy.value = false;
  if (r) { refResult.value = `${r.categoriesCreated} catégorie(s), ${r.productsCreated} article(s) créé(s), ${r.productsSkipped} déjà présent(s), ${r.barcodesCreated} code(s)-barres`; ui.toast('Catalogue de référence chargé.'); }
}
async function history() { try { const r = await cj.get(base.value + '/imports', { size: 30 }); jobs.value = r.content || r; } catch (e) { jobs.value = []; } }
onMounted(history);
</script>

<style scoped>
.spacer { flex: 1; }
.errs { margin: 6px 0 0 18px; max-height: 200px; overflow: auto; font-size: 12.5px; }
</style>
