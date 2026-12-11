<template>
  <AppModal v-if="data" :title="'Facture ' + b.BillNo + ' | ' + fmtDate(b.DateTime)" icon="bill" size="lg" @close="$emit('close')">
    <div class="sumChips">
      <div class="sumChip">Statut<b>{{ statusLabel(b.Status) }}</b></div>
      <div v-if="num(b.DiscountAmount)" class="sumChip">Sous-total<b>{{ m(b.Subtotal) }}</b></div>
      <div v-if="num(b.DiscountAmount)" class="sumChip">Remise<b>-{{ m(b.DiscountAmount) }}</b></div>
      <div class="sumChip">Total<b>{{ m(b.GrandTotal) }}</b></div>
      <div class="sumChip">Payé ({{ b.PaymentDetail || b.PaymentMode }})<b>{{ m(b.PaidAmount) }}</b></div>
      <div v-if="num(b.RefundAmount)" class="sumChip">Remboursé<b>{{ m(b.RefundAmount) }}</b></div>
      <div class="sumChip">Caissier<b>{{ b.Cashier }}</b></div>
      <div v-if="num(b.InsurerShare)" class="sumChip">Tiers payant<b>{{ b.InsurerName }} {{ num(b.CoverageRate) }} %</b></div>
      <div v-if="num(b.InsurerShare)" class="sumChip">Part assureur / patient<b>{{ m(b.InsurerShare) }} / {{ m(b.PatientShare) }}</b></div>
      <div v-if="num(b.InsurerShare)" class="sumChip">Matricule · bon<b>{{ b.MemberNo }}{{ b.CoverageRef ? ' · ' + b.CoverageRef : '' }}</b></div>
      <div v-if="b.RxVerified === 'YES'" class="sumChip">Ordonnance<b>{{ b.PrescriptionRef || 'vérifiée' }}{{ b.PrescriberName ? ' · Dr ' + b.PrescriberName : '' }}</b></div>
    </div>
    <div class="tScroll">
      <table class="dt">
        <thead><tr><th>Article</th><th>Péremption</th><th class="num">Qté</th><th class="num">P.U.</th><th class="num">Taxe</th><th class="num">Montant</th></tr></thead>
        <tbody>
          <tr v-for="it in data.items" :key="it.BillItemID">
            <td>{{ it.ProductName }}<span v-if="it.PrescriptionRequired === 'YES'" class="tag-rx">Rx</span></td>
            <td>{{ it.ExpiryDate ? fmtDate(it.ExpiryDate) : '-' }}</td>
            <td class="num">{{ it.Qty }}<small v-if="num(it.ReturnedQty)" style="display:block;color:var(--danger);font-weight:700;white-space:nowrap">dont {{ it.ReturnedQty }} retourné(s)</small></td><td class="num">{{ m(it.Price) }}<small v-if="it.PriceEdited === 'YES'" class="pEd" :title="it.PriceNote ? 'Motif : ' + it.PriceNote : ''">prix modifié · catalogue {{ m(it.ListPrice) }}</small></td><td class="num">{{ m(it.TaxAmount) }}</td><td class="num"><b>{{ m(lineGross(it)) }}</b><small v-if="lineDiscount(it)" class="lDisc">remise -{{ m(lineDiscount(it)) }}</small></td>
          </tr>
        </tbody>
      </table>
    </div>
    <template v-if="data.payments.length">
      <h4 style="margin:13px 0 7px">Paiements</h4>
      <div v-for="p in data.payments" :key="p.PaymentID" class="tRow">
        <span class="tl">{{ p.PaymentMode }} ({{ statusLabel(p.Type) }}) {{ fmtDate(p.DateTime) }}{{ p.Reference ? ' · ' + p.Reference : '' }}</span><b>{{ m(p.Amount) }}</b>
      </div>
    </template>
    <template v-if="(data.creditNotes || []).length">
      <h4 style="margin:13px 0 7px">Remboursements (avoirs)</h4>
      <div v-for="c in data.creditNotes" :key="c.Number" class="tRow">
        <span class="tl">{{ c.Number }} · {{ fmtDate(c.DateTime) }} · {{ c.Detail }}<small v-if="c.Reason" style="display:block;color:var(--muted)">{{ c.Reason }}{{ c.By ? ' · ' + c.By : '' }}</small></span><b>{{ m(c.Total) }}</b>
      </div>
    </template>
    <p v-if="b.VoidRefundReason" class="fHint" style="margin-top:10px">Motif : {{ b.VoidRefundReason }}</p>
    <div style="margin-top:16px;border-top:1px dashed var(--line2);padding-top:14px">
      <DocumentActions :bill="b" :items="data.items" :payments="(data.payments || []).filter((p) => p.Type === 'Sale' || !p.Type)" />
    </div>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtDate, statusLabel, lineGross, lineDiscount } from '../utils/format.js';
import DocumentActions from './DocumentActions.vue';

const props = defineProps({ billId: { type: String, required: true } });
const emit = defineEmits(['close']);
const session = useSession();
const ui = useUi();
const data = ref(null);
const b = computed(() => data.value.bill);
const m = (v) => money(v, session.settings);
onMounted(async () => {
  const r = await ui.run('Chargement de la facture...', () => api.get('/bills/' + encodeURIComponent(props.billId)));
  if (r) data.value = r; else emit('close');
});
</script>

<style scoped>
.lDisc { display: block; color: var(--muted); font-size: 10.5px; white-space: nowrap; }
.pEd { display: block; color: var(--warn-ink); font-weight: 700; font-size: 10.5px; white-space: nowrap; }
</style>
