<template>
  <AppModal :title="'Régler ' + supplierName + ' en une fois'" icon="wallet" size="xl" @close="emit('close')">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ supplierName }}</b></div>
      <div class="sumChip">BL / factures cochés<b>{{ chosen.length }} sur {{ lines.length }}</b></div>
      <div class="sumChip">Montant HT<b>{{ m(tot.ht) }}</b></div>
      <div class="sumChip">TVA<b>{{ m(tot.vat) }}</b></div>
      <div class="sumChip">Montant TTC<b>{{ m(tot.ttc) }}</b></div>
      <div class="sumChip">Reste dû<b style="color:var(--danger)">{{ m(tot.rest) }}</b></div>
    </div>

    <h4 class="stH">Facture du fournisseur</h4>
    <div class="fGrid g4">
      <div class="field"><label for="stRecap">N° de la facture (récapitulative)</label><input id="stRecap" v-model="f.recapNo" type="text" maxlength="60" placeholder="ex. FAC 2026-12/1"></div>
      <div class="field"><label for="stRecapDate">Date de la facture</label><input id="stRecapDate" v-model="f.recapDate" type="date"></div>
      <div class="field"><label for="stFrom">Période du</label><input id="stFrom" v-model="f.periodFrom" type="date"></div>
      <div class="field"><label for="stTo">au</label><input id="stTo" v-model="f.periodTo" type="date"></div>
    </div>
    <div class="dropZone stDrop" role="button" tabindex="0" @click="fileEl.click()" @keydown.enter="fileEl.click()" @dragover.prevent @drop.prevent="drop">
      <AppIcon :name="pending ? 'check' : 'upload'" :size="16" />
      {{ pending ? ' ' + pending.name + ' : jointe au règlement' : ' Joindre la facture du fournisseur (PDF ou photo)' }}
      <button v-if="pending" type="button" class="btn ghost sm" @click.stop="pending = null">Retirer</button>
    </div>
    <input ref="fileEl" type="file" accept="image/*,.pdf" style="display:none" @change="pick">

    <h4 class="stH">BL et factures réglés</h4>
    <div class="tScroll"><table class="dt compact">
      <caption class="srOnly">BL et factures de la sélection, et la part réglée par ce règlement</caption>
      <thead><tr>
        <th><input type="checkbox" :checked="allOn" :indeterminate.prop="!allOn && chosen.length > 0" aria-label="Tout cocher" @change="toggleAll($event.target.checked)"></th>
        <th>Date</th><th>BL / facture</th><th class="num">TTC</th><th class="num">dont TVA</th><th class="num">Reste dû</th><th class="num">Réglé ici</th><th class="num">Reste après</th>
      </tr></thead>
      <tbody>
        <tr v-for="l in lines" :key="l.row.PurchaseID" :style="{ opacity: l.on ? 1 : .55 }">
          <td><input v-model="l.on" type="checkbox" :aria-label="'Régler ' + label(l.row)"></td>
          <td>{{ fmtDate(l.row.Date) }}</td>
          <td><b>{{ label(l.row) }}</b><span v-if="l.row.Kind === 'bl'" class="pill" style="margin-left:5px">BL sans facture</span><br><small class="fHint">{{ l.row.BLs && l.row.BLs !== label(l.row) ? l.row.BLs : '' }}</small></td>
          <td class="num">{{ m(l.row.Total) }}</td><td class="num">{{ m(l.row.TaxAmount) }}</td><td class="num">{{ m(l.row.Rest) }}</td>
          <td class="num"><b>{{ l.on ? m(share(l)) : '—' }}</b></td>
          <td class="num">{{ l.on ? m(num(l.row.Rest) - share(l)) : m(l.row.Rest) }}</td>
        </tr>
      </tbody>
    </table></div>

    <h4 class="stH">Règlement</h4>
    <div class="fGrid g4">
      <div class="field"><label for="stAmount">Montant payé * <small>(reste dû {{ m(tot.rest) }})</small></label>
        <input id="stAmount" v-model.number="f.amount" type="number" min="1" :max="tot.rest" step="1">
      </div>
      <div class="field"><label for="stMode">Moyen</label><select id="stMode" v-model="f.mode"><option v-for="x in MODES" :key="x">{{ x }}</option></select></div>
      <div v-if="bank" class="field"><label for="stAcc">Compte</label>
        <select id="stAcc" v-model="f.accountId"><option value="">Compte principal</option><option v-for="a in accounts" :key="a.AccountID" :value="a.AccountID">{{ a.Name }} ({{ a.Kind }})</option></select>
      </div>
      <div v-if="f.mode === 'Chèque'" class="field"><label for="stChq">N° de chèque</label><input id="stChq" v-model="f.chequeNumber" type="number" min="1" placeholder="suivant du chéquier"></div>
      <div class="field"><label for="stDate">Date du paiement</label><input id="stDate" v-model="f.date" type="date"></div>
      <div v-if="f.mode !== 'Espèces (coffre)'" class="field"><label for="stRef">Référence</label><input id="stRef" v-model="f.reference" type="text" maxlength="60" :placeholder="f.mode === 'Virement' ? 'n° de virement' : 'n° de transaction'"></div>
      <div class="field full"><label for="stNotes">Note</label><input id="stNotes" v-model="f.notes" type="text" maxlength="1000" placeholder="ex. 1re quinzaine de décembre, remise déduite…"></div>
    </div>
    <p class="fHint">
      <template v-if="partial">Paiement partiel : le montant solde d'abord les BL les plus anciens ; {{ unpaidCount }} BL / facture(s) restent à payer ({{ m(tot.rest - amount) }}).</template>
      <template v-else>Tous les BL cochés passent « Payée ».</template>
      Un seul {{ f.mode === 'Chèque' ? 'chèque' : f.mode === 'Virement' ? 'virement' : 'paiement' }} est enregistré pour le total{{ bank ? ' et le compte est débité une fois' : '' }} ; chaque BL garde sa part, visible dans son détail.
    </p>
    <template #footer>
      <button class="btn secondary" @click="emit('close')">Annuler</button>
      <button class="btn primary" :disabled="!canPay" @click="save"><AppIcon name="check" :size="15" />Payer {{ m(amount) }}</button>
    </template>
  </AppModal>
</template>

<script setup>
/**
 * Règlement en une fois d'un fournisseur qui envoie une facture récapitulative (quinzaine, mois, période) : les BL et
 * factures de la sélection (cochés par défaut), tout ou partie du reste dû, un seul chèque ou virement, facture jointe.
 */
import { ref, reactive, computed, watch } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { api } from '../../api.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { money, num, fmtDate, todayStr, fileToBase64 } from '../../utils/format.js';

const props = defineProps({
  rows: { type: Array, required: true },
  periodFrom: { type: String, default: '' },
  periodTo: { type: String, default: '' },
  accounts: { type: Array, default: () => [] }
});
const emit = defineEmits(['close', 'done']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const MODES = ['Virement', 'Chèque', 'Wave', 'Orange Money', 'Espèces (coffre)'];

// du plus ancien au plus récent : c'est l'ordre de répartition d'un paiement partiel
const lines = reactive(props.rows.filter((r) => num(r.Rest) > 0)
  .sort((a, b) => String(a.Date).localeCompare(String(b.Date)) || String(a.PurchaseID).localeCompare(String(b.PurchaseID)))
  .map((row) => ({ row, on: true })));
const supplierName = computed(() => (props.rows[0] && props.rows[0].SupplierName) || 'le fournisseur');
const chosen = computed(() => lines.filter((l) => l.on));
const allOn = computed(() => chosen.value.length === lines.length);
const tot = computed(() => chosen.value.reduce((o, l) => {
  const r = l.row;
  o.ttc += num(r.Total); o.vat += num(r.TaxAmount);
  o.ht += r.Subtotal !== undefined && r.Subtotal !== null && r.Subtotal !== '' ? num(r.Subtotal) : num(r.Total) - num(r.TaxAmount);
  o.rest += num(r.Rest);
  return o;
}, { ht: 0, vat: 0, ttc: 0, rest: 0 }));
const f = ref({ recapNo: '', recapDate: todayStr(), periodFrom: props.periodFrom, periodTo: props.periodTo, amount: 0, mode: 'Virement',
  accountId: '', chequeNumber: '', date: todayStr(), reference: '', notes: '' });
// montant proposé : tout le reste dû des BL cochés (suivi tant qu'il n'est pas modifié à la main)
let follow = true;
watch(() => tot.value.rest, (v) => { if (follow || num(f.value.amount) > v) f.value.amount = v; }, { immediate: true });
watch(() => f.value.amount, (v) => { follow = num(v) === tot.value.rest; });
const amount = computed(() => Math.max(0, Math.round(num(f.value.amount))));
const partial = computed(() => amount.value > 0 && amount.value < tot.value.rest);
const bank = computed(() => f.value.mode === 'Virement' || f.value.mode === 'Chèque');
const canPay = computed(() => chosen.value.length > 0 && amount.value > 0 && amount.value <= tot.value.rest);
/** Part de chaque ligne cochée : le montant payé solde les lignes dans l'ordre (plus ancienne d'abord). */
const shares = computed(() => {
  const out = new Map();
  let left = amount.value;
  for (const l of chosen.value) {
    const s = Math.min(left, num(l.row.Rest));
    out.set(l, s);
    left -= s;
  }
  return out;
});
const share = (l) => shares.value.get(l) || 0;
const unpaidCount = computed(() => chosen.value.filter((l) => share(l) < num(l.row.Rest)).length);
const label = (r) => r.InvoiceNo || r.BLs || r.PurchaseID;
function toggleAll(on) { lines.forEach((l) => { l.on = on; }); }

const fileEl = ref(null);
const pending = ref(null);
async function useFile(file) {
  if (!file) return;
  if (file.size > 10 * 1024 * 1024) { ui.toast('Fichier trop lourd (10 Mo au plus).', true); return; }
  pending.value = await fileToBase64(file);
}
async function pick(e) { const file = e.target.files && e.target.files[0]; e.target.value = ''; await useFile(file); }
async function drop(e) { await useFile(e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files[0]); }

async function save() {
  if (!canPay.value) return;
  const x = f.value;
  const rows = chosen.value.map((l) => l.row);
  const r = await ui.run('Enregistrement du règlement...', async () => {
    let attachmentId = null;
    if (pending.value) attachmentId = (await api.post('/uploads', { name: pending.value.name, type: pending.value.type, base64: pending.value.base64 })).id;
    return api.post('/purchases/settlements', {
      supplierId: rows[0].SupplierID,
      invoiceIds: rows.filter((r0) => r0.Kind !== 'bl').map((r0) => r0.InvoiceID),
      deliveryIds: rows.filter((r0) => r0.Kind === 'bl').map((r0) => r0.DeliveryID),
      amount: amount.value, mode: x.mode, accountId: bank.value ? x.accountId : '', chequeNumber: x.mode === 'Chèque' ? x.chequeNumber : '',
      date: x.date, reference: x.reference, recapNo: x.recapNo, recapDate: x.recapDate, periodFrom: x.periodFrom, periodTo: x.periodTo,
      attachmentId, notes: x.notes
    });
  });
  if (r && r.settlement) emit('done', r.settlement);
}
</script>

<style scoped>
.stH { margin: 14px 0 6px; font-size: 13.5px; }
.g4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.stDrop { padding: 12px; margin-top: 10px; display: flex; align-items: center; justify-content: center; gap: 8px; }
.field label small { font-weight: 500; }
@media (max-width: 900px) { .g4 { grid-template-columns: 1fr 1fr; } }
</style>
