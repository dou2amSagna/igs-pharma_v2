<template>
  <AppModal :title="'Rayon et réserve · ' + product.ProductName" icon="layers" @close="$emit('close')">
    <div class="rsGrid">
      <div class="rsBox"><small>Stock total</small><b>{{ txt(product.CurrentStock) }}</b></div>
      <div class="rsBox shelf"><small>Au rayon</small><b>{{ txt(shelf) }}</b><small v-if="shelf < num(product.ShelfMin)" class="warnTxt">sous le minimum ({{ product.ShelfMin }})</small></div>
      <div class="rsBox res"><small>En réserve</small><b>{{ fmtNum(reserve) }} boîte{{ reserve > 1 ? 's' : '' }}</b><small v-if="product.ReserveLocation">{{ product.ReserveLocation }}</small></div>
    </div>
    <p class="fHint">La réserve compte des <b>boîtes fermées</b> rangées hors du rayon (arrière-boutique, magasin). Le stock total ne change pas : seule la répartition bouge, chaque transfert est tracé (Gestion des stocks › Historique des transferts).</p>

    <div class="rsAct">
      <div>
        <label>Ranger en réserve</label>
        <div class="rowFlex" style="gap:6px"><input v-model.number="toRes" type="number" min="1" :max="maxToRes" style="width:90px"><span class="fHint" style="margin:0">boîte(s) · {{ maxToRes }} au plus</span></div>
        <button class="btn secondary" :disabled="busy || !(toRes >= 1 && toRes <= maxToRes)" @click="move('TO_RESERVE', toRes)"><AppIcon name="download" :size="14" />Ranger en réserve</button>
      </div>
      <div>
        <label>Sortir de la réserve (vers le rayon)</label>
        <div class="rowFlex" style="gap:6px"><input v-model.number="toShelf" type="number" min="1" :max="reserve" style="width:90px"><span class="fHint" style="margin:0">boîte(s) · {{ reserve }} en réserve</span></div>
        <button class="btn primary" :disabled="busy || !(toShelf >= 1 && toShelf <= reserve)" @click="move('TO_SHELF', toShelf)"><AppIcon name="upload" :size="14" />Sortir de la réserve</button>
      </div>
    </div>

    <details class="rsMore">
      <summary>Emplacement et minimum au rayon</summary>
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-top:8px">
        <label style="flex:1;min-width:180px">Emplacement de réserve<input v-model="loc" type="text" maxlength="120" placeholder="Ex. Magasin, étagère B2"></label>
        <label style="width:150px">Minimum au rayon<input v-model.number="min" type="number" min="0"></label>
      </div>
      <button class="btn ghost sm" :disabled="busy" @click="saveSettings"><AppIcon name="check" :size="13" />Enregistrer</button>
    </details>
  </AppModal>
</template>

<script setup>
import { ref, computed } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';
import { num, fmtNum } from '../../utils/format.js';
import { describeStock, packLevels } from '../../utils/packaging.js';

const props = defineProps({ product: { type: Object, required: true } });
const emit = defineEmits(['close', 'changed']);
const ui = useUi();
const busy = ref(false);
const reserve = computed(() => num(props.product.Reserve));
const shelf = computed(() => num(props.product.CurrentStock) - reserve.value);
const maxToRes = computed(() => Math.max(0, Math.floor(shelf.value + 1e-6)));
const toRes = ref(Math.min(1, maxToRes.value) || 1);
const toShelf = ref(Math.min(Math.max(1, num(props.product.ShelfMin) * 2 - Math.floor(shelf.value)), reserve.value) || 1);
const loc = ref(props.product.ReserveLocation || '');
const min = ref(num(props.product.ShelfMin));
const txt = (v) => (packLevels(props.product).length ? describeStock(props.product, v) : fmtNum(v));

function apply(row) {
  const p = props.product;
  p.Reserve = num(row.reserve);
  p.ShelfStock = num(row.shelf);
  p.ReserveLocation = row.location || '';
  if (row.shelfMin != null) p.ShelfMin = num(row.shelfMin);
  emit('changed', p);
}
async function move(direction, boxes) {
  busy.value = true;
  try {
    const r = await ui.run(direction === 'TO_SHELF' ? 'Sortie de réserve...' : 'Rangement en réserve...', () =>
      java.post('/stock/shelf-reserve/' + props.product.ProductID + '/transfer', { boxes, direction, location: loc.value || null, source: 'Caisse' }));
    if (r) { apply(r.row); ui.toast(direction === 'TO_SHELF' ? boxes + ' boîte(s) sortie(s) de la réserve.' : boxes + ' boîte(s) rangée(s) en réserve.'); }
  } finally { busy.value = false; }
}
async function saveSettings() {
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement...', () => java.put('/stock/shelf-reserve/' + props.product.ProductID + '/settings', { location: loc.value || '', shelfMin: min.value === '' ? null : num(min.value) }));
    if (r) { apply(r); ui.toast('Réglages de la réserve enregistrés.'); }
  } finally { busy.value = false; }
}
</script>

<style scoped>
.rsGrid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin-bottom: 8px; }
.rsBox { border: 1px solid var(--line); border-radius: 12px; padding: 9px 11px; display: grid; gap: 2px; background: var(--card); }
.rsBox small { color: var(--muted); font-size: 11.5px; }
.rsBox b { font-family: 'Sora', sans-serif; font-size: 17px; }
.rsBox.shelf b { color: var(--price); }
.rsBox.res b { color: var(--brand); }
.warnTxt { color: var(--warn-ink) !important; font-weight: 700; }
.rsAct { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin: 6px 0 10px; }
.rsAct > div { display: grid; gap: 6px; border: 1px dashed var(--line2); border-radius: 12px; padding: 10px; }
.rsMore summary { cursor: pointer; font-weight: 700; font-size: 13px; }
@media (max-width: 640px) { .rsGrid, .rsAct { grid-template-columns: 1fr; } }
</style>
