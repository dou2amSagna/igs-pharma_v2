<template>
  <div>
    <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:10px;align-items:end">
      <label class="dFld">Du <input v-model="from" type="date" @change="load"></label>
      <label class="dFld">Au <input v-model="to" type="date" @change="load"></label>
      <select v-model="dir" style="width:auto" @change="load"><option value="">Les deux sens</option><option value="TO_SHELF">Réserve → rayon</option><option value="TO_RESERVE">Rayon → réserve</option></select>
      <span style="flex:1"></span>
      <button class="btn secondary sm" :disabled="!rows || !rows.length" @click="print"><AppIcon name="print" :size="14" />Imprimer</button>
      <button class="btn ghost sm" @click="load"><AppIcon name="refresh" :size="14" />Actualiser</button>
    </div>
    <div v-if="rows" class="sumChips">
      <div class="sumChip">Transferts<b>{{ rows.length }}</b></div>
      <div class="sumChip">Réserve → rayon<b>{{ sum('TO_SHELF') }}</b><small>boîtes</small></div>
      <div class="sumChip">Rayon → réserve<b>{{ sum('TO_RESERVE') }}</b><small>boîtes</small></div>
    </div>
    <div v-if="!rows" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="rows" :columns="cols" export-name="Transferts_rayon_reserve" empty-icon="transfer" empty-text="Aucun transfert sur cette période." row-key="id" :per="25"
               search-placeholder="Produit, utilisateur, origine...">
      <template #cell-productName="{ value }"><b>{{ value }}</b></template>
      <template #cell-dirLabel="{ row }"><span class="pill" :class="row.direction === 'TO_SHELF' ? 'ok' : 'warn'">{{ row.dirLabel }}</span></template>
      <template #cell-boxes="{ value }"><b>{{ value }}</b></template>
    </DataTable>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../AppIcon.vue';
import DataTable from '../DataTable.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';
import { useSession } from '../../stores/session.js';
import { fmtNum, todayStr, addDays } from '../../utils/format.js';
import { printList } from '../../utils/print.js';

const ui = useUi();
const session = useSession();
const from = ref(addDays(todayStr(), -30));
const to = ref(todayStr());
const dir = ref('');
const rows = ref(null);
const at = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '');
const cols = [
  { key: 'day', label: 'Date', format: (v, r) => at(r.createdAt) }, { key: 'productName', label: 'Produit' }, { key: 'dirLabel', label: 'Sens' },
  { key: 'boxes', label: 'Quantité', num: true }, { key: 'shelfAfter', label: 'Rayon après', num: true, format: (v) => (v == null ? '-' : fmtNum(v)) },
  { key: 'reserveAfter', label: 'Réserve après', num: true, format: (v) => (v == null ? '-' : v) }, { key: 'userName', label: 'Par' },
  { key: 'source', label: 'Origine', format: (v, r) => (v || 'Transfert') + (r.comment ? ' · ' + r.comment : '') }
];
const sum = (d) => (rows.value || []).filter((x) => x.direction === d).reduce((a, x) => a + x.boxes, 0);
async function load() {
  const r = await ui.run('Chargement...', () => java.get('/stock/shelf-reserve/transfers', { from: from.value || undefined, to: to.value || undefined, direction: dir.value || undefined }));
  if (r) rows.value = r.map((x) => ({ ...x, day: String(x.createdAt || '').slice(0, 10), dirLabel: x.direction === 'TO_SHELF' ? 'Réserve → rayon' : 'Rayon → réserve', shelfAfter: x.shelfAfter == null ? null : Number(x.shelfAfter) }));
}
function print() {
  printList('Historique des transferts rayon / réserve', 'Du ' + from.value.split('-').reverse().join('/') + ' au ' + to.value.split('-').reverse().join('/') + ' · ' + rows.value.length + ' transfert(s)',
    ['Date', 'Produit', 'Sens', 'Qté', 'Rayon après', 'Réserve après', 'Par', 'Origine'],
    rows.value.map((x) => [at(x.createdAt), x.productName, x.dirLabel, x.boxes, x.shelfAfter == null ? '-' : fmtNum(x.shelfAfter), x.reserveAfter == null ? '-' : x.reserveAfter, x.userName || '', x.source || 'Transfert']),
    session.settings, { landscape: true, num: [3, 4, 5] });
}
onMounted(load);
defineExpose({ load });
</script>
