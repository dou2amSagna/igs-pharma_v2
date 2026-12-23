<template>
  <!-- correction d'une vente : quantités, lignes retirées, articles ajoutés, mode de paiement de la différence, motif -->
  <AppModal v-if="fix" :title="'Corriger la vente ' + fix.sale.number" icon="edit" size="xl" sticky :z-index="zIndex" @close="$emit('close')">
    <div class="sumChips">
      <div class="sumChip">Heure<b>{{ fmtDate(fix.sale.at) }}</b></div>
      <div class="sumChip">Client<b>{{ fix.sale.customerName || 'Client de passage' }}</b></div>
      <div class="sumChip">Payé<b>{{ fix.sale.payments.map((p) => p.label + ' ' + m(p.amount)).join(' + ') || '—' }}</b></div>
      <div v-if="fix.sale.payerAmount" class="sumChip">Tiers payant<b>{{ m(fix.sale.payerAmount) }} ({{ fix.sale.coveragePct }} %)</b></div>
    </div>
    <div class="tScroll"><table class="dt compact">
      <caption class="srOnly">Lignes de la vente</caption>
      <thead><tr><th>Article</th><th class="num">Prix unitaire</th><th class="num">Vendu</th><th class="num">Nouvelle quantité</th><th class="num">Total</th><th></th></tr></thead>
      <tbody>
        <tr v-for="l in fix.lines" :key="l.id" :class="{ gone: l.qty === 0, changed: l.qty !== l.quantity }">
          <td class="wrapCell">{{ l.label }} <small class="sub">· {{ l.modeLabel }}</small><span v-if="l.returnedQty" class="pill" style="margin-left:5px">{{ l.returnedQty }} rendu(s) par avoir</span></td>
          <td class="num">{{ m(l.unitPrice) }}</td>
          <td class="num">{{ l.quantity }}</td>
          <td class="num"><input v-model.number="l.qty" class="qty" type="number" :min="l.returnedQty" step="1" :aria-label="'Nouvelle quantité de ' + l.label"></td>
          <td class="num"><b>{{ m(lineTotal(l)) }}</b><small v-if="l.qty !== l.quantity" class="sub"><br>avant {{ m(l.lineTotal) }}</small></td>
          <td><button v-if="l.qty > 0" class="rowBtn del" :disabled="!!l.returnedQty" title="Retirer la ligne (article compté en trop)" @click="l.qty = 0"><AppIcon name="trash" :size="13" /></button>
            <button v-else class="rowBtn" title="Remettre la ligne" @click="l.qty = l.quantity"><AppIcon name="refresh" :size="13" /></button></td>
        </tr>
        <tr v-for="(a, i) in fix.added" :key="'a' + i" class="added">
          <td class="wrapCell">{{ a.label }} <small class="sub">· {{ a.mode === 'UNIT' ? 'détail' : 'boîte' }} · ajouté</small></td>
          <td class="num">{{ m(a.unitPrice) }}</td><td class="num">0</td>
          <td class="num"><input v-model.number="a.quantity" class="qty" type="number" min="1" step="1" :aria-label="'Quantité de ' + a.label"></td>
          <td class="num"><b>{{ m(a.unitPrice * (Number(a.quantity) || 0)) }}</b></td>
          <td><button class="rowBtn del" title="Retirer l'ajout" @click="fix.added.splice(i, 1)"><AppIcon name="trash" :size="13" /></button></td>
        </tr>
      </tbody>
    </table></div>

    <div class="addRow">
      <div class="field grow"><label>Ajouter un article oublié</label>
        <ComboBox v-model="add.name" :options="productOpts" :free="false" placeholder="Nom, DCI, code..." @pick="(o) => pickProduct(o.row)" /></div>
      <div class="field"><label>Vente</label>
        <select v-model="add.mode" :disabled="!add.product"><option value="BOX">Boîte</option><option v-if="add.product && add.product.RetailEnabled === 'YES'" value="UNIT">Détail</option></select></div>
      <div class="field small"><label>Qté</label><input v-model.number="add.quantity" type="number" min="1" step="1"></div>
      <div class="field small"><label>Prix</label><input v-model.number="add.price" type="number" min="0" step="1" :placeholder="add.product ? String(catalogPrice) : ''" :disabled="!canPrice" :title="canPrice ? '' : 'Prix catalogue : le droit « Modifier les prix » permet de le changer'"></div>
      <button class="btn secondary" :disabled="!add.product || !(add.quantity > 0)" @click="addLine"><AppIcon name="plus" :size="14" />Ajouter</button>
    </div>

    <div class="sumChips" style="margin-top:12px">
      <div class="sumChip">Total avant<b>{{ m(fix.sale.total) }}</b></div>
      <div class="sumChip">Total corrigé<b>{{ m(newTotal) }}</b></div>
      <div class="sumChip" :class="{ bad: patientDiff < 0, ok: patientDiff > 0 }">{{ patientDiff > 0 ? 'Reste à encaisser' : patientDiff < 0 ? 'À rendre au client' : 'Différence' }}<b>{{ m(Math.abs(patientDiff)) }}</b></div>
    </div>
    <div class="grid2">
      <div class="field"><label>Mode de paiement de la différence</label>
        <select v-model="fix.method">
          <option v-for="p in methods" :key="p.code" :value="p.code">{{ p.label }}</option>
        </select>
        <small class="fHint">{{ fix.method === 'CASH' ? 'Les espèces attendues de la session suivent : l\'écart est recalculé.' : fix.method === 'CREDIT' ? 'Le compte du client est débité (ou crédité) de la différence.' : 'Le paiement électronique de la vente est ajusté.' }}</small>
      </div>
      <div class="field"><label for="fixReason">Motif de la correction *</label>
        <input id="fixReason" v-model="fix.reason" type="text" maxlength="300" placeholder="Ex. : Doliprane oublié au passage en caisse"></div>
    </div>
    <template #footer>
      <button class="btn secondary" @click="$emit('close')">Annuler</button>
      <button class="btn primary" :disabled="busy || !changed || !String(fix.reason || '').trim()" @click="save"><AppIcon name="check" :size="15" />Enregistrer la correction</button>
    </template>
  </AppModal>
</template>

<script setup>
// Correction d'une vente encaissée : ligne ajoutée, ligne retirée, quantité changée ; le serveur ajuste le stock, le
// paiement et l'écart de la session. Le caissier corrige les ventes de sa caisse tant qu'elle est ouverte (prix catalogue
// sans le droit « Modifier les prix ») ; le titulaire (droit cash:validate) toute vente, y compris après la clôture.
// Ouverte depuis la file de dispensation, le contrôle de stock après caisse, les ventes d'une session et les crédits clients.
import { ref, reactive, computed } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import ComboBox from '../ComboBox.vue';
import { useSession } from '../../stores/session.js';
import { usePos } from '../../stores/pos.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { money, num, fmtDate } from '../../utils/format.js';

const props = defineProps({ sale: { type: Object, required: true }, zIndex: { type: Number, default: undefined } });
const emit = defineEmits(['close', 'done']);
const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const fix = ref(null);
const busy = ref(false);
const add = reactive({ name: '', product: null, mode: 'BOX', quantity: 1, price: null });
const javaPerms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const hasPerm = (p) => session.isAdmin || javaPerms.value.includes(p);
/** Prix d'un article ajouté : catalogue, sauf droit « Modifier les prix » (ou titulaire). */
const canPrice = computed(() => hasPerm('cash:validate') || hasPerm('price:write'));

// ---------- correction
const productOpts = computed(() => (pos.products || []).filter((p) => p.Status !== 'Inactive')
  .map((p) => ({ label: p.ProductName + (p.ProductCode ? ' · ' + p.ProductCode : ''), row: p })));
const catalogPrice = computed(() => (!add.product ? 0 : add.mode === 'UNIT' ? num(add.product.UnitPrice) : num(add.product.SellingPrice)));
const methods = computed(() => {
  const list = [['CASH', 'Espèces'], ['WAVE', 'Wave'], ['ORANGE_MONEY', 'Orange Money'], ['FREE_MONEY', 'Free Money'], ['CARD', 'Carte bancaire'], ['CHEQUE', 'Chèque'], ['TRANSFER', 'Virement']];
  if (fix.value && fix.value.sale.customerId) list.push(['CREDIT', 'Crédit client']);
  return list.map(([code, label]) => ({ code, label }));
});
const lineTotal = (l) => {
  const q = Math.max(0, Number(l.qty) || 0);
  const disc = l.quantity ? Math.round((l.discountAmount * q) / l.quantity) : 0;
  return l.unitPrice * q - disc;
};
const newTotal = computed(() => (!fix.value ? 0 : fix.value.lines.reduce((a, l) => a + lineTotal(l), 0)
  + fix.value.added.reduce((a, x) => a + x.unitPrice * (Number(x.quantity) || 0), 0)));
// part du patient : le tiers payant garde son pourcentage
const patientOf = (total) => {
  const s = fix.value.sale;
  if (!s.payerId || s.coveragePct === null) return total;
  return total - Math.round((total * Number(s.coveragePct)) / 100);
};
const patientDiff = computed(() => (!fix.value ? 0 : patientOf(newTotal.value) - fix.value.sale.patientAmount));
const changed = computed(() => !!fix.value && (fix.value.added.length > 0 || fix.value.lines.some((l) => (Number(l.qty) || 0) !== l.quantity)));

function start(sale) {
  pos.ensureCatalog().catch(() => {});
  Object.assign(add, { name: '', product: null, mode: 'BOX', quantity: 1, price: null });
  // espèces par défaut dès que la vente en a (l'attendu de la caisse suit) ; sinon le mode du client (Wave, crédit...)
  const own = sale.payments.filter((p) => p.method !== 'THIRD_PARTY');
  const cash = own.find((p) => p.method === 'CASH') || own[0];
  fix.value = {
    sale,
    lines: sale.lines.map((l) => ({ ...l, qty: l.quantity })),
    added: [],
    method: cash ? cash.method : 'CASH',
    reason: ''
  };
}
function pickProduct(p) { add.product = p; add.mode = 'BOX'; add.price = null; }
function addLine() {
  const p = add.product;
  if (!p) return;
  const price = !canPrice.value || add.price === null || add.price === '' ? catalogPrice.value : Math.round(Number(add.price));
  fix.value.added.push({ productId: p.ProductID, label: p.ProductName + (add.mode === 'UNIT' ? ' (détail)' : ''), mode: add.mode,
    quantity: Math.max(1, Math.round(Number(add.quantity) || 1)), unitPrice: price, catalog: catalogPrice.value });
  Object.assign(add, { name: '', product: null, mode: 'BOX', quantity: 1, price: null });
}
async function save() {
  const f = fix.value;
  for (const l of f.lines) {
    if ((Number(l.qty) || 0) < l.returnedQty) { ui.toast(`« ${l.label} » : au moins ${l.returnedQty} (déjà rendu par un avoir).`, true); return; }
  }
  const diff = patientDiff.value;
  const method = methods.value.find((x) => x.code === f.method);
  const what = diff > 0 ? `<b>${m(diff)}</b> à encaisser en ${method.label}` : diff < 0 ? `<b>${m(-diff)}</b> à rendre en ${method.label}` : 'aucune différence de paiement';
  if (!(await ui.confirm('Corriger la vente ' + f.sale.number, `Total ${m(f.sale.total)} → <b>${m(newTotal.value)}</b> : ${what}.<br>Le stock suit, l'écart de la session est recalculé et le titulaire est prévenu. Confirmer ?`, 'Corriger'))) return;
  busy.value = true;
  const r = await ui.run('Correction...', () => api.post('/shifts/sales/' + encodeURIComponent(f.sale.id) + '/correct', {
    lines: f.lines.filter((l) => (Number(l.qty) || 0) !== l.quantity).map((l) => ({ saleLineId: l.id, quantity: Math.max(0, Math.round(Number(l.qty) || 0)) })),
    added: f.added.map((a) => ({ productId: a.productId, mode: a.mode, quantity: a.quantity, unitPrice: a.unitPrice })),
    reason: f.reason.trim(), paymentMethod: f.method
  }));
  busy.value = false;
  if (!r) return;
  let msg = `Vente ${r.sale.number} corrigée : ${m(r.totalBefore)} → ${m(r.totalAfter)}.`;
  if (r.cashDifference !== null && r.cashDifference !== undefined && r.sessionStatus !== 'OPEN') msg += ` Écart de la caisse ${r.sessionNumber} : ${m(r.previousCashDifference)} → ${m(r.cashDifference)}.`;
  ui.toast(msg);
  emit('done', r);
}

start(props.sale);
</script>

<style scoped>
.qty { width: 74px; text-align: right; padding: 5px 6px; }
tr.gone td { text-decoration: line-through; color: var(--muted); }
tr.gone td:last-child, tr.gone td:nth-child(4) { text-decoration: none; }
tr.changed td { background: var(--warn-bg); }
tr.added td { background: var(--ok-bg); }
td.wrapCell { white-space: normal; min-width: 200px; }
.addRow { display: flex; gap: 8px; align-items: flex-end; flex-wrap: wrap; margin-top: 10px; }
.addRow .field { margin: 0; }
.addRow .grow { flex: 1; min-width: 240px; }
.addRow .small { width: 90px; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin-top: 10px; }
.sumChip.bad b { color: var(--danger); }
.sumChip.ok b { color: var(--ok-ink); }
@media (max-width: 760px) { .grid2 { grid-template-columns: 1fr; } }
</style>
