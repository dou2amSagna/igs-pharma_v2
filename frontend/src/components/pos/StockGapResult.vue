<template>
  <div>
    <div class="ctlRes" :class="ctl.gapsCount && open.length ? 'gap' : 'ok'" role="status">
      <AppIcon :name="ctl.gapsCount && open.length ? 'alert' : 'check'" :size="22" />
      <div><b>{{ ctl.number }} · {{ title }}</b>
        <div class="fHint" style="margin:0">{{ ctl.linesCount }} produit(s) contrôlé(s) {{ shelf ? 'au rayon' : 'sur le stock total' }}<template v-if="ctl.referenceSession">, vendus pendant la {{ ctl.referenceSession }}</template>.<template v-if="note"> {{ note }}</template></div></div>
    </div>
    <template v-if="gaps.length">
      <p v-if="open.length" class="fHint" style="margin:10px 0 0">
        <template v-if="canFix"><b>Le stock n'a pas été modifié.</b> Pour chaque écart, choisissez : <b>Régulariser</b> (ce que vous avez compté devient le nouveau stock) ou <b>Garder</b> (le stock du logiciel ne change pas).</template>
        <template v-else><b>Le stock n'a pas été modifié.</b> Les écarts sont signalés au titulaire, qui choisit de régulariser ou de garder le stock du logiciel (Gestion des stocks › Écarts de stock).</template>
      </p>
      <div class="scroll">
        <table class="dt" style="margin-top:8px">
          <thead><tr><th>Produit</th><th class="num">Stock logiciel</th><th class="num">Compté</th><th class="num">Écart</th><th v-if="canFix || !open.length">{{ open.length ? 'Que faire ?' : 'Suite' }}</th></tr></thead>
          <tbody>
            <tr v-for="l in gaps" :key="l.id">
              <td><b>{{ l.productName }}</b>
                <div v-if="shelf && l.reserveQty > 0" class="fHint" style="margin:0">+ {{ l.reserveQty }} boîte(s) en réserve, non recomptée(s)</div></td>
              <td class="num">{{ qty(l, l.systemQty) }}</td>
              <td class="num">{{ qty(l, l.countedQty) }}</td>
              <td class="num"><b :style="{ color: Number(l.diff) < 0 ? 'var(--danger)' : 'var(--price)' }">{{ Number(l.diff) > 0 ? '+' : '' }}{{ qty(l, l.diff, true) }}</b></td>
              <td v-if="canFix || !open.length">
                <div v-if="!l.resolution" class="acts">
                  <button class="btn primary sm" type="button" :disabled="busy" @click="resolve(l, 'ADJUST')">Régulariser<small v-if="l.stockAfter != null"> → {{ qty(l, l.stockAfter) }}</small></button>
                  <button class="btn secondary sm" type="button" :disabled="busy" @click="resolve(l, 'KEEP')">Garder<small v-if="l.stockQty != null"> → {{ qty(l, l.stockQty) }}</small></button>
                </div>
                <span v-else class="pill" :class="l.resolution === 'ADJUSTED' ? 'ok' : ''" :title="l.resolutionNote || ''">{{ l.resolution === 'ADJUSTED' ? 'Régularisé' : 'Stock du logiciel gardé' }}<template v-if="l.stockQty != null"> · stock {{ qty(l, l.stockQty) }}</template></span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="canFix && open.length > 1" class="acts" style="margin-top:10px;justify-content:flex-end">
        <button class="btn primary sm" type="button" :disabled="busy" @click="resolveAll('ADJUST')"><AppIcon name="check" :size="14" />Régulariser tout ({{ open.length }})</button>
        <button class="btn secondary sm" type="button" :disabled="busy" @click="resolveAll('KEEP')">Garder tout ({{ open.length }})</button>
      </div>
    </template>
  </div>
</template>

<script setup>
// Résultat d'un contrôle de stock : écart entre le compté et le logiciel, puis choix Régulariser / Garder par produit.
import { computed, ref as vref } from 'vue';
import AppIcon from '../AppIcon.vue';
import { java } from '../../api.js';
import { usePos } from '../../stores/pos.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { stockLabel } from '../../utils/packaging.js';

const props = defineProps({ control: { type: Object, required: true }, note: { type: String, default: '' } });
const emit = defineEmits(['update:control']);
const pos = usePos();
const session = useSession();
const ui = useUi();
const busy = vref(false);
const ctl = computed(() => props.control);
const shelf = computed(() => ctl.value.scope === 'SHELF');
const gaps = computed(() => (ctl.value.lines || []).filter((l) => Number(l.diff)));
const open = computed(() => gaps.value.filter((l) => !l.resolution));
const canFix = computed(() => session.isAdmin || ((session.permissions && session.permissions.javaPermissions) || []).includes('stock:adjust'));
const title = computed(() => {
  if (!ctl.value.gapsCount) return 'Stock conforme';
  const n = open.value.length;
  return n ? n + (n > 1 ? ' écarts à traiter' : ' écart à traiter') : 'Écarts traités';
});
function qty(l, v, move) { return stockLabel(pos.product(l.productId) || { UnitsPerBox: 1 }, Number(v), move ? { move: true } : {}); }
async function resolve(l, action) {
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement...', () => java.post('/stock/controls/lines/' + l.id + '/resolve',
      action === 'ADJUST' ? { action, reason: Number(l.diff) < 0 ? 'CORRECTION' : 'FOUND' } : { action, note: 'Stock du logiciel gardé' }));
    if (!r) return;
    emit('update:control', r);
    pos.invalidate();
    ui.toast(action === 'ADJUST' ? 'Stock de ' + l.productName + ' mis à la quantité comptée.' : 'Stock du logiciel gardé pour ' + l.productName + '.');
  } finally { busy.value = false; }
}
async function resolveAll(action) {
  const n = open.value.length;
  if (!(await ui.confirm(action === 'ADJUST' ? 'Régulariser tout' : 'Garder tout', action === 'ADJUST'
    ? `Le stock des <b>${n}</b> produits prendra la quantité comptée.` : `Le stock du logiciel des <b>${n}</b> produits ne change pas ; les écarts sont classés.`, action === 'ADJUST' ? 'Tout régulariser' : 'Tout garder'))) return;
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement...', async () => {
      await java.post('/stock/controls/lines/resolve', { action, lineIds: open.value.map((l) => l.id), note: action === 'KEEP' ? 'Stock du logiciel gardé' : undefined });
      return java.get('/stock/controls/' + ctl.value.id);
    });
    if (r) { emit('update:control', r); pos.invalidate(); ui.toast(action === 'ADJUST' ? n + ' stock(s) régularisé(s).' : n + ' écart(s) classé(s), stock inchangé.'); }
  } finally { busy.value = false; }
}
</script>

<style scoped>
.ctlRes { display: flex; gap: 10px; align-items: center; padding: 12px; border-radius: 12px; }
.ctlRes.ok { background: #e9f8ee; color: #136c35; }
.ctlRes.gap { background: var(--warn-bg); color: var(--warn-ink); }
.scroll { overflow-x: auto; }
.acts { display: flex; gap: 6px; flex-wrap: wrap; }
.acts small { font-weight: 600; opacity: .85; }
</style>
