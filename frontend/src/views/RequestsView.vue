<template>
  <PageHead title="Produits demandés" sub="Ruptures et produits absents notés à la caisse (« + Demandé ») : à commander, commandés, servis au client.">
    <button class="btn primary" @click="add"><AppIcon name="plus" :size="15" />Noter une demande</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div class="tabs">
    <button v-for="t in TABS" :key="t[0]" :class="{ on: status === t[0] }" @click="status = t[0]; load()">{{ t[1] }}<span v-if="t[0] === 'OPEN' && openCount" class="pill warn" style="margin-left:6px">{{ openCount }}</span></button>
  </div>

  <div v-if="!rows" class="skel" style="height:320px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Produits_demandes" empty-icon="check" row-key="id" :per="20"
             :empty-text="status === 'OPEN' ? 'Aucun produit à commander.' : 'Aucune demande.'">
    <template #cell-productName="{ row }"><b>{{ row.productName }}</b><span v-if="!row.productId" class="pill" style="margin-left:5px" title="Produit absent du catalogue">hors catalogue</span></template>
    <template #cell-stock="{ row }"><span v-if="row.stock === null" style="color:var(--muted)">-</span><b v-else :style="{ color: row.stock > 0 ? 'var(--price)' : 'var(--danger)' }">{{ row.stock }}</b></template>
    <template #cell-statusLabel="{ row }"><span class="pill" :class="{ warn: row.status === 'OPEN', ok: row.status === 'DONE', bad: row.status === 'DROPPED' }">{{ row.statusLabel }}</span></template>
    <template v-if="canEdit" #actions="{ row }">
      <button v-if="row.status === 'OPEN'" class="btn secondary sm" @click="setStatus(row, 'ORDERED')">Commandé</button>
      <button v-if="['OPEN', 'ORDERED'].includes(row.status)" class="btn primary sm" @click="setStatus(row, 'DONE')">Servi</button>
      <button v-if="['OPEN', 'ORDERED'].includes(row.status)" class="rowBtn del" title="Abandonner la demande" @click="setStatus(row, 'DROPPED')"><AppIcon name="x" :size="14" /></button>
      <button v-if="['DONE', 'DROPPED'].includes(row.status)" class="btn ghost sm" @click="setStatus(row, 'OPEN')">Réouvrir</button>
      <button v-if="row.phone" class="rowBtn" title="Prévenir le client par WhatsApp" @click="notify(row)"><AppIcon name="whatsapp" :size="14" /></button>
    </template>
  </DataTable>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import { java } from '../api.js';
import { useUi } from '../stores/ui.js';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';

const ui = useUi();
const session = useSession();
const pos = usePos();
const TABS = [['OPEN', 'À commander'], ['ORDERED', 'Commandés'], ['DONE', 'Servis'], ['DROPPED', 'Abandonnés'], ['ALL', 'Toutes']];
const LABEL = { OPEN: 'À commander', ORDERED: 'Commandé', DONE: 'Servi', DROPPED: 'Abandonné' };
const status = ref('OPEN');
const rows = ref(null);
const openCount = ref(0);
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const canEdit = computed(() => session.isAdmin || ['purchase:manage', 'stock:adjust'].some((k) => perms.value.includes(k)));
const at = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '');
const cols = [
  { key: 'day', label: 'Date', format: (v, r) => at(r.createdAt) }, { key: 'productName', label: 'Produit' }, { key: 'qty', label: 'Demandes', num: true },
  { key: 'stock', label: 'Stock actuel', num: true }, { key: 'customer', label: 'Client' }, { key: 'phone', label: 'Téléphone' },
  { key: 'note', label: 'Note' }, { key: 'userName', label: 'Noté par' }, { key: 'statusLabel', label: 'Suivi' }
];
async function load() {
  const r = await ui.run('Chargement...', () => java.get('/product-requests', { status: status.value }));
  if (!r) return;
  rows.value = r.map((x) => ({ ...x, day: String(x.createdAt || '').slice(0, 10), statusLabel: LABEL[x.status] || x.status }));
  if (status.value === 'OPEN') openCount.value = r.length;
  else java.get('/product-requests', { status: 'OPEN' }).then((o) => { openCount.value = o.length; }).catch(() => {});
}
async function add() {
  if (!pos.products.length) { try { await pos.ensureCatalog(); } catch (e) { /* liste libre */ } }
  const f = await ui.form({ title: 'Noter une demande', icon: 'plus', okLabel: 'Enregistrer',
    fields: [
      { key: 'product', label: 'Produit (nom du catalogue ou libre)', required: true, options: pos.products.slice(0, 3000).map((p) => p.ProductName) },
      { key: 'qty', label: 'Quantité', type: 'number', value: 1 },
      { key: 'customer', label: 'Client (facultatif)' }, { key: 'phone', label: 'Téléphone du client (facultatif)', type: 'tel' },
      { key: 'note', label: 'Note (facultatif)' }
    ] });
  if (!f || !String(f.product || '').trim()) return;
  const name = String(f.product).trim();
  const p = pos.products.find((x) => x.ProductName.toLowerCase() === name.toLowerCase());
  const r = await ui.run('Enregistrement...', () => java.post('/product-requests', { productId: p ? p.ProductID : null, productName: name, qty: Math.max(1, Number(f.qty) || 1), customer: f.customer || null, phone: f.phone || null, note: f.note || null }));
  if (r) { ui.toast('Demande enregistrée.'); load(); }
}
async function setStatus(row, st) {
  const r = await ui.run('Mise à jour...', () => java.put('/product-requests/' + row.id, { status: st }));
  if (r) { ui.toast(LABEL[st] + ' : ' + row.productName + '.'); load(); }
}
function notify(row) {
  const d = String(row.phone || '').replace(/\D/g, '');
  const to = d.length === 9 ? '221' + d : d;
  const s = session.settings || {};
  const text = 'Bonjour' + (row.customer ? ' ' + row.customer : '') + ', le produit « ' + row.productName + ' » que vous avez demandé est disponible à la ' + (s.BusinessName || 'pharmacie') + '.';
  window.open('https://wa.me/' + to + '?text=' + encodeURIComponent(text), '_blank', 'noopener');
}
onMounted(load);
</script>

<style scoped>
.tabs { display: flex; gap: 6px; margin-bottom: 14px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
