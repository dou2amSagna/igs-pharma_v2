<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Catalogue de référence</h1><button class="cxBtn primary" @click="fileEl.click()">Importer un fichier</button><input ref="fileEl" type="file" accept=".xlsx,.xls,.csv,.tsv,.ods" style="display:none" @change="importFile"></div>
    <p class="cxSub">Partagé par toutes les pharmacies : en créant un médicament, le propriétaire le cherche ici et la fiche se remplit (nom, dosage, forme, catégorie, TVA, prix conseillé). La migration s'en sert aussi pour compléter les fiches.</p>
    <!-- codes article des grossistes (« CIP fournisseur ») : rapprochement des BL et export des bons de commande -->
    <div class="cxCard" style="margin-bottom:14px">
      <div class="cxCardHead"><h2>Codes article des grossistes</h2>
        <button class="cxBtn primary" :disabled="syncing" @click="syncCodes"><AppIcon name="refresh" :size="13" />Synchroniser avec les pharmacies</button></div>
      <p class="cxSub" style="margin:0 0 8px">Chaque grossiste a son propre code pour un article. Ces codes servent à reconnaître les lignes des BL importés et à exporter les bons de commande.
        La synchronisation reprend dans le référentiel les codes appris par les pharmacies (quand toutes donnent le même article), puis pré-remplit les fiches de toutes les pharmacies liées au référentiel ; un code déjà saisi par une pharmacie n'est jamais remplacé.</p>
      <div class="supStats">
        <div v-for="s in supStats" :key="s.supplierCode" class="supStat"><b>{{ s.supplierName }}</b><span>{{ fmt(s.codes) }} codes · {{ fmt(s.products) }} médicaments</span></div>
        <span v-if="!supStats.length" class="cxSub">…</span>
      </div>
      <p v-if="lastSync" class="cxSub" style="margin:8px 0 0">Dernière synchronisation : {{ lastSync.harvested }} code(s) repris des pharmacies, {{ lastSync.prefilled }} fiche(s) de pharmacie complétée(s).</p>
    </div>
    <div class="cxCard">
      <div class="cxCardHead"><h2>{{ c ? c.total : '…' }} médicaments</h2><button class="cxBtn" @click="exportAll"><AppIcon name="download" :size="13" />Exporter CSV / Excel</button><button class="cxBtn" @click="edit = { Code: '', Barcode: '', Name: '', Dosage: '', Form: '', Category: '', List: '', Tva: 0, Price: '' }"><AppIcon name="plus" :size="13" />Ajouter</button></div>
      <div v-if="c" class="cxFilters">
        <input v-model="f.q" type="search" placeholder="Nom, code ou code-barres…" @input="deb">
        <select v-model="f.form" @change="load"><option value="">Toutes les formes</option><option v-for="x in c.forms" :key="x">{{ x }}</option></select>
        <select v-model="f.category" @change="load"><option value="">Toutes les catégories</option><option v-for="x in c.categories" :key="x">{{ x }}</option></select>
        <select v-model="f.list" @change="load"><option value="">Toutes les listes</option><option value="-">Sans liste</option><option v-for="x in c.lists" :key="x" :value="x">Liste {{ x }}</option></select>
        <select v-model="f.tva" @change="load"><option value="">Toutes les TVA</option><option v-for="x in c.tvas" :key="x" :value="x">{{ x }} %</option></select>
        <label class="cxChk"><input v-model="f.noPrice" type="checkbox" @change="load"> Sans prix conseillé</label>
      </div>
      <div v-if="edit" class="cxForm" style="margin-bottom:12px;padding:12px;background:#f7fafa;border-radius:10px">
        <div class="field"><label>Code *</label><input v-model="edit.Code"></div><div class="field"><label>Code-barres</label><input v-model="edit.Barcode"></div>
        <div class="field"><label>Nom *</label><input v-model="edit.Name"></div><div class="field"><label>Dosage</label><input v-model="edit.Dosage"></div>
        <div class="field"><label>Forme</label><input v-model="edit.Form" list="forms"><datalist id="forms"><option v-for="x in (c ? c.forms : [])" :key="x">{{ x }}</option></datalist></div>
        <div class="field"><label>Catégorie</label><input v-model="edit.Category" list="cats"><datalist id="cats"><option v-for="x in (c ? c.categories : [])" :key="x">{{ x }}</option></datalist></div>
        <div class="field"><label>Liste</label><select v-model="edit.List"><option value="">Aucune</option><option value="I">Liste I</option><option value="II">Liste II</option><option>Stupéfiant</option></select></div>
        <div class="field"><label>TVA (%)</label><input v-model.number="edit.Tva" type="number" min="0"></div>
        <div class="field"><label>Prix conseillé (FCFA)</label><input v-model="edit.Price" type="number" min="0"></div>
        <div class="full"><button class="cxBtn primary" @click="save">Enregistrer</button> <button class="cxBtn" @click="edit = null">Annuler</button></div>
      </div>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Code</th><th>Médicament</th><th>Forme</th><th>Catégorie</th><th>Listes</th><th>TVA</th><th class="r">Prix conseillé</th><th v-for="s in codeSuppliers" :key="s.id" :title="'Code article chez ' + s.name">{{ s.code }}</th><th></th></tr></thead>
        <tbody><tr v-for="r in (c ? c.rows : [])" :key="r.Code"><td>{{ r.Code }}<small>{{ r.Barcode }}</small></td><td><b>{{ r.Name }}</b> {{ r.Dosage }}</td><td>{{ r.Form }}</td><td>{{ r.Category }}</td>
          <td>{{ r.List ? (r.List === 'Stupéfiant' ? r.List : 'Liste ' + r.List) : '—' }}</td><td>{{ r.Tva || 0 }} %</td><td class="r">{{ r.Price ? money(r.Price) : '—' }}</td><td v-for="s in codeSuppliers" :key="s.id" class="mono">{{ (r.Sup || {})[s.id] || '—' }}</td>
          <td><div class="cxRowBtns"><button class="cxBtn sm" @click="edit = { ...r, OldCode: r.Code, Price: r.Price ?? '' }">Modifier</button><button class="cxBtn sm danger" @click="del(r)"><AppIcon name="trash" :size="13" /></button></div></td></tr>
          <tr v-if="c && !c.rows.length"><td :colspan="8 + codeSuppliers.length" class="cxEmpty">Aucun médicament ne correspond.</td></tr></tbody></table></div>
    </div>
  </div>
</template>
<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { readFirstSheet, exportRows } from '../../utils/excel.js';
import { money } from './fmt.js';
const ui = useUi();
const c = ref(null), f = ref({ q: '', form: '', category: '', list: '', tva: '', noPrice: false }), edit = ref(null), fileEl = ref(null);
let t = null; const deb = () => { clearTimeout(t); t = setTimeout(load, 250); };
const supStats = ref([]), lastSync = ref(null), syncing = ref(false);
const fmt = (n) => Number(n || 0).toLocaleString('fr-FR');
// colonnes : les grossistes du référentiel qui ont des codes
const codeSuppliers = computed(() => {
  const withCodes = new Set(supStats.value.filter((s) => s.codes > 0).map((s) => s.supplierCode));
  return ((c.value && c.value.suppliers) || []).filter((s) => withCodes.has(s.code));
});
async function loadStats() { try { supStats.value = (await capi.get('/catalog/supplier-codes')).rows; } catch (e) { supStats.value = []; } }
async function syncCodes() {
  if (!(await ui.confirm('Synchroniser les codes fournisseurs', 'Reprendre dans le référentiel les codes appris par les pharmacies, puis pré-remplir les fiches de toutes les pharmacies (codes déjà saisis conservés) ?', 'Synchroniser'))) return;
  syncing.value = true;
  const r = await ui.run('Synchronisation…', () => capi.post('/catalog/supplier-codes/sync', { harvest: true, prefill: true }));
  syncing.value = false;
  if (r) { lastSync.value = r; supStats.value = r.suppliers || supStats.value; ui.toast(`${r.harvested} code(s) repris, ${r.prefilled} fiche(s) complétée(s).`); load(); }
}
async function load() { try { c.value = await capi.get('/catalog', { ...f.value, noPrice: f.value.noPrice ? '1' : '' }); } catch (e) { ui.error(e); } }
async function save() { if (await ui.run('…', () => capi.post('/catalog', edit.value))) { edit.value = null; load(); } }
async function del(r) { if (await ui.confirm('Supprimer', `Retirer ${r.Name} ${r.Dosage} du catalogue ?`, 'Supprimer', true)) { await ui.run('…', () => capi.del('/catalog/' + encodeURIComponent(r.Code))); load(); } }
async function importFile(e) {
  const file = e.target.files[0]; e.target.value = ''; if (!file) return;
  const rows = await ui.run('Lecture…', () => readFirstSheet(file)); if (!rows) return;
  const r = await ui.run('Import…', () => capi.post('/catalog/import', { rows }));
  if (r) { ui.toast(`${r.imported} médicament(s) importé(s)${r.errors.length ? ', ' + r.errors.length + ' rejeté(s)' : ''}.`, !!r.errors.length); load(); }
}
async function exportAll() { const all = await capi.get('/catalog'); exportRows('Catalogue_reference', ['Code', 'Code-barres', 'Nom', 'Dosage', 'Forme', 'Catégorie', 'Liste', 'TVA', 'Prix conseillé'], all.rows.map((r) => [r.Code, r.Barcode, r.Name, r.Dosage, r.Form, r.Category, r.List, r.Tva, r.Price ?? ''])); }
onMounted(() => { load(); loadStats(); });
</script>
<style scoped>
.supStats { display: flex; gap: 8px; flex-wrap: wrap; }
.supStat { display: grid; gap: 2px; padding: 8px 12px; border: 1px solid #dfe7e7; border-radius: 10px; background: #f7fafa; font-size: 12.5px; }
.supStat span { color: #5b6b70; font-size: 11.5px; }
.mono { font-family: ui-monospace, Consolas, monospace; font-size: 12px; }
</style>
