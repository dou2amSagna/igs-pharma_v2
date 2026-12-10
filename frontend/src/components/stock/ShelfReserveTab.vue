<template>
  <div>
    <div class="sumChips">
      <div class="sumChip">Produits<b>{{ shown.length }}</b></div>
      <div class="sumChip">{{ where === 'shelf' ? 'Boîtes au rayon' : 'Boîtes en réserve' }}<b>{{ fmtNum(tot.q) }}</b></div>
      <div class="sumChip">Valeur (prix de cession)<b>{{ m(tot.v) }}</b></div>
      <div v-if="where === 'shelf'" class="sumChip">Sous le minimum<b :style="{ color: tot.low ? 'var(--warn-ink)' : '' }">{{ tot.low }}</b></div>
      <div v-if="where === 'shelf'" class="sumChip" style="cursor:pointer" title="Rayon sous le minimum et réserve disponible" @click="onlyRestock = !onlyRestock">À réassortir<b :style="{ color: tot.restock ? 'var(--warn-ink)' : '' }">{{ tot.restock }}</b></div>
    </div>
    <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:10px">
      <label class="chk" style="white-space:nowrap"><input v-model="showEmpty" type="checkbox"> Afficher aussi les {{ where === 'shelf' ? 'rayons vides' : 'articles sans réserve' }}</label>
      <label v-if="where === 'shelf'" class="chk" style="white-space:nowrap"><input v-model="onlyRestock" type="checkbox"> Seulement à réassortir</label>
      <select v-model="zone" style="width:auto"><option value="">Tous les rayons</option><option v-for="z in zones" :key="z">{{ z }}</option></select>
      <span class="spacer" style="flex:1"></span>
      <button class="btn secondary sm" @click="print"><AppIcon name="print" :size="14" />Imprimer la liste</button>
      <button v-if="canMove" class="btn primary sm" :disabled="!pending.length || busy" @click="applyAll"><AppIcon name="transfer" :size="14" />Transférer les quantités saisies ({{ pending.length }})</button>
      <button class="btn ghost sm" :disabled="busy" @click="load"><AppIcon name="refresh" :size="14" />Actualiser</button>
    </div>
    <div v-if="rows === null" class="skel" style="height:320px"></div>
    <DataTable v-else :rows="shown" :columns="cols" :export-name="where === 'shelf' ? 'Stock_rayon' : 'Stock_reserve'" empty-icon="layers" row-key="productId" :per="25"
               :empty-text="where === 'shelf' ? 'Aucun produit au rayon.' : 'Aucun produit en réserve.'">
      <template #cell-name="{ row }"><b>{{ row.name }}</b><div v-if="row.dci" class="fHint" style="margin:0">{{ row.dci }}</div></template>
      <template #cell-shelf="{ row }"><b :style="{ color: num(row.shelf) <= 0 ? 'var(--danger)' : num(row.shelf) <= row.shelfMin ? 'var(--warn-ink)' : '' }">{{ fmtNum(row.shelf) }}</b>
        <small v-if="row.toRestock" class="restock">à réassortir · {{ row.suggest }} conseillée(s)</small></template>
      <template #cell-reserve="{ row }"><b style="color:var(--brand)">{{ row.reserve }}</b></template>
      <template #cell-location="{ row }">
        <input v-if="canSettings && where === 'reserve'" v-model="row.location" class="locIn" type="text" maxlength="120" placeholder="ex. Réserve A · étagère 2" @change="saveLoc(row)">
        <template v-else>{{ row.location || '-' }}</template>
      </template>
      <template #cell-shelfMin="{ row }">
        <input v-if="canSettings" v-model.number="row.shelfMin" class="minIn" type="number" min="0" :title="row.shelfMinSet ? 'Minimum réglé pour cet article' : 'Minimum par défaut (seuil de commande)'" @change="saveMin(row)">
        <template v-else>{{ row.shelfMin }}</template>
      </template>
      <template v-if="canMove" #cell-move="{ row }">
        <div class="mvCell">
          <input v-model.number="qty[row.productId]" type="number" min="0" :max="maxOf(row)" placeholder="0" :aria-label="'Quantité à transférer : ' + row.name">
          <button class="rowBtn" type="button" :title="where === 'shelf' ? 'Tout le rayon (boîtes entières)' : 'Toute la réserve'" @click="qty[row.productId] = maxOf(row)">max</button>
          <button class="btn sm" :class="where === 'shelf' ? 'secondary' : 'primary'" type="button" :disabled="busy || !(qty[row.productId] > 0 && qty[row.productId] <= maxOf(row))" @click="one(row)">{{ where === 'shelf' ? '→ Réserve' : '→ Rayon' }}</button>
        </div>
      </template>
    </DataTable>
    <p class="fHint">{{ where === 'shelf' ? 'Mettre en réserve : les boîtes fermées quittent le rayon et vont en réserve.' : 'Sortir au rayon : les boîtes quittent la réserve et vont au rayon.' }}
      Le stock total ne change pas ; chaque transfert est enregistré dans l'historique. Une vente sort d'abord du rayon ; si le rayon ne suffit pas, la réserve est entamée automatiquement.</p>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, watch } from 'vue';
import AppIcon from '../AppIcon.vue';
import DataTable from '../DataTable.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';
import { useSession } from '../../stores/session.js';
import { usePos } from '../../stores/pos.js';
import { num, fmtNum, money } from '../../utils/format.js';
import { printList } from '../../utils/print.js';

const props = defineProps({ where: { type: String, default: 'shelf' } }); // shelf | reserve
const emit = defineEmits(['changed']);
const ui = useUi();
const session = useSession();
const pos = usePos();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const qty = reactive({});
const busy = ref(false);
const showEmpty = ref(false);
const onlyRestock = ref(false);
const zone = ref('');
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const has = (...k) => session.isAdmin || k.some((x) => perms.value.includes(x));
const canMove = computed(() => has('stock:adjust', 'stock:decondition', 'inventory:count'));
const canSettings = computed(() => has('stock:adjust', 'catalog:write'));

const cols = computed(() => {
  const c = [
    { key: 'code', label: 'Code' }, { key: 'name', label: 'Produit' },
    { key: props.where === 'shelf' ? 'shelfName' : 'location', label: props.where === 'shelf' ? 'Rayon' : 'Emplacement réserve' },
    props.where === 'shelf' ? { key: 'shelf', label: 'Au rayon', num: true } : { key: 'reserve', label: 'En réserve', num: true },
    props.where === 'shelf' ? { key: 'shelfMin', label: 'Minimum', num: true } : { key: 'shelf', label: 'Au rayon', num: true },
    props.where === 'shelf' ? { key: 'reserve', label: 'En réserve', num: true } : { key: 'shelfMin', label: 'Minimum rayon', num: true },
    { key: 'total', label: 'Stock total', num: true, format: (v) => fmtNum(v) },
    { key: 'purchasePrice', label: 'Prix de cession', num: true, format: (v) => (v > 0 ? m(v) : '-') }
  ];
  if (props.where === 'reserve') c.splice(3, 0, { key: 'shelfName', label: 'Rayon' });
  if (canMove.value) c.push({ key: 'move', label: 'Quantité à transférer', filter: false });
  return c;
});
const zones = computed(() => [...new Set((rows.value || []).map((r) => r.shelfName).filter(Boolean))].sort());
const shown = computed(() => (rows.value || []).filter((r) => {
  if (zone.value && r.shelfName !== zone.value) return false;
  if (onlyRestock.value && !r.toRestock) return false;
  if (showEmpty.value) return true;
  return props.where === 'shelf' ? num(r.shelf) > 0 : r.reserve > 0;
}));
const tot = computed(() => {
  let q = 0, v = 0, low = 0, restock = 0;
  shown.value.forEach((r) => {
    const n = props.where === 'shelf' ? num(r.shelf) : r.reserve;
    q += n; v += n * num(r.purchasePrice);
    if (num(r.shelf) <= r.shelfMin) low++;
    if (r.toRestock) restock++;
  });
  return { q: Math.round(q * 100) / 100, v: Math.round(v), low, restock };
});
const maxOf = (r) => (props.where === 'shelf' ? Math.max(0, Math.floor(num(r.shelf) + 1e-6)) : r.reserve);
const pending = computed(() => shown.value.filter((r) => num(qty[r.productId]) > 0 && num(qty[r.productId]) <= maxOf(r)));
const direction = computed(() => (props.where === 'shelf' ? 'TO_RESERVE' : 'TO_SHELF'));

async function load() {
  const r = await ui.run('Chargement...', () => java.get('/stock/shelf-reserve', { where: 'all' }));
  if (r) rows.value = r;
}
function replace(row) {
  const i = rows.value.findIndex((x) => x.productId === row.productId);
  if (i >= 0) rows.value.splice(i, 1, row);
  const p = pos.product(row.productId);
  if (p) { p.Reserve = row.reserve; p.ShelfStock = num(row.shelf); p.ReserveLocation = row.location || ''; p.ShelfMin = row.shelfMin; }
}
async function one(row) {
  const boxes = num(qty[row.productId]);
  busy.value = true;
  try {
    const r = await ui.run('Transfert...', () => java.post('/stock/shelf-reserve/' + row.productId + '/transfer', { boxes, direction: direction.value, source: 'Gestion des stocks' }));
    if (r) { replace(r.row); delete qty[row.productId]; ui.toast(boxes + ' boîte(s) ' + (direction.value === 'TO_SHELF' ? 'sortie(s) au rayon.' : 'rangée(s) en réserve.')); emit('changed'); }
  } finally { busy.value = false; }
}
async function applyAll() {
  const items = pending.value.map((r) => ({ productId: r.productId, boxes: num(qty[r.productId]), direction: direction.value }));
  if (!items.length) return;
  busy.value = true;
  try {
    const r = await ui.run('Transferts...', () => java.post('/stock/shelf-reserve/bulk', { items, source: 'Gestion des stocks' }));
    if (r) {
      r.results.forEach((x) => { replace(x.row); delete qty[x.row.productId]; });
      ui.toast(r.done + ' transfert(s) enregistré(s)' + (r.errors.length ? ' · ' + r.errors.length + ' refusé(s) : ' + r.errors.join(' ; ') : '.'), !!r.errors.length);
      emit('changed');
    }
  } finally { busy.value = false; }
}
async function saveSettings(row, body) {
  const r = await ui.run('Enregistrement...', () => java.put('/stock/shelf-reserve/' + row.productId + '/settings', body));
  if (r) { replace(r); ui.toast('Enregistré.'); }
}
const saveLoc = (row) => saveSettings(row, { location: row.location || '', shelfMin: row.shelfMinSet ? row.shelfMin : null });
const saveMin = (row) => saveSettings(row, { location: row.location || null, shelfMin: row.shelfMin === '' || row.shelfMin === null ? null : num(row.shelfMin), clearShelfMin: row.shelfMin === '' || row.shelfMin === null });
function print() {
  const shelf = props.where === 'shelf';
  printList(shelf ? 'Stock rayon' : 'Stock réserve', shown.value.length + ' produit(s) · ' + fmtNum(tot.value.q) + ' boîte(s)',
    shelf ? ['Code', 'Produit', 'Rayon', 'Au rayon', 'Minimum', 'En réserve', 'Compté'] : ['Code', 'Produit', 'Emplacement', 'En réserve', 'Au rayon', 'Sorti'],
    shown.value.map((r) => (shelf ? [r.code || '', r.name, r.shelfName || '', fmtNum(r.shelf), r.shelfMin, r.reserve, '[ ]'] : [r.code || '', r.name, r.location || '', r.reserve, fmtNum(r.shelf), '[ ]'])),
    session.settings, { num: shelf ? [3, 4, 5] : [3, 4] });
}
watch(() => props.where, () => { Object.keys(qty).forEach((k) => delete qty[k]); });
onMounted(load);
defineExpose({ load });
</script>

<style scoped>
.restock { display: block; color: var(--warn-ink); font-size: 11px; font-weight: 700; }
.mvCell { display: flex; gap: 4px; align-items: center; justify-content: flex-end; }
.mvCell input { width: 70px; text-align: right; padding: 5px 6px; }
.locIn { min-width: 150px; padding: 5px 7px; font-size: 12.5px; }
.minIn { width: 64px; text-align: right; padding: 5px 6px; }
</style>
