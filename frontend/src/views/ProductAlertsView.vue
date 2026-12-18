<template>
  <PageHead title="Alertes produits" sub="Produits à zéro non commandés, produits dormants et produits à retourner au fournisseur. Le titulaire et l'équipe du stock sont prévenus ; une pastille « à retourner » reste sur le produit tant que le signalement n'est pas traité.">
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div v-if="sum" class="sumChips">
    <div class="sumChip">À zéro non commandés<b :style="{ color: sum.zeroNotOrdered ? 'var(--danger)' : '' }">{{ sum.zeroNotOrdered }}</b><small>épuisés depuis plus de 24 h</small></div>
    <div class="sumChip">Dormants<b>{{ sum.dormant }}</b><small>non vendus depuis {{ sum.dormantMonths }} mois · {{ m(sum.dormantValue) }}</small></div>
    <div class="sumChip">À retourner<b :style="{ color: sum.toReturn ? 'var(--warn-ink)' : '' }">{{ sum.toReturn }}</b><small>péremption &lt; {{ sum.returnExpiryMonths }} mois, dormant commandé</small></div>
  </div>

  <div class="tabs">
    <button :class="{ on: tab === 'zero' }" @click="go('zero')">À zéro non commandés<span v-if="sum && sum.zeroNotOrdered" class="pill bad" style="margin-left:6px">{{ sum.zeroNotOrdered }}</span></button>
    <button :class="{ on: tab === 'dormant' }" @click="go('dormant')">Dormants<span v-if="sum && sum.dormant" class="pill" style="margin-left:6px">{{ sum.dormant }}</span></button>
    <button :class="{ on: tab === 'returns' }" @click="go('returns')">À retourner<span v-if="sum && sum.toReturn" class="pill warn" style="margin-left:6px">{{ sum.toReturn }}</span></button>
  </div>

  <div v-if="!rows[tab]" class="skel" style="height:320px"></div>

  <template v-else-if="tab === 'zero'">
    <p class="fHint">Produits suivis en stock, épuisés depuis plus de 24 h et sur aucune commande en cours (BC envoyé ou reçu en partie). Un BC encore en brouillon est indiqué : envoyez-le. L'alerte part une fois par rupture (application et WhatsApp du titulaire, application pour l'équipe du stock et des achats).</p>
    <DataTable :rows="rows.zero" :columns="zeroCols" export-name="Produits à zéro non commandés" storage-key="alertsZero" sort="ZeroSince" compact empty-icon="check" empty-text="Aucun produit à zéro sans commande.">
      <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><br><small class="sub">{{ [row.ProductCode, row.Shelf && 'rayon ' + row.Shelf].filter(Boolean).join(' · ') }}</small></template>
      <template #cell-ZeroSince="{ row }">{{ fmtDate(row.ZeroSince) }}<br><small class="sub">{{ since(row.ZeroSince) }}</small></template>
      <template #cell-DraftOrder="{ value }"><span v-if="value" class="pill warn">BC {{ value }} en brouillon</span><span v-else class="sub">—</span></template>
    </DataTable>
    <div class="rowFlex" style="margin-top:10px"><router-link v-if="session.has('purchases')" class="btn primary sm" to="/procurement"><AppIcon name="truck" :size="13" />Préparer la commande (Approvisionnement)</router-link></div>
  </template>

  <template v-else-if="tab === 'dormant'">
    <p class="fHint">Produits en stock qui ne se sont pas vendus depuis {{ sum ? sum.dormantMonths : 6 }} mois (durée réglable dans Paramètres › Vente). Le titulaire est prévenu chaque matin des nouveaux dormants. Un dormant commandé (BC envoyé) ou reçu (BL) est signalé « à retourner ».</p>
    <DataTable :rows="rows.dormant" :columns="dormantCols" export-name="Produits dormants" storage-key="alertsDormant" sort="StockValue" compact empty-icon="check" empty-text="Aucun produit dormant.">
      <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><span v-if="row.ToReturn" class="pill bad" style="margin-left:5px">à retourner</span><br><small class="sub">{{ [row.ProductCode, row.Shelf && 'rayon ' + row.Shelf].filter(Boolean).join(' · ') }}</small></template>
      <template #cell-LastSale="{ row }"><span v-if="row.LastSale">{{ fmtDate(row.LastSale) }}<br><small class="sub">{{ since(row.LastSale) }}</small></span><span v-else class="sub">jamais vendu<br>en stock depuis le {{ fmtDate(row.FirstReceived) }}</span></template>
      <template #cell-StockValue="{ value }"><b>{{ m(value) }}</b></template>
    </DataTable>
  </template>

  <template v-else>
    <p class="fHint">Signalés à la validation d'un BL (lot qui périme avant {{ sum ? sum.returnExpiryMonths : 6 }} mois) ou à l'envoi d'un BC et à la réception d'un produit dormant. Retournez le produit au fournisseur (Approvisionnement › Retours) ou gardez-le, puis cliquez « Traité » : la pastille du produit est retirée.</p>
    <DataTable :rows="rows.returns" :columns="returnCols" export-name="Produits à retourner" storage-key="alertsReturns" sort="CreatedAt" compact empty-icon="check" empty-text="Aucun produit à retourner.">
      <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><br><small class="sub">{{ row.ProductCode }}</small></template>
      <template #cell-KindLabel="{ row }"><span class="pill" :class="row.Kind === 'RETURN_SHORT_EXPIRY' ? 'bad' : 'warn'">{{ row.KindLabel }}</span><br><small class="sub wrapTxt">{{ row.Detail }}</small></template>
      <template #cell-RefNumber="{ row }">{{ row.RefType === 'PURCHASE_ORDER' ? 'BC' : 'BL' }} {{ row.RefNumber }}<br><small class="sub">{{ row.Supplier }}</small></template>
      <template #cell-Lot="{ row }"><span v-if="row.Lot || row.Expiry">{{ row.Lot || '—' }}<br><small class="sub">{{ row.Expiry ? 'pér. ' + fmtDay(row.Expiry) : '' }}</small></span></template>
      <template #cell-CreatedAt="{ row }">{{ fmtDate(row.CreatedAt) }}<br><small class="sub">{{ row.CreatedBy }}</small></template>
      <template #actions="{ row }">
        <button v-if="canResolve" class="btn secondary sm" :aria-label="'Signalement traité : ' + row.ProductName" @click="resolve(row)"><AppIcon name="check" :size="13" />Traité</button>
      </template>
    </DataTable>
  </template>
</template>

<script setup>
// Alertes produits (module stock) : ruptures non commandées, dormants, produits à retourner (pastille sur le produit).
import { ref, reactive, computed, onMounted, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtDate } from '../utils/format.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const route = useRoute();
const router = useRouter();
const m = (v) => money(v, session.settings);
const TABS = ['zero', 'dormant', 'returns'];
const tab = ref(TABS.includes(String(route.query.tab)) ? String(route.query.tab) : 'zero');
const sum = ref(null);
const rows = reactive({ zero: null, dormant: null, returns: null });
const canResolve = computed(() => session.canWrite('inventory') || session.canWrite('purchases'));

const zeroCols = [
  { key: 'ProductName', label: 'Produit' }, { key: 'ZeroSince', label: 'À zéro depuis' },
  { key: 'LastSale', label: 'Dernière vente', format: fmtDate }, { key: 'Supplier', label: 'Dernier fournisseur' },
  { key: 'DraftOrder', label: 'Commande' }, { key: 'ProductCode', label: 'Code', hidden: true }, { key: 'Shelf', label: 'Rayon', hidden: true }
];
const dormantCols = [
  { key: 'ProductName', label: 'Produit' }, { key: 'StockLabel', label: 'En stock' }, { key: 'StockValue', label: 'Valeur (achat)', num: true },
  { key: 'LastSale', label: 'Dernière vente' }, { key: 'LastReceived', label: 'Dernière entrée', format: fmtDate },
  { key: 'ProductCode', label: 'Code', hidden: true }, { key: 'Shelf', label: 'Rayon', hidden: true }
];
const returnCols = [
  { key: 'ProductName', label: 'Produit' }, { key: 'KindLabel', label: 'Motif', wrap: true }, { key: 'RefNumber', label: 'Pièce' },
  { key: 'Lot', label: 'Lot' }, { key: 'Quantity', label: 'Qté', num: true }, { key: 'CreatedAt', label: 'Signalé le' },
  { key: 'Detail', label: 'Détail', hidden: true }, { key: 'Supplier', label: 'Fournisseur', hidden: true }
];
const URL = { zero: '/product-alerts/zero', dormant: '/product-alerts/dormant', returns: '/product-alerts/returns' };

const fmtDay = (d) => (d ? String(d).slice(0, 10).split('-').reverse().join('/') : '');
function since(s) {
  const t = Date.parse(s);
  if (!t) return '';
  const days = Math.floor((Date.now() - t) / 86400000);
  if (days < 1) return 'aujourd\'hui';
  if (days < 60) return 'il y a ' + days + ' j';
  return 'il y a ' + Math.round(days / 30) + ' mois';
}

async function loadTab(k) {
  try { rows[k] = (await api.get(URL[k])).rows; } catch (e) { ui.error(e); rows[k] = []; }
}
async function load() {
  rows[tab.value] = null;
  try { sum.value = await api.get('/product-alerts/summary'); } catch (e) { ui.error(e); }
  await loadTab(tab.value);
}
function go(k) {
  tab.value = k;
  router.replace({ query: { ...route.query, tab: k } });
  if (!rows[k]) loadTab(k);
}
watch(() => route.query.tab, (t) => { if (TABS.includes(String(t)) && t !== tab.value) go(String(t)); });

async function resolve(row) {
  const f = await ui.form({ title: 'Signalement traité - ' + row.ProductName, icon: 'check', okLabel: 'Traité',
    message: row.KindLabel + ' · ' + (row.RefType === 'PURCHASE_ORDER' ? 'BC ' : 'BL ') + row.RefNumber + '. La pastille « à retourner » est retirée du produit.',
    fields: [{ key: 'note', label: 'Suite donnée', value: 'Retourné au fournisseur', options: ['Retourné au fournisseur', 'Avoir obtenu du fournisseur', 'Gardé : vente prévue', 'Gardé : accord du titulaire', 'Signalement sans objet'] }] });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', () => api.post('/product-alerts/returns/' + encodeURIComponent(row.FlagID) + '/resolve', { note: f.note }));
  if (!ok) return;
  ui.toast('Signalement traité : ' + row.ProductName + '.');
  pos.invalidate();
  rows.dormant = null;
  await load();
}

onMounted(load);
</script>

<style scoped>
.tabs { display: flex; gap: 6px; margin: 12px 0 10px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
.wrapTxt { display: inline-block; max-width: 320px; white-space: normal; }
</style>
