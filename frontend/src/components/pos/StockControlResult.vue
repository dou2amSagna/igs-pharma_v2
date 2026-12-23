<template>
  <!-- Résultat d'un contrôle de stock : le contrôle ne modifie pas le stock. Tant que la caisse est ouverte, elle vérifie
       ses écarts, corrige ses ventes mal saisies et revérifie ; les écarts restants passent au titulaire à sa fermeture. -->
  <div class="ctlRes" :class="tone">
    <AppIcon :name="tone === 'ok' ? 'check' : 'alert'" :size="22" />
    <div><b>{{ c.number }} · {{ title }}</b>
      <div class="fHint" style="margin:0">{{ c.linesCount }} produit(s) contrôlé(s) {{ c.scope === 'SHELF' ? 'au rayon' : 'sur le stock total' }}<template v-if="c.referenceSession">, vendus ou reçus pendant la {{ c.referenceSession }}</template>.<template v-if="note"> {{ note }}</template></div></div>
  </div>
  <p v-if="pending && c.openGaps" class="revNote">
    <b>Le contrôle ne modifie pas le stock.</b> Vérifiez les ventes des produits en écart ci-dessous : une vente mal saisie (mauvais produit,
    mauvaise quantité) se corrige avec « Corriger la vente », puis cliquez sur « Revérifier les écarts ». Les écarts encore là à la fermeture
    de la {{ c.reviewSession || 'caisse' }} sont transmis au titulaire, qui les régularise dans Gestion des stocks › Écarts de stock.
  </p>
  <p v-else-if="c.openGaps && canAdjust" class="revNote"><b>Le stock n'a pas été modifié.</b> Pour chaque écart : <b>Régulariser</b> (le compté devient le stock)
    ou <b>Garder</b> (le stock du logiciel ne change pas), ici ou plus tard dans Gestion des stocks › Écarts de stock.</p>
  <p v-else-if="c.openGaps" class="revNote">Écarts transmis au titulaire : il les régularise (ou les garde) dans Gestion des stocks › Écarts de stock. Le stock n'a pas été modifié.</p>
  <table v-if="gapLines.length" class="dt" style="margin-top:10px">
    <thead><tr><th>Produit</th><th class="num">Logiciel</th><th class="num">Compté</th><th class="num">Écart</th><th v-if="canRecheck" class="num">Recompté maintenant <small>(facultatif)</small></th><th>État</th></tr></thead>
    <tbody>
      <template v-for="l in gapLines" :key="l.id">
        <tr>
          <td><b>{{ l.productName }}</b>
            <small v-if="c.scope === 'SHELF' && l.reserveQty > 0" class="sub">+ {{ l.reserveQty }} boîte(s) en réserve, non recomptée(s)</small>
            <button v-if="salesLoaded" class="linkBtn salesBtn" type="button" @click="shown[l.productId] = !shown[l.productId]">{{ salesOf(l).length ? salesOf(l).length + ' vente(s) pendant la caisse' : 'aucune vente pendant la caisse' }} {{ shown[l.productId] ? '▴' : '▾' }}</button></td>
          <td class="num">{{ qtyOf(l.productId, l.systemQty) }}</td>
          <td class="num">{{ qtyOf(l.productId, l.countedQty) }}<small v-if="l.firstCountedQty !== null && l.firstCountedQty !== undefined" class="sub">1er comptage : {{ qtyOf(l.productId, l.firstCountedQty) }}</small></td>
          <td class="num"><b :style="{ color: l.resolution === 'CORRECTED' ? 'var(--muted)' : Number(l.diff) < 0 ? 'var(--danger)' : 'var(--price)' }">{{ Number(l.diff) > 0 ? '+' : '' }}{{ qtyOf(l.productId, l.diff, true) }}</b></td>
          <td v-if="canRecheck" class="num"><span v-if="!l.resolution" class="qIn">
            <input v-model="re[l.productId].b" type="number" min="0" step="1" inputmode="numeric" placeholder="boîtes" :aria-label="'Boîtes recomptées de ' + l.productName">
            <input v-if="upbOf(l.productId) > 1" v-model="re[l.productId].u" type="number" min="0" :max="upbOf(l.productId) - 1" step="1" inputmode="numeric" :placeholder="'+ ' + unitOf(l.productId)" :aria-label="unitOf(l.productId) + ' de la boîte entamée'"></span></td>
          <td><span v-if="l.resolution === 'CORRECTED'" class="pill ok" :title="l.resolutionNote">Corrigé à la caisse</span>
            <span v-else-if="l.resolution === 'ADJUSTED'" class="pill neu" :title="l.resolutionNote">Régularisé</span>
            <span v-else-if="l.resolution === 'KEPT'" class="pill neu" :title="l.resolutionNote">Gardé</span>
            <span v-else-if="pending || !canAdjust" class="pill warn">{{ pending ? 'À vérifier' : 'Chez le titulaire' }}</span>
            <span v-else class="acts">
              <button class="btn primary sm" type="button" :disabled="busy" @click="resolve(l, 'ADJUST')">Régulariser<small v-if="l.stockAfter != null"> → {{ qtyOf(l.productId, l.stockAfter) }}</small></button>
              <button class="btn secondary sm" type="button" :disabled="busy" @click="resolve(l, 'KEEP')">Garder<small v-if="l.stockQty != null"> → {{ qtyOf(l.productId, l.stockQty) }}</small></button>
            </span></td>
        </tr>
        <tr v-if="shown[l.productId] && salesOf(l).length" class="salesRow"><td :colspan="canRecheck ? 6 : 5">
          <div v-for="s in salesOf(l)" :key="s.saleId + s.mode + s.quantity" class="saleLine">
            <span><b>{{ s.number }}</b> · {{ when(s.at) }} · {{ s.cashierName || '?' }} · {{ saleQty(l.productId, s) }}<template v-if="s.returnedQty"> (dont {{ s.returnedQty }} retourné{{ s.returnedQty > 1 ? 's' : '' }})</template></span>
            <button v-if="canFixSale(s)" class="btn secondary sm" type="button" @click="fixSale(s)"><AppIcon name="edit" :size="13" />Corriger la vente</button>
            <small v-else class="sub">{{ s.sessionStatus === 'OPEN' ? 'autre caisse' : 'caisse clôturée' }} : correction par le titulaire</small>
          </div>
          <p v-if="salesOf(l).some((s) => !canFixSale(s))" class="fHint" style="margin:4px 0 0">Vous corrigez les ventes de votre caisse tant qu'elle est ouverte ; une vente d'une caisse clôturée (ou d'une autre caisse) mal saisie est corrigée par le titulaire (droit « Valider les caisses »), puis revérifiez.</p>
        </td></tr>
      </template>
    </tbody>
  </table>
  <div v-if="!pending && canAdjust && openLines.length > 1" class="acts" style="margin-top:10px;justify-content:flex-end">
    <button class="btn primary sm" type="button" :disabled="busy" @click="resolveAll('ADJUST')"><AppIcon name="check" :size="14" />Régulariser tout ({{ openLines.length }})</button>
    <button class="btn secondary sm" type="button" :disabled="busy" @click="resolveAll('KEEP')">Garder tout ({{ openLines.length }})</button>
  </div>
  <div v-if="canRecheck && c.openGaps" class="revBar">
    <button class="btn primary" type="button" :disabled="busy" @click="recheck"><AppIcon name="refresh" :size="15" />Revérifier les écarts</button>
    <small>Produit non recompté : le comptage de départ est repris, ajusté des ventes et entrées faites depuis (les corrections de ventes n'y entrent pas).</small>
  </div>
  <SaleFixModal v-if="fix" :sale="fix" :z-index="80" @close="fix = null" @done="fixed" />
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import AppIcon from '../AppIcon.vue';
import SaleFixModal from '../shifts/SaleFixModal.vue';
import { api, java } from '../../api.js';
import { usePos } from '../../stores/pos.js';
import { useUi } from '../../stores/ui.js';
import { useSession } from '../../stores/session.js';
import { plural, stockLabel } from '../../utils/packaging.js';

const props = defineProps({ control: { type: Object, required: true } });
const emit = defineEmits(['update']);
const pos = usePos();
const ui = useUi();
const session = useSession();
const c = computed(() => props.control);
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const has = (p) => session.isAdmin || perms.value.includes(p);
/** Écarts encore vérifiés par la caisse (caisse ouverte) : pas encore chez le titulaire. */
const pending = computed(() => c.value.confirmed === false);
const canRecheck = computed(() => c.value.openGaps > 0 && (pending.value || has('stock:adjust')));
/** Vente corrigeable ici : celles de sa caisse encore ouverte ; toutes pour le titulaire. */
const canFixSale = (s) => has('cash:validate') || (s.mine && s.sessionStatus === 'OPEN');
/** Écart transmis (caisse fermée ou contrôle hors caisse) : qui a le droit de modifier le stock le régularise ou le garde ici. */
const canAdjust = computed(() => has('stock:adjust'));
const gapLines = computed(() => (c.value.lines || []).filter((x) => Number(x.diff) || x.resolution === 'CORRECTED'));
const openLines = computed(() => gapLines.value.filter((l) => !l.resolution));
const tone = computed(() => (c.value.status === 'OK' || !c.value.openGaps ? 'ok' : 'gap'));
const title = computed(() => {
  if (c.value.status === 'OK') return 'Stock conforme';
  if (!c.value.openGaps) return 'Écarts corrigés';
  return pending.value ? c.value.openGaps + ' écart(s) à vérifier avant la fermeture de la caisse' : c.value.openGaps + ' écart(s) signalé(s) au titulaire';
});
const note = computed(() => {
  const fixedHere = gapLines.value.filter((l) => l.resolution === 'CORRECTED').length;
  return fixedHere ? fixedHere + ' écart(s) corrigé(s) à la caisse.' : '';
});

function prod(id) { return pos.product(id) || { UnitsPerBox: 1 }; }
function upbOf(id) { const p = prod(id); return p.UnitName ? Math.max(1, Math.round(Number(p.UnitsPerBox) || 1)) : 1; }
function unitOf(id) { return plural(String(prod(id).UnitName || 'unité').trim() || 'unité', 2); }
function qtyOf(id, v, move) { return stockLabel(prod(id), Number(v), move ? { move: true } : {}); }
function saleQty(id, s) {
  if (s.mode === 'UNIT') return s.quantity + ' ' + plural(String(prod(id).UnitName || 'unité'), s.quantity);
  return s.quantity + ' ' + plural('boîte', s.quantity);
}
const when = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' }) : '');

// recomptage facultatif par produit en écart
const re = reactive({});
watch(gapLines, (ls) => { ls.forEach((l) => { if (!re[l.productId]) re[l.productId] = { b: '', u: '' }; }); }, { immediate: true });
// ventes des produits en écart pendant la caisse
const sales = ref([]);
const salesLoaded = ref(false);
const shown = reactive({});
const salesOf = (l) => sales.value.filter((s) => s.productId === l.productId);
async function loadSales() {
  if (!gapLines.value.length) return;
  try { sales.value = (await java.get('/stock/controls/' + c.value.id + '/sales')) || []; } catch (e) { sales.value = []; }
  salesLoaded.value = true;
  // caisse en vérification : ventes dépliées pour les écarts ouverts
  if (pending.value) gapLines.value.filter((l) => !l.resolution).forEach((l) => { if (shown[l.productId] === undefined) shown[l.productId] = true; });
}
onMounted(loadSales);

const busy = ref(false);
async function recheck() {
  const lines = [];
  for (const l of gapLines.value.filter((x) => !x.resolution)) {
    const r = re[l.productId];
    if (!r || String(r.b ?? '').trim() === '') continue;
    const b = Number(r.b);
    const u = upbOf(l.productId) > 1 && String(r.u ?? '').trim() !== '' ? Number(r.u) : 0;
    if (!Number.isInteger(b) || b < 0 || !Number.isInteger(u) || u < 0) { ui.toast('Recomptage de « ' + l.productName + ' » : nombre de boîtes entier (0 si aucune).', true); return; }
    lines.push({ productId: l.productId, counted: Math.round((b + u / upbOf(l.productId)) * 100) / 100 });
  }
  busy.value = true;
  try {
    const before = c.value.openGaps;
    const r = await ui.run('Revérification...', () => java.post('/stock/controls/' + c.value.id + '/recheck', { lines }));
    if (!r) return;
    Object.keys(re).forEach((k) => { re[k] = { b: '', u: '' }; });
    emit('update', r);
    const fixedNow = before - r.openGaps;
    ui.toast(!r.openGaps ? 'Plus aucun écart : contrôle conforme.' : fixedNow > 0 ? fixedNow + ' écart(s) corrigé(s), ' + r.openGaps + ' encore à vérifier.' : 'Écarts toujours présents : vérifiez les ventes ou recomptez.', !!r.openGaps);
    loadSales();
  } finally { busy.value = false; }
}

// écart transmis : Régulariser (le compté devient le stock, mouvements faits depuis compris) ou Garder (stock inchangé)
async function resolve(l, action) {
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement...', () => java.post('/stock/controls/lines/' + l.id + '/resolve',
      action === 'ADJUST' ? { action, reason: Number(l.diff) < 0 ? 'CORRECTION' : 'FOUND' } : { action, note: 'Stock du logiciel gardé' }));
    if (!r) return;
    emit('update', r);
    pos.invalidate();
    ui.toast(action === 'ADJUST' ? 'Stock de ' + l.productName + ' mis à la quantité comptée.' : 'Stock du logiciel gardé pour ' + l.productName + '.');
  } finally { busy.value = false; }
}
async function resolveAll(action) {
  const n = openLines.value.length;
  if (!(await ui.confirm(action === 'ADJUST' ? 'Régulariser tout' : 'Garder tout', action === 'ADJUST'
    ? `Le stock des <b>${n}</b> produits prendra la quantité comptée.` : `Le stock du logiciel des <b>${n}</b> produits ne change pas ; les écarts sont classés.`, action === 'ADJUST' ? 'Tout régulariser' : 'Tout garder'))) return;
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement...', async () => {
      await java.post('/stock/controls/lines/resolve', { action, lineIds: openLines.value.map((l) => l.id), note: action === 'KEEP' ? 'Stock du logiciel gardé' : undefined });
      return java.get('/stock/controls/' + c.value.id);
    });
    if (r) { emit('update', r); pos.invalidate(); ui.toast(action === 'ADJUST' ? n + ' stock(s) régularisé(s).' : n + ' écart(s) classé(s), stock inchangé.'); }
  } finally { busy.value = false; }
}

// correction d'une vente mal saisie (caissier : sa caisse ouverte ; titulaire : toutes)
const fix = ref(null);
async function fixSale(s) {
  const r = await ui.run('Chargement de la vente...', () => api.get('/sales/' + encodeURIComponent(s.saleId) + '/fix'));
  if (!r) return;
  if (r.sale.status !== 'COMPLETED') { ui.toast('Cette vente n\'est plus encaissée (annulée) : elle ne se corrige pas.', true); return; }
  fix.value = r.sale;
}
function fixed() {
  fix.value = null;
  ui.toast('Vente corrigée : cliquez sur « Revérifier les écarts ».');
  pos.invalidate();
  loadSales();
}
</script>

<style scoped>
.ctlRes { display: flex; gap: 10px; align-items: center; padding: 12px; border-radius: 12px; }
.ctlRes.ok { background: var(--ok-bg); color: var(--ok-ink); }
.ctlRes.gap { background: var(--warn-bg); color: var(--warn-ink); }
.revNote { font-size: 13px; margin: 10px 0 0; padding: 9px 12px; border-radius: 10px; background: var(--softer); border: 1px solid var(--line2); }
.salesBtn { display: block; font-size: 12px; margin-top: 2px; }
.sub { display: block; font-size: 11px; color: var(--muted); }
.qIn { display: inline-flex; gap: 4px; justify-content: flex-end; }
.qIn input { width: 74px; text-align: right; }
.salesRow td { background: var(--softer); }
.saleLine { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 3px 0; font-size: 12.5px; flex-wrap: wrap; }
.acts { display: flex; gap: 6px; flex-wrap: wrap; }
.acts small { font-weight: 600; opacity: .85; }
.revBar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-top: 10px; }
.revBar small { color: var(--muted); flex: 1; min-width: 220px; }
</style>
