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
    <!-- facture d'une vente sans client du fichier : « Client fidèle » par défaut, nom et téléphone saisis à la demande -->
    <div v-if="kind === 'invoice' && walkIn" class="docCli">
      <span class="docCliTxt"><AppIcon name="user" :size="15" />Facturé à <b>{{ cliName }}</b><small v-if="bill.Mobile">· {{ bill.Mobile }}</small></span>
      <button type="button" class="btn secondary sm" @click="editClient"><AppIcon name="edit" :size="14" />{{ named ? 'Modifier le client' : 'Renseigner le client' }}</button>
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
import { saleDocHtml, billStamp, isWalkIn, invoiceCustomer } from '../utils/invoiceDoc.js';
import { api } from '../api.js';
import { billCaption, emailBill, downloadBillPdf } from '../utils/share.js';
import { makeBillPdf } from '../utils/pdf.js';

const props = defineProps({ bill: { type: Object, required: true }, items: { type: Array, required: true }, payments: { type: Array, default: () => [] } });
const session = useSession();
const pos = usePos();
const ui = useUi();
const s = computed(() => session.settings);
const receiptSize = computed(() => (s.value.ReceiptPaperSize === '4 inch' ? '4 inch' : '3 inch'));
const kind = ref(s.value.ReceiptPaperSize === 'A4' ? 'invoice' : 'receipt');
const label = computed(() => (kind.value === 'invoice' ? 'la facture' : 'le reçu'));
// client saisi pour la facture (nom, téléphone) : appliqué tout de suite, sans attendre que le parent recharge la vente
const contact = ref(null);
const bill = computed(() => (contact.value ? { ...props.bill, ...contact.value } : props.bill));
const customer = computed(() => pos.customers.find((c) => c.CustomerID === bill.value.CustomerID) || {});
const walkIn = computed(() => !bill.value.CustomerID);
const named = computed(() => walkIn.value && !isWalkIn(bill.value));
const cliName = computed(() => invoiceCustomer(bill.value));

// aperçu affiché par défaut (préférence du poste) ; le même HTML part à l'imprimante
const preview = ref(localStorage.getItem('igs-doc-preview') !== 'off');
function togglePreview() { preview.value = !preview.value; try { localStorage.setItem('igs-doc-preview', preview.value ? 'on' : 'off'); } catch (e) { /* stockage indisponible */ } }
const html = computed(() => saleDocHtml(kind.value, bill.value, props.items, s.value, { size: receiptSize.value, payments: props.payments }));
const stamp = computed(() => billStamp(bill.value));

function print() { printHtml(html.value); }

async function pdf() {
  const name = await ui.run('Création du PDF...', () => downloadBillPdf(bill.value, props.items, s.value, kind.value));
  if (name) ui.toast(name + ' téléchargé.');
}

/** WhatsApp : le PDF du reçu ou de la facture part en pièce jointe, avec une courte légende (pas le détail en texte). */
function whatsapp() {
  const kd = kind.value;
  ui.sendPdf({
    title: (kd === 'invoice' ? 'Facture ' : 'Reçu ') + bill.value.BillNo + ' par WhatsApp',
    make: () => makeBillPdf(bill.value, props.items, s.value, kd),
    phone: bill.value.Mobile || customer.value.WhatsApp || customer.value.Mobile || '',
    caption: billCaption(bill.value, s.value, kd),
    ref: 'bill-' + bill.value.BillNo
  });
}

async function email() {
  const em = await ui.prompt('Envoyer ' + label.value + ' par e-mail', 'Adresse e-mail du client', customer.value.Email || '', { type: 'email', required: true, okLabel: 'Envoyer', hint: 'Le PDF part en pièce jointe, au nom de la pharmacie ; le client répond directement à l\'adresse de la pharmacie.' });
  if (!em) return;
  const ok = await ui.run('Envoi de l\'e-mail...', async () => { await emailBill(bill.value, props.items, s.value, kind.value, em); return true; });
  if (ok) ui.toast((kind.value === 'invoice' ? 'Facture envoyée' : 'Reçu envoyé') + ' à ' + em + ' (départ dans la minute).');
}

/** Nom, prénom et téléphone du client inscrits sur la facture (gardés sur la vente pour les réimpressions). */
async function editClient() {
  const parts = named.value ? String(bill.value.CustomerName).trim().split(/\s+/) : [];
  const last = parts.length > 1 ? parts.pop() : (parts.pop() || '');
  const f = await ui.form({
    title: 'Client de la facture ' + bill.value.BillNo, icon: 'user', okLabel: 'Enregistrer',
    message: 'Vente faite sans client du fichier : la facture porte « Client fidèle ». Renseignez le client pour l\'inscrire sur la facture (le reçu ne change pas). Laissez vide pour revenir à « Client fidèle ».',
    fields: [
      { key: 'last', label: 'Nom', value: last, placeholder: 'Ex. Fall' },
      { key: 'first', label: 'Prénom', value: parts.join(' '), placeholder: 'Ex. Moussa' },
      { key: 'phone', label: 'Téléphone', type: 'tel', value: bill.value.Mobile || '', placeholder: 'Ex. 77 123 45 67', hint: 'Sert aussi pour l\'envoi de la facture par WhatsApp.' }
    ]
  });
  if (!f) return;
  const name = [f.first, f.last].map((x) => String(x || '').trim()).filter(Boolean).join(' ');
  const phone = String(f.phone || '').trim();
  if (phone && !/^[+\d][\d\s.-]{5,}$/.test(phone)) { ui.toast('Numéro de téléphone invalide.', true); return; }
  const next = { CustomerName: name || 'Client de passage', Mobile: phone };
  if (bill.value.Provisional) {
    // vente hors ligne pas encore envoyée au serveur : client gardé sur ce poste pour cette facture
    contact.value = next; Object.assign(props.bill, next);
    ui.toast('Client inscrit sur la facture.');
    return;
  }
  const ok = await ui.run('Enregistrement...', async () => { await api.put('/bills/' + encodeURIComponent(bill.value.BillID) + '/contact', { name, phone }); return true; });
  if (!ok) return;
  contact.value = next; Object.assign(props.bill, next);
  ui.toast(name ? 'Facture au nom de ' + name + '.' : 'Facture remise à « Client fidèle ».');
}
</script>

<style scoped>
.docSwitch { display: grid; grid-template-columns: 1fr 1fr; gap: 9px; margin-bottom: 10px; }
.docSwitch button { display: flex; align-items: center; gap: 10px; padding: 11px 13px; border-radius: 12px; border: 1.5px solid var(--line2); background: var(--card); color: var(--muted); text-align: left; min-height: 54px; }
.docSwitch button span { display: flex; flex-direction: column; line-height: 1.2; }
.docSwitch button b { color: var(--ink); font-size: 14px; }
.docSwitch button small { font-size: 11.5px; }
.docSwitch button.on { border-color: var(--brand); background: var(--soft); color: var(--price); box-shadow: inset 0 -3px 0 var(--brand); }
.docCli { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; padding: 8px 10px; margin-bottom: 10px; border: 1px dashed var(--line2); border-radius: 10px; background: var(--soft); }
.docCliTxt { display: inline-flex; align-items: center; gap: 6px; min-width: 0; font-size: 13.5px; color: var(--muted); }
.docCliTxt b { color: var(--ink); }
.docCliTxt small { font-size: 12px; }
.docActs { display: grid; grid-template-columns: 1fr 1fr; gap: 9px; }
.docActs .btn { min-height: 44px; }
.docPrevH { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin: 10px 0 8px; }
.st-paid { color: #1E7A46; }
.st-refund { color: #1f5fa8; }
.st-void { color: var(--danger); }
</style>
