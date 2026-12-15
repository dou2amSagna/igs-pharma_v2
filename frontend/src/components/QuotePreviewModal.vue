<template>
  <AppModal :title="'Proforma ' + quote.QuoteID" icon="bill" size="lg" @close="$emit('close')">
    <p class="fHint" style="margin:0 0 10px">Devis de <b>{{ m(quote.GrandTotal) }}</b>{{ quote.ValidUntil ? ' valable jusqu\'au ' + fmtDate(quote.ValidUntil) : '' }}. Aucun stock n'a bougé : la proforma devient une vente à l'encaissement.</p>
    <DocPreview :html="html" :width="820" max-height="64vh" title="Aperçu de la facture proforma" />
    <template #footer>
      <button v-if="fromPos" class="btn secondary" @click="$emit('close')">Garder le panier</button>
      <button v-if="fromPos" class="btn secondary" @click="print(); $emit('clear')"><AppIcon name="print" :size="15" />Imprimer et vider le panier</button>
      <button class="btn secondary" @click="pdf"><AppIcon name="download" :size="15" />PDF</button>
      <button class="btn secondary waBtn" @click="whatsapp"><AppIcon name="whatsapp" :size="15" />WhatsApp</button>
      <button class="btn primary" @click="print"><AppIcon name="print" :size="15" />Imprimer</button>
    </template>
  </AppModal>
</template>

<script setup>
// Aperçu de la facture proforma au format du modèle IGS, avant impression ; PDF et envoi WhatsApp (PDF joint).
import { computed } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import DocPreview from './DocPreview.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { money, fmtDate } from '../utils/format.js';
import { printHtml } from '../utils/print.js';
import { invoiceHtml, quoteDoc } from '../utils/invoiceDoc.js';
import { makeQuotePdf } from '../utils/pdf.js';
import { downloadBlob } from '../utils/share.js';

const props = defineProps({ quote: { type: Object, required: true }, fromPos: { type: Boolean, default: false } });
defineEmits(['close', 'clear']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const html = computed(() => invoiceHtml(quoteDoc(props.quote), session.settings));
function print() { printHtml(html.value); }
async function pdf() {
  const r = await ui.run('Création du PDF...', () => makeQuotePdf(props.quote, session.settings));
  if (r) { downloadBlob(r.blob, r.name); ui.toast(r.name + ' téléchargé.'); }
}
function whatsapp() {
  const q = props.quote;
  ui.sendPdf({
    title: 'Proforma ' + q.QuoteID + ' par WhatsApp',
    make: () => makeQuotePdf(q, session.settings),
    phone: q.Mobile || '',
    caption: 'Votre facture proforma ' + q.QuoteID + ' · ' + (session.settings.BusinessName || 'Pharmacie') + ' (' + m(q.GrandTotal) + ')' + (q.ValidUntil ? ', valable jusqu\'au ' + fmtDate(q.ValidUntil) : ''),
    ref: 'quote-' + q.QuoteID
  });
}
</script>

<style scoped>
.waBtn { background: #25D366 !important; border-color: #25D366 !important; color: #fff !important; }
</style>
