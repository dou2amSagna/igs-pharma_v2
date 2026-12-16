<template>
  <div>
    <p class="fHint" style="margin-top:0">Écarts constatés à la caisse (« Contrôle stock ») : quantité comptée différente du stock du logiciel.
      <b>Régulariser</b> ajuste le stock à la quantité comptée (mouvement tracé) ; <b>Garder</b> classe l'écart sans toucher au stock (erreur de comptage, produit retrouvé...).</p>
    <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:10px;align-items:end">
      <div class="seg">
        <button type="button" :class="{ on: open }" @click="open = true; load()">À traiter</button>
        <button type="button" :class="{ on: !open }" @click="open = false; load()">Tous les écarts</button>
      </div>
      <template v-if="!open">
        <label class="dFld">Du <input v-model="from" type="date" @change="load"></label>
        <label class="dFld">Au <input v-model="to" type="date" @change="load"></label>
      </template>
      <span style="flex:1"></span>
      <button class="btn secondary sm" :disabled="!rows || !rows.length" @click="print"><AppIcon name="print" :size="14" />Imprimer</button>
      <button class="btn ghost sm" @click="load"><AppIcon name="refresh" :size="14" />Actualiser</button>
    </div>
    <div v-if="rows" class="sumChips">
      <div class="sumChip">Écarts<b>{{ rows.length }}</b></div>
      <div class="sumChip">À traiter<b :style="{ color: openN ? 'var(--danger)' : '' }">{{ openN }}</b></div>
      <div class="sumChip">Manquants (valeur)<b style="color:var(--danger)">{{ m(lossValue) }}</b></div>
      <div class="sumChip">Surplus (valeur)<b>{{ m(gainValue) }}</b></div>
    </div>
    <div v-if="!rows" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="rows" :columns="cols" export-name="Ecarts_stock" empty-icon="check" :empty-text="open ? 'Aucun écart à traiter.' : 'Aucun écart sur cette période.'" row-key="lineId" :per="25">
      <template #cell-productName="{ value }"><b>{{ value }}</b></template>
      <template #cell-diff="{ value }"><b :style="{ color: value < 0 ? 'var(--danger)' : 'var(--price)' }">{{ value > 0 ? '+' : '' }}{{ fmtNum(value) }}</b></template>
      <template #cell-state="{ row }">
        <span v-if="!row.resolution" class="pill bad">À traiter</span>
        <span v-else class="pill" :class="row.resolution === 'ADJUSTED' ? 'ok' : ''" :title="row.resolutionNote || ''">{{ row.resolution === 'ADJUSTED' ? 'Stock ajusté' : 'Classé' }} · {{ row.resolvedBy }}</span>
      </template>
      <template v-if="canFix" #actions="{ row }">
        <template v-if="!row.resolution">
          <button class="btn primary sm" :disabled="busy" title="Ajuster le stock à la quantité comptée" @click="fix(row)">Régulariser</button>
          <button class="btn ghost sm" :disabled="busy" title="Classer sans modifier le stock" @click="keep(row)">Garder</button>
        </template>
      </template>
    </DataTable>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../AppIcon.vue';
import DataTable from '../DataTable.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';
import { useSession } from '../../stores/session.js';
import { usePos } from '../../stores/pos.js';
import { fmtNum, money, todayStr, addDays } from '../../utils/format.js';
import { printList } from '../../utils/print.js';

const emit = defineEmits(['changed']);
const ui = useUi();
const session = useSession();
const pos = usePos();
const m = (v) => money(v, session.settings);
const open = ref(true);
const from = ref(addDays(todayStr(), -90));
const to = ref(todayStr());
const rows = ref(null);
const busy = ref(false);
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const canFix = computed(() => session.isAdmin || perms.value.includes('stock:adjust'));
const at = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '');
const cols = [
  { key: 'day', label: 'Date', format: (v, r) => at(r.createdAt) }, { key: 'number', label: 'Contrôle' }, { key: 'userName', label: 'Compté par' },
  { key: 'scopeLabel', label: 'Où', format: (v, r) => (r.referenceSession ? v + ' · après la ' + r.referenceSession : v) }, { key: 'productName', label: 'Produit' },
  { key: 'systemQty', label: 'Logiciel', num: true, format: fmtNum }, { key: 'countedQty', label: 'Compté', num: true, format: fmtNum },
  { key: 'diff', label: 'Écart', num: true }, { key: 'gapValue', label: 'Valeur', num: true, format: (v) => m(v) }, { key: 'state', label: 'Suite', format: (v, r) => (r.resolution ? (r.resolution === 'ADJUSTED' ? 'Stock ajusté' : 'Classé') : 'À traiter') }
];
const openN = computed(() => (rows.value || []).filter((r) => !r.resolution).length);
const lossValue = computed(() => (rows.value || []).filter((r) => r.diff < 0).reduce((a, r) => a + Math.abs(r.gapValue), 0));
const gainValue = computed(() => (rows.value || []).filter((r) => r.diff > 0).reduce((a, r) => a + Math.abs(r.gapValue), 0));

async function load() {
  const q = open.value ? { open: true } : { open: false, from: from.value || undefined, to: to.value || undefined };
  const r = await ui.run('Chargement...', () => java.get('/stock/controls/gaps', q));
  if (r) rows.value = r.map((x) => ({ ...x, day: String(x.createdAt || '').slice(0, 10), scopeLabel: x.scope === 'ALL' ? 'Stock total' : 'Rayon', systemQty: Number(x.systemQty), countedQty: Number(x.countedQty), diff: Number(x.diff), state: x.resolution || '' }));
}
async function resolve(row, body, msg) {
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement...', () => java.post('/stock/controls/lines/' + row.lineId + '/resolve', body));
    if (r) { ui.toast(msg); await load(); emit('changed'); pos.invalidate(); }
  } finally { busy.value = false; }
}
async function fix(row) {
  const ok = await ui.confirm('Régulariser l\'écart', `Le stock de <b>${row.productName}</b> sera ${row.diff < 0 ? 'diminué' : 'augmenté'} de <b>${fmtNum(Math.abs(row.diff))}</b> (contrôle ${row.number}). Le mouvement est tracé.`, 'Ajuster le stock');
  if (!ok) return;
  resolve(row, { action: 'ADJUST', reason: row.diff < 0 ? 'CORRECTION' : 'FOUND', note: 'Contrôle ' + row.number }, 'Stock de ' + row.productName + ' ajusté.');
}
async function keep(row) {
  const f = await ui.form({ title: 'Garder le stock du logiciel', message: `L'écart sur <b>${row.productName}</b> sera classé sans modifier le stock.`, okLabel: 'Classer',
    fields: [{ key: 'note', label: 'Motif', type: 'select', value: 'Erreur de comptage', options: ['Erreur de comptage', 'Produit retrouvé ailleurs', 'Vente non encore saisie', 'Autre'] }, { key: 'more', label: 'Précision (facultatif)' }] });
  if (!f) return;
  resolve(row, { action: 'KEEP', note: f.note + (f.more ? ' · ' + f.more : '') }, 'Écart classé.');
}
function print() {
  printList(open.value ? 'Écarts de stock à traiter' : 'Écarts de stock', rows.value.length + ' écart(s)',
    ['Date', 'Contrôle', 'Produit', 'Logiciel', 'Compté', 'Écart', 'Valeur', 'Suite'],
    rows.value.map((x) => [at(x.createdAt), x.number, x.productName, fmtNum(x.systemQty), fmtNum(x.countedQty), (x.diff > 0 ? '+' : '') + fmtNum(x.diff), m(x.gapValue), x.resolution ? (x.resolution === 'ADJUSTED' ? 'Stock ajusté' : 'Classé') + ' (' + x.resolvedBy + ')' : 'À traiter']),
    session.settings, { landscape: true, num: [3, 4, 5, 6] });
}
onMounted(load);
defineExpose({ load });
</script>

<style scoped>
.seg { display: inline-flex; border: 1px solid var(--line2); border-radius: 10px; overflow: hidden; }
.seg button { border: none; background: var(--card); padding: 7px 11px; font: inherit; font-size: 12.5px; font-weight: 700; color: var(--muted); cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; }
</style>
