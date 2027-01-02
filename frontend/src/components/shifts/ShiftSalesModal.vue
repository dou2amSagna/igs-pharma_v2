<template>
  <AppModal :title="'Ventes de la session ' + shift.ShiftID" icon="list" size="xl" @close="$emit('close')">
    <div class="sumChips">
      <div class="sumChip">Ouverte par<b>{{ shift.Username || '—' }}</b></div>
      <div class="sumChip">Équipe<b>{{ TEAM_LABEL[shift.Team] || shift.Team || '—' }}</b></div>
      <div class="sumChip">Session<b>{{ shift.JavaStatus === 'OPEN' ? 'En cours' : shift.JavaStatus === 'VALIDATED' ? 'Vérifiée' : 'Clôturée' }}</b></div>
      <div v-if="cash.expected !== null && cash.expected !== '' && cash.expected !== undefined" class="sumChip">Espèces attendues<b>{{ m(cash.expected) }}</b></div>
      <div v-if="cash.difference !== null && cash.difference !== '' && cash.difference !== undefined" class="sumChip" :class="{ bad: num(cash.difference) < 0 }">Écart<b>{{ m(cash.difference) }}</b></div>
    </div>
    <div class="rowFlex" style="gap:6px;margin-bottom:10px" role="tablist" aria-label="Affichage des ventes">
      <button type="button" role="tab" :aria-selected="view === 'sales'" class="btn sm" :class="view === 'sales' ? 'primary' : 'secondary'" @click="view = 'sales'"><AppIcon name="list" :size="13" />Par vente</button>
      <button type="button" role="tab" :aria-selected="view === 'lines'" class="btn sm" :class="view === 'lines' ? 'primary' : 'secondary'" @click="view = 'lines'"><AppIcon name="pill" :size="13" />Par produit</button>
    </div>
    <p v-if="view === 'sales'" class="fHint">Un article oublié, compté en trop ou une mauvaise quantité explique souvent un écart de caisse. Choisissez la vente puis « Corriger » :
      le stock, le paiement et l'écart de la session sont recalculés, la correction est gardée sur la vente et le titulaire est prévenu.</p>
    <div v-if="!rows" class="skel" style="height:300px"></div>
    <ProductLinesTable v-else-if="view === 'lines'" :rows="productLines" :title="'Produits vendus · caisse ' + shift.ShiftID" empty-text="Aucun produit vendu dans cette session." />
    <DataTable v-else :rows="rows" :columns="cols" :per="10" storage-key="shiftSales" sort="at" compact empty-icon="cart" empty-text="Aucune vente dans cette session.">
      <template #cell-number="{ row }"><b>{{ row.number }}</b><span v-if="row.kind === 'VISA'" class="pill" style="margin-left:5px">hors visa</span>
        <span v-if="row.corrections.length" class="pill warn" style="margin-left:5px" :title="histText(row)">corrigée</span><br><small class="sub">{{ row.customerName || 'Client de passage' }}</small></template>
      <template #cell-total="{ row }"><b>{{ m(row.total) }}</b><br><small class="sub">{{ row.payText }}</small></template>
      <template #cell-linesText="{ row }"><span class="lines">{{ row.linesText }}</span></template>
      <template #cell-statusText="{ row }"><span class="pill" :class="row.status === 'COMPLETED' ? 'ok' : 'bad'">{{ row.statusText }}</span></template>
      <template #actions="{ row }">
        <button v-if="canFix(row)" class="btn secondary sm" :aria-label="'Corriger la vente ' + row.number" @click="startFix(row)"><AppIcon name="edit" :size="13" />Corriger</button>
      </template>
    </DataTable>
  </AppModal>

  <!-- correction d'une vente : quantités, lignes retirées, articles ajoutés, mode de paiement de la différence, motif -->
  <SaleFixModal v-if="fix" :sale="fix" @close="fix = null" @done="fixed" />
</template>

<script setup>
// Ventes d'une session de caisse, par vente ou par produit (une ligne par produit et par vente), et leur correction après clôture (titulaire, droit cash:validate) : ligne ajoutée,
// ligne retirée, quantité changée ; le serveur ajuste le stock, le paiement et l'écart de la session.
import { ref, reactive, computed, onMounted } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import DataTable from '../DataTable.vue';
import SaleFixModal from './SaleFixModal.vue';
import ProductLinesTable from './ProductLinesTable.vue';
import { usePos } from '../../stores/pos.js';
import { productLine } from '../../utils/saleLines.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { money, num, fmtDate } from '../../utils/format.js';

const props = defineProps({ shift: { type: Object, required: true } });
const emit = defineEmits(['close', 'changed']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const TEAM_LABEL = { MATIN: 'Matin', SOIR: 'Soir', GARDE: 'Garde' };
const pos = usePos();
const rows = ref(null);
const view = ref('sales');
const productLines = computed(() => (rows.value || []).flatMap((s) => s.lines.map((l) => productLine(
  { id: s.id, no: s.number, at: s.at, cashier: s.cashier, voided: s.status === 'VOIDED' },
  { ...l, name: l.label, retail: l.mode === 'UNIT', qty: l.quantity, returned: l.returnedQty, price: l.unitPrice }, (pos.product(l.productId) || {}).UnitName))));
// le titulaire corrige tout ; caisse ouverte : chaque vendeur ses ventes, celui qui l'a ouverte toutes (contrôlé par le serveur)
const validator = computed(() => session.isAdmin || ((session.permissions || {}).javaPermissions || []).includes('cash:validate'));
const me = computed(() => (session.user && session.user.id) || '-');
const canFix = (s) => s.status === 'COMPLETED' && (validator.value || (props.shift.JavaStatus === 'OPEN' && (s.cashierId === me.value || props.shift.CashierID === me.value)));
// attendu et écart de la session : ceux de la ligne du tableau, puis ceux recalculés par chaque correction
const cash = reactive({ expected: props.shift.ExpectedCash, difference: props.shift.Difference });
const fix = ref(null);

const cols = [
  { key: 'number', label: 'Vente' }, { key: 'at', label: 'Heure', format: (v) => fmtDate(v) },
  { key: 'linesText', label: 'Articles', wrap: true }, { key: 'cashier', label: 'Vendu par' }, { key: 'total', label: 'Total', num: true },
  { key: 'statusText', label: 'Statut' }, { key: 'customerName', label: 'Client', hidden: true }, { key: 'payText', label: 'Paiement', hidden: true }
];
const decorate = (s) => ({
  ...s,
  linesText: s.lines.map((l) => l.label + ' ×' + l.quantity + (l.mode === 'UNIT' ? ' (détail)' : '')).join(', '),
  payText: s.payments.map((p) => p.label + ' ' + m(p.amount)).join(' + '),
  statusText: s.status === 'COMPLETED' ? 'Encaissée' : s.status === 'VOIDED' ? 'Annulée' : s.status
});
const histText = (row) => row.corrections.map((c) => `${fmtDate(c.at)} · ${c.by} : ${m(c.totalBefore)} → ${m(c.totalAfter)} (${c.reason})`).join('\n');

async function load() {
  try {
    const r = await api.get('/shifts/' + encodeURIComponent(props.shift.ShiftID) + '/sales');
    rows.value = r.rows.map(decorate);
  } catch (e) { ui.error(e); rows.value = []; }
}

// ---------- correction (fenêtre SaleFixModal)
function startFix(sale) { fix.value = sale; }
async function fixed(r) {
  if (r.sessionStatus !== 'OPEN' && r.expectedCash !== null && r.expectedCash !== undefined) {
    cash.expected = r.expectedCash;
    cash.difference = r.cashDifference;
  }
  fix.value = null;
  await load();
  emit('changed');
}

onMounted(load);
</script>

<style scoped>
.lines { display: inline-block; max-width: 420px; white-space: normal; font-size: 12px; }
.sumChip.bad b { color: var(--danger); }
</style>
