<template>
  <PageHead title="Factures" :sub="session.permissions.seesRevenue === false ? 'Les ventes que vous avez préparées ou encaissées.' : 'Rechercher, réimprimer, annuler ou rembourser une facture.'">
    <div class="filters" style="margin:0;border:none;padding:0;background:none">
      <div class="field"><label>Du</label><input v-model="from" type="date"></div>
      <div class="field"><label>Au</label><input v-model="to" type="date"></div>
      <div class="field"><label>Statut</label>
        <select v-model="status"><option value="">Tous</option><option v-for="s in ['Completed', 'Void', 'Refunded', 'Partial Refund']" :key="s" :value="s">{{ statusLabel(s) }}</option></select></div>
      <button class="btn primary" style="align-self:flex-end" @click="load"><AppIcon name="filter" :size="14" />Filtrer</button>
    </div>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <div v-if="rows && selfCount && session.permissions.seesRevenue !== false" class="selfNote"><AppIcon name="alert" :size="15" />{{ selfCount }} vente(s) préparée(s) et encaissée(s) par la même personne sur la période. <button class="btn ghost sm" @click="onlySelf = !onlySelf">{{ onlySelf ? 'Tout afficher' : 'Les afficher' }}</button></div>
  <DataTable v-if="rows" :rows="shownRows" :columns="cols" export-name="Factures" empty-icon="bill">
    <template #cell-BillNo="{ value }"><b>{{ value }}</b></template>
    <template #cell-GrandTotal="{ value }"><b>{{ money(value, session.settings) }}</b></template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #cell-RxVerified="{ value }"><span v-if="value === 'YES'" class="tag-rx">Rx</span></template>
    <template #cell-SelfCashed="{ row }"><span v-if="row.SelfCashed === 'YES'" class="selfTag" title="Panier préparé et encaissé par la même personne (pharmacien qui encaisse aussi)">Préparée et encaissée par {{ row.Cashier }}</span><span v-else-if="row.PreparedBy && row.PreparedBy !== row.Cashier" style="font-size:12px;color:var(--muted)">{{ row.PreparedBy }}</span></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Voir / imprimer" @click="viewId = row.BillID"><AppIcon name="eye" :size="14" /></button>
      <template v-if="session.permissions.canVoidRefund">
        <button v-if="row.Status === 'Completed'" class="rowBtn" title="Annuler la facture" @click="voidBill(row)"><AppIcon name="x" :size="14" /></button>
        <button v-if="['Completed', 'Partial Refund'].includes(row.Status)" class="rowBtn del" title="Rembourser" @click="refund(row)"><AppIcon name="wallet" :size="14" /></button>
      </template>
    </template>
  </DataTable>
  <BillViewModal v-if="viewId" :bill-id="viewId" @close="viewId = ''" />
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import BillViewModal from '../components/BillViewModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtDate, statusLabel, todayStr, addDays, num } from '../utils/format.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const rows = ref(null);
const viewId = ref('');
const from = ref(addDays(todayStr(), -30));
const to = ref(todayStr());
const status = ref('');
const cols = [
  { key: 'BillNo', label: 'Facture' }, { key: 'DateTime', label: 'Date / heure', format: fmtDate }, { key: 'OrderType', label: 'Type' },
  { key: 'CustomerName', label: 'Client' }, { key: 'Cashier', label: 'Caissier' }, { key: 'GrandTotal', label: 'Total', num: true },
  { key: 'PaymentMode', label: 'Mode' }, { key: 'RxVerified', label: 'Ordonnance' }, { key: 'SelfCashed', label: 'Préparée par' }, { key: 'Status', label: 'Statut' }
];
const onlySelf = ref(false);
const selfCount = computed(() => (rows.value || []).filter((r) => r.SelfCashed === 'YES').length);
const shownRows = computed(() => (onlySelf.value ? rows.value.filter((r) => r.SelfCashed === 'YES') : rows.value));

async function load() {
  const r = await ui.run('Chargement...', () => api.get('/modules/bills', { fromDate: from.value, toDate: to.value, status: status.value, limit: 2000 }));
  if (r) rows.value = r.rows;
}
async function voidBill(b) {
  const reasons = session.listOpts('Void Reason', ['Erreur de saisie']);
  const f = await ui.form({
    title: 'Annuler la facture ' + b.BillNo, icon: 'alert', okLabel: 'Annuler la facture',
    message: 'Le stock sera remis à jour et la facture exclue des ventes.',
    fields: [{ key: 'reason', label: 'Motif *', value: reasons[0], options: reasons, required: true }]
  });
  if (!f) return;
  const ok = await ui.run('Annulation...', () => api.post('/bills/' + encodeURIComponent(b.BillID) + '/void', { reason: f.reason }));
  if (ok) { ui.toast('Facture annulée.'); pos.invalidate(); load(); }
}
async function refund(b) {
  const reasons = session.listOpts('Refund Reason', ['Produit retourné']);
  const remaining = (num(b.InsurerShare) > 0 ? num(b.PatientShare) : num(b.GrandTotal)) - num(b.RefundAmount);
  const f = await ui.form({
    title: 'Rembourser ' + b.BillNo, icon: 'wallet', okLabel: 'Rembourser',
    message: 'Reste remboursable : <b>' + money(remaining, session.settings) + '</b>',
    fields: [
      { key: 'amount', label: 'Montant (vide = totalité)', type: 'number', value: '' },
      { key: 'reason', label: 'Motif *', value: reasons[0], options: reasons, required: true },
      { key: 'restock', label: 'Remettre les articles en stock ?', type: 'select', value: 'Oui', options: ['Oui', 'Non'] },
      ...(b.CustomerID ? [{ key: 'by', label: 'Remboursé par', type: 'select', value: 'Argent rendu au client', options: ['Argent rendu au client', 'Gardé en avoir sur le compte du client'] }] : [])
    ]
  });
  if (!f) return;
  const ok = await ui.run('Remboursement...', () => api.post('/bills/' + encodeURIComponent(b.BillID) + '/refund', { amount: f.amount, reason: f.reason, restock: f.restock === 'Oui', keepAsCredit: f.by === 'Gardé en avoir sur le compte du client' }));
  if (ok) { ui.toast('Remboursement enregistré.'); pos.invalidate(); load(); }
}
onMounted(load);
</script>

<style scoped>
.selfTag { font-size: 11.5px; font-weight: 700; color: #8A4B00; background: #FDF0D5; border-radius: 99px; padding: 2px 8px; white-space: nowrap; }
.selfNote { display: flex; align-items: center; gap: 8px; padding: 9px 14px; margin-bottom: 10px; border-radius: 10px; background: #FDF0D5; color: #5A3E00; font-size: 13px; }
</style>
