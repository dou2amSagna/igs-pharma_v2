<template>
  <AppModal v-if="sum" :title="'Résumé - ' + id" icon="clock" @close="$emit('close')">
    <div v-for="(r, i) in sum.rows" :key="i" class="tRow"><span class="tl">{{ r[0] }}</span><b>{{ r[1] }}</b></div>
    <p v-if="!ownerPhone" class="fHint" style="margin:10px 0 0">Numéro WhatsApp du titulaire non renseigné (Paramètres › numéro à prévenir à la clôture) : WhatsApp vous laissera choisir le contact.</p>
    <template #footer>
      <button class="btn secondary waBtn" @click="sendWa"><AppIcon name="whatsapp" :size="15" />Envoyer au titulaire</button>
      <button class="btn primary" @click="printShiftSummary(id, sum.user, sum.rows, session.settings, { sign: sum.closed })"><AppIcon name="print" :size="15" />{{ sum.closed ? 'Imprimer le ticket de clôture' : 'Imprimer' }}</button>
    </template>
  </AppModal>
</template>

<script setup>
// Résumé d'une session de caisse (en direct ou clôturée), imprimable en ticket de clôture.
import { ref, computed, onMounted } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { money, num, fmtDate, fmtNum } from '../../utils/format.js';
import { printShiftSummary } from '../../utils/print.js';
import { cashWords, closeFigures, closeText } from '../../utils/cash.js';

const props = defineProps({ id: { type: String, required: true } });
const emit = defineEmits(['close']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const sum = ref(null);
const raw = ref(null);
// numéro du pharmacien titulaire à prévenir à la clôture (Paramètres) ; 9 chiffres : indicatif du Sénégal ajouté
const ownerPhone = computed(() => { const d = String(session.settings.CloseNotifyPhone || '').replace(/D/g, ''); return d.length === 9 ? '221' + d : d; });
function sendWa() {
  if (!raw.value) return;
  window.open('https://wa.me/' + ownerPhone.value + '?text=' + encodeURIComponent(closeText(raw.value, session.settings)), '_blank', 'noopener');
}

onMounted(async () => {
  const r = await ui.run('Chargement...', () => api.get('/shifts/' + encodeURIComponent(props.id) + '/summary'));
  if (!r) { emit('close'); return; }
  raw.value = r;
  const s = r.shift, x = r.summary, f = closeFigures(r);
  const out = [['Ouverture', fmtDate(s.OpeningTime) + ' par ' + s.Username], ['Clôture', fmtDate(s.ClosingTime) || '-'], ['Fond de caisse de départ', m(s.OpeningCash)], ['Factures', x.billCount]];
  if (!x.blind) {
    out.push(...x.byMode.map((b) => ['Ventes ' + b.mode, b.refunded ? m(b.total) + ' − ' + m(b.refunded) + ' remboursé = ' + m(b.net) : m(b.total)]), ['Total ventes', m(x.totalSales)],
      ['Remboursements', m(x.refunds) + ((x.refundsByMode || []).length > 1 ? ' (' + x.refundsByMode.map((r) => r.mode + ' ' + m(r.total)).join(' + ') + ')' : (x.refundsByMode || []).length ? ' (' + x.refundsByMode[0].mode + ')' : '')], ['Acomptes / crédits (espèces)', m(x.cashOther)],
      ['Apports', m(x.cashIn)], ['Retraits vers le coffre', m(x.cashOut)], ['Dépenses espèces', m(x.cashExpenses)], ...(x.supplierCash ? [['Fournisseurs payés du tiroir', m(x.supplierCash)]] : []), ['Espèces attendues', m(x.expectedCash)]);
  }
  (r.movements || []).forEach((mv) => out.push([mv.Type + ' · ' + mv.Reason, m(mv.Amount)]));
  if (s.Status === 'Closed') {
    out.push(['Comptage', f.included ? 'tout le tiroir, fond compris' : 'recette ' + m(f.drawer) + ' + fond mis de côté ' + m(f.setAside)]);
    out.push(['Fond de caisse de clôture', m(s.ActualCash)], ['En lettres', cashWords(s.ActualCash)]);
    if (s.OriginalClosing) out.push(['Comptage du caissier', m(s.OriginalClosing)]);
    out.push(['Recette nette des ventes (espèces)', m(f.net)]);
    if (!x.blind) {
      if (f.expectedNet !== null) out.push(['Recette attendue (espèces)', m(f.expectedNet)]);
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

<style scoped>
.waBtn { background: #25D366 !important; border-color: #25D366 !important; color: #fff !important; }
</style>
