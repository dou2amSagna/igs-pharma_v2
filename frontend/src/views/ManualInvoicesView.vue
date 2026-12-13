<template>
  <PageHead title="Factures manuelles" sub="Rédigez librement une facture, une proforma, un devis, un bon de livraison ou un avoir : en-tête, lignes, remises et TVA, totaux et montant en lettres calculés. Rien n'est enregistré sur le serveur ni dans le stock ou la caisse : imprimez ou envoyez par WhatsApp.">
    <template v-if="doc">
      <button class="btn secondary" :disabled="!!busy" @click="printDoc"><AppIcon name="print" :size="15" />Imprimer</button>
      <button class="btn secondary" :disabled="!!busy" @click="downloadPdf"><AppIcon name="download" :size="15" />{{ busy === 'pdf' ? 'Préparation…' : 'PDF' }}</button>
      <button class="btn primary waBtn" :disabled="!!busy" @click="waOpen = true"><AppIcon name="whatsapp" :size="15" />WhatsApp</button>
    </template>
  </PageHead>

  <div class="fiGrid">
    <!-- documents gardés sur ce poste -->
    <div class="card fiSide"><div class="cardBody">
      <div class="fiNew">
        <select v-model="newType" aria-label="Type du nouveau document"><option v-for="x in FI_TYPES" :key="x.k" :value="x.k">{{ x.l }}</option></select>
        <button class="btn primary sm" @click="create()"><AppIcon name="plus" :size="14" />Nouveau</button>
      </div>
      <input v-model="q" type="search" placeholder="Rechercher : n°, client" aria-label="Rechercher un document">
      <p class="fHint">Gardés sur ce poste uniquement ({{ docs.length }}), jamais envoyés au serveur.</p>
      <div class="fiList">
        <p v-if="!rows.length" class="fHint">Aucun document. Choisissez un type puis « Nouveau ».</p>
        <button v-for="d in rows" :key="d.id" type="button" class="fiItem" :class="{ on: doc && doc.id === d.id }" @click="open(d)">
          <span><b>{{ d.no }}</b> · {{ d.client.name || 'Sans client' }}<small>{{ fiType(d.type).l }} · {{ fmtDate(d.date) }} · {{ m(calcDoc(d).total) }}</small></span>
          <span class="fiSt" :class="stCls(d.status)">{{ d.status }}</span>
        </button>
      </div>
    </div></div>

    <div v-if="!doc" class="card"><div class="cardBody"><p class="fHint" style="margin:0">Choisissez un document dans la liste ou créez-en un nouveau.</p></div></div>

    <!-- tableur : en-tête et corps -->
    <div v-else class="card fiEdit"><div class="cardBody">
      <div class="fiHead">
        <div class="field"><label for="fiType">Type</label><select id="fiType" v-model="doc.type" @change="typeChanged"><option v-for="x in FI_TYPES" :key="x.k" :value="x.k">{{ x.l }}</option></select></div>
        <div class="field"><label for="fiNo">Numéro</label><input id="fiNo" v-model.trim="doc.no" type="text" maxlength="40"></div>
        <div class="field"><label for="fiDate">Date</label><input id="fiDate" v-model="doc.date" type="date"></div>
        <div class="field"><label for="fiDue">{{ T.due }}</label><input id="fiDue" v-model="doc.due" type="date"></div>
        <div class="field"><label for="fiRef">Référence (bon de commande, dossier…)</label><input id="fiRef" v-model="doc.ref" type="text" maxlength="120"></div>
        <div class="field"><label for="fiSt">Statut</label><select id="fiSt" v-model="doc.status"><option v-for="x in FI_STATUSES" :key="x">{{ x }}</option></select></div>
      </div>

      <b class="secT">{{ T.cli }}</b>
      <div class="fiHead">
        <div class="field wide"><label for="fiCli">Nom ou raison sociale</label><input id="fiCli" v-model="doc.client.name" type="text" list="fiCliList" maxlength="160" @change="clientPicked"></div>
        <div class="field wide"><label for="fiAddr">Adresse</label><input id="fiAddr" v-model="doc.client.addr" type="text" maxlength="200"></div>
        <div class="field"><label for="fiPhone">Téléphone / WhatsApp</label><input id="fiPhone" v-model="doc.client.phone" type="tel" maxlength="30"></div>
        <div class="field"><label for="fiIds">NINEA, n° d'adhérent…</label><input id="fiIds" v-model="doc.client.ids" type="text" maxlength="120"></div>
      </div>
      <datalist id="fiCliList"><option v-for="c in clientNames" :key="c" :value="c"></option></datalist>

      <b class="secT">Lignes <small>Entrée : cellule suivante, nouvelle ligne en fin de ligne · Échap : quitter la cellule</small></b>
      <div class="fiTableWrap">
        <table class="fiLines">
          <thead><tr><th style="width:28px">N°</th><th class="des">Désignation</th><th class="n" style="width:68px">Qté</th><th class="n" style="width:100px">Prix unitaire</th><th class="n" style="width:66px">Remise %</th><th class="n" style="width:100px">Montant</th><th style="width:80px"></th></tr></thead>
          <tbody>
            <tr v-for="(l, i) in doc.lines" :key="l.id" :class="{ ttl: l.title }">
              <td class="idx">{{ l.title ? '' : lineNo(i) }}</td>
              <td :colspan="l.title ? 5 : 1">
                <input v-model="l.d" type="text" maxlength="300" :list="l.title ? null : 'fiProdList'" :placeholder="l.title ? 'Titre de section' : 'Produit ou prestation (suggestions du catalogue)'" :data-fi="i + ':0'"
                  :aria-label="l.title ? 'Titre de section' : 'Désignation'" @keydown="cellKey($event, i, 0)" @change="productPicked(l)">
              </td>
              <template v-if="!l.title">
                <td><input v-model.number="l.q" type="number" min="0" step="any" class="n" :data-fi="i + ':1'" aria-label="Quantité" @keydown="cellKey($event, i, 1)"></td>
                <td><input v-model.number="l.pu" type="number" min="0" step="any" class="n" :data-fi="i + ':2'" aria-label="Prix unitaire" @keydown="cellKey($event, i, 2)"></td>
                <td><input v-model.number="l.r" type="number" min="0" max="100" step="any" class="n" :data-fi="i + ':3'" aria-label="Remise en pourcentage" @keydown="cellKey($event, i, 3)"></td>
                <td class="n amt">{{ m(C.lineAmt(l)) }}</td>
              </template>
              <td class="acts">
                <button type="button" class="btn ghost sm" title="Monter" :disabled="!i" @click="move(i, -1)">↑</button>
                <button type="button" class="btn ghost sm" title="Descendre" :disabled="i === doc.lines.length - 1" @click="move(i, 1)">↓</button>
                <button type="button" class="btn ghost sm del" title="Supprimer la ligne" @click="removeLine(i)">×</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <datalist id="fiProdList"><option v-for="p in productNames" :key="p" :value="p"></option></datalist>
      <div class="fiBtns">
        <button class="btn secondary sm" @click="addLine(false, true)"><AppIcon name="plus" :size="14" />Ajouter une ligne</button>
        <button class="btn ghost sm" @click="addLine(true, true)">Ajouter un titre de section</button>
      </div>

      <div class="fiHead" style="margin-top:10px">
        <div class="field"><label for="fiDisc">Remise globale ({{ cur }})</label><input id="fiDisc" v-model.number="doc.disc" type="number" min="0" step="any"></div>
        <div class="field"><label for="fiTva">TVA (%)</label><input id="fiTva" v-model.number="doc.tva" type="number" min="0" max="30" step="any"><small class="fHint">0 : médicaments exonérés ; 18 : parapharmacie et prestations taxables.</small></div>
        <div class="field"><label for="fiPaid">Acompte reçu ({{ cur }})</label><input id="fiPaid" v-model.number="doc.paid" type="number" min="0" step="any"></div>
      </div>
      <div class="fiTot">
        <span>Sous-total</span><b>{{ m(C.sub) }}</b>
        <template v-if="C.disc"><span>Remise</span><b>− {{ m(C.disc) }}</b></template>
        <template v-if="doc.tva"><span>TVA {{ doc.tva }} %</span><b>{{ m(C.tvaAmt) }}</b></template>
        <span class="big">{{ doc.type === 'AV' ? 'Total de l\'avoir' : doc.tva ? 'Total TTC' : 'Total' }}</span><b class="big">{{ m(C.total) }}</b>
        <template v-if="C.paid"><span>Acompte</span><b>− {{ m(C.paid) }}</b><span>Reste à payer</span><b>{{ m(C.rest) }}</b></template>
      </div>
      <p v-if="doc.words" class="fHint">{{ wordsSentence(doc, s) }}</p>

      <b class="secT">Mentions</b>
      <div class="field"><label for="fiNotes">Conditions et notes</label><textarea id="fiNotes" v-model="doc.notes" rows="3" maxlength="1200"></textarea></div>
      <div class="fiChecks">
        <label class="chk"><input v-model="doc.stamp" type="checkbox" :disabled="!s.StampImageURL"> Cachet de la pharmacie<small v-if="!s.StampImageURL"> (à téléverser dans Paramètres)</small></label>
        <label class="chk"><input v-model="doc.words" type="checkbox"> Montant en lettres</label>
      </div>
      <div class="fiBtns foot">
        <button class="btn primary sm" @click="saveLocal(false)"><AppIcon name="check" :size="14" />Garder sur ce poste</button>
        <button class="btn secondary sm" @click="duplicate"><AppIcon name="copy" :size="14" />Dupliquer</button>
        <button v-if="doc.type === 'PF' || doc.type === 'DV'" class="btn secondary sm" @click="convert('FM')"><AppIcon name="bill" :size="14" />Transformer en facture</button>
        <button v-if="doc.type === 'FM'" class="btn secondary sm" @click="convert('BL')"><AppIcon name="truck" :size="14" />Bon de livraison</button>
        <button v-if="doc.type === 'FM'" class="btn secondary sm" @click="convert('AV')"><AppIcon name="refresh" :size="14" />Avoir</button>
        <span class="spacer"></span>
        <small v-if="doc.savedAt" class="fHint" style="margin:0">Gardé à {{ doc.savedAt.slice(11, 16) }}</small>
        <button v-if="saved" class="btn ghost sm del" @click="remove"><AppIcon name="trash" :size="14" />Retirer de ce poste</button>
      </div>
    </div></div>

    <!-- aperçu A4 -->
    <div v-if="doc" class="card fiPrev">
      <iframe :srcdoc="previewHtml" title="Aperçu du document" class="fiFrame"></iframe>
      <small class="fHint">Aperçu A4 · le PDF et l'impression reprennent ce modèle (logo, couleurs et cachet des Paramètres).</small>
    </div>
  </div>

  <AppModal v-if="waOpen && doc" title="Envoyer par WhatsApp" icon="whatsapp" size="sm" @close="waOpen = false">
    <div class="field"><label for="fiWaTo">Numéro WhatsApp du destinataire</label><input id="fiWaTo" v-model="waTo" type="tel" placeholder="77 123 45 67" @keydown.enter.prevent="sendWa"></div>
    <p class="fHint">Avec WhatsApp Business configuré (Administration → WhatsApp, ou compte IGS), le PDF part directement. Sinon WhatsApp s'ouvre avec le message et le PDF est téléchargé pour être joint.</p>
    <template #footer><button class="btn primary" :disabled="!!busy || !waDigits" @click="sendWa"><AppIcon name="whatsapp" :size="15" />{{ busy === 'wa' ? 'Envoi…' : 'Envoyer' }}</button></template>
  </AppModal>
</template>

<script setup>
// Factures manuelles (facture, proforma, devis, BL, avoir) : tableur sans enregistrement serveur, imprimé ou envoyé par WhatsApp.
import { ref, computed, watch, onMounted, onBeforeUnmount, nextTick } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { money, fmtDate } from '../utils/format.js';
import { printHtml } from '../utils/print.js';
import { FI_TYPES, FI_STATUSES, fiType, calcDoc, wordsSentence, newDoc, newLineId, nextNumber, loadDocs, storeDocs, manualHtml, waText } from '../utils/manualInvoice.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const s = computed(() => session.settings || {});
const m = (v) => money(v, s.value);
const cur = computed(() => s.value.CurrencySymbol || 'FCFA');
const tenantKey = computed(() => (session.user && (session.user.TenantCode || session.user.tenantCode || session.user.TenantID)) || s.value.BusinessName || 'local');

const docs = ref([]);
const doc = ref(null);
const newType = ref('FM');
const q = ref('');
const busy = ref('');
const waOpen = ref(false);
const waTo = ref('');

const T = computed(() => fiType(doc.value?.type));
const C = computed(() => calcDoc(doc.value || { lines: [] }));
const saved = computed(() => !!doc.value && docs.value.some((d) => d.id === doc.value.id));
const rows = computed(() => {
  const k = q.value.trim().toLowerCase();
  return k ? docs.value.filter((d) => (d.no + ' ' + (d.client.name || '')).toLowerCase().includes(k)) : docs.value;
});
const productNames = computed(() => [...new Set(pos.products.map((p) => p.ProductName))].slice(0, 3000));
const clientNames = computed(() => [...new Set([...pos.customers.map((c) => c.CustomerName), ...pos.insurers.map((i) => i.InsurerName || i.Name || i.name)].filter(Boolean))].slice(0, 1500));
const waDigits = computed(() => String(waTo.value || '').replace(/\D/g, ''));
const stCls = (st) => ({ paid: st === 'Payée', sent: st === 'Émise', void: st === 'Annulée' });
const lineNo = (i) => doc.value.lines.slice(0, i + 1).filter((l) => !l.title).length;

/* ---------- aperçu (rafraîchi après 250 ms sans frappe) ---------- */
const previewHtml = ref('');
let prevTimer = null;
let saveTimer = null;
watch(doc, () => {
  clearTimeout(prevTimer);
  prevTimer = setTimeout(() => { if (doc.value) previewHtml.value = manualHtml(doc.value, s.value); }, 250);
  // le document en cours est gardé sur le poste 2 s après la dernière frappe (rien n'est perdu en changeant de page)
  clearTimeout(saveTimer);
  if (doc.value && saved.value) saveTimer = setTimeout(() => saveLocal(true), 2000);
}, { deep: true });

function persist() {
  if (!storeDocs(tenantKey.value, docs.value)) ui.toast('Stockage du navigateur plein : retirez d\'anciens documents.', true);
}
function saveLocal(quiet) {
  const d = doc.value;
  if (!d) return;
  if (!d.no) d.no = nextNumber(d.type, docs.value);
  if (docs.value.some((x) => x.no === d.no && x.id !== d.id)) {
    d.no = nextNumber(d.type, docs.value);
    ui.toast('Numéro déjà utilisé sur ce poste : ' + d.no + ' attribué.', true);
  }
  d.savedAt = new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 19).replace('T', ' ');
  const copy = JSON.parse(JSON.stringify(d));
  const i = docs.value.findIndex((x) => x.id === d.id);
  if (i >= 0) docs.value.splice(i, 1, copy); else docs.value.unshift(copy);
  persist();
  if (!quiet) ui.toast(T.value.l + ' ' + d.no + ' gardée sur ce poste.');
}
function create(type, from) {
  doc.value = newDoc(type || newType.value, docs.value, s.value, from);
  nextTick(() => focusCell(0, 0));
}
function open(d) { doc.value = JSON.parse(JSON.stringify(d)); }
function typeChanged() {
  const d = doc.value;
  if (!String(d.no).startsWith(d.type + '-')) d.no = nextNumber(d.type, docs.value.filter((x) => x.id !== d.id));
}
function duplicate() { const src = doc.value; create(src.type, src); ui.toast('Copie prête : vérifiez puis gardez-la.'); }
function convert(type) {
  const src = doc.value;
  if (saved.value) saveLocal(true);
  create(type, src);
  doc.value.ref = (src.ref ? src.ref + ' · ' : '') + fiType(src.type).l + ' ' + src.no;
  if (type === 'BL') doc.value.notes = 'Marchandises reçues en bon état. Signature et cachet du destinataire :';
  ui.toast(fiType(type).l + ' créé(e) à partir de ' + src.no + '.');
}
async function remove() {
  const d = doc.value;
  if (!(await ui.confirm('Retirer ' + d.no + ' de ce poste ?', 'Le document n\'est enregistré nulle part ailleurs : il sera perdu.'))) return;
  docs.value = docs.value.filter((x) => x.id !== d.id);
  persist();
  doc.value = null;
}

/* ---------- lignes (tableur) ---------- */
function addLine(title, focus) {
  doc.value.lines.push(title ? { id: newLineId(), d: '', title: true } : { id: newLineId(), d: '', q: 1, pu: 0, r: 0 });
  if (focus) nextTick(() => focusCell(doc.value.lines.length - 1, 0));
}
function removeLine(i) {
  doc.value.lines.splice(i, 1);
  if (!doc.value.lines.length) addLine(false, false);
}
function move(i, k) { const L = doc.value.lines; const [x] = L.splice(i, 1); L.splice(i + k, 0, x); }
function focusCell(i, c) {
  const el = document.querySelector(`[data-fi="${i}:${c}"]`);
  if (el) { el.focus(); if (el.select) el.select(); }
}
/** Entrée : cellule suivante ; en fin de ligne (ou sur un titre), ligne suivante, créée au besoin. */
function cellKey(e, i, c) {
  if (e.key === 'Escape') { e.target.blur(); return; }
  if (e.key !== 'Enter') return;
  e.preventDefault();
  const l = doc.value.lines[i];
  if (l.title || c === 3) {
    if (i === doc.value.lines.length - 1) addLine(false, true); else nextTick(() => focusCell(i + 1, 0));
  } else focusCell(i, c + 1);
}
function productPicked(l) {
  const p = pos.products.find((x) => x.ProductName === String(l.d).trim());
  if (p && !Number(l.pu)) l.pu = Number(p.SellingPrice) || 0;
}
function clientPicked() {
  const c = pos.customers.find((x) => x.CustomerName === doc.value.client.name);
  if (!c) return;
  if (!doc.value.client.phone) doc.value.client.phone = c.WhatsApp || c.Mobile || '';
  if (!doc.value.client.addr) doc.value.client.addr = c.Address || '';
}

/* ---------- sorties : impression, PDF, WhatsApp ---------- */
function check() {
  const d = doc.value;
  if (!d.lines.some((l) => !l.title && String(l.d).trim())) { ui.toast('Ajoutez au moins une ligne avec une désignation.', true); return false; }
  return true;
}
function printDoc() {
  if (!check()) return;
  printHtml(manualHtml(doc.value, s.value));
  if (saved.value) saveLocal(true);
}
async function buildPdf() {
  const { makeManualPdf } = await import('../utils/pdf.js');
  return makeManualPdf(doc.value, s.value);
}
function download(blob, name) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob); a.download = name; a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 60000);
}
async function downloadPdf() {
  if (!check()) return;
  busy.value = 'pdf';
  try { const r = await buildPdf(); download(r.blob, r.name); } catch (e) { ui.error(e); } finally { busy.value = ''; }
}
async function sendWa() {
  if (!check() || !waDigits.value) return;
  busy.value = 'wa';
  const text = waText(doc.value, s.value);
  try {
    const r = await buildPdf();
    let sent = false;
    try {
      const { java, call } = await import('../backend/http.js');
      const st = await java.get('/whatsapp/status');
      if (st && st.automatic) {
        const fd = new FormData();
        fd.append('file', new File([r.blob], r.name, { type: 'application/pdf' }));
        fd.append('to', waDigits.value);
        fd.append('caption', text.replace(/\*/g, ''));
        fd.append('ref', 'manual-' + doc.value.no);
        const res = await call('POST', '/whatsapp/document', undefined, { form: fd, timeout: 120000 });
        if (res && res.ok === false) throw new Error(res.error || 'Envoi refusé par WhatsApp');
        sent = true;
        ui.toast(T.value.l + ' ' + doc.value.no + ' envoyée par WhatsApp.');
      }
    } catch (e) { ui.toast((e && e.message ? e.message + ' : ' : '') + 'envoi par wa.me.', true); }
    if (!sent) {
      download(r.blob, r.name);
      const d = waDigits.value;
      window.open('https://wa.me/' + (d.length === 9 ? '221' + d : d) + '?text=' + encodeURIComponent(text + '\n(PDF joint)'), '_blank', 'noopener');
      ui.toast('PDF téléchargé : glissez-le dans la discussion WhatsApp qui vient de s\'ouvrir.');
    }
    if (doc.value.status === 'Brouillon') doc.value.status = 'Émise';
    if (!doc.value.client.phone) doc.value.client.phone = waTo.value;
    saveLocal(true);
    waOpen.value = false;
  } catch (e) { ui.error(e); } finally { busy.value = ''; }
}
watch(waOpen, (v) => { if (v && doc.value) waTo.value = doc.value.client.phone || ''; });

onMounted(async () => {
  docs.value = loadDocs(tenantKey.value);
  if (docs.value.length) open(docs.value[0]);
  try { await pos.ensureCatalog(); } catch (e) { /* suggestions facultatives */ }
});
onBeforeUnmount(() => {
  clearTimeout(prevTimer);
  clearTimeout(saveTimer);
  if (doc.value && saved.value) saveLocal(true);
});
</script>

<style scoped>
.fiGrid { display: grid; grid-template-columns: 250px minmax(0, 1fr) minmax(320px, 0.8fr); gap: 12px; align-items: start; }
/* aperçu sous l'éditeur tant que l'écran ne laisse pas une désignation lisible à côté */
@media (max-width: 1700px) { .fiGrid { grid-template-columns: 230px minmax(0, 1fr); } .fiPrev { grid-column: 1 / -1; } }
@media (max-width: 860px) { .fiGrid { grid-template-columns: 1fr; } }
.fiNew { display: flex; gap: 6px; margin-bottom: 8px; }
.fiNew select { flex: 1; }
.fiSide input[type=search] { width: 100%; }
.fiList { display: flex; flex-direction: column; gap: 4px; max-height: 62vh; overflow: auto; }
.fiItem { display: flex; justify-content: space-between; gap: 6px; align-items: flex-start; text-align: left; border: 1px solid var(--line); background: var(--card); border-radius: 8px; padding: 7px 8px; cursor: pointer; color: var(--ink); font-size: 13px; }
.fiItem small { display: block; color: var(--muted); font-size: 11.5px; }
.fiItem.on { border-color: var(--brand); box-shadow: 0 0 0 1px var(--brand) inset; }
.fiSt { font-size: 11px; padding: 1px 7px; border-radius: 9px; background: var(--line); white-space: nowrap; }
.fiSt.paid { background: #dcf3e6; color: #1e7a46; }
.fiSt.sent { background: #e1ecfb; color: #1f5fa8; }
.fiSt.void { background: #fde2e1; color: #b3261e; }
.fiHead { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px 10px; }
.fiHead .wide { grid-column: span 3; }
@media (min-width: 1100px) { .fiHead .wide { grid-column: span 3; } }
.secT { display: block; margin: 14px 0 6px; color: var(--brand); }
.secT small { font-weight: 400; color: var(--muted); margin-left: 6px; }
.fiTableWrap { overflow-x: auto; }
.fiLines { width: 100%; min-width: 640px; border-collapse: collapse; }
.fiLines th.des { min-width: 220px; }
.fiLines th { text-align: left; font-size: 11.5px; color: var(--muted); padding: 4px; border-bottom: 1px solid var(--line); }
.fiLines th.n, .fiLines td.n { text-align: right; }
.fiLines td { padding: 3px 4px; border-bottom: 1px solid var(--line); vertical-align: top; }
.fiLines td.idx { color: var(--muted); font-size: 12px; padding-top: 9px; }
.fiLines td.amt { font-weight: 700; padding-top: 9px; white-space: nowrap; }
.fiLines input { width: 100%; }
.fiLines input.n { text-align: right; }
.fiLines tr.ttl input { font-weight: 700; color: var(--brand); background: var(--bg2, #f3f6f8); }
.fiLines .acts { white-space: nowrap; padding-top: 6px; }
.fiLines .acts .btn { padding: 2px 6px; }
.del { color: var(--danger); }
.fiBtns { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 6px; align-items: center; }
.fiBtns.foot { border-top: 1px solid var(--line); padding-top: 10px; margin-top: 12px; }
.spacer { flex: 1; }
.fiTot { display: grid; grid-template-columns: 1fr auto; gap: 3px 14px; max-width: 360px; margin: 10px 0 0 auto; }
.fiTot span { color: var(--muted); }
.fiTot b { text-align: right; }
.fiTot .big { font-size: 16px; color: var(--ink); font-weight: 800; }
.fiChecks { display: flex; gap: 16px; flex-wrap: wrap; }
.fiPrev { padding: 8px; position: sticky; top: 8px; }
.fiFrame { width: 100%; height: 78vh; border: 1px solid var(--line); border-radius: 6px; background: #e9edf0; }
</style>
