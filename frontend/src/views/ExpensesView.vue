<template>
  <PageHead title="Dépenses" sub="Dépenses courantes, rattachables à une session de caisse.">
    <button v-if="session.canWrite('expenses')" class="btn primary" @click="openNew"><AppIcon name="plus" :size="15" />Nouvelle dépense</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Depenses" empty-icon="wallet">
    <template #cell-Amount="{ value }"><b>{{ m(value) }}</b></template>
    <template #cell-AttachmentURL="{ value }"><a v-if="value" :href="assetUrl(value)" target="_blank" rel="noopener">Voir</a><span v-else>-</span></template>
    <template #actions="{ row }">
      <button v-if="session.canWrite('expenses') && row.Cancelled !== 'YES' && row.Source !== 'payroll'" class="rowBtn" title="Corriger" @click="edit = { ...row, reason: '' }; pending = null"><AppIcon name="edit" :size="14" /></button>
      <button v-if="session.isAdmin" class="rowBtn del" title="Supprimer" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="edit" :title="(edit.ExpenseID ? 'Modifier' : 'Nouvelle') + ' dépense'" icon="wallet" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Type</label><select v-model="edit.Kind"><option value="Expense">Dépense</option><option value="Revenue">Revenu (autre que les ventes)</option></select></div>
      <div class="field"><label>Date *</label><input v-model="edit.Date" type="date"></div>
      <div class="field"><label>Catégorie *</label><ComboBox v-model="edit.Category" :options="session.listOpts('Expense Category')" /></div>
      <div class="field"><label>Payé à</label><input v-model="edit.PaidTo" type="text"></div>
      <div class="field"><label>Montant TTC *</label><input v-model.number="edit.Amount" type="number" step="any" min="0"></div>
      <div class="field"><label>dont TVA</label><input v-model.number="edit.VatAmount" type="number" step="any" min="0"><small class="fHint">Saisissez-la à la réception de la facture : elle compte dans la TVA déductible.</small></div>
      <div v-if="accounts.length" class="field"><label>Payé depuis le compte</label><select v-model="edit.AccountID"><option value="">Aucun compte (charge seulement)</option><option v-for="a in accounts" :key="a.AccountID" :value="a.AccountID">{{ a.Name }} ({{ a.Kind }})</option></select></div>
      <div class="field"><label>Mode de paiement</label><select v-model="edit.PaymentMode"><option v-for="o in session.listOpts('Payment Mode', [CASH_MODE])" :key="o">{{ o }}</option></select></div>
      <div class="field"><label>Session de caisse</label><input v-model="edit.ShiftID" type="text" placeholder="optionnel"></div>
      <div class="field full"><label>Notes</label><input v-model="edit.Notes" type="text"></div>
      <div v-if="edit.ExpenseID && accounts.length" class="field full"><label>Motif de la correction *</label><input v-model="edit.reason" type="text" placeholder="Facture définitive, erreur de saisie…"><small class="fHint">L'ancienne et la nouvelle valeur sont gardées dans le journal.</small></div>
    </div>
    <div class="field full" style="margin-top:12px">
      <label>Justificatif (optionnel)</label>
      <div class="dropZone" style="padding:13px" @click="fileEl.click()"><AppIcon :name="pending ? 'check' : 'upload'" :size="16" />
        {{ pending ? ' ' + pending.name + ' prêt' : edit.AttachmentURL ? ' Remplacer la pièce jointe' : ' Joindre un reçu (image ou PDF)' }}</div>
      <input ref="fileEl" type="file" accept="image/*,.pdf" style="display:none" @change="pick">
      <div class="fHint">Une dépense en espèces rattachée à votre session est déduite du montant attendu en caisse.</div>
    </div>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtDate, todayStr, assetUrl, fileToBase64, CASH_MODE } from '../utils/format.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const edit = ref(null);
const pending = ref(null);
const fileEl = ref(null);
const accounts = ref([]);
const lastAccount = ref('');
const cols = [
  { key: 'ExpenseID', label: 'ID' }, { key: 'Date', label: 'Date', format: fmtDate }, { key: 'Category', label: 'Catégorie' }, { key: 'PaidTo', label: 'Payé à' },
  { key: 'Amount', label: 'Montant', num: true }, { key: 'PaymentMode', label: 'Mode' }, { key: 'ShiftID', label: 'Session' }, { key: 'AttachmentURL', label: 'Justificatif' }
];
async function load() {
  const r = await ui.run('Chargement...', () => api.get('/modules/expenses'));
  if (r) rows.value = r.rows.map((x) => ({ ...x, Category: x.Cancelled === 'YES' ? x.Category + ' (annulée)' : x.Category }));
  if (session.has('finance') && !accounts.value.length) accounts.value = ((await api.get('/finance/accounts').catch(() => ({ rows: [] }))).rows || []).filter((a) => a.Status === 'Active');
  const la = await api.get('/finance/expenses/last-account').catch(() => null);
  if (la) lastAccount.value = la.accountId;
}
function openNew() { pending.value = null; edit.value = { Kind: 'Expense', VatAmount: 0, AccountID: lastAccount.value, Date: todayStr(), Category: '', PaidTo: '', Amount: '', PaymentMode: CASH_MODE, ShiftID: pos.openShift ? pos.openShift.ShiftID : '', Notes: '', AttachmentURL: '' }; }
async function pick(e) {
  const f = e.target.files[0];
  if (!f) return;
  if (f.size > 8 * 1024 * 1024) { ui.toast('Le fichier doit faire moins de 8 Mo.', true); return; }
  pending.value = await fileToBase64(f);
}
async function save() {
  const x = edit.value;
  if (!x.Category) { ui.toast('La catégorie est obligatoire.', true); return; }
  if (!(num(x.Amount) > 0)) { ui.toast('Le montant doit être supérieur à zéro.', true); return; }
  const ok = await ui.run('Enregistrement...', async () => {
    if (pending.value) {
      const up = await api.post('/uploads', { name: pending.value.name, type: pending.value.type, base64: pending.value.base64 });
      x.AttachmentURL = up.url;
    }
    if (x.ExpenseID && accounts.value.length) {
      if (!String(x.reason || '').trim()) throw new Error('Le motif de la correction est obligatoire.');
      return api.post('/finance/expenses/' + encodeURIComponent(x.ExpenseID) + '/correct', { date: x.Date, category: x.Category, paidTo: x.PaidTo, amount: num(x.Amount), vatAmount: num(x.VatAmount), accountId: x.AccountID || '', reason: x.reason });
    }
    const { reason, ...rec } = x;
    return api.post('/modules/expenses', rec);
  });
  if (ok) { ui.toast('Dépense enregistrée.'); edit.value = null; load(); }
}
async function remove(x) {
  if (!(await ui.confirm('Supprimer', `Supprimer la dépense <b>${x.ExpenseID}</b> ?`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => api.del('/modules/expenses/' + encodeURIComponent(x.ExpenseID)));
  if (ok) load();
}
onMounted(load);
</script>
