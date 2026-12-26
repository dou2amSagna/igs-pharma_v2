<template>
  <AppModal :title="cur ? 'Règlement ' + cur.Number : 'Règlements groupés'" icon="wallet" size="xl" @close="emit('close')">
    <!-- détail d'un règlement : facture du fournisseur, BL réglés, annulation -->
    <template v-if="cur">
      <button class="btn ghost sm mb14" @click="cur = null"><AppIcon name="chevr" :size="13" style="transform:rotate(180deg)" />Tous les règlements</button>
      <div class="sumChips">
        <div class="sumChip">Fournisseur<b>{{ cur.SupplierName }}</b></div>
        <div class="sumChip">Facture du fournisseur<b>{{ cur.RecapNo || '—' }}</b></div>
        <div class="sumChip">Période<b>{{ periodOf(cur) || '—' }}</b></div>
        <div class="sumChip">HT · TVA<b>{{ m(cur.Subtotal) }} · {{ m(cur.TaxAmount) }}</b></div>
        <div class="sumChip">TTC des BL<b>{{ m(cur.Total) }}</b></div>
        <div class="sumChip">Payé<b>{{ m(cur.Amount) }}</b></div>
        <div class="sumChip">Le<b>{{ fmtDate(cur.Date) }} · {{ cur.Mode }}<template v-if="cur.ChequeNo"> n° {{ cur.ChequeNo }}</template></b></div>
      </div>
      <p v-if="cur.Status === 'CANCELLED'" class="delAlert" role="status"><AppIcon name="alert" :size="16" /> Règlement annulé : {{ cur.CancelReason }}</p>
      <p class="fHint">{{ cur.Reference ? 'Référence ' + cur.Reference + ' · ' : '' }}saisi par {{ cur.CreatedBy || '—' }} le {{ fmtDateTime(cur.CreatedAt) }}<template v-if="cur.Notes"> · {{ cur.Notes }}</template></p>

      <div class="stDoc">
        <template v-if="cur.AttachmentURL"><button class="btn secondary sm" @click="openDoc(cur)"><AppIcon name="eye" :size="14" />Voir la facture du fournisseur</button></template>
        <span v-else class="fHint">Facture du fournisseur non jointe.</span>
        <template v-if="canWrite && cur.Status !== 'CANCELLED'">
          <button class="btn secondary sm" @click="docForm = { recapNo: cur.RecapNo, recapDate: cur.RecapDate || todayStr(), file: null }"><AppIcon name="upload" :size="14" />{{ cur.AttachmentURL ? 'Remplacer / compléter' : 'Joindre la facture' }}</button>
          <button v-if="owner" class="btn danger sm" @click="cancel(cur)"><AppIcon name="x" :size="14" />Annuler le règlement</button>
        </template>
      </div>
      <div v-if="docForm" class="docForm">
        <div class="field"><label for="sdNo">N° de la facture</label><input id="sdNo" v-model="docForm.recapNo" type="text" maxlength="60"></div>
        <div class="field"><label for="sdDate">Date</label><input id="sdDate" v-model="docForm.recapDate" type="date"></div>
        <div class="field"><label for="sdFile">Fichier (PDF ou photo)</label><input id="sdFile" type="file" accept="image/*,.pdf" @change="pickDoc"></div>
        <div class="dfBtns"><button class="btn ghost sm" @click="docForm = null">Annuler</button><button class="btn primary sm" @click="saveDoc"><AppIcon name="check" :size="14" />Enregistrer</button></div>
      </div>

      <h4 style="margin:14px 0 6px">BL et factures couverts</h4>
      <div class="tScroll"><table class="dt compact">
        <caption class="srOnly">BL et factures couverts par le règlement</caption>
        <thead><tr><th>Date</th><th>Facture</th><th>BL</th><th class="num">TTC</th><th class="num">dont TVA</th><th class="num">Réglé ici</th><th class="num">Reste dû</th><th>Statut</th></tr></thead>
        <tbody><tr v-for="l in cur.Lines" :key="l.InvoiceID">
          <td>{{ fmtDate(l.Date) }}</td><td><b>{{ l.InvoiceNo || l.Number }}</b></td><td>{{ l.BLs || '—' }}</td>
          <td class="num">{{ m(l.Total) }}</td><td class="num">{{ m(l.TaxAmount) }}</td><td class="num"><b>{{ m(l.Settled) }}</b></td><td class="num">{{ m(l.Rest) }}</td>
          <td><span class="pill" :class="l.State === 'Payée' ? 'ok' : l.State === 'Partiellement payée' ? 'warn' : ''">{{ l.State }}</span></td>
        </tr></tbody>
      </table></div>
    </template>

    <template v-else>
      <p class="fHint mb14">Factures récapitulatives payées en une fois depuis « Régler la sélection » (filtrez d'abord par fournisseur et période). Chaque BL garde sa part du paiement.</p>
      <div v-if="!rows" class="skel" style="height:260px"></div>
      <DataTable v-else :rows="rows" :columns="cols" export-name="Reglements_groupes_fournisseurs" empty-icon="wallet" empty-text="Aucun règlement groupé.">
        <template #cell-Number="{ row }"><b>{{ row.Number }}</b><br><small class="sub">{{ fmtDate(row.Date) }}</small></template>
        <template #cell-RecapNo="{ row }">{{ row.RecapNo || '—' }}<span v-if="row.AttachmentURL" class="pill ok" style="margin-left:5px">jointe</span></template>
        <template #cell-State="{ row }"><span class="pill" :class="row.Status === 'CANCELLED' ? 'bad' : 'ok'">{{ row.State }}</span></template>
        <template #actions="{ row }">
          <button class="rowBtn" title="Détail" :aria-label="'Détail du règlement ' + row.Number" @click="cur = row"><AppIcon name="eye" :size="14" /></button>
          <button v-if="row.AttachmentURL" class="rowBtn" title="Voir la facture du fournisseur" :aria-label="'Facture du règlement ' + row.Number" @click="openDoc(row)"><AppIcon name="doc" :size="14" /></button>
        </template>
      </DataTable>
    </template>
  </AppModal>
  <AppModal v-if="viewer" :title="viewer.title" icon="doc" size="xl" @close="closeViewer">
    <img v-if="viewer.image" :src="viewer.url" :alt="viewer.title" class="docView img">
    <iframe v-else :src="viewer.url" :title="viewer.title" class="docView"></iframe>
    <template #footer><a class="btn secondary" :href="viewer.url" :download="viewer.name"><AppIcon name="download" :size="15" />Télécharger</a><button class="btn primary" @click="closeViewer">Fermer</button></template>
  </AppModal>
</template>

<script setup>
/** Règlements groupés des fournisseurs : liste, détail (BL réglés, part de chacun), facture jointe, annulation. */
import { ref, onMounted, onBeforeUnmount } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import DataTable from '../DataTable.vue';
import { api, fetchBlob } from '../../api.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { money, fmtDate, todayStr, fileToBase64 } from '../../utils/format.js';

const props = defineProps({
  openId: { type: String, default: '' },
  canWrite: { type: Boolean, default: false },
  owner: { type: Boolean, default: false }
});
const emit = defineEmits(['close', 'changed']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const cur = ref(null);
const docForm = ref(null);
const fmtDateTime = (v) => (v ? fmtDate(String(v).slice(0, 10)) + ' ' + String(v).slice(11, 16) : '');
const periodOf = (s) => (s.PeriodFrom || s.PeriodTo ? fmtDate(s.PeriodFrom) + ' – ' + fmtDate(s.PeriodTo) : '');
const cols = [
  { key: 'Number', label: 'Règlement' }, { key: 'Date', label: 'Date', format: fmtDate, hidden: true },
  { key: 'SupplierName', label: 'Fournisseur', wrap: true }, { key: 'RecapNo', label: 'Facture du fournisseur' },
  { key: 'Period', label: 'Période', format: (v, r) => periodOf(r), filter: false },
  { key: 'Count', label: 'BL', num: true }, { key: 'Total', label: 'TTC des BL', num: true, format: (v) => m(v) },
  { key: 'Amount', label: 'Payé', num: true, format: (v) => m(v) }, { key: 'Mode', label: 'Moyen' }, { key: 'State', label: 'Statut' }
];

async function load() {
  const r = await api.get('/purchases/settlements').catch((e) => { ui.toast(e.message, true); return null; });
  rows.value = r ? r.rows : [];
  if (cur.value) cur.value = rows.value.find((x) => x.SettlementID === cur.value.SettlementID) || cur.value;
}
onMounted(async () => {
  if (props.openId) {
    const r = await api.get('/purchases/settlements/' + encodeURIComponent(props.openId)).catch((e) => { ui.toast(e.message, true); return null; });
    if (r) cur.value = r.settlement;
  }
  load();
});

/** Fichier protégé par la connexion : téléchargé avec le jeton puis affiché ici (PDF ou photo), sans quitter la page. */
const viewer = ref(null);
function closeViewer() { if (viewer.value) URL.revokeObjectURL(viewer.value.url); viewer.value = null; }
async function openDoc(s) {
  const blob = await ui.run('Ouverture de la facture…', () => fetchBlob(s.AttachmentURL.slice('/api/v1'.length)));
  if (!blob) return;
  closeViewer();
  viewer.value = { url: URL.createObjectURL(blob), image: String(blob.type || '').startsWith('image/'),
    title: 'Facture ' + (s.RecapNo || s.Number) + ' · ' + s.SupplierName, name: 'Facture_' + String(s.RecapNo || s.Number).replace(/[^\w.-]+/g, '_') + (String(blob.type).includes('pdf') ? '.pdf' : '') };
}
onBeforeUnmount(closeViewer);
async function pickDoc(e) {
  const file = e.target.files && e.target.files[0];
  if (!file) return;
  if (file.size > 10 * 1024 * 1024) { ui.toast('Fichier trop lourd (10 Mo au plus).', true); e.target.value = ''; return; }
  docForm.value.file = await fileToBase64(file);
}
async function saveDoc() {
  const d = docForm.value;
  const r = await ui.run('Enregistrement...', async () => {
    let attachmentId = null;
    if (d.file) attachmentId = (await api.post('/uploads', { name: d.file.name, type: d.file.type, base64: d.file.base64 })).id;
    return api.post('/purchases/settlements/' + encodeURIComponent(cur.value.SettlementID) + '/document', { attachmentId, recapNo: d.recapNo, recapDate: d.recapDate });
  });
  if (!r) return;
  ui.toast('Facture du fournisseur enregistrée.');
  docForm.value = null;
  cur.value = r.settlement;
  load();
}
async function cancel(s) {
  const reason = await ui.prompt('Annuler le règlement ' + s.Number,
    'Motif * : les BL redeviennent à payer, ' + (s.Mode === 'Chèque' ? 'le chèque est annulé' : s.Mode === 'Virement' ? 'le virement est contre-passé' : 'le paiement est retiré'), '');
  if (!reason || !String(reason).trim()) return;
  const r = await ui.run('Annulation...', () => api.post('/purchases/settlements/' + encodeURIComponent(s.SettlementID) + '/cancel', { reason }));
  if (!r) return;
  ui.toast('Règlement ' + s.Number + ' annulé : BL de nouveau à payer.');
  cur.value = r.settlement;
  emit('changed');
  load();
}
</script>

<style scoped>
.stDoc { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin: 6px 0; }
.docForm { display: grid; grid-template-columns: 1fr 160px 1.4fr auto; gap: 10px; align-items: end; border: 1px solid var(--line); border-radius: 12px; padding: 10px 12px; margin: 6px 0; }
.dfBtns { display: flex; gap: 6px; }
.docView { display: block; width: 100%; height: 70vh; border: 1px solid var(--line); border-radius: 10px; background: #fff; }
.docView.img { height: auto; max-height: 70vh; object-fit: contain; }
.delAlert { display: flex; align-items: center; gap: 8px; background: var(--bad-bg); color: var(--bad-ink); border-radius: 10px; padding: 8px 12px; margin: 6px 0; }
@media (max-width: 800px) { .docForm { grid-template-columns: 1fr; } }
</style>
