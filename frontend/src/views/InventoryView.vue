<template>
  <PageHead title="Gestion des stocks" sub="Quantités par lot (FEFO), stock au rayon et en réserve, transferts, écarts constatés, mouvements, audit d'un produit et ventes hors stock.">
    <button v-if="session.canWrite('inventory')" class="btn primary" @click="openAdjust()"><AppIcon name="updown" :size="15" />Mouvement de stock</button>
    <button class="btn secondary" @click="zonesOpen = true"><AppIcon name="layers" :size="15" />Rayons</button>
    <button class="btn secondary" @click="load(true)"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <!-- bandeaux : écarts signalés par la caisse, réassort du rayon -->
  <div v-if="sum && sum.openGaps" class="annBar danger" style="margin-bottom:10px"><AppIcon name="alert" :size="15" /><span><b>{{ sum.openGaps }} écart(s) de stock</b> signalé(s) par la caisse après comptage{{ sum.openGapValue ? ' · ' + m(sum.openGapValue) : '' }}.</span><button class="btn primary sm" @click="tab = 'gaps'">Voir les écarts</button></div>
  <div v-if="sum && sum.toRestock" class="annBar warning" style="margin-bottom:10px"><AppIcon name="box" :size="15" /><span><b>{{ sum.toRestock }} produit(s) à réassortir au rayon</b> : le rayon est sous son minimum et la réserve en a.</span><button class="btn primary sm" @click="tab = 'shelf'; quick.reassort = false">Liste de réassort</button></div>

  <div class="tabs">
    <button :class="{ on: tab === 'stock' }" @click="tab = 'stock'">Tous les produits</button>
    <button :class="{ on: tab === 'shelf' }" @click="tab = 'shelf'">Stock rayon</button>
    <button :class="{ on: tab === 'reserve' }" @click="tab = 'reserve'">Stock réserve<span v-if="sum && sum.productsInReserve" class="pill" style="margin-left:6px">{{ sum.productsInReserve }}</span></button>
    <button :class="{ on: tab === 'transfers' }" @click="tab = 'transfers'">Historique des transferts</button>
    <button :class="{ on: tab === 'gaps' }" @click="tab = 'gaps'">Écarts de stock<span v-if="sum && sum.openGaps" class="pill bad" style="margin-left:6px">{{ sum.openGaps }}</span></button>
    <button :class="{ on: tab === 'moves' }" @click="tab = 'moves'; loadMoves()">Mouvements</button>
    <button :class="{ on: tab === 'paudit' }" @click="tab = 'paudit'">Audit d'un produit</button>
    <button :class="{ on: tab === 'oos' }" @click="tab = 'oos'; loadOos()">Ventes hors stock<span v-if="oos && oos.length" class="pill warn" style="margin-left:6px">{{ oos.length }}</span></button>
  </div>

  <template v-if="tab === 'stock'">
    <div class="sumChips">
      <div v-for="(n, k) in counts" :key="k" class="sumChip" style="cursor:pointer" @click="fStatus = fStatus === k ? '' : k">{{ k }}<b :style="{ color: k === 'Rupture' ? 'var(--danger)' : k === 'Stock bas' ? 'var(--warnc)' : 'var(--ink)' }">{{ n }}</b></div>
    </div>
    <div class="rowFlex" style="margin-bottom:10px;gap:8px;flex-wrap:wrap">
      <select v-model="fStatus" style="width:auto"><option value="">Tous les statuts</option><option v-for="k in Object.keys(counts)" :key="k">{{ k }}</option></select>
      <select v-model="fZone" style="width:auto"><option value="">Tous les rayons</option><option v-for="z in zoneNames" :key="z">{{ z }}</option></select>
      <select v-model="fExp" style="width:auto"><option value="">Toute péremption</option><option value="exp">Périmés</option><option value="30">Sous 1 mois</option><option value="90">Sous 3 mois</option><option value="gt90">Plus de 3 mois</option><option value="none">Sans date</option></select>
      <select v-model="fCat" style="width:auto"><option value="">Toutes les catégories</option><option v-for="c in catNames" :key="c">{{ c }}</option></select>
    </div>
    <!-- filtres rapides (cumulables) -->
    <div class="qChips">
      <button v-for="q in QUICK" :key="q.k" type="button" class="qChip" :class="{ on: quick[q.k] }" :title="q.t || q.l" @click="quick[q.k] = !quick[q.k]">{{ q.l }} <small>{{ quickCount[q.k] }}</small></button>
      <button v-if="Object.values(quick).some(Boolean) || fStatus || fZone || fExp || fCat" type="button" class="qReset" @click="resetQuick">⊗ Réinitialiser</button>
    </div>
    <DataTable :rows="stockRows" :columns="stockCols" export-name="Stock" empty-icon="box" row-key="ProductID">
      <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><span v-if="row.DrugList" class="pill bad" style="margin-left:5px">Liste {{ row.DrugList }}</span></template>
      <template #cell-CurrentStock="{ row }"><span class="pill" :class="num(row.CurrentStock) <= num(row.ReorderLevel) ? 'bad' : 'ok'" :title="qtyTxt(row, row.CurrentStock)">{{ qtyTxt(row, row.CurrentStock) }}</span><div v-if="packLevels(row).length" class="subTxt">boîte de {{ packLevels(row).map((l) => l.per + ' ' + l.name).join(' de ') }}</div></template>
      <template #cell-ShelfStock="{ row }"><b :style="{ color: restockOf(row) ? 'var(--warn-ink)' : num(row.ShelfStock) <= 0 ? 'var(--danger)' : '' }">{{ fmtNum(Math.round(num(row.ShelfStock) * 100) / 100) }}</b><small v-if="restockOf(row)" class="subTxt" style="color:var(--warn-ink)">à réassortir</small></template>
      <template #cell-Reserve="{ row }"><b>{{ num(row.Reserve) }}</b><small v-if="row.ReserveLocation" class="subTxt">{{ row.ReserveLocation }}</small>
        <button v-if="canMoveReserve" class="btn ghost sm" style="padding:2px 6px;margin-left:4px" title="Transférer entre rayon et réserve" @click="reserveFor = row">⇄</button></template>
      <template #cell-PurchasePrice="{ value }">{{ num(value) > 0 ? m(value) : '-' }}</template>
      <template #cell-SellingPrice="{ value }"><b style="color:var(--price)">{{ m(value) }}</b></template>
      <template #cell-Status="{ value }"><span class="pill" :class="value === 'Normal' ? 'ok' : value === 'Surstock' ? '' : value === 'Jamais reçu' ? '' : 'bad'">{{ value }}</span></template>
      <template #cell-Lots="{ row }"><div v-for="(l, i) in row.Lots || []" :key="l.LotNo + l.ExpiryDate" class="lotLine"><b v-if="i === 0" title="Sort en premier">▶</b> <span :style="{ color: expColor(l.ExpiryDate) }">{{ l.ExpiryDate ? fmtDate(l.ExpiryDate) : 'sans date' }}</span> · reste <b>{{ qtyTxt(row, l.Qty) }}</b></div><span v-if="!(row.Lots || []).length" style="color:var(--muted)">-</span></template>
      <template #cell-ExpiryDate="{ row }"><span :style="{ color: expColor(row.ExpiryDate) }">{{ row.ExpiryDate ? fmtDate(row.ExpiryDate) : '-' }}</span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Lots et mouvements" @click="openLots(row)"><AppIcon name="layers" :size="14" /></button>
        <button v-if="session.canWrite('inventory')" class="rowBtn" title="Mouvement" @click="openAdjust(row)"><AppIcon name="updown" :size="14" /></button>
      </template>
    </DataTable>
  </template>

  <ShelfReserveTab v-if="tab === 'shelf'" where="shelf" @changed="loadSummary" />
  <ShelfReserveTab v-if="tab === 'reserve'" where="reserve" @changed="loadSummary" />
  <TransfersTab v-if="tab === 'transfers'" />
  <StockGapsTab v-if="tab === 'gaps'" @changed="loadSummary(); load(true)" />
  <ProductAuditTab v-if="tab === 'paudit'" />

  <template v-if="tab === 'moves'">
    <div v-if="!rows" class="skel" style="height:380px"></div>
    <DataTable v-else :rows="rows" :columns="cols" export-name="Mouvements_stock" empty-icon="layers">
      <template #cell-ProductName="{ value }"><b>{{ value }}</b></template>
      <template #cell-TxnType="{ value }"><span class="pill" :class="value === 'Sale' ? 'bad' : ['Purchase', 'Opening', 'Refund Restock', 'Void Restock', 'Entry'].includes(value) ? 'ok' : 'warn'">{{ statusLabel(value) }}</span></template>
      <template #cell-Balance="{ row }"><b>{{ fmtNum(row.Balance) }}</b> {{ row.Unit }}</template>
    </DataTable>
  </template>

  <template v-if="tab === 'oos'">
    <p class="fHint">Produits vendus au-delà du stock du logiciel (« Vendre quand même » à la caisse), sur 90 jours. Le stock de l'article est passé en négatif : la saisie du BL de la livraison le régularise automatiquement (« Reste à régulariser » revient à 0). Sinon, corrigez par un mouvement ou un inventaire.</p>
    <DataTable :rows="oos || []" :columns="oosCols" export-name="Ventes_hors_stock" empty-icon="check" />
  </template>

  <!-- Mouvement : entrée, sortie, casse, péremption, correction, avec un motif -->
  <AppModal v-if="adj" title="Mouvement de stock" icon="updown" @close="adj = null">
    <div class="field"><label>Produit *</label><ComboBox v-model="adj.label" :options="tracked" :free="false" placeholder="Rechercher un produit..." @pick="pickAdj" /></div>
    <div class="fGrid">
      <div class="field"><label>Type *</label><select v-model="adj.type"><option v-for="(l, k) in TYPES" :key="k" :value="k">{{ l }}</option></select></div>
      <div class="field"><label>Quantité *</label><input v-model.number="adj.qty" type="number" step="any" :placeholder="adj.type === 'Adjustment' ? '+ ajouter / - retirer' : 'quantité'"></div>
      <div class="field"><label>Lot</label><select v-model="adj.lotId"><option value="">{{ adj.type === 'Entry' ? 'Nouveau lot / le plus récent' : 'Automatique (FEFO)' }}</option><option v-for="l in adj.lots" :key="l.LotID" :value="l.LotID">{{ l.LotNo }} · {{ l.ExpiryDate || 'sans date' }} · {{ fmtNum(l.Qty) }}</option></select></div>
      <template v-if="adj.type === 'Entry' && !adj.lotId">
        <div class="field"><label>N° de lot</label><input v-model="adj.lotNo" type="text"></div>
        <div class="field"><label>Péremption</label><input v-model="adj.expiryDate" type="date"></div>
      </template>
      <div class="field"><label>Motif *</label><ComboBox v-model="adj.reason" :options="session.listOpts('Stock Adjustment Reason')" /></div>
    </div>
    <div class="field"><label>Notes</label><input v-model="adj.notes" type="text"></div>
    <p v-if="adj.product" class="fHint">Stock actuel : <b>{{ fmtNum(adj.product.CurrentStock) }} {{ adj.product.Unit }}</b></p>
    <template #footer><button class="btn primary" @click="saveAdjust"><AppIcon name="check" :size="15" />Appliquer</button></template>
  </AppModal>

  <!-- Lots d'un produit : péremption, blocage (rappel de lot), clients à prévenir -->
  <AppModal v-if="lots" :title="lots.product.ProductName" icon="layers" size="lg" @close="lots = null">
    <div class="sumChips">
      <div class="sumChip">Stock<b>{{ qtyTxt(lots.product, lots.product.CurrentStock) }}</b></div>
      <div class="sumChip">Rayon<b>{{ lots.product.RackLocation || '-' }}</b></div>
      <div class="sumChip">Seuils<b>{{ fmtNum(lots.product.ReorderLevel) }} / {{ lots.product.MaxStock ? fmtNum(lots.product.MaxStock) : '-' }}</b></div>
      <div v-if="packLevels(lots.product).length" class="sumChip">Conditionnement<b>boîte de {{ packLevels(lots.product).map((l) => l.per + ' ' + l.name).join(' de ') }}</b></div>
    </div>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Lot</th><th>Péremption</th><th class="num">Quantité</th><th class="num">Coût</th><th>Reçu</th><th>État</th><th></th></tr></thead>
      <tbody><tr v-for="l in lots.lots" :key="l.LotID" :style="num(l.Qty) <= 0 ? 'opacity:.5' : ''">
        <td><b>{{ l.LotNo }}</b><br><small style="color:var(--muted)">{{ l.Source }}</small></td><td :style="{ color: expColor(l.ExpiryDate) }">{{ l.ExpiryDate ? fmtDate(l.ExpiryDate) : '-' }}</td>
        <td class="num">{{ qtyTxt(lots.product, l.Qty) }}</td><td class="num">{{ m(l.UnitCost) }}</td><td>{{ fmtDate(l.ReceivedAt) }}</td>
        <td><span v-if="l.Blocked === 'YES'" class="pill bad" :title="l.BlockReason">Bloqué</span><span v-else-if="l.Expired === 'YES'" class="pill bad">Périmé</span><span v-else class="pill ok">Vendable</span></td>
        <td style="white-space:nowrap"><button v-if="session.canWrite('inventory')" class="btn ghost sm" @click="toggleBlock(l)">{{ l.Blocked === 'YES' ? 'Débloquer' : 'Bloquer (rappel)' }}</button>
          <button class="rowBtn" title="Clients qui ont acheté ce lot" @click="recall(l)"><AppIcon name="users" :size="14" /></button></td></tr></tbody>
    </table></div>
    <div v-if="recallRows" class="card" style="margin-top:12px;border-color:var(--warnc)"><div class="cardBody">
      <b>Clients à prévenir (lot {{ recallLot }}) : {{ recallRows.length }}</b>
      <div v-for="c in recallRows" :key="c.BillNo" class="tRow"><span class="tl">{{ c.CustomerName }} {{ c.Mobile }}</span><span>{{ c.BillNo }} · {{ fmtDate(c.DateTime) }} · x{{ fmtNum(c.Qty) }}</span></div>
    </div></div>
    <h4 style="margin:14px 0 6px">Derniers mouvements</h4>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Date</th><th>Type</th><th>Lot</th><th class="num">Entrée</th><th class="num">Sortie</th><th>Réf.</th><th>Par</th></tr></thead>
      <tbody><tr v-for="mv in lots.movements" :key="mv.LedgerID"><td>{{ fmtDate(mv.DateTime) }}</td><td>{{ statusLabel(mv.TxnType) }}</td><td>{{ mv.LotNo }}</td><td class="num">{{ num(mv.QtyIn) ? fmtNum(mv.QtyIn) : '' }}</td><td class="num">{{ num(mv.QtyOut) ? fmtNum(mv.QtyOut) : '' }}</td><td>{{ mv.Reference }}</td><td>{{ mv.Username }}</td></tr></tbody>
    </table></div>
  </AppModal>

  <ZonesModal v-if="zonesOpen" @close="zonesOpen = false; load(true)" />
  <ReserveModal v-if="reserveFor" :product="reserveFor" @close="reserveFor = null" @changed="onReserveChanged" />
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import ZonesModal from '../components/ZonesModal.vue';
import ReserveModal from '../components/pos/ReserveModal.vue';
import ShelfReserveTab from '../components/stock/ShelfReserveTab.vue';
import TransfersTab from '../components/stock/TransfersTab.vue';
import StockGapsTab from '../components/stock/StockGapsTab.vue';
import ProductAuditTab from '../components/stock/ProductAuditTab.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api, java } from '../api.js';
import { num, fmtNum, fmtDate, statusLabel, money, daysUntil, yes } from '../utils/format.js';
import { packLevels, describeStock } from '../utils/packaging.js';
/** Quantité en boîtes, ou « 5 boîtes + 2 plaquettes » pour un produit vendu au détail. */
const qtyTxt = (p, v) => (packLevels(p).length ? describeStock(p, v) : fmtNum(v));

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const TYPES = { Entry: 'Entrée', Exit: 'Sortie', Breakage: 'Casse', Expiry: 'Péremption', Adjustment: 'Correction (+/-)' };
const tab = ref('stock');
const rows = ref(null);
const oos = ref(null);
const adj = ref(null);
const lots = ref(null);
const recallRows = ref(null);
const recallLot = ref('');
const zonesOpen = ref(false);
const fStatus = ref('');
const fZone = ref('');
const fExp = ref('');
const fCat = ref('');
const sum = ref(null);
const reserveFor = ref(null);
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const canMoveReserve = computed(() => session.isAdmin || ['stock:adjust', 'stock:decondition', 'inventory:count'].some((k) => perms.value.includes(k)));
const restockOf = (p) => num(p.Reserve) > 0 && num(p.ShelfStock) <= num(p.ShelfMin);
const expDays = (p) => (p.Lots || []).map((l) => daysUntil(l.ExpiryDate)).filter((d) => d !== null);
const QUICK = [
  { k: 'reassort', l: 'À réassortir', t: 'Rayon sous son minimum et réserve disponible', f: restockOf },
  { k: 'inRes', l: 'Avec stock en réserve', f: (p) => num(p.Reserve) > 0 },
  { k: 'noRes', l: 'Rien en réserve', f: (p) => !(num(p.Reserve) > 0) },
  { k: 'alert', l: 'Alerte de stock', f: (p) => num(p.CurrentStock) <= num(p.ReorderLevel) },
  { k: 'zero', l: 'Stock zéro ou négatif', f: (p) => num(p.CurrentStock) <= 0 },
  { k: 'inStock', l: 'En stock', f: (p) => num(p.CurrentStock) > 0 },
  { k: 'exp1', l: 'Périment sous 1 mois', f: (p) => expDays(p).some((d) => d >= 0 && d <= 30) },
  { k: 'noCess', l: 'Sans prix de cession', f: (p) => !(num(p.PurchasePrice) > 0) },
  { k: 'noGeo', l: 'Sans rayon (code géo)', f: (p) => !String(p.RackLocation || '').trim() },
  { k: 'ctrl', l: 'Médicaments contrôlés', f: (p) => !!p.DrugList },
  { k: 'decond', l: 'Avec déconditionnement', f: (p) => packLevels(p).length > 0 },
  { k: 'rx', l: 'Sur ordonnance', f: (p) => yes(p.PrescriptionRequired) }
];
const quick = reactive(Object.fromEntries(QUICK.map((q) => [q.k, false])));
function resetQuick() { Object.keys(quick).forEach((k) => { quick[k] = false; }); fStatus.value = ''; fZone.value = ''; fExp.value = ''; fCat.value = ''; }
const catNames = computed(() => [...new Set(pos.products.map((p) => p.Category).filter(Boolean))].sort());
const cols = [
  { key: 'LedgerID', label: 'N°' }, { key: 'DateTime', label: 'Date / heure', format: fmtDate }, { key: 'ProductName', label: 'Produit' },
  { key: 'LotNo', label: 'Lot' }, { key: 'TxnType', label: 'Type' }, { key: 'QtyIn', label: 'Entrée', num: true },
  { key: 'QtyOut', label: 'Sortie', num: true }, { key: 'Balance', label: 'Solde', num: true }, { key: 'Reference', label: 'Réf.' }, { key: 'Username', label: 'Par' }
];
const oosCols = [{ key: 'DateTime', label: 'Date', format: fmtDate }, { key: 'BillNo', label: 'Vente' }, { key: 'ProductName', label: 'Produit' }, { key: 'Qty', label: 'Qté', num: true }, { key: 'CurrentStock', label: 'Stock actuel', num: true }, { key: 'ToSettle', label: 'Reste à régulariser', num: true }, { key: 'Cashier', label: 'Caisse' }];
const stockCols = [
  { key: 'ProductCode', label: 'Code' }, { key: 'ProductName', label: 'Médicament' }, { key: 'Category', label: 'Catégorie' },
  { key: 'PurchasePrice', label: 'Prix de cession', num: true }, { key: 'SellingPrice', label: 'Prix', num: true },
  { key: 'CurrentStock', label: 'En stock', num: true }, { key: 'ShelfStock', label: 'Au rayon', num: true }, { key: 'Reserve', label: 'En réserve', num: true },
  { key: 'Lots', label: 'Lots FEFO (reste)', format: (v) => (v || []).map((l) => `${l.ExpiryDate || 'sans date'} : ${l.Qty}`).join(' | ') }, { key: 'ExpiryDate', label: 'Péremption' },
  { key: 'RackLocation', label: 'Rayon' }, { key: 'ReorderLevel', label: 'Min', num: true }, { key: 'MaxStock', label: 'Max', num: true }, { key: 'Status', label: 'Statut' }
];
const statusOf = (p) => {
  const st = num(p.CurrentStock);
  if (st <= 0 && !p.BatchNo) return 'Jamais reçu';
  if (st <= 0) return 'Rupture';
  if (st <= num(p.ReorderLevel)) return 'Stock bas';
  if (num(p.MaxStock) > 0 && st > num(p.MaxStock)) return 'Surstock';
  return 'Normal';
};
// articles reçus d'abord (rupture, stock bas, normal…), les « jamais reçus » du catalogue de base ensuite
const tracked0 = computed(() => pos.products.filter((p) => p.StockTracking === 'YES').map((p) => ({ ...p, ShelfStock: p.ShelfStock ?? p.CurrentStock, Reserve: num(p.Reserve), Status: statusOf(p) }))
  .sort((a, b) => (a.Status === 'Jamais reçu') - (b.Status === 'Jamais reçu')));
const counts = computed(() => { const c = { Normal: 0, 'Stock bas': 0, Rupture: 0, Surstock: 0, 'Jamais reçu': 0 }; tracked0.value.forEach((p) => { c[p.Status]++; }); return c; });
const zoneNames = computed(() => [...new Set(pos.products.map((p) => p.RackLocation).filter(Boolean))].sort());
function expOk(p) {
  if (!fExp.value) return true;
  const d = daysUntil(p.ExpiryDate);
  if (fExp.value === 'none') return d === null;
  if (d === null) return false;
  if (fExp.value === 'exp') return d < 0;
  if (fExp.value === 'gt90') return d > 90;
  return d >= 0 && d <= Number(fExp.value);
}
const activeQuick = computed(() => QUICK.filter((q) => quick[q.k]));
const quickCount = computed(() => Object.fromEntries(QUICK.map((q) => [q.k, tracked0.value.filter(q.f).length])));
const stockRows = computed(() => tracked0.value.filter((p) => (!fStatus.value || p.Status === fStatus.value) && (!fZone.value || p.RackLocation === fZone.value)
  && (!fCat.value || p.Category === fCat.value) && expOk(p) && activeQuick.value.every((q) => q.f(p))));
const tracked = computed(() => pos.products.filter((p) => p.StockTracking === 'YES').map((p) => ({ label: `${p.ProductName} (${fmtNum(p.CurrentStock)} ${p.Unit || ''})`, row: p })));
const expColor = (d) => { const n = daysUntil(d); return n === null ? '' : n < 0 ? 'var(--danger)' : n <= 90 ? 'var(--warnc)' : ''; };

async function load(force = false) { await ui.run('Chargement...', () => pos.ensureCatalog(force)); if (tab.value === 'moves') loadMoves(); loadSummary(); }
async function loadSummary() { try { sum.value = await java.get('/stock/shelf-reserve/summary'); } catch (e) { sum.value = null; } }
function onReserveChanged(p) { const o = pos.product(p.ProductID); if (o) Object.assign(o, { Reserve: p.Reserve, ShelfStock: p.ShelfStock, ReserveLocation: p.ReserveLocation, ShelfMin: p.ShelfMin }); loadSummary(); }
async function loadMoves() { const r = await ui.run('Chargement...', () => api.get('/modules/stockledger?limit=1500')); if (r) rows.value = r.rows; }
async function loadOos() { const r = await ui.run('Chargement...', () => api.get('/stock/out-of-stock-sales')); if (r) oos.value = r.rows; }

async function pickAdj(o) {
  adj.value.product = o.row;
  try { adj.value.lots = (await api.get('/products/' + encodeURIComponent(o.row.ProductID) + '/lots')).lots.filter((l) => num(l.Qty) > 0 || adj.value.type === 'Entry'); } catch (e) { adj.value.lots = []; }
}
function openAdjust(p) {
  adj.value = { label: p ? p.ProductName : '', product: null, type: 'Adjustment', qty: '', reason: '', notes: '', lotId: '', lotNo: '', expiryDate: '', lots: [] };
  if (p) pickAdj({ row: p });
}
async function saveAdjust() {
  const a = adj.value;
  if (!a.product) { ui.toast('Choisissez un produit dans la liste.', true); return; }
  if (!num(a.qty)) { ui.toast('Saisissez une quantité non nulle.', true); return; }
  if (!a.reason) { ui.toast('Un motif est obligatoire.', true); return; }
  const r = await ui.run('Mouvement...', () => api.post('/inventory/adjust', { productId: a.product.ProductID, qty: num(a.qty), type: a.type, reason: a.reason, notes: a.notes, lotId: a.lotId, lotNo: a.lotNo, expiryDate: a.expiryDate }));
  if (r) { ui.toast('Stock mis à jour. Nouveau solde : ' + fmtNum(r.newBalance) + '.'); adj.value = null; load(true); }
}
async function openLots(p) { recallRows.value = null; const r = await ui.run('Chargement...', () => api.get('/products/' + encodeURIComponent(p.ProductID) + '/lots')); if (r) lots.value = r; }
async function toggleBlock(l) {
  let reason = '';
  if (l.Blocked !== 'YES') {
    reason = await ui.prompt('Bloquer le lot ' + l.LotNo, 'Le lot ne sera plus vendable. Motif (rappel du fabricant, contrôle...) :', 'Rappel de lot', { required: true });
    if (reason === null) return;
  }
  const r = await ui.run('Mise à jour...', () => api.post('/lots/' + encodeURIComponent(l.LotID) + '/block', { blocked: l.Blocked !== 'YES', reason }));
  if (!r) return;
  if (r.recall && r.recall.length) { recallRows.value = r.recall; recallLot.value = l.LotNo; }
  await openLots(lots.value.product);
  if (r.recall) { recallRows.value = r.recall; recallLot.value = l.LotNo; }
  pos.invalidate();
}
async function recall(l) { const r = await ui.run('Recherche...', () => api.get('/lots/' + encodeURIComponent(l.LotID) + '/customers')); if (r) { recallRows.value = r.rows; recallLot.value = l.LotNo; } }
onMounted(() => load());
</script>

<style scoped>
.lotLine { font-size: 12px; white-space: nowrap; }
.subTxt { display: block; font-size: 11px; color: var(--muted); font-weight: 500; }
.qChips { display: flex; flex-wrap: wrap; gap: 6px; margin: -2px 0 10px; }
.qChip { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 999px; padding: 4px 11px; font: inherit; font-size: 12px; font-weight: 600; cursor: pointer; }
.qChip small { color: var(--muted); font-weight: 700; margin-left: 2px; }
.qChip.on { background: var(--brand); border-color: var(--brand); color: #fff; }
.qChip.on small { color: #fff; }
.qReset { border: none; background: none; color: var(--danger); font: inherit; font-size: 12px; font-weight: 700; cursor: pointer; }
.lotLine b { color: var(--brand); }
.tabs { display: flex; gap: 6px; margin-bottom: 14px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
