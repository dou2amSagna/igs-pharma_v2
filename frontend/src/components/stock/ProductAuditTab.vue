<template>
  <div>
    <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:10px;align-items:end">
      <div class="field" style="flex:1;min-width:260px;margin:0"><label>Produit</label>
        <ComboBox v-model="label" :options="prodOpts" :free="false" placeholder="Nom, DCI ou code du produit..." @pick="pick" />
      </div>
      <label class="dFld">Du <input v-model="from" type="date" @change="load"></label>
      <label class="dFld">Au <input v-model="to" type="date" @change="load"></label>
      <span style="flex:1"></span>
      <button class="btn secondary sm" :disabled="!rep" @click="print"><AppIcon name="print" :size="14" />Imprimer</button>
      <button class="btn ghost sm" :disabled="!productId" @click="load"><AppIcon name="refresh" :size="14" />Actualiser</button>
    </div>

    <div v-if="!productId" class="empty"><div class="eIc"><AppIcon name="eye" :size="34" /></div>Choisissez un produit, ou cliquez sur l'œil dans Produits &amp; stock.</div>
    <template v-else-if="rep">
      <div class="sumChips">
        <div class="sumChip">Quantité initiale<b>{{ q(rep.initial) }}</b><small>au {{ d(rep.from) }}</small></div>
        <div class="sumChip ok">Entrées<b>+{{ q(rep.entries) }}</b><small>achats, BL, inventaires, ajustements</small></div>
        <div class="sumChip bad">Sorties<b>-{{ q(rep.exits) }}</b><small>ventes, retours fournisseur, ajustements</small></div>
        <div class="sumChip warn">Annulations<b>+{{ q(rep.cancellations) }}</b><small>remises en stock (annulation, avoir)</small></div>
        <div v-if="rep.internal" class="sumChip">Internes<b>{{ rep.internal > 0 ? '+' : '' }}{{ q(rep.internal) }}</b><small>déconditionnement, régularisation</small></div>
        <div class="sumChip">Quantité finale<b>{{ q(rep.last) }}</b><small>au {{ d(rep.to) }}<template v-if="rep.retail && rep.unitsPerBox > 1"> · {{ stockLabel({ UnitsPerBox: rep.unitsPerBox, UnitName: rep.unit }, rep.last / rep.unitsPerBox) }}</template></small></div>
      </div>
      <p class="fHint">Quantités en {{ rep.unit }}{{ rep.retail ? ' (' + rep.unitsPerBox + ' par boîte)' : '' }}. Quantité initiale + entrées − sorties + annulations{{ rep.internal ? ' + internes' : '' }} = quantité finale.<template v-if="rep.truncated"> Seuls les 2 000 premiers mouvements sont listés : réduisez la période.</template></p>
      <DataTable :rows="rows" :columns="cols" :export-name="'Audit_' + rep.productName" empty-icon="layers" empty-text="Aucun mouvement sur cette période." row-key="id" :per="25"
                 search-placeholder="Type, lot, référence, utilisateur...">
        <template #cell-typeLabel="{ row }"><span class="pill" :class="row.qty > 0 ? 'ok' : row.qty < 0 ? 'bad' : ''">{{ row.typeLabel }}</span></template>
        <template #cell-qty="{ row }"><b :style="{ color: row.qty > 0 ? 'var(--price)' : row.qty < 0 ? 'var(--danger)' : '' }">{{ row.qty > 0 ? '+' : '' }}{{ fmtNum(row.qty) }}</b></template>
        <template #cell-balance="{ value }"><b>{{ fmtNum(value) }}</b></template>
        <template #cell-before="{ value }"><span style="color:var(--muted)">{{ fmtNum(value) }}</span></template>
      </DataTable>
    </template>
    <div v-else class="skel" style="height:300px"></div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../AppIcon.vue';
import ComboBox from '../ComboBox.vue';
import DataTable from '../DataTable.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';
import { useSession } from '../../stores/session.js';
import { usePos } from '../../stores/pos.js';
import { fmtNum, todayStr, addDays } from '../../utils/format.js';
import { stockLabel } from '../../utils/packaging.js';
import { printList } from '../../utils/print.js';

const props = defineProps({ products: { type: Array, default: () => [] } });
const ui = useUi();
const session = useSession();
const pos = usePos();
const TYPES = {
  OPENING: 'Stock d\'ouverture', RECEIPT: 'Entrée (achat / BL)', ADJUSTMENT: 'Ajustement', DECONDITION: 'Déconditionnement',
  INVENTORY: 'Inventaire', SALE: 'Vente', RETURN: 'Annulation / avoir', SUPPLIER_RETURN: 'Retour fournisseur', REGULARIZATION: 'Régularisation'
};
const from = ref(addDays(todayStr(), -89));
const to = ref(todayStr());
const label = ref('');
const productId = ref('');
const rep = ref(null);
const list = computed(() => (props.products.length ? props.products : pos.products));
const prodOpts = computed(() => list.value.map((p) => ({ label: p.ProductName + (p.Barcode ? ' · ' + p.Barcode : ''), row: p })));
const at = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '');
const d = (v) => (v ? String(v).split('-').reverse().join('/') : '');
const q = (v) => fmtNum(v) + ' ' + (rep.value ? rep.value.unit : '');
const cols = [
  { key: 'day', label: 'Date et heure', format: (v, r) => at(r.at) }, { key: 'typeLabel', label: 'Action' }, { key: 'reference', label: 'Référence' },
  { key: 'userName', label: 'Par' }, { key: 'qty', label: 'Quantité', num: true }, { key: 'before', label: 'Avant', num: true },
  { key: 'balance', label: 'Après', num: true }, { key: 'lotNumber', label: 'Lot' }, { key: 'detail', label: 'Motif / commentaire' }
];
const rows = computed(() => (rep.value ? rep.value.lines.map((l) => ({ ...l, day: String(l.at || '').slice(0, 10), typeLabel: TYPES[l.type] || l.type,
  before: Math.round((Number(l.balance) - Number(l.qty)) * 10000) / 10000, detail: [l.reason, l.comment].filter(Boolean).join(' · ') })) : []));

function pick(o) { productId.value = o.row.ProductID; load(); }
async function load() {
  if (!productId.value) return;
  rep.value = null;
  const r = await ui.run('Audit du produit...', () => java.get('/stock/products/' + productId.value + '/audit', { from: from.value || undefined, to: to.value || undefined }));
  if (r) rep.value = r;
}
function print() {
  const r = rep.value;
  printList('Audit du produit · ' + r.productName, 'Du ' + d(r.from) + ' au ' + d(r.to) + ' · initiale ' + q(r.initial) + ', entrées +' + q(r.entries) + ', sorties -' + q(r.exits)
    + ', annulations +' + q(r.cancellations) + (r.internal ? ', internes ' + q(r.internal) : '') + ', finale ' + q(r.last),
  ['Date', 'Action', 'Lot', 'Qté', 'Solde', 'Motif', 'Référence', 'Par'],
  rows.value.map((x) => [at(x.at), x.typeLabel, x.lotNumber || '', (x.qty > 0 ? '+' : '') + fmtNum(x.qty), fmtNum(x.balance), x.detail, x.reference || '', x.userName || '']),
  session.settings, { landscape: true, num: [3, 4], stamp: true });
}
/** Ouvre l'audit d'un produit précis (depuis la liste des produits). */
function open(p) { label.value = p.ProductName; productId.value = p.ProductID; load(); }
onMounted(async () => { if (!list.value.length) { try { await pos.ensureCatalog(); } catch (e) { /* liste vide */ } } });
defineExpose({ open });
</script>

<style scoped>
.sumChip small { display: block; color: var(--muted); font-size: 11px; margin-top: 1px; }
.sumChip.ok b { color: var(--price); }
.sumChip.bad b { color: var(--danger); }
.sumChip.warn b { color: var(--warn-ink); }
</style>
