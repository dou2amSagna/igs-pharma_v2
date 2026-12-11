<template>
  <AppModal title="Contrôle de stock" icon="box" size="lg" sticky @close="$emit('close')">
    <template v-if="!done">
      <p class="fHint" style="margin-top:0">Comptez quelques produits et saisissez la quantité trouvée (0 si aucun). Le stock du logiciel n'est pas affiché :
        le comptage reste objectif. Chaque écart est signalé au titulaire, qui le régularise dans <b>Gestion des stocks › Écarts de stock</b>.</p>
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:8px">
        <div class="seg">
          <button type="button" :class="{ on: scope === 'SHELF' }" @click="scope = 'SHELF'">Au rayon</button>
          <button type="button" :class="{ on: scope === 'ALL' }" @click="scope = 'ALL'">Stock total (rayon + réserve)</button>
        </div>
        <div style="flex:1;min-width:220px;position:relative">
          <input ref="qEl" v-model="q" type="text" placeholder="Ajouter un produit : nom, DCI, code-barres puis Entrée" @keydown.enter.prevent="addFirst">
          <div v-if="hits.length" class="hits">
            <button v-for="p in hits" :key="p.ProductID" type="button" @click="add(p)">{{ p.ProductName }} <small>{{ p.RackLocation || '' }}</small></button>
          </div>
        </div>
        <button v-if="soldIds.length" class="btn ghost sm" type="button" @click="addSold"><AppIcon name="cart" :size="13" />Produits du panier ({{ soldIds.length }})</button>
      </div>
      <div v-if="!lines.length" class="empty" style="padding:18px"><div class="eIc"><AppIcon name="box" :size="28" /></div>Aucun produit à contrôler.</div>
      <table v-else class="dt">
        <thead><tr><th>Produit</th><th>Rayon</th><th class="num">Compté ({{ scope === 'SHELF' ? 'au rayon' : 'total' }})</th><th></th></tr></thead>
        <tbody>
          <tr v-for="(l, i) in lines" :key="l.id">
            <td><b>{{ l.name }}</b><div v-if="l.unit" class="fHint" style="margin:0">Boîte ouverte : saisissez la fraction (ex. 2,5 = 2 boîtes et demie)</div></td>
            <td>{{ l.rack || '-' }}</td>
            <td class="num"><input :ref="(el) => (inputs[i] = el)" v-model="l.cnt" type="number" min="0" step="any" style="width:110px;text-align:right" @keydown.enter.prevent="next(i)"></td>
            <td><button class="rowBtn del" title="Retirer" type="button" @click="lines.splice(i, 1)"><AppIcon name="x" :size="14" /></button></td>
          </tr>
        </tbody>
      </table>
    </template>
    <template v-else>
      <div class="ctlRes" :class="done.status === 'OK' ? 'ok' : 'gap'">
        <AppIcon :name="done.status === 'OK' ? 'check' : 'alert'" :size="22" />
        <div><b>{{ done.number }} · {{ done.status === 'OK' ? 'Stock conforme' : done.gapsCount + ' écart(s) signalé(s) au titulaire' }}</b>
          <div class="fHint" style="margin:0">{{ done.linesCount }} produit(s) contrôlé(s) {{ done.scope === 'SHELF' ? 'au rayon' : 'sur le stock total' }}.</div></div>
      </div>
      <table v-if="done.gapsCount" class="dt" style="margin-top:10px">
        <thead><tr><th>Produit</th><th class="num">Logiciel</th><th class="num">Compté</th><th class="num">Écart</th></tr></thead>
        <tbody><tr v-for="l in done.lines.filter((x) => Number(x.diff))" :key="l.id"><td>{{ l.productName }}</td><td class="num">{{ fmtNum(l.systemQty) }}</td><td class="num">{{ fmtNum(l.countedQty) }}</td>
          <td class="num"><b :style="{ color: Number(l.diff) < 0 ? 'var(--danger)' : 'var(--price)' }">{{ Number(l.diff) > 0 ? '+' : '' }}{{ fmtNum(l.diff) }}</b></td></tr></tbody>
      </table>
    </template>
    <template #footer>
      <template v-if="!done">
        <button class="btn ghost" type="button" @click="$emit('close')">Annuler</button>
        <button class="btn primary" type="button" :disabled="!lines.length || busy" @click="save"><AppIcon name="check" :size="15" />Enregistrer le contrôle</button>
      </template>
      <template v-else>
        <button class="btn secondary" type="button" @click="restart">Nouveau contrôle</button>
        <button class="btn primary" type="button" @click="$emit('close')">Fermer</button>
      </template>
    </template>
  </AppModal>
</template>

<script setup>
import { ref, computed, nextTick } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { java } from '../../api.js';
import { usePos } from '../../stores/pos.js';
import { useUi } from '../../stores/ui.js';
import { fold, searchWords, matchesAll } from '../../utils/search.js';
import { fmtNum, yes } from '../../utils/format.js';
import { packLevels } from '../../utils/packaging.js';

defineEmits(['close']);
const pos = usePos();
const ui = useUi();
const scope = ref('SHELF');
const q = ref('');
const qEl = ref(null);
const lines = ref([]);
const inputs = ref([]);
const busy = ref(false);
const done = ref(null);
const tracked = computed(() => pos.products.filter((p) => yes(p.StockTracking) && p.Status !== 'Inactive'));
const hits = computed(() => {
  const w = searchWords(q.value);
  if (!w.length) return [];
  const code = q.value.trim().toLowerCase();
  return tracked.value.filter((p) => String(p.Barcode || '').toLowerCase() === code || matchesAll(fold([p.ProductName, p.DCI, p.Barcode, p.ProductCode].join(' ')), w)).slice(0, 8);
});
const soldIds = computed(() => [...new Set(pos.cart.map((c) => c.productId))].filter((id) => { const p = pos.product(id); return p && yes(p.StockTracking); }));
function add(p) {
  q.value = '';
  if (lines.value.some((l) => l.id === p.ProductID)) return;
  lines.value.push({ id: p.ProductID, name: p.ProductName, rack: p.RackLocation, unit: packLevels(p).length > 0, cnt: '' });
  const i = lines.value.length - 1;
  nextTick(() => inputs.value[i] && inputs.value[i].focus());
}
function addFirst() { if (hits.value.length) add(hits.value[0]); }
function addSold() { soldIds.value.forEach((id) => add(pos.product(id))); }
function next(i) { if (inputs.value[i + 1]) inputs.value[i + 1].focus(); else if (qEl.value) qEl.value.focus(); }
async function save() {
  const bad = lines.value.find((l) => l.cnt === '' || l.cnt === null || Number.isNaN(Number(l.cnt)) || Number(l.cnt) < 0);
  if (bad) { ui.toast('Saisissez la quantité comptée pour « ' + bad.name + ' » (0 si aucun).', true); return; }
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement du contrôle...', () => java.post('/stock/controls', { scope: scope.value, sessionId: pos.openShift && pos.openShift.ShiftUUID ? pos.openShift.ShiftUUID : null, lines: lines.value.map((l) => ({ productId: l.id, counted: Number(l.cnt) })) }));
    if (r) { done.value = r; ui.toast(r.status === 'OK' ? 'Stock conforme.' : 'Écart signalé au titulaire.', r.status !== 'OK'); }
  } finally { busy.value = false; }
}
function restart() { done.value = null; lines.value = []; nextTick(() => qEl.value && qEl.value.focus()); }
</script>

<style scoped>
.seg { display: inline-flex; border: 1px solid var(--line2); border-radius: 10px; overflow: hidden; }
.seg button { border: none; background: var(--card); padding: 7px 11px; font: inherit; font-size: 12.5px; font-weight: 700; color: var(--muted); cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; }
.hits { position: absolute; z-index: 5; left: 0; right: 0; top: 100%; background: var(--card); border: 1px solid var(--line2); border-radius: 10px; box-shadow: 0 8px 22px rgba(0,0,0,.12); display: grid; max-height: 260px; overflow: auto; }
.hits button { text-align: left; border: none; background: none; padding: 8px 10px; font: inherit; font-size: 13px; cursor: pointer; }
.hits button:hover { background: var(--softer); }
.hits small { color: var(--muted); margin-left: 6px; }
.ctlRes { display: flex; gap: 10px; align-items: center; padding: 12px; border-radius: 12px; }
.ctlRes.ok { background: #e9f8ee; color: #136c35; }
.ctlRes.gap { background: var(--warn-bg); color: var(--warn-ink); }
</style>
