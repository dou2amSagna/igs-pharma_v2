<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Catalogue de référence</h1><button class="cxBtn primary" @click="fileEl.click()">Importer un fichier</button><input ref="fileEl" type="file" accept=".xlsx,.xls,.csv,.tsv,.ods" style="display:none" @change="importFile"></div>
    <p class="cxSub">Partagé par toutes les pharmacies : en créant un médicament, le propriétaire le cherche ici et la fiche se remplit (nom, dosage, forme, catégorie, TVA, prix conseillé). La migration s'en sert aussi pour compléter les fiches.</p>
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
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Code</th><th>Médicament</th><th>Forme</th><th>Catégorie</th><th>Listes</th><th>TVA</th><th class="r">Prix conseillé</th><th></th></tr></thead>
        <tbody><tr v-for="r in (c ? c.rows : [])" :key="r.Code"><td>{{ r.Code }}<small>{{ r.Barcode }}</small></td><td><b>{{ r.Name }}</b> {{ r.Dosage }}</td><td>{{ r.Form }}</td><td>{{ r.Category }}</td>
          <td>{{ r.List ? (r.List === 'Stupéfiant' ? r.List : 'Liste ' + r.List) : '—' }}</td><td>{{ r.Tva || 0 }} %</td><td class="r">{{ r.Price ? money(r.Price) : '—' }}</td>
          <td><div class="cxRowBtns"><button class="cxBtn sm" @click="edit = { ...r, OldCode: r.Code, Price: r.Price ?? '' }">Modifier</button><button class="cxBtn sm danger" @click="del(r)"><AppIcon name="trash" :size="13" /></button></div></td></tr>
          <tr v-if="c && !c.rows.length"><td colspan="8" class="cxEmpty">Aucun médicament ne correspond.</td></tr></tbody></table></div>
    </div>
  </div>
</template>
<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { readFirstSheet, exportRows } from '../../utils/excel.js';
import { money } from './fmt.js';
const ui = useUi();
const c = ref(null), f = ref({ q: '', form: '', category: '', list: '', tva: '', noPrice: false }), edit = ref(null), fileEl = ref(null);
let t = null; const deb = () => { clearTimeout(t); t = setTimeout(load, 250); };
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
onMounted(load);
</script>
