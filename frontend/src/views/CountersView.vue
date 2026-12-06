<template>
  <PageHead title="Comptoirs" sub="Vue en direct des comptoirs : touchez un comptoir pour agir.">
    <button v-if="session.canWrite('tables')" class="btn primary" @click="edit = {}"><AppIcon name="plus" :size="15" />Ajouter un comptoir</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <div v-else-if="!rows.length" class="empty">Aucun comptoir. Ajoutez votre premier comptoir.</div>
  <template v-else>
  <template v-for="(list, area) in areas" :key="area">
    <div class="navSec" style="color:var(--muted);padding-left:2px">{{ area }}</div>
    <div class="tblGrid mb14">
      <div v-for="t in list" :key="t.TableID" class="tblCard" :class="cls(t)">
        <div class="tn">{{ t.TableNumber }}</div>
        <div class="ta">{{ t.Area }}</div>
        <StatusPill :status="t.Status" />
        <div v-if="t.OpenOrder" style="margin-top:8px;font-size:12px"><b>{{ money(t.OpenOrder.GrandTotal, session.settings) }}</b> | {{ t.OpenOrder.ItemCount }} article(s)<br><span style="color:var(--muted)">{{ t.OpenOrder.CustomerName }}</span></div>
        <div class="tblActs">
          <button v-if="t.OpenOrder && session.canWrite('pos')" class="btn primary sm" @click="bill(t.OpenOrder.OrderID)"><AppIcon name="bill" :size="13" />Encaisser</button>
          <button v-if="!t.OpenOrder && t.Status !== 'Occupied' && session.canWrite('pos')" class="btn primary sm" @click="newOrder(t)"><AppIcon name="plus" :size="13" />Vente</button>
          <template v-if="session.canWrite('tables')">
            <button v-if="t.Status === 'Available'" class="btn secondary sm" @click="setStatus(t, 'On Hold')">Réserver</button>
            <button v-if="t.Status === 'On Hold' || (t.Status === 'Occupied' && !t.OpenOrder)" class="btn secondary sm" @click="setStatus(t, 'Available')">Libérer</button>
            <button v-if="t.OpenOrder" class="btn secondary sm" title="Transférer" @click="transferId = t.OpenOrder.OrderID"><AppIcon name="transfer" :size="13" /></button>
            <button class="rowBtn" title="Modifier" @click="edit = { ...t }"><AppIcon name="edit" :size="13" /></button>
          </template>
        </div>
      </div>
    </div>
  </template>
  </template>

  <AppModal v-if="edit" :title="(edit.TableID ? 'Modifier' : 'Nouveau') + ' comptoir'" icon="table" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Numéro du comptoir *</label><input v-model="edit.TableNumber" type="text" placeholder="C1 / RX1 / PK1"></div>
      <div class="field"><label>Zone</label><ComboBox v-model="edit.Area" :options="session.listOpts('Table Area')" /></div>
      <div class="field"><label>Capacité</label><input v-model.number="edit.Capacity" type="number" min="1"></div>
      <div class="field"><label>Statut</label><select v-model="edit.Status"><option v-for="s in ['Available', 'Occupied', 'Billing', 'On Hold']" :key="s" :value="s">{{ statusLabel(s) }}</option></select></div>
      <div class="field full"><label>Notes</label><input v-model="edit.Notes" type="text"></div>
    </div>
    <template #footer>
      <button v-if="edit.TableID && session.isAdmin" class="btn danger" style="margin-right:auto" @click="remove"><AppIcon name="trash" :size="14" />Supprimer</button>
      <button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button>
    </template>
  </AppModal>
  <TransferModal v-if="transferId" :order-id="transferId" @close="transferId = ''" @done="transferId = ''; load()" />
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import StatusPill from '../components/StatusPill.vue';
import TransferModal from '../components/TransferModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, statusLabel, COUNTER_ORDER_TYPE } from '../utils/format.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const router = useRouter();
const rows = ref(null);
const edit = ref(null);
const transferId = ref('');

const areas = computed(() => {
  const out = {};
  (rows.value || []).forEach((t) => { const a = t.Area || 'Général'; (out[a] = out[a] || []).push(t); });
  return out;
});
const cls = (t) => ({ Occupied: 'occ', 'On Hold': 'res', Billing: 'bill' }[t.Status] || 'avail');

async function load() { const r = await ui.run('Chargement...', () => api.get('/tables/board')); if (r) rows.value = r.rows; }
async function bill(orderId) {
  await ui.run('Chargement de la commande...', async () => { await pos.load(); await pos.resume(orderId); router.push('/pos'); });
}
async function newOrder(t) {
  await ui.run('Ouverture de la caisse...', async () => {
    await pos.load();
    pos.resetCart();
    pos.orderType = COUNTER_ORDER_TYPE;
    pos.tableNumber = t.TableNumber;
    router.push('/pos');
  });
}
async function setStatus(t, status) {
  const ok = await ui.run('Mise à jour...', () => api.post('/tables/' + encodeURIComponent(t.TableID) + '/status', { status }));
  if (ok) { pos.invalidate(); load(); }
}
async function save() {
  if (!String(edit.value.TableNumber || '').trim()) { ui.toast('Le numéro du comptoir est obligatoire.', true); return; }
  const ok = await ui.run('Enregistrement...', () => api.post('/modules/tables', { Status: 'Available', Capacity: 1, ...edit.value, OpenOrder: undefined }));
  if (ok) { ui.toast('Comptoir enregistré.'); edit.value = null; pos.invalidate(); load(); }
}
async function remove() {
  if (!(await ui.confirm('Supprimer le comptoir', `Supprimer définitivement <b>${edit.value.TableNumber}</b> ?`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => api.del('/modules/tables/' + encodeURIComponent(edit.value.TableID)));
  if (ok) { edit.value = null; pos.invalidate(); load(); }
}
onMounted(load);
</script>
