<template>
  <PageHead title="Commandes en attente et ouvertes" sub="Reprendre, encaisser ou annuler les commandes enregistrées.">
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Commandes" sort="DateTime" empty-icon="hold">
    <template #cell-GrandTotal="{ value }"><b>{{ money(value, session.settings) }}</b></template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <template v-if="isOpen(row)">
        <button v-if="session.canWrite('pos')" class="rowBtn" title="Reprendre / encaisser" @click="resume(row.OrderID)"><AppIcon name="play" :size="14" /></button>
        <button v-if="row.TableNumber && session.canWrite('tables')" class="rowBtn" title="Transférer" @click="transferId = row.OrderID"><AppIcon name="transfer" :size="14" /></button>
        <button v-if="session.canWrite('orders')" class="rowBtn del" title="Annuler" @click="cancel(row.OrderID)"><AppIcon name="x" :size="14" /></button>
      </template>
      <span v-else>-</span>
    </template>
  </DataTable>
  <TransferModal v-if="transferId" :order-id="transferId" @close="transferId = ''" @done="transferId = ''; load()" />
</template>

<script setup>
import { ref, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import TransferModal from '../components/TransferModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtDate } from '../utils/format.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const router = useRouter();
const rows = ref(null);
const transferId = ref('');
const cols = [
  { key: 'OrderID', label: 'Commande' }, { key: 'DateTime', label: 'Date / heure', format: fmtDate }, { key: 'OrderType', label: 'Type' },
  { key: 'TableNumber', label: 'Comptoir' }, { key: 'CustomerName', label: 'Client' }, { key: 'ItemCount', label: 'Articles', num: true },
  { key: 'GrandTotal', label: 'Total', num: true }, { key: 'Status', label: 'Statut' }, { key: 'CreatedBy', label: 'Par' }
];
const isOpen = (o) => ['Held', 'Open'].includes(o.Status);

async function load() {
  const r = await ui.run('Chargement...', () => api.get('/modules/orders', { limit: 1000 }));
  if (r) { rows.value = r.rows; pos.heldOrders = r.rows.filter(isOpen); }
}
async function resume(id) {
  await ui.run('Chargement de la commande...', async () => {
    await pos.load();
    await pos.resume(id);
    router.push('/pos');
    ui.toast('Commande ' + id + ' chargée dans le panier.');
  });
}
async function cancel(id) {
  if (!(await ui.confirm('Annuler la commande', `Annuler la commande <b>${id}</b> ?`, 'Oui, annuler', true))) return;
  const reasons = session.listOpts('Void Reason', ['Client a renoncé']);
  const reason = await ui.prompt('Motif d\'annulation', 'Motif', reasons[0], { options: reasons });
  if (reason === null) return;
  const ok = await ui.run('Annulation...', () => api.post('/orders/' + encodeURIComponent(id) + '/cancel', { reason }));
  if (ok) { ui.toast('Commande annulée.'); pos.invalidate(); load(); }
}
onMounted(load);
</script>
