<template>
  <PageHead title="Achats" sub="Entrées de stock fournisseurs, factures, échéances et paiements.">
    <button v-if="session.canWrite('purchases') && tab === 'in'" class="btn primary" @click="openNew"><AppIcon name="plus" :size="15" />Nouvel achat</button>
    <button v-if="session.canWrite('purchases') && tab === 'inv'" class="btn primary" @click="newInvoice"><AppIcon name="plus" :size="15" />Facture hors commande</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div class="seg mb14"><button :class="{ on: tab === 'in' }" @click="tab = 'in'">Réceptions</button><button :class="{ on: tab === 'inv' }" @click="tab = 'inv'; loadInv()">Factures fournisseurs</button></div>

  <template v-if="tab === 'inv'">
    <div v-if="inv" class="sumChips mb14">
      <div class="sumChip">Dû aux fournisseurs<b>{{ m(inv.totals.due) }}</b></div>
      <div class="sumChip">En retard<b style="color:var(--danger)">{{ m(inv.totals.late) }}</b></div>
      <div class="sumChip">À payer sous 7 jours<b>{{ m(inv.totals.within7) }}</b></div>
    </div>
    <div class="seg mb14"><button v-for="f in INV_FILTERS" :key="f[0]" :class="{ on: invFilter === f[0] }" @click="invFilter = f[0]; loadInv()">{{ f[1] }}</button></div>
    <div v-if="!inv" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="inv.rows" :columns="invCols" export-name="Factures_fournisseurs" empty-icon="cart">
      <template #cell-InvoiceNo="{ row }"><b>{{ row.InvoiceNo || row.PurchaseID }}</b><span v-if="row.Origin === 'invoice'" class="pill" style="margin-left:5px">hors commande</span></template>
      <template #cell-State="{ row }"><span class="pill" :class="row.State === 'Payée' ? 'ok' : row.State === 'En retard' ? 'warn' : ''">{{ row.State }}<template v-if="row.DaysLate"> ({{ row.DaysLate }} j)</template></span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Détail et paiements" @click="openInvoice(row.PurchaseID)"><AppIcon name="eye" :size="14" /></button>
        <button v-if="row.Rest > 0 && session.canWrite('purchases')" class="rowBtn" title="Payer" @click="pay(row)"><AppIcon name="wallet" :size="14" /></button>
        <button v-if="session.canWrite('purchases')" class="rowBtn" title="TVA et échéance" @click="setVat(row)"><b style="font-size:10px">TVA</b></button>
      </template>
    </DataTable>
  </template>

  <div v-else-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Achats" empty-icon="cart">
    <template #cell-PurchaseID="{ value }"><b>{{ value }}</b></template>
    <template #cell-Total="{ value }"><b>{{ m(value) }}</b></template>
    <template #cell-PaidAmount="{ value }">{{ m(value) }}</template>
    <template #cell-PaymentStatus="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Détail" @click="view(row.PurchaseID)"><AppIcon name="eye" :size="14" /></button>
      <button v-if="row.PaymentStatus !== 'Paid' && session.canWrite('purchases')" class="rowBtn" title="Enregistrer un paiement" @click="pay(row)"><AppIcon name="wallet" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="invDetail" :title="'Facture ' + (invDetail.purchase.InvoiceNo || invDetail.purchase.PurchaseID)" icon="wallet" size="lg" @close="invDetail = null">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ invDetail.purchase.SupplierName }}</b></div><div class="sumChip">Total<b>{{ m(invDetail.purchase.Total) }}</b></div>
      <div class="sumChip">dont TVA<b>{{ m(invDetail.purchase.TaxAmount) }}</b></div><div class="sumChip">Payé<b>{{ m(invDetail.purchase.PaidAmount) }}</b></div>
      <div class="sumChip">Échéance<b>{{ fmtDate(invDetail.purchase.Due) }}</b></div>
    </div>
    <h4 style="margin:12px 0 6px">Paiements</h4>
    <p v-if="!invDetail.payments.length" class="fHint">Aucun paiement.</p>
    <div v-for="x in invDetail.payments" :key="x.PayID" class="tRow" :style="{ opacity: x.Cancelled === 'YES' ? .5 : 1 }">
      <span class="tl">{{ fmtDate(x.Date) }} · {{ x.Mode }}{{ x.AccountName ? ' (' + x.AccountName + ')' : '' }}{{ x.Reference ? ' · ' + x.Reference : '' }}<template v-if="x.Cancelled === 'YES'"> · annulé : {{ x.CancelReason }}</template><br v-if="x.Note"><small v-if="x.Note" style="color:var(--muted)">{{ x.Note }}</small></span>
      <span style="display:flex;gap:6px;align-items:center"><b>{{ m(x.Amount) }}</b>
        <template v-if="owner && x.Cancelled !== 'YES'"><button class="btn ghost sm" @click="correctPay(x)">Corriger</button><button class="btn ghost sm" @click="cancelPay(x)">Annuler</button></template></span>
    </div>
  </AppModal>

  <AppModal v-if="detail" :title="'Achat ' + detail.purchase.PurchaseID" icon="cart" size="lg" @close="detail = null">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ detail.purchase.SupplierName }}</b></div><div class="sumChip">Total<b>{{ m(detail.purchase.Total) }}</b></div>
      <div class="sumChip">Payé<b>{{ m(detail.purchase.PaidAmount) }}</b></div><div class="sumChip">Statut<b>{{ statusLabel(detail.purchase.PaymentStatus) }}</b></div>
    </div>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Produit</th><th class="num">Qté</th><th>Unité</th><th class="num">Qté stock</th><th>Péremption</th><th class="num">P.U.</th><th class="num">Total</th></tr></thead>
      <tbody><tr v-for="it in detail.items" :key="it.PurchaseItemID"><td>{{ it.ProductName }}</td><td class="num">{{ it.Qty }}</td><td>{{ it.PurchaseUnit }}</td><td class="num">{{ it.StockQty }}</td><td>{{ fmtDate(it.ExpiryDate) }}</td><td class="num">{{ m(it.Rate) }}</td><td class="num"><b>{{ m(it.LineTotal) }}</b></td></tr></tbody>
    </table></div>
  </AppModal>

  <AppModal v-if="form" title="Nouvel achat" icon="cart" size="xl" @close="form = null">
    <div class="fGrid">
      <div class="field"><label>Fournisseur *</label><ComboBox v-model="form.supplierName" :options="supplierOpts" :free="false" @pick="(o) => form.supplierId = o.row.SupplierID" /></div>
      <div class="field"><label>Date</label><input v-model="form.date" type="date"></div>
      <div class="field"><label>N° facture fournisseur</label><input v-model="form.invoiceNo" type="text"></div>
      <div v-if="owner" class="field"><label>Payer maintenant (montant)</label><input v-model.number="form.paidAmount" type="number" step="any" min="0"></div>
      <template v-if="owner && num(form.paidAmount) > 0">
        <div class="field"><label>Moyen</label><select v-model="form.paymentMode"><option v-for="x in PAY_MODES" :key="x">{{ x }}</option></select></div>
        <div v-if="!form.paymentMode.includes('tiroir')" class="field"><label>Compte</label><select v-model="form.accountId"><option value="">Compte principal du moyen</option><option v-for="a in accounts" :key="a.AccountID" :value="a.AccountID">{{ a.Name }} ({{ a.Kind }})</option></select></div>
        <div class="field"><label>Référence</label><input v-model="form.paymentRef" type="text" placeholder="VIR-118"></div>
      </template>
    </div>
    <h4 style="margin:14px 0 8px">Lignes</h4>
    <div v-for="(ln, i) in form.lines" :key="i" class="fGrid" style="grid-template-columns:2.4fr .7fr .9fr .6fr 1fr .9fr auto;align-items:end;margin-bottom:8px">
      <div class="field" style="margin:0"><label v-if="i === 0">Produit</label><ComboBox v-model="ln.name" :options="productOpts" :free="false" @pick="(o) => pickProduct(ln, o.row)" /></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Qté</label><input v-model.number="ln.qty" type="number" step="any" min="0"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Prix / unité achat</label><input v-model.number="ln.rate" type="number" step="any" min="0"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Taxe %</label><input v-model.number="ln.taxRate" type="number" step="any" min="0"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Péremption</label><input v-model="ln.expiryDate" type="date"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Total ligne</label><input :value="m(lineTotal(ln))" readonly></div>
      <button class="rowBtn del" :disabled="form.lines.length === 1" @click="form.lines.splice(i, 1)"><AppIcon name="trash" :size="14" /></button>
      <div v-if="ln.factor > 1" class="hint" style="grid-column:1/-1;margin-top:-4px">→ {{ fmtNum(num(ln.qty) * ln.factor) }} unités de vente ajoutées au stock (facteur {{ ln.factor }})</div>
    </div>
    <button class="btn secondary sm" @click="form.lines.push(blankLine())"><AppIcon name="plus" :size="13" />Ajouter une ligne</button>
    <div class="tRow grand" style="margin-top:12px"><span class="tl">Total de l'achat</span><span>{{ m(total) }}</span></div>
    <div class="field"><label>Notes</label><input v-model="form.notes" type="text"></div>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer l'achat</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, r2, fmtNum, fmtDate, statusLabel, todayStr } from '../utils/format.js';

const PAY_MODES = ['Virement', 'Chèque', 'Wave', 'Orange Money', 'Espèces (coffre)', 'Espèces (tiroir de caisse)'];
const INV_FILTERS = [['due', 'À payer'], ['late', 'En retard'], ['paid', 'Payées'], ['all', 'Toutes']];
const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const detail = ref(null);
const form = ref(null);
const suppliers = ref([]);
const tab = ref('in');
const inv = ref(null);
const invFilter = ref('due');
const invDetail = ref(null);
const accounts = ref([]);
const owner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
const invCols = [
  { key: 'InvoiceNo', label: 'Facture' }, { key: 'Date', label: 'Date', format: fmtDate }, { key: 'SupplierName', label: 'Fournisseur' },
  { key: 'Total', label: 'Total', num: true, format: (v) => m(v) }, { key: 'TaxAmount', label: 'dont TVA', num: true, format: (v) => m(v) },
  { key: 'PaidAmount', label: 'Payé', num: true, format: (v) => m(v) }, { key: 'Rest', label: 'Reste', num: true, format: (v) => m(v) },
  { key: 'Due', label: 'Échéance', format: fmtDate }, { key: 'State', label: 'Statut' }
];
const cols = [
  { key: 'PurchaseID', label: 'Achat' }, { key: 'Date', label: 'Date', format: fmtDate }, { key: 'SupplierName', label: 'Fournisseur' },
  { key: 'InvoiceNo', label: 'Facture' }, { key: 'Total', label: 'Total', num: true }, { key: 'PaidAmount', label: 'Payé', num: true },
  { key: 'PaymentStatus', label: 'Statut' }, { key: 'CreatedBy', label: 'Par' }
];
const supplierOpts = computed(() => suppliers.value.filter((s) => s.Status === 'Active').map((s) => ({ label: s.SupplierName, row: s })));
const productOpts = computed(() => pos.products.map((p) => ({ label: p.ProductName, row: p })));
const blankLine = () => ({ productId: '', name: '', qty: '', rate: '', taxRate: 0, factor: 1, batchNo: '', expiryDate: '' });
const lineTotal = (ln) => r2(num(ln.qty) * num(ln.rate) * (1 + num(ln.taxRate) / 100));
const total = computed(() => (form.value ? r2(form.value.lines.reduce((a, ln) => a + lineTotal(ln), 0)) : 0));

async function load() { const r = await ui.run('Chargement...', () => api.get('/modules/purchases')); if (r) rows.value = r.rows; if (tab.value === 'inv') loadInv(); }
async function loadInv() { const r = await api.get('/purchases/invoices?filter=' + invFilter.value).catch((e) => { ui.toast(e.message, true); return null; }); if (r) inv.value = r; }
async function loadAccounts() { if (!accounts.value.length) accounts.value = ((await api.get('/finance/accounts').catch(() => ({ rows: [] }))).rows || []).filter((a) => a.Status === 'Active'); }
async function openInvoice(id) { const r = await ui.run('Chargement...', () => api.get('/purchases/' + encodeURIComponent(id) + '/detail')); if (r) invDetail.value = r; }
async function newInvoice() {
  if (!suppliers.value.length) suppliers.value = (await api.get('/modules/suppliers')).rows;
  if (owner.value) await loadAccounts();
  const f = await ui.form({ title: 'Facture hors commande', icon: 'wallet', okLabel: 'Enregistrer',
    fields: [
      { key: 'supplierId', label: 'Fournisseur *', type: 'select', required: true, options: suppliers.value.filter((x) => x.Status === 'Active').map((x) => ({ value: x.SupplierID, label: x.SupplierName })) },
      { key: 'invoiceNo', label: 'N° de facture' }, { key: 'date', label: 'Date de la facture', type: 'date', value: todayStr() },
      { key: 'total', label: 'Montant TTC *', type: 'number', required: true }, { key: 'vatAmount', label: 'dont TVA', type: 'number', value: 0 },
      { key: 'dueDate', label: 'Échéance (sinon : date + délai du fournisseur)', type: 'date' }, { key: 'notes', label: 'Objet' }
    ] });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => api.post('/purchases/invoices', { ...f, total: num(f.total), vatAmount: num(f.vatAmount) }));
  if (r) { ui.toast('Facture enregistrée.'); tab.value = 'inv'; loadInv(); }
}
async function setVat(row) {
  const f = await ui.form({ title: 'TVA de la facture ' + (row.InvoiceNo || row.PurchaseID), icon: 'wallet', okLabel: 'Enregistrer',
    fields: [{ key: 'vatAmount', label: `dont TVA (total ${m(row.Total)})`, type: 'number', value: row.TaxAmount }, { key: 'invoiceNo', label: 'N° de facture', value: row.InvoiceNo || '' }, { key: 'dueDate', label: 'Échéance', type: 'date', value: row.Due }] });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/purchases/' + encodeURIComponent(row.PurchaseID) + '/vat', { ...f, vatAmount: num(f.vatAmount) }); return true; });
  if (ok) loadInv();
}
async function correctPay(x) {
  const f = await ui.form({ title: 'Corriger le paiement', icon: 'edit', okLabel: 'Corriger',
    fields: [{ key: 'amount', label: 'Montant', type: 'number', value: x.Amount }, { key: 'date', label: 'Date', type: 'date', value: x.Date }, { key: 'reference', label: 'Référence', value: x.Reference }, { key: 'reason', label: 'Motif *', required: true }] });
  if (!f) return;
  const ok = await ui.run('Correction...', async () => { await api.post('/supplier-payments/' + encodeURIComponent(x.PayID) + '/correct', { ...f, amount: num(f.amount) }); return true; });
  if (ok) { openInvoice(x.PurchaseID); loadInv(); load(); }
}
async function cancelPay(x) {
  const reason = await ui.prompt('Annuler le paiement', 'Motif * (le paiement reste visible, grisé)', '');
  if (!reason) return;
  const ok = await ui.run('Annulation...', async () => { await api.post('/supplier-payments/' + encodeURIComponent(x.PayID) + '/cancel', { reason }); return true; });
  if (ok) { openInvoice(x.PurchaseID); loadInv(); load(); }
}
async function view(id) { const r = await ui.run('Chargement...', () => api.get('/purchases/' + encodeURIComponent(id))); if (r) detail.value = r; }
async function openNew() {
  const ok = await ui.run('Préparation...', async () => {
    await pos.ensureCatalog();
    suppliers.value = (await api.get('/modules/suppliers')).rows;
    if (owner.value) await loadAccounts();
    return true;
  });
  if (ok) form.value = { supplierId: '', supplierName: '', date: todayStr(), invoiceNo: '', paidAmount: 0, paymentMode: 'Virement', accountId: '', paymentRef: '', notes: '', lines: [blankLine()] };
}
function pickProduct(ln, p) {
  ln.productId = p.ProductID;
  ln.factor = num(p.ConversionFactor) || 1;
  ln.rate = r2(num(p.PurchasePrice) * ln.factor);
  ln.taxRate = 0;
}
async function save() {
  const f = form.value;
  if (!f.supplierId) { ui.toast('Choisissez un fournisseur dans la liste.', true); return; }
  const items = f.lines.filter((l) => l.productId && num(l.qty) > 0).map((l) => ({ productId: l.productId, qty: num(l.qty), rate: num(l.rate), taxRate: num(l.taxRate), conversionFactor: l.factor, batchNo: l.batchNo, expiryDate: l.expiryDate }));
  if (!items.length) { ui.toast('Ajoutez au moins une ligne avec une quantité.', true); return; }
  const r = await ui.run('Enregistrement de l\'achat...', () => api.post('/purchases', { supplierId: f.supplierId, date: f.date, invoiceNo: f.invoiceNo, paidAmount: owner.value ? num(f.paidAmount) : 0, paymentMode: f.paymentMode, accountId: f.accountId, paymentRef: f.paymentRef, notes: f.notes, items }));
  if (r) { ui.toast('Achat ' + r.purchaseId + ' enregistré. Stock mis à jour.'); form.value = null; pos.invalidate(); pos.products = []; load(); }
}
async function pay(p) {
  await loadAccounts();
  const rest = r2(num(p.Total) - num(p.PaidAmount));
  const f = await ui.form({ title: 'Payer ' + p.SupplierName + (p.InvoiceNo ? ' · ' + p.InvoiceNo : ''), icon: 'wallet', okLabel: 'Payer',
    fields: [
      { key: 'amount', label: `Montant * (reste ${m(rest)})`, type: 'number', required: true, value: rest },
      { key: 'mode', label: 'Moyen', type: 'select', options: PAY_MODES, value: 'Virement' },
      { key: 'accountId', label: 'Compte (sauf espèces du tiroir)', type: 'select', options: [{ value: '', label: 'Compte principal du moyen' }, ...accounts.value.map((a) => ({ value: a.AccountID, label: a.Name + ' (' + a.Kind + ')' }))] },
      { key: 'date', label: 'Date', type: 'date', value: todayStr() }, { key: 'reference', label: 'Référence (n° de virement, chèque…)' }
    ] });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', () => api.post('/purchases/' + encodeURIComponent(p.PurchaseID) + '/pay', { ...f, amount: num(f.amount) }));
  if (ok) { ui.toast('Paiement enregistré.'); load(); }
}
onMounted(load);
</script>

<style scoped>
.seg { display: flex; gap: 6px; flex-wrap: wrap; }
.seg button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
