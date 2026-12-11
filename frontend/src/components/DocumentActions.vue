<template>
  <div>
    <div class="docSwitch" role="radiogroup" aria-label="Document">
      <button type="button" :class="{ on: kind === 'receipt' }" role="radio" :aria-checked="kind === 'receipt'" @click="kind = 'receipt'">
        <AppIcon name="bill" :size="20" /><span><b>Reçu</b><small>ticket {{ receiptSize === '4 inch' ? '100' : '80' }} mm</small></span>
      </button>
      <button type="button" :class="{ on: kind === 'invoice' }" role="radio" :aria-checked="kind === 'invoice'" @click="kind = 'invoice'">
        <AppIcon name="layers" :size="20" /><span><b>Facture</b><small>format A4</small></span>
      </button>
    </div>
    <div class="docActs">
      <button class="btn primary" @click="print"><AppIcon name="print" :size="15" />Imprimer</button>
      <button class="btn secondary" @click="pdf"><AppIcon name="download" :size="15" />PDF</button>
      <button class="btn secondary" @click="whatsapp"><AppIcon name="whatsapp" :size="15" />WhatsApp</button>
      <button class="btn secondary" @click="email"><AppIcon name="mail" :size="15" />E-mail</button>
    </div>
    <div class="docPrevH">
      <span class="fHint" style="margin:0">{{ kind === 'invoice' ? 'Facture' : 'Reçu' }} envoyé en PDF joint par WhatsApp ou e-mail.<template v-if="stamp"> Tampon <b :class="'st-' + stamp.cls">{{ stamp.text }}</b>.</template></span>
      <button type="button" class="btn ghost sm" @click="togglePreview"><AppIcon :name="preview ? 'eyeoff' : 'eye'" :size="14" />{{ preview ? 'Masquer l’aperçu' : 'Aperçu' }}</button>
    </div>
    <DocPreview v-if="preview" :html="html" :width="kind === 'invoice' ? 820 : 360" :max-height="kind === 'invoice' ? '60vh' : '52vh'" :title="'Aperçu : ' + label" />
  </div>
</template>

<script setup>
import { ref, computed } from 'vue';
import AppIcon from './AppIcon.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import DocPreview from './DocPreview.vue';
import { printHtml } from '../utils/print.js';
import { saleDocHtml, billStamp } from '../utils/invoiceDoc.js';
import { shareWhatsApp, emailBill, downloadBillPdf } from '../utils/share.js';

const props = defineProps({ bill: { type: Object, required: true }, items: { type: Array, required: true }, payments: { type: Array, default: () => [] } });
const session = useSession();
const pos = usePos();
const ui = useUi();
const s = computed(() => session.settings);
const receiptSize = computed(() => (s.value.ReceiptPaperSize === '4 inch' ? '4 inch' : '3 inch'));
const kind = ref(s.value.ReceiptPaperSize === 'A4' ? 'invoice' : 'receipt');
const label = computed(() => (kind.value === 'invoice' ? 'la facture' : 'le reçu'));
const customer = computed(() => pos.customers.find((c) => c.CustomerID === props.bill.CustomerID) || {});

// aperçu affiché par défaut (préférence du poste) ; le même HTML part à l'imprimante
const preview = ref(localStorage.getItem('igs-doc-preview') !== 'off');
function togglePreview() { preview.value = !preview.value; try { localStorage.setItem('igs-doc-preview', preview.value ? 'on' : 'off'); } catch (e) { /* stockage indisponible */ } }
const html = computed(() => saleDocHtml(kind.value, props.bill, props.items, s.value, { size: receiptSize.value, payments: props.payments }));
const stamp = computed(() => billStamp(props.bill));

function print() { printHtml(html.value); }

async function pdf() {
  const name = await ui.run('Création du PDF...', () => downloadBillPdf(props.bill, props.items, s.value, kind.value));
  if (name) ui.toast(name + ' téléchargé.');
}

async function whatsapp() {
  let phone = props.bill.Mobile || customer.value.WhatsApp || customer.value.Mobile || '';
  // le numéro n'est utile que si le téléphone ne sait pas partager un fichier (ordinateur)
  const canShareFiles = !!(navigator.canShare && navigator.canShare({ files: [new File([''], 'x.pdf', { type: 'application/pdf' })] }));
  if (!canShareFiles) {
    phone = await ui.prompt('Envoyer ' + label.value + ' par WhatsApp', 'Numéro WhatsApp du client (avec l\'indicatif, ex. 221771234567)', phone, { okLabel: 'Ouvrir WhatsApp', hint: 'Le PDF va être téléchargé : glissez-le dans la conversation WhatsApp qui s\'ouvre.' });
    if (phone === null) return;
  }
  const r = await ui.run('Préparation du PDF...', () => shareWhatsApp(props.bill, props.items, s.value, kind.value, phone));
  if (r === 'fallback') ui.toast('PDF téléchargé : joignez-le dans la conversation WhatsApp.');
}

async function email() {
  const em = await ui.prompt('Envoyer ' + label.value + ' par e-mail', 'Adresse e-mail du client', customer.value.Email || '', { type: 'email', required: true, okLabel: 'Envoyer', hint: 'Le PDF est envoyé en pièce jointe.' });
  if (!em) return;
  const ok = await ui.run('Envoi de l\'e-mail...', async () => { await emailBill(props.bill, props.items, s.value, kind.value, em); return true; });
  if (ok) ui.toast((kind.value === 'invoice' ? 'Facture' : 'Reçu') + ' envoyé à ' + em + '.');
}
</script>

<style scoped>
.docSwitch { display: grid; grid-template-columns: 1fr 1fr; gap: 9px; margin-bottom: 10px; }
.docSwitch button { display: flex; align-items: center; gap: 10px; padding: 11px 13px; border-radius: 12px; border: 1.5px solid var(--line2); background: var(--card); color: var(--muted); text-align: left; min-height: 54px; }
.docSwitch button span { display: flex; flex-direction: column; line-height: 1.2; }
.docSwitch button b { color: var(--ink); font-size: 14px; }
.docSwitch button small { font-size: 11.5px; }
.docSwitch button.on { border-color: var(--brand); background: var(--soft); color: var(--price); box-shadow: inset 0 -3px 0 var(--brand); }
.docActs { display: grid; grid-template-columns: 1fr 1fr; gap: 9px; }
.docActs .btn { min-height: 44px; }
.docPrevH { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin: 10px 0 8px; }
.st-paid { color: #1E7A46; }
.st-refund { color: #1f5fa8; }
.st-void { color: var(--danger); }
</style>
