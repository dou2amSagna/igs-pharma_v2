<template>
  <PageHead title="Produits" sub="Fiches produits : photo, prix, taxe, lot, péremption, ordonnance et stock.">
    <template v-if="session.canWrite('products')">
      <button class="btn primary" @click="edit = {}"><AppIcon name="plus" :size="15" />Nouveau produit</button>
      <button class="btn secondary" @click="cats = true"><AppIcon name="layers" :size="15" />Catégories</button>
    </template>
    <button class="btn secondary" :disabled="!rows" @click="labels = true"><AppIcon name="print" :size="15" />Étiquettes</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" :export-columns="PRODUCT_EXPORT_COLUMNS" export-name="Produits" export-title="Liste des produits" :per="10" sort="ProductName" :initial-dir="1">
    <template #cell-ImageURL="{ row }"><div class="prodImg" style="width:42px;height:42px;margin:0;border-radius:9px"><ProductImage :url="row.ImageURL" :category="row.Category" :icon-size="20" /></div></template>
    <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><span v-if="row.PrescriptionRequired === 'YES'" class="tag-rx">Rx</span><span v-if="row.UnitSetupRequired === 'YES'" class="pill warn setupPill" :title="row.UnitSetupNote + ' — ouvrez la fiche, réglez les unités par boîte puis enregistrez.'"><span aria-hidden="true">⚠</span> Unités par boîte à configurer</span><br><small style="color:var(--muted)">{{ row.SubCategory }} {{ row.SizeVolume }}</small></template>
    <template #cell-SellingPrice="{ value }"><b style="color:var(--price)">{{ money(value, session.settings) }}</b></template>
    <template #cell-PurchasePrice="{ value }">{{ value ? money(value, session.settings) : '—' }}</template>
    <template #cell-TaxRate="{ value }">{{ value === null || value === '' ? 'défaut' : value + ' %' }}</template>
    <template #cell-CurrentStock="{ row }">
      <span v-if="row.StockTracking !== 'YES'" class="pill">n/a</span>
      <span v-else class="pill" :class="num(row.CurrentStock) <= num(row.ReorderLevel) ? 'bad' : 'ok'">{{ fmtNum(row.CurrentStock) }} {{ row.Unit }}</span>
    </template>
    <template #cell-ExpiryDate="{ row }">
      <span v-if="row.ExpiryDate" class="pill" :class="expCls(row)">{{ fmtDate(row.ExpiryDate) }}</span>
    </template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button v-if="session.canWrite('products')" class="rowBtn" title="Modifier" @click="edit = row"><AppIcon name="edit" :size="14" /></button>
      <button v-if="session.isAdmin" class="rowBtn del" title="Supprimer" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>
  <LabelsModal v-if="labels" :products="rows || []" @close="labels = false" />
  <ProductModal v-if="edit" :product="edit.ProductID ? edit : null" @close="edit = null" @saved="edit = null; load()" />
  <CategoriesModal v-if="cats" @close="cats = false" />
</template>

<script setup>
import { ref, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import ProductImage from '../components/ProductImage.vue';
import ProductModal from '../components/ProductModal.vue';
import LabelsModal from '../components/LabelsModal.vue';
import CategoriesModal from '../components/CategoriesModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtNum, fmtDate, daysUntil } from '../utils/format.js';
import { packLevels } from '../utils/packaging.js';
import { PRODUCT_EXPORT_COLUMNS } from '../utils/productExport.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const rows = ref(null);
const labels = ref(false);
const edit = ref(null);
const cats = ref(false);
const cols = [
  { key: 'ImageURL', label: 'Photo' }, { key: 'ProductCode', label: 'Code' }, { key: 'ProductName', label: 'Produit' },
  { key: 'Category', label: 'Catégorie' }, { key: 'PurchasePrice', label: 'Prix de cession', num: true }, { key: 'SellingPrice', label: 'Prix public', num: true }, { key: 'Packaging', label: 'Vente au détail', format: (v, r) => retailTxt(r) }, { key: 'TaxRate', label: 'Taxe', num: true },
  { key: 'CurrentStock', label: 'Stock', num: true }, { key: 'ExpiryDate', label: 'Péremption' },
  { key: 'RackLocation', label: 'Rayon' }, { key: 'Status', label: 'Statut' }
];
function retailTxt(p) {
  const l = packLevels(p)[0];
  return l ? `${l.name} · ${l.per}/boîte · ${money(l.price || num(p.SellingPrice) / l.per)}` : 'Non';
}
function expCls(p) {
  const d = daysUntil(p.ExpiryDate);
  return d < 0 ? 'bad' : d <= num(session.settings.NearExpiryDays || 90) ? 'warn' : '';
}
async function load() {
  const r = await ui.run('Chargement...', async () => {
    if (!pos.categories.length) await pos.ensureCatalog().catch(() => {});
    return api.get('/modules/products');
  });
  if (r) rows.value = r.rows;
}
async function remove(p) {
  if (!(await ui.confirm('Supprimer le produit', `Supprimer définitivement <b>${p.ProductName}</b> ? Cette action est irréversible.`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => api.del('/modules/products/' + encodeURIComponent(p.ProductID)));
  if (ok) { ui.toast('Produit supprimé.'); pos.invalidate(); load(); }
}
onMounted(load);
</script>
