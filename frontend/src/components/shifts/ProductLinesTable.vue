<template>
  <DataTable :rows="rows" :columns="cols" :per="20" storage-key="productLines" sort="at" compact row-key="key" empty-icon="pill" :empty-text="emptyText"
             caption="Produits vendus, une ligne par vente" search-placeholder="Produit, n° de vente, vendeur..." export-name="Produits_vendus" :export-title="title" :export-columns="exportCols">
    <template #cell-saleNo="{ row }"><b>{{ row.saleNo }}</b></template>
    <template #cell-name="{ row }"><b :class="{ off: row.state === 'Vente annulée' || row.state === 'Retourné' }">{{ row.name }}</b>
      <span v-if="row.state !== 'Vendu'" class="pill bad" style="margin-left:5px">{{ row.state }}</span></template>
    <template #cell-qty="{ row }"><b>{{ row.qtyText }}</b></template>
    <template #cell-before="{ row }">{{ row.beforeText }}</template>
    <template #cell-after="{ row }"><b :style="{ color: row.after !== null && row.after < 0 ? 'var(--danger)' : '' }">{{ row.afterText }}</b></template>
  </DataTable>
  <p class="fHint">Une ligne par produit et par vente : le même produit vendu à nouveau fait une nouvelle ligne. « Stock avant » et « Stock après » sont
    ceux du logiciel au moment de la vente ; une annulation ou un retour remet l'article en stock sans changer ces chiffres.
    « — » : vente faite avant la mise en place de ce suivi, ou article sans suivi de stock.</p>
</template>

<script setup>
// Produits vendus, une ligne par produit et par vente (voir utils/saleLines.js) : file de dispensation et ventes d'une caisse.
import { computed } from 'vue';
import DataTable from '../DataTable.vue';
import { useSession } from '../../stores/session.js';
import { money, fmtDate } from '../../utils/format.js';

const props = defineProps({
  rows: { type: Array, required: true },
  title: { type: String, default: 'Produits vendus' },
  emptyText: { type: String, default: 'Aucun produit vendu.' }
});
const session = useSession();
// caisse à cheval sur plusieurs jours : la date accompagne l'heure
const severalDays = computed(() => new Set(props.rows.map((r) => String(r.at).slice(0, 10))).size > 1);
const hour = (v) => (severalDays.value ? fmtDate(v) : String(v || '').slice(11, 16));
const cols = computed(() => [
  { key: 'saleNo', label: 'N° de vente' }, { key: 'name', label: 'Produit', main: true, wrap: true },
  { key: 'ppu', label: 'PPU', num: true, format: (v) => money(v, session.settings) }, { key: 'at', label: 'Heure de vente', format: hour },
  { key: 'qty', label: 'Quantité vendue', num: true, keep: true }, { key: 'before', label: 'Stock avant', num: true, keep: true },
  { key: 'after', label: 'Stock après', num: true, keep: true }, { key: 'seller', label: 'Vendu par', fold: 1 }
]);
const exportCols = computed(() => [
  { key: 'saleNo', label: 'N° de vente' }, { key: 'name', label: 'Produit' }, { key: 'ppu', label: 'PPU', num: true },
  { key: 'at', label: 'Heure de vente', value: (r) => fmtDate(r.at) }, { key: 'qtyText', label: 'Quantité vendue' },
  { key: 'beforeText', label: 'Stock avant vente' }, { key: 'afterText', label: 'Stock après vente' },
  { key: 'seller', label: 'Vendu par' }, { key: 'state', label: 'État' }
]);
</script>

<style scoped>
.off { text-decoration: line-through; color: var(--muted); }
</style>
