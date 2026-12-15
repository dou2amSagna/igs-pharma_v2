<template>
  <PageHead title="Fournisseurs" sub="Grossistes, laboratoires et prestataires.">
    <button v-if="session.canWrite('suppliers')" class="btn primary" @click="edit = { Status: 'Active', OrderFormat: 'CSV', GlobalSupplierID: '', ExtranetURL: '' }"><AppIcon name="plus" :size="15" />Nouveau fournisseur</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Fournisseurs" empty-icon="truck" compact>
    <template #cell-SupplierName="{ row, value }"><b>{{ value }}</b><br><small class="sub">{{ [row.SupplierCode, refName(row.GlobalSupplierID) && 'référentiel : ' + refName(row.GlobalSupplierID), row.CustomerAccount && 'n° client ' + row.CustomerAccount].filter(Boolean).join(' · ') }}</small></template>
    <template #cell-ExtranetURL="{ row, value }">
      <a v-if="value" class="extLink" :href="safeUrl(value)" target="_blank" rel="noopener noreferrer" :title="'Ouvrir l\'extranet : ' + value"><AppIcon name="network" :size="13" />{{ host(value) }}</a>
      <span v-else class="fHint">—</span>
      <small class="sub" style="display:block">BC : {{ FORMAT_LABEL[row.OrderFormat] || row.OrderFormat }}</small>
    </template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Compte fournisseur" @click="ledger(row)"><AppIcon name="bill" :size="14" /></button>
      <a v-if="row.ExtranetURL" class="rowBtn" :href="safeUrl(row.ExtranetURL)" target="_blank" rel="noopener noreferrer" :title="'Extranet de ' + row.SupplierName" :aria-label="'Ouvrir l\'extranet de ' + row.SupplierName"><AppIcon name="network" :size="14" /></a>
      <a v-if="row.Mobile || row.WhatsApp" class="rowBtn" target="_blank" rel="noopener" :href="'https://wa.me/' + digits(row.WhatsApp || row.Mobile)" title="WhatsApp"><AppIcon name="whatsapp" :size="14" /></a>
      <button v-if="session.canWrite('suppliers')" class="rowBtn" title="Modifier" @click="edit = { ...row }"><AppIcon name="edit" :size="14" /></button>
      <button v-if="session.isAdmin" class="rowBtn del" title="Supprimer" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="edit" :title="(edit.SupplierID ? 'Modifier' : 'Nouveau') + ' fournisseur'" icon="truck" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Nom *</label><input v-model="edit.SupplierName" type="text"></div>
      <div class="field"><label>Grossiste du référentiel IGS</label>
        <select v-model="edit.GlobalSupplierID" @change="onRefChange"><option value="">(aucun : fournisseur local)</option><option v-for="g in refs" :key="g.id" :value="g.id">{{ g.name }}</option></select>
        <small class="fHint">Lié : ses codes articles (« CIP fournisseur ») et son extranet sont repris du référentiel.</small></div>
      <div class="field full"><label>Lien extranet (commande en ligne)</label>
        <div class="extRow"><input v-model="edit.ExtranetURL" type="url" placeholder="https://..." maxlength="300">
          <a v-if="edit.ExtranetURL" class="btn ghost sm" :href="safeUrl(edit.ExtranetURL)" target="_blank" rel="noopener noreferrer"><AppIcon name="network" :size="13" />Tester</a></div>
        <small class="fHint">Le bon de commande s'exporte puis se dépose sur ce site ; le BL du fournisseur s'y télécharge pour l'importer dans Achats.</small></div>
      <div class="field"><label>Format de BC accepté par l'extranet</label>
        <select v-model="edit.OrderFormat"><option value="CSV">CSV</option><option value="PDF">PDF</option><option value="BOTH">CSV et PDF</option></select></div>
      <div class="field"><label>N° client chez le fournisseur</label><input v-model="edit.CustomerAccount" type="text" maxlength="60" placeholder="code client du compte extranet"></div>
      <div class="field"><label>Contact</label><input v-model="edit.ContactPerson" type="text"></div>
      <div class="field"><label>Téléphone</label><input v-model="edit.Mobile" type="text"></div>
      <div class="field"><label>WhatsApp</label><input v-model="edit.WhatsApp" type="text"></div>
      <div class="field"><label>E-mail</label><input v-model="edit.Email" type="email"></div>
      <div class="field"><label>Conditions de paiement</label><input v-model="edit.PaymentTerms" type="text" placeholder="30 jours fin de mois"></div>
      <div class="field"><label>Délai de paiement (jours)</label><input v-model.number="edit.PaymentTermsDays" type="number" min="0" placeholder="30"><small class="fHint">Échéance d'une facture = réception + ce délai.</small></div>
      <div class="field full"><label>Adresse</label><input v-model="edit.Address" type="text"></div>
      <div class="field"><label>Statut</label><select v-model="edit.Status"><option value="Active">Actif</option><option value="Inactive">Inactif</option></select></div>
      <div class="field"><label>Notes</label><input v-model="edit.Notes" type="text"></div>
    </div>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>

  <AppModal v-if="led" :title="'Compte - ' + led.supplier.SupplierName" icon="truck" size="lg" @close="led = null">
    <div class="sumChips">
      <div class="sumChip">Total achats<b>{{ m(led.totals.total) }}</b></div><div class="sumChip">Payé<b>{{ m(led.totals.paid) }}</b></div>
      <div class="sumChip">Reste dû<b :style="{ color: led.totals.balance > 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(led.totals.balance) }}</b></div>
    </div>
    <div v-if="!led.purchases.length" class="empty">Aucun achat enregistré.</div>
    <div v-else class="tScroll"><table class="dt">
      <thead><tr><th>Achat</th><th>Date</th><th>Facture</th><th class="num">Total</th><th class="num">Payé</th><th>Statut</th></tr></thead>
      <tbody><tr v-for="p in led.purchases" :key="p.PurchaseID"><td>{{ p.PurchaseID }}</td><td>{{ fmtDate(p.Date) }}</td><td>{{ p.InvoiceNo }}</td><td class="num">{{ m(p.Total) }}</td><td class="num">{{ m(p.PaidAmount) }}</td><td><StatusPill :status="p.PaymentStatus" /></td></tr></tbody>
    </table></div>
  </AppModal>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtDate } from '../utils/format.js';

const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const edit = ref(null);
const led = ref(null);
const digits = (s) => String(s || '').replace(/[^0-9]/g, '');
const cols = [
  { key: 'SupplierID', label: 'ID', hidden: true }, { key: 'SupplierName', label: 'Fournisseur', wrap: true }, { key: 'ContactPerson', label: 'Contact', hidden: true },
  { key: 'Mobile', label: 'Téléphone' }, { key: 'Email', label: 'E-mail', clip: '180px' }, { key: 'ExtranetURL', label: 'Extranet' },
  { key: 'PaymentTerms', label: 'Conditions' }, { key: 'Status', label: 'Statut' }
];
const FORMAT_LABEL = { CSV: 'CSV', PDF: 'PDF', BOTH: 'CSV ou PDF' };
const refs = ref([]);
const refName = (id) => (refs.value.find((g) => g.id === id) || {}).name || '';
// liens externes : seulement http(s), jamais javascript: ou autre schéma
const safeUrl = (u) => { const s = String(u || '').trim(); if (!s) return ''; const v = /^https?:\/\//i.test(s) ? s : 'https://' + s; return /^https?:\/\/[^\s]+$/i.test(v) ? v : ''; };
const host = (u) => { try { return new URL(safeUrl(u)).host.replace(/^www\./, ''); } catch (e) { return String(u); } };
function onRefChange() {
  const g = refs.value.find((x) => x.id === edit.value.GlobalSupplierID);
  if (g && !String(edit.value.ExtranetURL || '').trim()) edit.value.ExtranetURL = g.extranetUrl;
  if (g && !String(edit.value.SupplierName || '').trim()) edit.value.SupplierName = g.name;
}
async function load() {
  const r = await ui.run('Chargement...', () => api.get('/modules/suppliers'));
  if (r) rows.value = r.rows;
  if (!refs.value.length) refs.value = (await api.get('/suppliers/reference').catch(() => ({ rows: [] }))).rows;
}
async function save() {
  if (!String(edit.value.SupplierName || '').trim()) { ui.toast('Le nom est obligatoire.', true); return; }
  if (String(edit.value.ExtranetURL || '').trim() && !safeUrl(edit.value.ExtranetURL)) { ui.toast('Lien extranet invalide : indiquez une adresse https://…', true); return; }
  if (String(edit.value.ExtranetURL || '').trim()) edit.value.ExtranetURL = safeUrl(edit.value.ExtranetURL);
  const ok = await ui.run('Enregistrement...', () => api.post('/modules/suppliers', edit.value));
  if (ok) { ui.toast('Fournisseur enregistré.'); edit.value = null; load(); }
}
async function remove(s) {
  if (!(await ui.confirm('Supprimer', `Supprimer définitivement <b>${s.SupplierName}</b> ?`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => api.del('/modules/suppliers/' + encodeURIComponent(s.SupplierID)));
  if (ok) load();
}
async function ledger(s) { const r = await ui.run('Chargement...', () => api.get('/suppliers/' + encodeURIComponent(s.SupplierID) + '/ledger')); if (r) led.value = r; }
onMounted(load);
</script>

<style scoped>
.extLink { display: inline-flex; align-items: center; gap: 4px; color: var(--brand); font-weight: 600; text-decoration: none; }
.extLink:hover { text-decoration: underline; }
.extRow { display: flex; gap: 6px; align-items: center; }
.extRow input { flex: 1; min-width: 0; }
</style>
