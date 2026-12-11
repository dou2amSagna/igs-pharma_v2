<template>
  <AppModal :title="'Proforma ' + quote.QuoteID" icon="bill" size="lg" @close="$emit('close')">
    <p class="fHint" style="margin:0 0 10px">Devis de <b>{{ m(quote.GrandTotal) }}</b>{{ quote.ValidUntil ? ' valable jusqu\'au ' + fmtDate(quote.ValidUntil) : '' }}. Aucun stock n'a bougé : la proforma devient une vente à l'encaissement.</p>
    <DocPreview :html="html" :width="820" max-height="64vh" title="Aperçu de la facture proforma" />
    <template #footer>
      <button v-if="fromPos" class="btn secondary" @click="$emit('close')">Garder le panier</button>
      <button v-if="fromPos" class="btn secondary" @click="print(); $emit('clear')"><AppIcon name="print" :size="15" />Imprimer et vider le panier</button>
      <button class="btn primary" @click="print"><AppIcon name="print" :size="15" />Imprimer</button>
    </template>
  </AppModal>
</template>

<script setup>
// Aperçu de la facture proforma au format du modèle IGS, avant impression.
import { computed } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import DocPreview from './DocPreview.vue';
import { useSession } from '../stores/session.js';
import { money, fmtDate } from '../utils/format.js';
import { printHtml } from '../utils/print.js';
import { invoiceHtml, quoteDoc } from '../utils/invoiceDoc.js';

const props = defineProps({ quote: { type: Object, required: true }, fromPos: { type: Boolean, default: false } });
defineEmits(['close', 'clear']);
const session = useSession();
const m = (v) => money(v, session.settings);
const html = computed(() => invoiceHtml(quoteDoc(props.quote), session.settings));
function print() { printHtml(html.value); }
</script>
