<template>
  <AppModal title="Commandes en attente et ouvertes" icon="hold" size="lg" @close="$emit('close')">
    <div v-if="!held.length" class="empty"><div class="eIc"><AppIcon name="hold" :size="32" /></div>Aucune commande en attente pour le moment.</div>
    <div v-else class="tScroll">
      <table class="dt">
        <thead><tr><th>Commande</th><th>Type</th><th>Comptoir</th><th>Client</th><th class="num">Articles</th><th class="num">Total</th><th>Statut</th><th>Actions</th></tr></thead>
        <tbody>
          <tr v-for="o in held" :key="o.OrderID">
            <td><b>{{ o.OrderNo || o.OrderID }}</b><small v-if="o.CreatedBy" style="display:block;color:var(--muted)">par {{ o.CreatedBy }}</small></td><td>{{ o.OrderType }}</td><td>{{ o.TableNumber || '-' }}</td><td>{{ o.CustomerName }}</td>
            <td class="num">{{ o.ItemCount }}</td><td class="num"><b>{{ money(o.GrandTotal, session.settings) }}</b></td><td><StatusPill :status="o.Status" /></td>
            <td><div class="rowBtns">
              <button class="btn primary sm" @click="resume(o.OrderID)"><AppIcon name="play" :size="13" />Reprendre</button>
              <button class="rowBtn del" title="Annuler la commande" @click="cancel(o.OrderID)"><AppIcon name="x" :size="14" /></button>
            </div></td>
          </tr>
        </tbody>
      </table>
    </div>
  </AppModal>
</template>

<script setup>
import { computed } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import StatusPill from '../StatusPill.vue';
import { usePos } from '../../stores/pos.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { money } from '../../utils/format.js';

const emit = defineEmits(['close']);
const pos = usePos();
const session = useSession();
const ui = useUi();
const held = computed(() => pos.heldOrders);
const no = (id) => (pos.heldOrders.find((o) => o.OrderID === id) || {}).OrderNo || id;

async function resume(id) {
  await ui.run('Chargement de la commande...', async () => { if (pos.cart.length) await pos.parkCart(); await pos.resume(id); ui.toast('Commande ' + no(id) + ' chargée dans le panier.'); emit('close'); });
}
async function cancel(id) {
  if (!(await ui.confirm('Annuler la commande', `Annuler la commande <b>${no(id)}</b> ?`, 'Oui, annuler', true))) return;
  const reasons = session.listOpts('Void Reason', ['Client a renoncé']);
  const reason = await ui.prompt('Motif d\'annulation', 'Motif', reasons[0], { options: reasons });
  if (reason === null) return;
  await ui.run('Annulation...', async () => {
    const r = await api.post('/orders/' + encodeURIComponent(id) + '/cancel', { reason });
    pos.heldOrders = r.heldOrders;
    if (pos.sourceOrderId === id) pos.resetCart();
    await pos.load(true);
    ui.toast('Commande annulée.');
  });
}
</script>
