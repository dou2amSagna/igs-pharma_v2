<template>
  <AppModal v-if="sum" :title="'Résumé - ' + id" icon="clock" @close="$emit('close')">
    <div v-for="(r, i) in sum.rows" :key="i" class="tRow"><span class="tl">{{ r[0] }}</span><b>{{ r[1] }}</b></div>
    <p v-if="!ownerPhone" class="fHint" style="margin:10px 0 0">Numéro WhatsApp du titulaire non renseigné (Paramètres › numéro à prévenir à la clôture) : saisissez-le à l'envoi, ou WhatsApp vous laissera choisir le contact.</p>
    <template #footer>
      <button class="btn secondary waBtn" @click="sendWa"><AppIcon name="whatsapp" :size="15" />Envoyer au titulaire (PDF)</button>
      <button class="btn secondary" @click="pdf"><AppIcon name="download" :size="15" />PDF</button>
      <button class="btn primary" @click="printShiftSummary(id, sum.user, sum.rows, session.settings, { sign: sum.closed })"><AppIcon name="print" :size="15" />{{ sum.closed ? 'Imprimer le ticket de clôture' : 'Imprimer' }}</button>
    </template>
  </AppModal>
</template>

<script setup>
// Résumé d'une session de caisse (en direct ou clôturée), imprimable en ticket de clôture ; envoi au titulaire par
// WhatsApp avec le PDF du ticket joint (jamais le détail recopié en texte).
import { ref, computed, onMounted } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { printShiftSummary } from '../../utils/print.js';
import { shiftSummaryRows, closeCaption } from '../../utils/cash.js';
import { makeShiftTicketPdf } from '../../utils/pdf.js';
import { downloadBlob } from '../../utils/share.js';

const props = defineProps({ id: { type: String, required: true } });
const emit = defineEmits(['close']);
const session = useSession();
const ui = useUi();
const sum = ref(null);
// numéro du pharmacien titulaire à prévenir à la clôture (Paramètres)
const ownerPhone = computed(() => String(session.settings.CloseNotifyPhone || '').replace(/\D/g, ''));
function sendWa() {
  if (!sum.value) return;
  ui.sendPdf({ title: (sum.value.closed ? 'Ticket de clôture ' : 'Résumé de caisse ') + props.id + ' par WhatsApp', make: () => makeShiftTicketPdf(sum.value, session.settings),
    phone: ownerPhone.value, caption: closeCaption(sum.value, session.settings), ref: 'shift-' + props.id });
}
async function pdf() {
  const r = await ui.run('Création du PDF...', () => makeShiftTicketPdf(sum.value, session.settings));
  if (r) { downloadBlob(r.blob, r.name); ui.toast(r.name + ' téléchargé.'); }
}

onMounted(async () => {
  const r = await ui.run('Chargement...', () => api.get('/shifts/' + encodeURIComponent(props.id) + '/summary'));
  if (!r) { emit('close'); return; }
  sum.value = { ...shiftSummaryRows(r, session.settings), id: props.id };
});
</script>

<style scoped>
.waBtn { background: #25D366 !important; border-color: #25D366 !important; color: #fff !important; }
</style>
