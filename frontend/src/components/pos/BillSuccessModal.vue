<template>
  <AppModal title="Paiement enregistré" icon="check" size="lg" sticky @close="$emit('close')">
    <div style="text-align:center;padding:4px 0 2px">
      <div style="width:60px;height:60px;border-radius:50%;background:var(--ok-bg);color:var(--ok-ink);display:flex;align-items:center;justify-content:center;margin:0 auto 10px"><AppIcon name="check" :size="28" /></div>
      <h3 style="font-family:Sora,sans-serif;font-size:20px">{{ b.BillNo }} {{ sale.offline ? 'encaissée' : 'enregistrée' }}</h3>
      <p style="color:var(--muted);margin:6px 0 2px">Total <b style="color:var(--ink)">{{ m(b.GrandTotal) }}</b> | Payé <b style="color:var(--ink)">{{ m(b.PaidAmount) }}</b>
        <template v-if="num(b.ChangeDue) > 0"> | Monnaie <b style="color:var(--price)">{{ m(b.ChangeDue) }}</b></template></p>
      <p v-if="sale.offline" class="pill warn" style="margin-top:6px;white-space:normal">Ticket provisoire (hors ligne) : le numéro définitif sera attribué au retour du réseau.</p>
      <p v-if="sale.kotNumbers && sale.kotNumbers.length" class="pill lime" style="margin-top:6px">Ticket de dispensation : {{ sale.kotNumbers.join(', ') }}</p>
    </div>
    <div style="margin-top:14px;border-top:1px dashed var(--line2);padding-top:14px">
      <div class="fHint" style="margin:0 0 8px;font-weight:700;color:var(--ink)">Quel document remettre au client ?</div>
      <DocumentActions :bill="b" :items="sale.items" :payments="sale.payments || []" />
      <button class="btn ghost sm" style="margin:6px auto 0;display:flex" @click="printTicketFromBill"><AppIcon name="kot" :size="14" />Imprimer le ticket de dispensation</button>
    </div>
    <template #footer><button class="btn primary big" @click="$emit('close')"><AppIcon name="plus" :size="16" />Nouvelle vente</button></template>
  </AppModal>
</template>

<script setup>
import { computed } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import DocumentActions from '../DocumentActions.vue';
import { useSession } from '../../stores/session.js';
import { money, num } from '../../utils/format.js';
import { printTicket } from '../../utils/print.js';

const props = defineProps({ sale: { type: Object, required: true } });
defineEmits(['close']);
const session = useSession();
const b = computed(() => props.sale.bill);
const m = (v) => money(v, session.settings);

function printTicketFromBill() {
  const items = props.sale.items.map((it) => ({ name: it.ProductName, qty: it.Qty, notes: '', rx: it.PrescriptionRequired === 'YES' }));
  printTicket({ KOTNo: (props.sale.kotNumbers && props.sale.kotNumbers[0]) || b.value.BillNo, DateTime: b.value.DateTime, TableNumber: b.value.TableNumber, BillID: b.value.BillNo, ItemsJSON: JSON.stringify(items), Notes: b.value.Notes, CreatedBy: b.value.Cashier }, session.settings);
}
</script>
