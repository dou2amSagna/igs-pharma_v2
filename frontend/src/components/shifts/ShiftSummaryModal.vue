<template>
  <AppModal v-if="sum" :title="'Résumé - ' + id" icon="clock" @close="$emit('close')">
    <div v-for="(r, i) in sum.rows" :key="i" class="tRow"><span class="tl">{{ r[0] }}</span><b>{{ r[1] }}</b></div>
    <template #footer><button class="btn primary" @click="printShiftSummary(id, sum.user, sum.rows, session.settings, { sign: sum.closed })"><AppIcon name="print" :size="15" />{{ sum.closed ? 'Imprimer le ticket de clôture' : 'Imprimer' }}</button></template>
  </AppModal>
</template>

<script setup>
// Résumé d'une session de caisse (en direct ou clôturée), imprimable en ticket de clôture.
import { ref, onMounted } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { money, num, fmtDate, fmtNum } from '../../utils/format.js';
import { printShiftSummary } from '../../utils/print.js';
import { cashWords } from '../../utils/cash.js';

const props = defineProps({ id: { type: String, required: true } });
const emit = defineEmits(['close']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const sum = ref(null);

onMounted(async () => {
  const r = await ui.run('Chargement...', () => api.get('/shifts/' + encodeURIComponent(props.id) + '/summary'));
  if (!r) { emit('close'); return; }
  const s = r.shift, x = r.summary;
  const out = [['Ouverture', fmtDate(s.OpeningTime) + ' par ' + s.Username], ['Clôture', fmtDate(s.ClosingTime) || '-'], ['Fond de caisse', m(s.OpeningCash)], ['Factures', x.billCount]];
  if (!x.blind) {
    out.push(...x.byMode.map((b) => ['Ventes ' + b.mode, b.refunded ? m(b.total) + ' − ' + m(b.refunded) + ' remboursé = ' + m(b.net) : m(b.total)]), ['Total ventes', m(x.totalSales)],
      ['Remboursements', m(x.refunds) + ((x.refundsByMode || []).length > 1 ? ' (' + x.refundsByMode.map((r) => r.mode + ' ' + m(r.total)).join(' + ') + ')' : (x.refundsByMode || []).length ? ' (' + x.refundsByMode[0].mode + ')' : '')], ['Acomptes / crédits (espèces)', m(x.cashOther)],
      ['Apports', m(x.cashIn)], ['Retraits vers le coffre', m(x.cashOut)], ['Dépenses espèces', m(x.cashExpenses)], ...(x.supplierCash ? [['Fournisseurs payés du tiroir', m(x.supplierCash)]] : []), ['Espèces attendues', m(x.expectedCash)]);
  }
  (r.movements || []).forEach((mv) => out.push([mv.Type + ' · ' + mv.Reason, m(mv.Amount)]));
  if (s.Status === 'Closed') {
    out.push(['Espèces comptées', m(s.ActualCash)], ['En lettres', cashWords(s.ActualCash)]);
    if (s.OriginalClosing) out.push(['Comptage du caissier', m(s.OriginalClosing)]);
    if (!x.blind) {
      out.push(['Écart', m(s.Difference)]);
      if (s.DifferenceReason) out.push(['Justification de l\'écart', s.DifferenceReason]);
      if (num(s.OpeningGap)) out.push(['Écart à l\'ouverture', m(s.OpeningGap)]);
    }
    out.push(['Espèces', s.KeepInDrawer === 'YES' ? 'gardées dans le tiroir' : 'au coffre : ' + m(num(s.ActualCash) - num(s.OpeningCash))]);
  }
  // relevés de conservation saisis à la clôture
  (r.readings || []).forEach((rd) => out.push([rd.label || rd.typeCode, fmtNum(rd.value) + ' ' + (rd.unit || '') + (rd.outOfRange ? ' (hors plage)' : '')]));
  sum.value = { user: s.Username, rows: out, closed: s.Status === 'Closed' };
});
</script>
