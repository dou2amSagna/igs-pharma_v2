<template>
  <PageHead title="Fournisseurs" sub="Grossistes, laboratoires et prestataires.">
    <button v-if="session.canWrite('suppliers')" class="btn primary" @click="edit = { Status: 'Active' }"><AppIcon name="plus" :size="15" />Nouveau fournisseur</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Fournisseurs" empty-icon="truck">
    <template #cell-SupplierName="{ value }"><b>{{ value }}</b></template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Compte fournisseur" @click="ledger(row)"><AppIcon name="bill" :size="14" /></button>
      <a v-if="row.Mobile || row.WhatsApp" class="rowBtn" target="_blank" rel="noopener" :href="'https://wa.me/' + digits(row.WhatsApp || row.Mobile)" title="WhatsApp"><AppIcon name="whatsapp" :size="14" /></a>
      <button v-if="session.canWrite('suppliers')" class="rowBtn" title="Modifier" @click="edit = { ...row }"><AppIcon name="edit" :size="14" /></button>
      <button v-if="session.isAdmin" class="rowBtn del" title="Supprimer" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="edit" :title="(edit.SupplierID ? 'Modifier' : 'Nouveau') + ' fournisseur'" icon="truck" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Nom *</label><input v-model="edit.SupplierName" type="text"></div>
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
  { key: 'SupplierID', label: 'ID' }, { key: 'SupplierName', label: 'Fournisseur' }, { key: 'ContactPerson', label: 'Contact' },
  { key: 'Mobile', label: 'Téléphone' }, { key: 'Email', label: 'E-mail' }, { key: 'PaymentTerms', label: 'Conditions' }, { key: 'Status', label: 'Statut' }
];
async function load() { const r = await ui.run('Chargement...', () => api.get('/modules/suppliers')); if (r) rows.value = r.rows; }
async function save() {
  if (!String(edit.value.SupplierName || '').trim()) { ui.toast('Le nom est obligatoire.', true); return; }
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
