<template>
  <PageHead title="Commandes clients" sub="Un patient demande un produit absent : acompte à la caisse, prévenir quand tout est disponible, retrait.">
    <button v-if="session.canWrite('custorders')" class="btn primary" @click="openNew"><AppIcon name="plus" :size="15" />Nouvelle commande</button>
    <select v-model="status" style="width:auto" @change="load"><option value="open">En cours</option><option value="">Toutes</option><option value="Collected">Retirées</option><option value="Cancelled">Annulées</option></select>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:300px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Commandes_clients" empty-icon="cart">
    <template #cell-CustOrderID="{ value }"><b>{{ value }}</b></template>
    <template #cell-items="{ row }"><div v-for="it in row.items" :key="it.productId" style="font-size:12.5px">{{ it.name }} x{{ it.qty }} <span class="pill" :class="it.available ? 'ok' : 'warn'">{{ it.available ? 'en stock' : 'à commander (' + fmtNum(it.stock) + ')' }}</span></div></template>
    <template #cell-Status="{ value }"><span class="pill" :class="value === 'Collected' ? 'ok' : value === 'Cancelled' ? 'bad' : value === 'Available' ? 'warn' : ''">{{ ST[value] || value }}</span></template>
    <template #actions="{ row }">
      <template v-if="!['Collected', 'Cancelled'].includes(row.Status)">
        <button v-if="session.canWrite('customers')" class="rowBtn" title="Verser un acompte" @click="deposit(row)"><AppIcon name="wallet" :size="14" /></button>
        <button v-if="row.Mobile && waAuto && row.Status !== 'Notified'" class="rowBtn" title="Prévenir par WhatsApp (envoi automatique)" @click="notify(row, true)"><AppIcon name="whatsapp" :size="14" /></button>
        <a v-else-if="row.Mobile" class="rowBtn" target="_blank" rel="noopener" title="Prévenir par WhatsApp" :href="wa(row)" @click="notify(row)"><AppIcon name="whatsapp" :size="14" /></a>
        <button v-if="row.Status === 'Available'" class="rowBtn" title="Marquer « Prévenu »" @click="notify(row)"><AppIcon name="check" :size="14" /></button>
        <button v-if="session.has('pos')" class="rowBtn" title="Préparer le panier" @click="prepare(row)"><AppIcon name="cart" :size="14" /></button>
        <button class="rowBtn del" title="Annuler" @click="cancel(row)"><AppIcon name="x" :size="14" /></button>
      </template>
    </template>
  </DataTable>

  <AppModal v-if="nc" title="Nouvelle commande client" icon="cart" size="lg" @close="nc = null">
    <div class="field"><label>Client enregistré *</label><ComboBox v-model="nc.custLabel" :options="custOpts" :free="false" placeholder="Nom ou téléphone..." @pick="(o) => nc.customer = o.row" /></div>
    <div class="field"><label>Ajouter un produit</label><ComboBox v-model="nc.prodLabel" :options="prodOpts" :free="false" placeholder="Rechercher..." @pick="addItem" /></div>
    <div v-for="(it, i) in nc.items" :key="it.productId" class="tRow"><span class="tl">{{ it.name }} · {{ m(it.price) }}</span><span class="rowFlex" style="gap:6px"><input v-model.number="it.qty" type="number" min="1" style="width:70px"><button class="rowBtn del" @click="nc.items.splice(i, 1)"><AppIcon name="trash" :size="13" /></button></span></div>
    <div class="tRow grand"><span class="tl">Total</span><span>{{ m(ncTotal) }}</span></div>
    <div class="field"><label>Note</label><input v-model="nc.notes" type="text"></div>
    <p class="fHint">L'acompte s'encaisse à la caisse (« Verser un acompte »), tout de suite ou plus tard. Ce n'est pas une vente : le chiffre d'affaires vient au retrait.</p>
    <template #footer><button class="btn primary" @click="saveNew"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api, java } from '../api.js';
import { money, num, fmtNum, fmtDate, CASH_MODE } from '../utils/format.js';
import { stockLabel } from '../utils/packaging.js';
import { printDepositReceipt } from '../utils/print.js';

const ST = { Pending: 'En attente', Available: 'Disponible : à prévenir', Notified: 'Prévenu', Collected: 'Retirée', Cancelled: 'Annulée' };
const session = useSession();
const pos = usePos();
const ui = useUi();
const router = useRouter();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const status = ref('open');
const nc = ref(null);
const customers = ref([]);
const cols = [
  { key: 'CustOrderID', label: 'N°' }, { key: 'DateTime', label: 'Date', format: fmtDate }, { key: 'CustomerName', label: 'Client' }, { key: 'Mobile', label: 'Téléphone' },
  { key: 'items', label: 'Produits' }, { key: 'Total', label: 'Total', num: true, format: m }, { key: 'Deposit', label: 'Acompte', num: true, format: m }, { key: 'Status', label: 'État' }
];
const custOpts = computed(() => customers.value.map((c) => ({ label: c.CustomerName + (c.Mobile ? ' | ' + c.Mobile : ''), row: c })));
const prodOpts = computed(() => pos.products.map((p) => ({ label: `${p.ProductName} (${stockLabel(p, p.CurrentStock)})`, row: p })));
const ncTotal = computed(() => (nc.value ? nc.value.items.reduce((a, i) => a + num(i.qty) * num(i.price), 0) : 0));
const wa = (o) => 'https://wa.me/' + String(o.Mobile).replace(/\D/g, '') + '?text=' + encodeURIComponent(`Bonjour ${o.CustomerName}, votre commande ${o.CustOrderID} est disponible à ${session.settings.BusinessName}.`);

async function load() { const r = await ui.run('Chargement...', () => api.get('/customer-orders' + (status.value ? '?status=' + status.value : ''))); if (r) rows.value = r.rows; }
async function openNew() {
  await ui.run('Chargement...', async () => { await pos.ensureCatalog(); customers.value = (await api.get('/modules/customers')).rows.filter((c) => c.Status === 'Active'); });
  nc.value = { custLabel: '', customer: null, prodLabel: '', items: [], notes: '' };
}
function addItem(o) {
  if (!nc.value.items.some((i) => i.productId === o.row.ProductID)) nc.value.items.push({ productId: o.row.ProductID, name: o.row.ProductName, qty: 1, price: num(o.row.SellingPrice) });
  nc.value.prodLabel = '';
}
async function saveNew() {
  if (!nc.value.customer) { ui.toast('Choisissez le client.', true); return; }
  if (!nc.value.items.length) { ui.toast('Ajoutez au moins un produit.', true); return; }
  const r = await ui.run('Enregistrement...', () => api.post('/customer-orders', { customerId: nc.value.customer.CustomerID, items: nc.value.items, notes: nc.value.notes }));
  if (r) { ui.toast('Commande ' + r.custOrderId + ' enregistrée.'); nc.value = null; load(); }
}
async function deposit(o) {
  const modes = session.listOpts('Payment Mode', [CASH_MODE, 'Wave', 'Orange Money']).filter((x) => x !== 'Autre');
  const f = await ui.form({ title: 'Acompte ' + o.CustOrderID, icon: 'wallet', okLabel: 'Encaisser', message: `Total ${m(o.Total)} · déjà versé ${m(o.Deposit)}. L'acompte entre dans votre caisse ouverte et reste au nom du client.`,
    fields: [{ key: 'amount', label: 'Montant', type: 'number', value: Math.max(0, Math.round((o.Total - o.Deposit) / 2)) }, { key: 'mode', label: 'Mode', type: 'select', options: modes, value: modes[0] }] });
  if (!f) return;
  const r = await ui.run('Encaissement...', () => api.post('/customers/' + encodeURIComponent(o.CustomerID) + '/deposit', { amount: num(f.amount), mode: f.mode, custOrderId: o.CustOrderID }));
  if (r) { printDepositReceipt(r.receipt, session.settings); load(); }
}
async function notify(o, auto) {
  await api.post('/customer-orders/' + encodeURIComponent(o.CustOrderID) + '/status', { status: 'Notified' }).catch(() => {});
  if (auto) ui.toast('Message WhatsApp envoyé à ' + o.CustomerName + ' (en arrière-plan).');
  load();
}
// envoi automatique « commande disponible » (WhatsApp Business de la pharmacie ou d'IGS) : sinon lien wa.me
const waAuto = ref(false);
java.get('/whatsapp/status').then((st) => { waAuto.value = !!(st && st.automatic && (st.alerts || {}).ORDER_READY !== false); }).catch(() => {});
async function prepare(o) {
  if (pos.cart.length && !(await ui.confirm('Panier en cours', 'Remplacer le panier actuel par cette commande ?', 'Remplacer'))) return;
  await pos.load();
  pos.loadCustomerOrder(o);
  router.push('/pos');
}
async function cancel(o) {
  const ch = await ui.ask({ title: 'Annuler ' + o.CustOrderID, icon: 'alert', message: num(o.Deposit) ? `Acompte versé : <b>${m(o.Deposit)}</b>. Le garder en avoir pour un prochain achat, ou le rendre tout de suite (il sort de votre caisse) ?` : 'Annuler cette commande ?',
    buttons: [{ label: 'Retour', value: null, cls: 'ghost' }, ...(num(o.Deposit) ? [{ label: 'Rendre l\'argent', value: 'refund', cls: 'secondary' }] : []), { label: num(o.Deposit) ? 'Garder en avoir' : 'Annuler la commande', value: 'keep', cls: 'danger' }] });
  if (!ch) return;
  const ok = await ui.run('Annulation...', async () => { await api.post('/customer-orders/' + encodeURIComponent(o.CustOrderID) + '/status', { status: 'Cancelled', refund: ch === 'refund' }); return true; });
  if (ok) load();
}
onMounted(load);
</script>
