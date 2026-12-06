<template>
  <PageHead title="Import / Export" sub="Modèles Excel, import en masse avec contrôle, exports complets." />
  <div class="grid2">
    <div class="card">
      <div class="cardHead"><h3><AppIcon name="upload" :size="16" /> Import</h3></div>
      <div class="cardBody">
        <div class="field"><label>Module</label><select v-model="modIn"><option v-for="o in importable" :key="o.key" :value="o.key">{{ o.label }}</option></select></div>
        <div style="display:flex;gap:8px;margin:10px 0 14px"><button class="btn secondary" @click="template"><AppIcon name="download" :size="14" />Télécharger le modèle</button></div>
        <div class="dropZone" @click="fileEl.click()"><AppIcon name="upload" :size="22" /><br>Choisir un fichier Excel / CSV<br>
          <small>Une ligne avec un ID existant est mise à jour, sans ID elle est créée. 1500 lignes maximum.</small></div>
        <input ref="fileEl" type="file" accept=".xlsx,.xls,.csv" style="display:none" @change="importFile">
        <div v-if="result" style="margin-top:13px">
          <div class="sumChips">
            <div class="sumChip">Ajoutés<b style="color:var(--price)">{{ result.inserted }}</b></div>
            <div class="sumChip">Modifiés<b>{{ result.updated }}</b></div>
            <div class="sumChip">Rejetés<b :style="{ color: result.skipped ? 'var(--danger)' : 'inherit' }">{{ result.skipped }}</b></div>
          </div>
          <div v-if="result.errors.length" class="card"><div class="cardBody" style="font-size:12.5px;color:var(--bad-ink)"><div v-for="(e, i) in result.errors" :key="i">{{ e }}</div></div></div>
        </div>
      </div>
    </div>
    <div class="card">
      <div class="cardHead"><h3><AppIcon name="download" :size="16" /> Export</h3></div>
      <div class="cardBody">
        <div class="field"><label>Module</label><select v-model="modOut"><option v-for="o in exportable" :key="o.key" :value="o.key">{{ o.label }}</option></select></div>
        <div style="display:flex;gap:8px;margin-top:10px"><button class="btn primary" @click="exportModule"><AppIcon name="download" :size="14" />Exporter vers Excel</button>
          <button class="btn secondary" @click="exportModule('csv')"><AppIcon name="download" :size="14" />Exporter en CSV</button></div>
        <p class="fHint" style="margin-top:14px">Les exports contiennent toutes les colonnes : le même fichier peut être modifié puis réimporté (pour les modules importables).
          Migration depuis l'ancienne version Google Sheets : exportez chaque onglet en Excel et importez-le ici en conservant les ID.</p>
      </div>
    </div>
  </div>
  <div v-if="session.has('importexport')" class="card" style="margin-top:14px">
    <div class="cardHead"><h3><AppIcon name="download" :size="16" /> Export complet de la pharmacie</h3></div>
    <div class="cardBody fullExport">
      <div>
        <p style="margin:0 0 6px">Une archive ZIP avec <b>toutes vos données</b> : catalogue, stock lot par lot, mouvements, ventes et leurs lignes, paiements, avoirs,
          ordonnancier, clients et comptes, commandes, livraisons, factures et paiements fournisseurs, caisses, relevés, dépenses, banque, tiers payant,
          inventaires, personnel, pointages, paie et journal d'activité.</p>
        <p class="fHint" style="margin:0">Un fichier CSV par type de données (séparateur « ; », s'ouvre dans Excel) et un LISEZ-MOI. Aucun mot de passe ni code n'y figure.
          Gardez une copie au moins 10 ans (obligations comptables et ordonnancier).</p>
      </div>
      <button class="btn primary" :disabled="fullBusy" @click="fullExport"><AppIcon name="download" :size="15" />{{ fullBusy ? 'Préparation...' : 'Télécharger l\'archive' }}</button>
    </div>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api, download } from '../api.js';
import { exportRows, exportCsv, readFirstSheet } from '../utils/excel.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const MODS = [
  { key: 'products', label: 'Produits' }, { key: 'categories', label: 'Catégories de produits' }, { key: 'customers', label: 'Clients' },
  { key: 'suppliers', label: 'Fournisseurs' }, { key: 'tables', label: 'Comptoirs' }, { key: 'expenses', label: 'Dépenses' },
  { key: 'lists', label: 'Listes' }, { key: 'users', label: 'Utilisateurs (admin)', adminOnly: true },
  { key: 'purchases', label: 'Achats (export seul)', exportOnly: true }, { key: 'stockledger', label: 'Mouvements de stock (export seul)', exportOnly: true },
  { key: 'bills', label: 'Factures (export seul)', exportOnly: true }, { key: 'orders', label: 'Commandes (export seul)', exportOnly: true },
  { key: 'shifts', label: 'Sessions de caisse (export seul)', exportOnly: true }
];
const allowed = computed(() => MODS.filter((x) => !x.adminOnly || session.isAdmin));
const importable = computed(() => allowed.value.filter((x) => !x.exportOnly));
const exportable = allowed;
const modIn = ref('products');
const modOut = ref('products');
const fileEl = ref(null);
const result = ref(null);

async function template() {
  await ui.run('Préparation du modèle...', async () => {
    const r = await api.get('/import/template/' + modIn.value);
    await exportRows(r.fileName, r.headers, [], 'Modèle');
    ui.toast('Modèle téléchargé.');
  });
}
async function importFile(e) {
  const f = e.target.files[0];
  e.target.value = '';
  if (!f) return;
  const rows = await ui.run('Lecture du fichier...', () => readFirstSheet(f));
  if (!rows) return;
  if (!rows.length) { ui.toast('Aucune ligne de données dans le fichier.', true); return; }
  const label = (MODS.find((x) => x.key === modIn.value) || {}).label;
  if (!(await ui.confirm('Importer ' + rows.length + ' lignes', `Importer <b>${rows.length}</b> lignes dans <b>${label}</b> depuis ${f.name} ?`, 'Lancer l\'import'))) return;
  const r = await ui.run('Import de ' + rows.length + ' lignes...', () => api.post('/import/' + modIn.value, { rows, fileName: f.name }));
  if (r) {
    result.value = r;
    pos.invalidate();
    session.loadLists(true);
    ui.toast(`Import terminé : ${r.inserted} ajoutés, ${r.updated} modifiés, ${r.skipped} rejetés.`);
  }
}
async function exportModule(kind) {
  await ui.run('Export...', async () => {
    const r = await api.get('/export/' + modOut.value);
    const rows = r.rows.map((row) => r.headers.map((h) => row[h] ?? ''));
    if (kind === 'csv') exportCsv(r.fileName, r.headers, rows); else await exportRows(r.fileName, r.headers, rows);
    ui.toast(r.rows.length + ' lignes exportées.');
  });
}
const fullBusy = ref(false);
async function fullExport() {
  fullBusy.value = true;
  try {
    const code = (session.settings.TenantCode || 'pharmacie').toLowerCase();
    await download('/reports/full-export', `igs-pharma-${code}-${new Date().toISOString().slice(0, 10)}.zip`);
    ui.toast('Archive téléchargée.');
  } catch (e) { ui.error(e); }
  fullBusy.value = false;
}
</script>

<style scoped>
.fullExport { display: flex; gap: 16px; align-items: center; justify-content: space-between; flex-wrap: wrap; }
.fullExport > div { flex: 1 1 420px; }
</style>
