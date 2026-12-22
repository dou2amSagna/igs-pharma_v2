<template>
  <div>
    <div class="sumChips mb14">
      <div class="sumChip">Brouillons<b>{{ counts.DRAFT }}</b></div>
      <div class="sumChip">Expédiés, avoir attendu<b style="color:var(--warn-ink)">{{ m(expected) }}</b></div>
      <div class="sumChip">Avoirs reçus<b>{{ m(credited) }}</b></div>
    </div>
    <div class="rowFlex mb14" style="gap:8px;flex-wrap:wrap">
      <button v-if="canWrite" class="btn primary" @click="startFromBl()"><AppIcon name="truck" :size="15" />Retour partiel d'un BL</button>
      <button v-if="canWrite" class="btn secondary" @click="startFromLots"><AppIcon name="alert" :size="15" />Retour de lots périmés ou courts</button>
      <button v-if="canWrite" class="btn ghost" @click="emit('cancel-bl')"><AppIcon name="trash" :size="15" />Annuler un BL entier</button>
      <button class="btn ghost" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
    </div>
    <p class="fHint mb14">Un retour se prépare en brouillon, puis « Expédier » sort les boîtes du stock (lot par lot). À la réception de l'avoir du fournisseur, notez sa référence et son montant. Pour un BL saisi deux fois ou entièrement refusé, utilisez « Annuler un BL entier ».</p>

    <div v-if="!rows" class="skel" style="height:280px"></div>
    <DataTable v-else :rows="rows" :columns="cols" export-name="Retours_fournisseurs" empty-icon="truck" empty-text="Aucun retour fournisseur.">
      <template #cell-number="{ row }"><b>{{ row.number }}</b></template>
      <template #cell-status="{ row }"><span class="pill" :class="ST_CLS[row.status]">{{ ST[row.status] || row.status }}</span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Détail" @click="open(row)"><AppIcon name="eye" :size="14" /></button>
        <button v-if="canWrite && row.status === 'DRAFT'" class="rowBtn" title="Expédier (sortie du stock)" @click="ship(row)"><AppIcon name="truck" :size="14" /></button>
        <button v-if="canWrite && row.status === 'SHIPPED'" class="rowBtn" title="Avoir reçu" @click="credit(row)"><AppIcon name="wallet" :size="14" /></button>
        <button v-if="canWrite && row.status === 'DRAFT'" class="rowBtn del" title="Annuler ce retour" @click="cancel(row)"><AppIcon name="x" :size="14" /></button>
      </template>
    </DataTable>

    <!-- nouveau retour -->
    <AppModal v-if="form" :title="form.mode === 'bl' ? 'Retour partiel d\'un BL' : 'Retour de lots périmés ou à péremption courte'" icon="truck" size="xl" @close="form = null">
      <div class="fGrid">
        <div v-if="form.mode === 'bl'" class="field"><label>BL concerné *</label>
          <select v-model="form.deliveryId" @change="loadBl"><option value="">Choisir un BL...</option>
            <option v-for="d in bls" :key="d.id" :value="d.id">{{ d.number }}{{ d.supplierReference ? ' (' + d.supplierReference + ')' : '' }} · {{ d.supplierName }} · {{ fmtDate(d.deliveredOn || d.validatedAt) }}</option></select></div>
        <div class="field"><label>Fournisseur *</label>
          <select v-model="form.supplierId" :disabled="form.mode === 'bl' && !!form.deliveryId"><option value="">Choisir...</option><option v-for="s in suppliers" :key="s.SupplierID" :value="s.SupplierID">{{ s.SupplierName }}</option></select></div>
        <div v-if="form.mode === 'lots'" class="field"><label>Péremption d'ici (jours)</label><input v-model.number="form.within" type="number" min="0" max="365" @change="loadLots"></div>
        <div class="field"><label>Motif *</label><select v-model="form.reason"><option value="">Choisir...</option><option v-for="r in reasons" :key="r.code" :value="r.code">{{ r.label }}</option></select></div>
      </div>
      <label v-if="form.mode === 'lots'" class="chk"><input v-model="form.allSuppliers" type="checkbox"> Montrer les lots de tous les fournisseurs</label>
      <div class="tScroll" style="max-height:46vh">
        <table class="dt">
          <thead><tr><th>Produit</th><th>Lot</th><th>Péremption</th><th class="num">{{ form.mode === 'bl' ? 'Reçu (BL)' : 'En stock' }}</th><th class="num">P.A. boîte</th><th class="num">Boîtes à retourner</th><th v-if="form.mode === 'lots'" class="num">Unités</th><th class="num">Montant</th></tr></thead>
          <tbody>
            <tr v-if="!shownLines.length"><td :colspan="form.mode === 'lots' ? 8 : 7" class="fHint" style="text-align:center;padding:18px">{{ form.mode === 'bl' ? (form.deliveryId ? 'Aucune ligne de ce BL n\'est en stock.' : 'Choisissez le BL.') : 'Aucun lot dans ce délai.' }}</td></tr>
            <tr v-for="l in shownLines" :key="l.batchId">
              <td>{{ l.name }}<small v-if="form.mode === 'lots' && l.supplierName" class="fHint"> · {{ l.supplierName }}</small></td><td>{{ l.lot || '—' }}</td>
              <td :style="{ color: l.expired ? 'var(--danger)' : '' }">{{ fmtDate(l.expiry) || '—' }}</td>
              <td class="num">{{ l.max }}</td><td class="num">{{ m(l.cost) }}</td>
              <td class="num"><input v-model.number="l.boxes" type="number" min="0" :max="l.max" class="qIn"></td>
              <td v-if="form.mode === 'lots'" class="num"><input v-model.number="l.units" type="number" min="0" :max="l.maxUnits" class="qIn" :disabled="!l.maxUnits"></td>
              <td class="num">{{ m(num(l.boxes) * l.cost) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="field" style="margin-top:10px"><label>Notes</label><input v-model="form.notes" type="text" maxlength="1000" placeholder="ex. bon de retour n°, contact du délégué..."></div>
      <template #footer>
        <span class="fHint" style="margin-right:auto">{{ chosen.length }} ligne(s) · {{ m(chosenTotal) }}</span>
        <button class="btn ghost" @click="form = null">Annuler</button>
        <button class="btn primary" :disabled="!chosen.length || !form.supplierId || !form.reason" @click="save"><AppIcon name="check" :size="15" />Créer le retour (brouillon)</button>
      </template>
    </AppModal>

    <!-- détail -->
    <AppModal v-if="cur" :title="'Retour ' + cur.number" icon="truck" size="lg" @close="cur = null">
      <div class="sumChips">
        <div class="sumChip">Fournisseur<b>{{ cur.supplierName }}</b></div>
        <div class="sumChip">Motif<b>{{ reasonLabel(cur.reason) }}</b></div>
        <div class="sumChip">Statut<b>{{ ST[cur.status] }}</b></div>
        <div class="sumChip">Montant<b>{{ m(cur.total) }}</b></div>
        <div v-if="cur.creditReference" class="sumChip">Avoir {{ cur.creditReference }}<b>{{ m(cur.creditedAmount) }}</b></div>
      </div>
      <p v-if="cur.notes" class="fHint" style="margin:8px 0">{{ cur.notes }}</p>
      <div class="tScroll"><table class="dt">
        <thead><tr><th>Produit</th><th>Lot</th><th>Péremption</th><th class="num">Boîtes</th><th class="num">Unités</th><th class="num">P.A.</th><th class="num">Montant</th></tr></thead>
        <tbody><tr v-for="l in cur.lines" :key="l.id"><td>{{ l.label }}</td><td>{{ l.lotNumber || '—' }}</td><td>{{ fmtDate(l.expiryDate) || '—' }}</td><td class="num">{{ l.boxes }}</td><td class="num">{{ l.units || '' }}</td><td class="num">{{ m(l.unitCost) }}</td><td class="num"><b>{{ m(l.amount) }}</b></td></tr></tbody>
      </table></div>
      <template #footer>
        <button class="btn ghost" @click="printReturn(cur)"><AppIcon name="print" :size="15" />Imprimer le bon de retour</button>
        <button v-if="canWrite && cur.status === 'DRAFT'" class="btn primary" @click="ship(cur)"><AppIcon name="truck" :size="15" />Expédier</button>
        <button v-if="canWrite && cur.status === 'SHIPPED'" class="btn primary" @click="credit(cur)"><AppIcon name="wallet" :size="15" />Avoir reçu</button>
      </template>
    </AppModal>
  </div>
</template>

<script setup>
// Retours fournisseurs : retour partiel d'un BL (lots reçus), retour des lots périmés ou à péremption courte,
// expédition (sortie du stock) puis avoir du fournisseur. L'annulation d'un BL entier se fait dans « Achats ».
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../AppIcon.vue';
import AppModal from '../AppModal.vue';
import DataTable from '../DataTable.vue';
import { java, api } from '../../api.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { usePos } from '../../stores/pos.js';
import { money, num, fmtDate, todayStr } from '../../utils/format.js';
import { printDoc } from '../../utils/print.js';
import { docHead } from '../../utils/docDesign.js';

const emit = defineEmits(['cancel-bl']);
const session = useSession();
const ui = useUi();
const pos = usePos();
const m = (v) => money(v, session.settings);
const canWrite = computed(() => session.canWrite('purchases'));
const ST = { DRAFT: 'Brouillon', SHIPPED: 'Expédié · avoir attendu', CREDITED: 'Avoir reçu', CANCELLED: 'Annulé' };
const ST_CLS = { DRAFT: '', SHIPPED: 'warn', CREDITED: 'ok', CANCELLED: '' };
const rows = ref(null);
const reasons = ref([]);
const suppliers = ref([]);
const bls = ref([]);
const form = ref(null);
const cur = ref(null);
const reasonLabel = (c) => (reasons.value.find((r) => r.code === c) || { label: c }).label;
const cols = [
  { key: 'number', label: 'Retour' }, { key: 'date', label: 'Date', format: fmtDate }, { key: 'supplierName', label: 'Fournisseur' },
  { key: 'reasonLabel', label: 'Motif' }, { key: 'total', label: 'Montant', num: true, format: (v) => m(v) },
  { key: 'status', label: 'Statut' }, { key: 'creditReference', label: 'Avoir' }, { key: 'createdBy', label: 'Par' }
];
const counts = computed(() => (rows.value || []).reduce((a, r) => { a[r.status] = (a[r.status] || 0) + 1; return a; }, { DRAFT: 0 }));
const expected = computed(() => (rows.value || []).filter((r) => r.status === 'SHIPPED').reduce((s, r) => s + num(r.total), 0));
const credited = computed(() => (rows.value || []).filter((r) => r.status === 'CREDITED').reduce((s, r) => s + num(r.creditedAmount), 0));
const supplierName = (id) => (suppliers.value.find((s) => s.SupplierID === id) || {}).SupplierName || '';
const shownLines = computed(() => {
  const f = form.value;
  if (!f) return [];
  if (f.mode === 'lots' && !f.allSuppliers && f.supplierId) {
    const n = supplierName(f.supplierId).toLowerCase();
    // nom noté sur le lot parfois abrégé (« Laborex » pour « Laborex Sénégal »)
    return f.lines.filter((l) => { const a = String(l.supplierName || '').toLowerCase(); return !a || a === n || n.includes(a) || a.includes(n); });
  }
  return f.lines;
});
const chosen = computed(() => shownLines.value.filter((l) => num(l.boxes) > 0 || num(l.units) > 0));
const chosenTotal = computed(() => chosen.value.reduce((s, l) => s + num(l.boxes) * l.cost, 0));

async function load() {
  try {
    const list = await java.all('/purchasing/returns', {}, 100, 5);
    rows.value = list.map((r) => ({ ...r, date: (r.createdAt || '').slice(0, 10), reasonLabel: reasonLabel(r.reason), creditReference: r.creditReference || '' }));
  } catch (e) { rows.value = []; ui.error(e); }
}
async function loadRefs() {
  const [rs, ss] = await Promise.all([
    java.get('/catalog/reference-values', { listType: 'SUPPLIER_RETURN_REASON' }).catch(() => []),
    api.get('/modules/suppliers').catch(() => ({ rows: [] }))
  ]);
  reasons.value = rs.filter((r) => r.active !== false);
  suppliers.value = (ss.rows || []).filter((s) => s.Status !== 'Inactive');
}
async function startFromBl(deliveryId = '') {
  form.value = { mode: 'bl', deliveryId, supplierId: '', reason: '', notes: '', lines: [] };
  if (!bls.value.length) bls.value = await java.all('/purchasing/deliveries', { status: 'VALIDATED' }, 100, 3).catch(() => []);
  if (deliveryId) loadBl();
}
async function loadBl() {
  const f = form.value;
  f.lines = [];
  if (!f.deliveryId) return;
  const d = await ui.run('Chargement du BL...', () => java.get('/purchasing/deliveries/' + f.deliveryId));
  if (!d) return;
  f.supplierId = d.supplierId;
  f.lines = (d.lines || []).filter((l) => l.batchId && !l.ignored && !l.awaitingCompletion).map((l) => ({
    batchId: l.batchId, name: l.productName || l.rawLabel, lot: l.lotNumber, expiry: l.expiryDate,
    expired: l.expiryDate && l.expiryDate < todayStr(), max: l.quantity + (l.freeQuantity || 0), cost: l.unitPrice, boxes: 0, units: 0, maxUnits: 0
  }));
}
async function startFromLots() {
  form.value = { mode: 'lots', supplierId: '', reason: 'EXPIRED', notes: '', within: 90, allSuppliers: false, lines: [] };
  loadLots();
}
async function loadLots() {
  const f = form.value;
  const list = await ui.run('Recherche des lots...', () => java.get('/purchasing/returns/candidates', { withinDays: f.within }));
  if (!list) return;
  f.lines = list.map((c) => ({
    batchId: c.batchId, name: c.productName, lot: c.lotNumber, expiry: c.expiryDate, expired: c.expiryDate < todayStr(),
    supplierName: c.supplierName || '', max: c.boxes, maxUnits: c.units, cost: c.unitCost, boxes: 0, units: 0
  }));
}
async function save() {
  const f = form.value;
  const over = chosen.value.find((l) => num(l.boxes) > l.max || (f.mode === 'lots' && num(l.units) > (l.maxUnits || 0)));
  if (over) { ui.toast('Quantité trop élevée pour ' + over.name + '.', true); return; }
  const body = {
    supplierId: f.supplierId, deliveryId: f.mode === 'bl' ? f.deliveryId : null, reason: f.reason, notes: f.notes || null,
    lines: chosen.value.map((l) => ({ batchId: l.batchId, boxes: num(l.boxes), units: num(l.units) }))
  };
  const r = await ui.run('Création du retour...', () => java.post('/purchasing/returns', body));
  if (!r) return;
  form.value = null;
  ui.toast('Retour ' + r.number + ' créé : expédiez-le quand il part chez le fournisseur.');
  await load();
  cur.value = r;
}
async function open(row) { const r = await ui.run('Chargement...', () => java.get('/purchasing/returns/' + row.id)); if (r) cur.value = r; }
async function ship(row) {
  if (!await ui.confirm('Expédier le retour ' + row.number, 'Les boîtes du retour sortent du stock maintenant, lot par lot. Le montant attendu en avoir est de ' + m(row.total) + '.', 'Expédier')) return;
  const r = await ui.run('Expédition...', () => java.post('/purchasing/returns/' + row.id + '/ship'));
  if (!r) return;
  ui.toast('Retour expédié : stock mis à jour.');
  pos.invalidate();
  if (cur.value) cur.value = r;
  load();
}
async function credit(row) {
  const v = await ui.form({
    title: 'Avoir reçu · ' + row.number, icon: 'wallet', okLabel: 'Enregistrer l\'avoir',
    message: 'Montant attendu : ' + m(row.total) + '.',
    fields: [{ key: 'ref', label: 'Référence de l\'avoir *', required: true }, { key: 'amount', label: 'Montant crédité (FCFA) *', type: 'number', value: row.total, required: true }]
  });
  if (!v) return;
  const r = await ui.run('Enregistrement...', () => java.post('/purchasing/returns/' + row.id + '/credit', { creditReference: String(v.ref).trim(), amount: Math.round(num(v.amount)) }));
  if (!r) return;
  ui.toast('Avoir enregistré.');
  if (cur.value) cur.value = r;
  load();
}
async function cancel(row) {
  if (!await ui.confirm('Annuler le retour ' + row.number, 'Le brouillon est annulé ; le stock n\'a pas bougé.', 'Annuler le retour', true)) return;
  if (await ui.run('Annulation...', () => java.post('/purchasing/returns/' + row.id + '/cancel'))) { ui.toast('Retour annulé.'); load(); }
}
function printReturn(r) {
  const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const st = session.settings;
  const lines = r.lines.map((l) => `<tr><td>${esc(l.label)}</td><td>${esc(l.lotNumber || '')}</td><td>${esc(fmtDate(l.expiryDate) || '')}</td><td style="text-align:right">${l.boxes}${l.units ? ' + ' + l.units + ' u.' : ''}</td><td style="text-align:right">${esc(m(l.unitCost))}</td><td style="text-align:right">${esc(m(l.amount))}</td></tr>`).join('');
  printDoc(`<!DOCTYPE html><html><head><meta charset="utf-8"><title>Retour ${esc(r.number)}</title><style>@page{size:A4;margin:14mm}body{font-family:Arial,sans-serif;font-size:12px}</style></head><body>${docHead(st, 'report', 'BON DE RETOUR FOURNISSEUR', `<div>N° <b>${esc(r.number)}</b></div>`)}
    <p>Fournisseur : <b>${esc(r.supplierName)}</b><br>Motif : ${esc(reasonLabel(r.reason))}<br>Date : ${esc(fmtDate((r.createdAt || '').slice(0, 10)))}${r.notes ? '<br>Notes : ' + esc(r.notes) : ''}</p>
    <table style="width:100%;border-collapse:collapse" border="1" cellpadding="5"><thead><tr><th>Produit</th><th>Lot</th><th>Péremption</th><th>Quantité</th><th>P.A.</th><th>Montant</th></tr></thead><tbody>${lines}</tbody>
    <tfoot><tr><td colspan="5" style="text-align:right"><b>Total</b></td><td style="text-align:right"><b>${esc(m(r.total))}</b></td></tr></tfoot></table>
    <p style="margin-top:40px;display:flex;justify-content:space-between"><span>Remis par : ${esc(session.user.name || '')}</span><span>Reçu par (fournisseur) :</span></p></body></html>`, st);
}
defineExpose({ startFromBl });
onMounted(async () => { await loadRefs(); load(); });
</script>

<style scoped>
.qIn { width: 74px; text-align: right; padding: 5px 7px; }
.chk { display: flex; gap: 6px; align-items: center; font-size: 13px; margin: 0 0 8px; }
</style>
