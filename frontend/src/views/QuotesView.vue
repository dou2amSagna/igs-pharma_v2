<template>
  <PageHead title="Proformas (devis)" sub="Paniers devenus factures proforma : aucun stock ne bouge avant la vente.">
    <div class="filters" style="margin:0;border:none;padding:0;background:none"><PeriodFilter :from="from" :to="to" @change="setPeriod" /></div>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:300px"></div>
  <div v-else class="qTot"><span>Total des proformas {{ periodLabel }}</span><b>{{ m(total) }}</b><small>{{ rows.length }} proforma(s)</small></div>
  <DataTable v-if="rows" :rows="rows" :columns="cols" export-name="Proformas" empty-icon="bill">
    <template #cell-QuoteID="{ value }"><b>{{ value }}</b></template>
    <template #cell-Status="{ row }"><span class="pill" :class="row.Status === 'Converted' ? 'ok' : row.Status === 'Cancelled' || row.Expired === 'YES' ? 'bad' : 'warn'">{{ row.Status === 'Converted' ? 'Transformée' : row.Status === 'Cancelled' ? 'Annulée' : row.Expired === 'YES' ? 'Expirée' : 'Ouverte' }}</span></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Aperçu et impression" @click="preview(row)"><AppIcon name="eye" :size="14" /></button>
      <button class="rowBtn" title="Imprimer" @click="print(row)"><AppIcon name="print" :size="14" /></button>
      <template v-if="row.Status === 'Open' && session.canWrite('pos')">
        <button class="rowBtn" title="Transformer en vente" @click="toSale(row)"><AppIcon name="cart" :size="14" /></button>
        <button class="rowBtn del" title="Annuler" @click="cancel(row)"><AppIcon name="x" :size="14" /></button>
      </template>
    </template>
  </DataTable>
  <QuotePreviewModal v-if="shown" :quote="shown" @close="shown = null" />
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import PeriodFilter from '../components/PeriodFilter.vue';
import DataTable from '../components/DataTable.vue';
import QuotePreviewModal from '../components/QuotePreviewModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtDate, num, todayStr } from '../utils/format.js';
import { printQuote } from '../utils/print.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const router = useRouter();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const cols = [
  { key: 'QuoteID', label: 'N°' }, { key: 'DateTime', label: 'Date', format: fmtDate }, { key: 'CustomerName', label: 'Client' }, { key: 'GrandTotal', label: 'Total', num: true, format: m },
  { key: 'PatientShare', label: 'Part patient', num: true, format: m }, { key: 'ValidUntil', label: 'Valable jusqu\'au', format: fmtDate }, { key: 'CreatedBy', label: 'Par' }, { key: 'Status', label: 'État' }
];
// par défaut : les proformas du jour
const from = ref(todayStr()), to = ref(todayStr());
const total = computed(() => (rows.value || []).reduce((a, r) => a + num(r.GrandTotal), 0));
const periodLabel = computed(() => (from.value === to.value ? (from.value === todayStr() ? 'du jour' : 'du ' + fmtDate(from.value)) : 'du ' + fmtDate(from.value) + ' au ' + fmtDate(to.value)));
let asked = 0;
async function load() {
  const turn = ++asked;
  const r = await ui.run('Chargement...', () => api.get('/quotes', { fromDate: from.value, toDate: to.value }));
  if (r && turn === asked) rows.value = r.rows;
}
function setPeriod(p) { from.value = p.from; to.value = p.to; load(); }
async function full(row) { const r = await ui.run('Chargement...', () => api.get('/quotes/' + encodeURIComponent(row.QuoteID))); return r ? r.quote : null; }
async function print(row) { const q = await full(row); if (q) printQuote(q, session.settings); }
const shown = ref(null);
async function preview(row) { const q = await full(row); if (q) shown.value = q; }
async function toSale(row) {
  const q = await full(row);
  if (!q) return;
  if (pos.cart.length && !(await ui.confirm('Panier en cours', 'Remplacer le panier actuel par cette proforma ?', 'Remplacer'))) return;
  await pos.load();
  pos.loadQuote(q);
  router.push('/pos');
}
async function cancel(row) {
  if (!(await ui.confirm('Annuler', `Annuler la proforma <b>${row.QuoteID}</b> ?`, 'Annuler la proforma', true))) return;
  const ok = await ui.run('Annulation...', async () => { await api.post('/quotes/' + encodeURIComponent(row.QuoteID) + '/cancel', {}); return true; });
  if (ok) load();
}
onMounted(load);
</script>

<style scoped>
.qTot { display: inline-grid; gap: 2px; padding: 8px 14px; margin-bottom: 12px; background: var(--softer); border: 1px solid var(--brand); border-radius: 12px; }
.qTot span { font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: .4px; color: var(--muted); }
.qTot b { font-family: 'Sora', sans-serif; font-size: 16px; color: var(--ink); } .qTot small { font-size: 11px; color: var(--muted); }
</style>
