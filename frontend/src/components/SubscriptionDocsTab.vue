<template>
  <div class="card mb14"><div class="cardHead"><h3><AppIcon name="doc" :size="16" /> Abonnement IGS Pharma</h3></div><div class="cardBody">
    <p class="fHint" style="margin-top:0">Les factures que DIXIT Groupe adresse à la pharmacie (adhésion, matériel, mensualités et paiements d'abonnement), les relances de paiement et,
      le cas échéant, les lettres de mise en demeure prévues par le contrat d'abonnement (articles 6 et 12). Chaque document s'ouvre ou se télécharge en PDF.</p>
    <div class="sdFilters">
      <button v-for="f in FILTERS" :key="f.k" class="btn sm" :class="filter === f.k ? 'primary' : 'secondary'" @click="filter = f.k">{{ f.l }}<span v-if="count(f.k)" class="sdCount">{{ count(f.k) }}</span></button>
    </div>
    <div v-if="!loaded" class="skel" style="height:160px"></div>
    <p v-else-if="err" class="fHint">{{ err }}</p>
    <div v-else class="sdScroll"><table class="dt">
      <thead><tr><th>Document</th><th>Date</th><th>Objet</th><th class="r">Montant</th><th>État</th><th></th></tr></thead>
      <tbody>
        <tr v-for="d in rows" :key="d.id">
          <td><b>{{ KIND[d.kind] }}</b><div class="sdSub">{{ d.number }}</div></td>
          <td>{{ fmtDate(d.issueDate) }}</td>
          <td class="sdObj">{{ d.object }}<div v-if="d.refNumber && d.kind !== 'INVOICE'" class="sdSub">suite à {{ d.refNumber }}</div></td>
          <td class="r">{{ money(d.total) }}</td>
          <td><span class="pill" :class="cls(d)">{{ state(d) }}</span></td>
          <td class="r"><button class="btn sm secondary" @click="view(d)">Voir</button> <button class="btn sm secondary" @click="dl(d)"><AppIcon name="download" :size="13" /></button></td>
        </tr>
        <tr v-if="!rows.length"><td colspan="6" class="empty">{{ filter === 'all' ? 'Aucun document de DIXIT Groupe pour le moment.' : 'Aucun document de ce type.' }}</td></tr>
      </tbody>
    </table></div>
    <p class="fHint">Pour payer : Wave, Orange Money ou virement, en indiquant le code de la pharmacie et le numéro de la facture (moyens de paiement imprimés sur chaque facture).
      Une question sur une facture : contactez le support IGS Pharma.</p>
  </div></div>
  <div v-if="pdfUrl" class="sdBack" @mousedown.self="close"><div class="sdModal">
    <div class="sdHead"><b>{{ pdfTitle }}</b><button class="btn sm secondary" @click="close">Fermer</button></div>
    <iframe :src="pdfUrl" title="Document"></iframe>
  </div></div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from './AppIcon.vue';
import { java, fetchBlob, download } from '../api.js';
import { useUi } from '../stores/ui.js';
import { fmtDate } from '../utils/format.js';

const ui = useUi();
const KIND = { INVOICE: 'Facture', REMINDER: 'Relance de paiement', FORMAL_NOTICE: 'Mise en demeure' };
const FILTERS = [{ k: 'all', l: 'Tout' }, { k: 'PAID', l: 'Factures réglées' }, { k: 'OPEN', l: 'Factures à régler' }, { k: 'REMINDER', l: 'Relances' }, { k: 'FORMAL_NOTICE', l: 'Mises en demeure' }];
const docs = ref([]), loaded = ref(false), err = ref(''), filter = ref('all');
const money = (v) => Math.round(Number(v) || 0).toLocaleString('fr-FR').replace(/\u202f|\u00a0/g, ' ') + ' F CFA';
const match = (d, k) => (k === 'all' ? true : k === 'PAID' ? d.kind === 'INVOICE' && d.status === 'PAID' : k === 'OPEN' ? d.kind === 'INVOICE' && d.status !== 'PAID' : d.kind === k);
const rows = computed(() => docs.value.filter((d) => match(d, filter.value)));
const count = (k) => (k === 'all' ? 0 : docs.value.filter((d) => match(d, k)).length);
function state(d) {
  if (d.kind !== 'INVOICE') return 'Reçu';
  if (d.status === 'PAID') return 'Réglée';
  if (d.status === 'PARTIAL') return 'Réglée en partie, reste ' + money(d.total - d.paid);
  return 'À régler';
}
const cls = (d) => (d.kind === 'FORMAL_NOTICE' ? 'bad' : d.kind === 'REMINDER' ? 'warn' : d.status === 'PAID' ? 'ok' : 'warn');

async function load() {
  try { docs.value = await java.get('/subscription-documents'); err.value = ''; } catch (e) { err.value = (e && e.message) || 'Lecture impossible.'; } finally { loaded.value = true; }
}
const pdfUrl = ref(''), pdfTitle = ref('');
function close() { if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value); pdfUrl.value = ''; }
async function view(d) {
  const blob = await ui.run('Ouverture du document…', () => fetchBlob('/subscription-documents/' + d.id + '/pdf'));
  if (!blob) return;
  close(); pdfUrl.value = URL.createObjectURL(blob); pdfTitle.value = KIND[d.kind] + ' ' + d.number;
}
function dl(d) { download('/subscription-documents/' + d.id + '/pdf', 'DIXIT_' + d.number + '.pdf').catch((e) => ui.error(e)); }
onMounted(load);
onBeforeUnmount(close);
</script>

<style scoped>
.sdFilters { display: flex; flex-wrap: wrap; gap: 6px; margin: 4px 0 12px; }
.sdCount { margin-left: 6px; font-size: 11px; opacity: .8; }
.sdScroll { overflow-x: auto; }
.sdSub { font-size: 11.5px; color: var(--muted); }
.sdObj { white-space: normal !important; min-width: 220px; }
.sdBack { position: fixed; inset: 0; background: rgba(15, 23, 42, .45); z-index: 80; display: grid; place-items: center; padding: 16px; }
.sdModal { width: min(980px, 100%); height: 92vh; background: var(--card, #fff); border-radius: 12px; padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.sdHead { display: flex; justify-content: space-between; align-items: center; }
.sdModal iframe { flex: 1; width: 100%; border: 1px solid var(--line); border-radius: 8px; }
</style>
