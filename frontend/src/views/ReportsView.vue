<template>
  <PageHead title="Rapports" sub="Choisissez un rapport, une période, puis exportez (CSV, Excel) ou imprimez.">
    <form style="display:flex;gap:8px;align-items:flex-end;flex-wrap:wrap" @submit.prevent="run">
      <div class="field" style="margin:0"><label for="repFrom">Du</label><input id="repFrom" v-model="from" type="date"></div>
      <div class="field" style="margin:0"><label for="repTo">Au</label><input id="repTo" v-model="to" type="date"></div>
      <div class="field" style="margin:0"><label for="repQuick">Période</label>
        <select id="repQuick" v-model="quick" @change="applyQuick"><option value="">Personnalisée</option><option v-for="q in QUICK" :key="q.k" :value="q.k">{{ q.l }}</option></select></div>
      <button class="btn primary" type="submit"><AppIcon name="play" :size="14" />Lancer</button>
    </form>
  </PageHead>

  <div class="repFilters" role="toolbar" aria-label="Filtrer les rapports">
    <div class="tSearch repSearch"><span class="lead" aria-hidden="true"><AppIcon name="search" :size="15" /></span>
      <input v-model="find" type="search" placeholder="Chercher un rapport" aria-label="Chercher un rapport"></div>
    <button v-for="s in sections" :key="s" type="button" class="chipBtn" :class="{ on: sec === s }" :aria-pressed="sec === s" @click="sec = sec === s ? '' : s">{{ s }}</button>
  </div>

  <div class="repGrid" role="list">
    <button v-for="rp in visible" :key="rp.key" role="listitem" type="button" class="repCard" :class="{ active: key === rp.key }" :aria-pressed="key === rp.key"
            :title="rp.desc || rp.label" @click="key = rp.key; run()">
      <span class="rIc" aria-hidden="true"><AppIcon :name="rp.icon" :size="18" /></span><span>{{ rp.label }}<small v-if="rp.isNew" class="newTag">nouveau</small></span>
    </button>
    <div v-if="!visible.length" class="empty">Aucun rapport ne correspond.</div>
  </div>

  <section v-if="key" aria-live="polite" :aria-busy="busy">
    <h2 class="repTitle">{{ label }}<small v-if="desc">{{ desc }}</small></h2>
    <div v-if="r" class="sumChips">
      <div v-for="(s, i) in r.summary" :key="i" class="sumChip">{{ s[0] }}<b>{{ fmtSummary(s, i) }}</b></div>
      <div class="sumChip">Période<b>{{ fmtDay(r.from) }} au {{ fmtDay(r.to) }}</b></div>
    </div>
    <div v-if="busy" class="skel" style="height:380px"></div>
    <DataTable v-else-if="r" :key="key + r.from + r.to" :rows="r.rows" :columns="columns" :export-name="'Rapport_' + key" :per="15" :caption="label"
               empty-text="Aucune donnée pour cette période.">
      <template #tools>
        <template v-if="key === 'avg_sales' && session.canWrite('products')">
          <span class="fHint" style="margin:0">min <input v-model.number="minDays" type="number" style="width:52px" aria-label="Jours de ventes pour le minimum"> j · max <input v-model.number="maxDays" type="number" style="width:52px" aria-label="Jours de ventes pour le maximum"> j</span>
          <button class="btn primary sm" @click="applyThresholds">Appliquer les seuils conseillés ({{ sel.length }})</button>
        </template>
        <button v-if="key === 'never_received' && r.rows.length && session.canWrite('products')" class="btn primary sm" @click="deactivateUnused">
          <AppIcon name="trash" :size="13" />Désactiver ces {{ r.rows.length }} fiches</button>
        <template v-if="r.server">
          <button class="btn secondary sm" title="Toutes les lignes, calculées par le serveur" @click="serverExport('CSV')"><AppIcon name="download" :size="13" />CSV complet</button>
          <button class="btn secondary sm" title="Toutes les lignes, calculées par le serveur" @click="serverExport('XLSX')"><AppIcon name="download" :size="13" />Excel complet</button>
        </template>
        <button class="btn secondary sm" @click="printReport(label, printable, session.settings, colLabel)"><AppIcon name="print" :size="13" />Imprimer / PDF</button>
      </template>
      <template v-if="key === 'avg_sales'" #cell-Product="{ row }"><label style="display:flex;gap:6px;align-items:center"><input v-model="sel" type="checkbox" :value="row.ProductID"><b>{{ row.Product }}</b></label></template>
      <template v-if="key === 'rotation'" #cell-abc="{ value }"><span class="pill" :class="value === 'A' ? 'ok' : value === 'B' ? 'warn' : ''">{{ value }}</span></template>
      <template v-if="key === 'stock_lots' || key === 'blocked_lots'" #cell-state="{ value }"><span class="pill" :class="value === 'OK' ? 'ok' : value === 'Périmé' || value === 'Bloqué' ? 'bad' : value.startsWith('Périme') ? 'warn' : ''">{{ value }}</span></template>
    </DataTable>
  </section>
  <p v-else class="fHint" style="margin-top:4px">Les rapports marqués « nouveau » sont calculés par le serveur sur toute la période, sans limite de volume, et s'exportent en entier.</p>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api, download, java } from '../api.js';
import { money, fmtNum, fmtDate, todayStr, addDays, statusLabel } from '../utils/format.js';
import { printReport } from '../utils/print.js';

const session = useSession();
const ui = useUi();
const ALL = [
  { key: 'daily_sales', label: 'Ventes journalières', icon: 'chart', sec: 'Ventes' }, { key: 'bill_wise', label: 'Ventes par facture', icon: 'bill', sec: 'Ventes' },
  { key: 'item_wise', label: 'Ventes par produit (marge)', icon: 'box', sec: 'Ventes' }, { key: 'category_wise', label: 'Ventes par catégorie', icon: 'layers', sec: 'Ventes' },
  { key: 'cashier_wise', label: 'Ventes par caissier', icon: 'user', sec: 'Ventes' }, { key: 'payment_mode', label: 'Modes de paiement', icon: 'wallet', sec: 'Ventes' },
  { key: 'tax_summary', label: 'Récapitulatif de la TVA', icon: 'bill', sec: 'Ventes', server: true }, { key: 'discounts', label: 'Remises', icon: 'gift', sec: 'Ventes' },
  { key: 'void_refund', label: 'Annulations / remboursements', icon: 'alert', sec: 'Contrôle' }, { key: 'table_sales', label: 'Ventes par comptoir', icon: 'table', sec: 'Ventes' },
  { key: 'kot_report', label: 'Tickets de dispensation', icon: 'kot', sec: 'Ventes' }, { key: 'shift_report', label: 'Clôtures de caisse', icon: 'clock', sec: 'Finance' },
  { key: 'stock_report', label: 'État du stock (valorisé)', icon: 'box', sec: 'Stock' }, { key: 'low_stock', label: 'Stock bas / à commander', icon: 'alert', sec: 'Stock' },
  { key: 'expiry_report', label: 'Péremptions', icon: 'alert', sec: 'Stock' }, { key: 'purchase_report', label: 'Achats', icon: 'cart', sec: 'Finance' },
  { key: 'supplier_payments', label: 'Dettes fournisseurs', icon: 'truck', sec: 'Finance' }, { key: 'expense_report', label: 'Dépenses', icon: 'wallet', sec: 'Finance' },
  { key: 'customer_sales', label: 'Ventes par client', icon: 'users', sec: 'Ventes' },
  { key: 'insurer_receivables', label: 'Créances tiers payant', icon: 'shield', sec: 'Finance' }, { key: 'insurer_bills', label: 'Factures tiers payant', icon: 'shield', sec: 'Finance' },
  { key: 'price_edits', label: 'Prix modifiés en caisse', icon: 'edit', sec: 'Contrôle' },
  // analyses : ventes, marges, stock, pertes
  { key: 'avg_sales', label: 'Ventes moyennes et seuils conseillés', icon: 'chart', sec: 'Ventes' }, { key: 'sales_by_zone', label: 'Chiffre d\'affaires par rayon', icon: 'layers', sec: 'Ventes' },
  { key: 'margins_product', label: 'Marges par produit', icon: 'chart', owner: true, sec: 'Marges' }, { key: 'margins_category', label: 'Marges par catégorie', icon: 'chart', owner: true, sec: 'Marges' },
  { key: 'margins_zone', label: 'Marges par rayon', icon: 'chart', owner: true, sec: 'Marges' }, { key: 'margins_supplier', label: 'Marges par fournisseur', icon: 'truck', owner: true, sec: 'Marges', server: true },
  { key: 'sold_at_loss', label: 'Produits vendus à perte', icon: 'alert', owner: true, sec: 'Marges' },
  { key: 'stock_value', label: 'Valeur du stock', icon: 'box', owner: true, sec: 'Stock' }, { key: 'dormant_stock', label: 'Stock dormant (sans vente)', icon: 'clock', sec: 'Stock' },
  { key: 'overstock', label: 'Surstock', icon: 'box', sec: 'Stock' }, { key: 'out_of_stock_sales', label: 'Ventes hors stock', icon: 'alert', sec: 'Contrôle' },
  { key: 'losses', label: 'Pertes par motif', icon: 'alert', sec: 'Pertes' }, { key: 'loss_details', label: 'Détail des sorties', icon: 'list', sec: 'Pertes' },
  { key: 'expired_lots', label: 'Périmés encore en stock', icon: 'alert', sec: 'Pertes' }, { key: 'expiring_lots', label: 'Péremptions sous 90 jours', icon: 'clock', sec: 'Pertes' },
  { key: 'discount_reasons', label: 'Remises et motifs', icon: 'gift', sec: 'Ventes', server: true },
  { key: 'same_person', label: 'Préparées et encaissées par la même personne', icon: 'users', sec: 'Contrôle', server: true },
  { key: 'audit_report', label: 'Journal d\'audit', icon: 'shield', adminOnly: true, sec: 'Contrôle' },
  // calculés par le serveur (IGS Pharma v2)
  { key: 'sales_by_seller', label: 'Ventes par vendeur', icon: 'users', sec: 'Ventes', server: true, isNew: true },
  { key: 'rotation', label: 'Rotation des ventes (ABC)', icon: 'updown', sec: 'Ventes', server: true, isNew: true },
  { key: 'stockouts', label: 'Ruptures sur articles vendus', icon: 'alert', sec: 'Stock', server: true, isNew: true },
  { key: 'monthly_pnl', label: 'Compte de résultat par mois', icon: 'chart', sec: 'Marges', server: true, isNew: true },
  { key: 'cost_anomalies', label: 'Anomalies : coût supérieur au prix', icon: 'alert', sec: 'Marges', server: true, isNew: true },
  { key: 'price_history', label: 'Historique des changements de prix', icon: 'edit', sec: 'Marges', server: true, isNew: true },
  { key: 'stock_by_category', label: 'Stock valorisé par catégorie', icon: 'layers', sec: 'Stock', server: true, isNew: true },
  { key: 'stock_lots', label: 'État du stock lot par lot', icon: 'box', sec: 'Stock', server: true, isNew: true },
  { key: 'blocked_lots', label: 'Lots bloqués (rappels)', icon: 'lock', sec: 'Stock', server: true, isNew: true },
  { key: 'stock_movements', label: 'Mouvements de stock', icon: 'transfer', sec: 'Stock', server: true, isNew: true },
  { key: 'inventory_results', label: 'Inventaires et écarts', icon: 'list', sec: 'Stock', server: true, isNew: true },
  { key: 'never_received', label: 'Fiches jamais reçues ni vendues', icon: 'trash', sec: 'Stock', server: true, isNew: true },
  { key: 'cash_sessions', label: 'Sessions de caisse et écarts', icon: 'clock', sec: 'Finance', server: true, isNew: true },
  { key: 'supplier_invoices', label: 'Factures fournisseurs et échéances', icon: 'truck', sec: 'Finance', server: true, isNew: true },
  { key: 'supplier_orders', label: 'Commandes fournisseurs par statut', icon: 'cart', sec: 'Finance', server: true, isNew: true },
  { key: 'customer_accounts', label: 'Comptes clients (dettes et avoirs)', icon: 'wallet', sec: 'Finance', server: true, isNew: true },
  { key: 'expenses_by_category', label: 'Dépenses par catégorie', icon: 'wallet', sec: 'Finance', server: true, isNew: true }
];
const SECTIONS = ['Ventes', 'Marges', 'Stock', 'Pertes', 'Finance', 'Contrôle'];
const QUICK = [{ k: 'today', l: 'Aujourd\'hui' }, { k: '7', l: '7 derniers jours' }, { k: '30', l: '30 derniers jours' }, { k: 'month', l: 'Ce mois-ci' },
  { k: 'lastmonth', l: 'Le mois dernier' }, { k: 'year', l: 'Cette année' }];
const isOwner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
const serverCatalog = ref(null); // rapports serveur autorisés pour l'utilisateur (droits vérifiés par le serveur)
const reports = computed(() => ALL.filter((x) => (!x.adminOnly || session.isAdmin) && (!x.owner || isOwner.value)
  && (!x.server || !serverCatalog.value || serverCatalog.value.some((c) => c.key === x.key)))
  .map((x) => ({ ...x, desc: x.server && serverCatalog.value ? (serverCatalog.value.find((c) => c.key === x.key) || {}).description : '' })));
const sections = computed(() => SECTIONS.filter((s) => reports.value.some((x) => x.sec === s)));
const sec = ref('');
const find = ref('');
const norm = (s) => String(s || '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
const visible = computed(() => reports.value.filter((x) => (!sec.value || x.sec === sec.value) && (!find.value || norm(x.label + ' ' + (x.desc || '')).includes(norm(find.value)))));
onMounted(async () => { try { serverCatalog.value = (await api.get('/reports-catalog')).rows; } catch (e) { serverCatalog.value = null; } });

const sel = ref([]);
const minDays = ref(7);
const maxDays = ref(30);
async function applyThresholds() {
  if (!sel.value.length) { ui.toast('Cochez les produits.', true); return; }
  if (!(await ui.confirm('Appliquer les seuils conseillés', `Minimum = ${minDays.value} jours de ventes, maximum = ${maxDays.value} jours, sur ${sel.value.length} produit(s). Un produit en rupture pendant la période a vendu moins qu'il aurait pu : allongez la période avant d'appliquer.`, 'Appliquer'))) return;
  const x = await ui.run('Mise à jour...', () => api.post('/reports/apply-thresholds', { productIds: sel.value, fromDate: from.value, toDate: to.value, minDays: minDays.value, maxDays: maxDays.value }));
  if (x) { ui.toast(x.updated + ' produit(s) mis à jour.'); sel.value = []; run(); }
}
async function deactivateUnused() {
  if (!(await ui.confirm('Nettoyer le catalogue', `Les fiches sans lot, sans réception, sans commande, sans vente et sans comptage seront désactivées (${r.value.rows.length}). Elles restent consultables et se réactivent une par une ; rien n'est supprimé.`, 'Désactiver'))) return;
  const x = await ui.run('Nettoyage...', () => java.post('/catalog/products/deactivate-unused?dryRun=false', {}));
  if (x) { ui.toast(x.deactivated + ' fiche(s) désactivée(s).'); run(); }
}
const key = ref('');
const from = ref(addDays(todayStr(), -6));
const to = ref(todayStr());
const quick = ref('7');
function applyQuick() {
  const t = todayStr();
  const d = new Date();
  const first = (y, m) => todayStr(new Date(y, m, 1));
  if (quick.value === 'today') { from.value = t; to.value = t; }
  else if (quick.value === '7') { from.value = addDays(t, -6); to.value = t; }
  else if (quick.value === '30') { from.value = addDays(t, -29); to.value = t; }
  else if (quick.value === 'month') { from.value = first(d.getFullYear(), d.getMonth()); to.value = t; }
  else if (quick.value === 'lastmonth') { from.value = first(d.getFullYear(), d.getMonth() - 1); to.value = addDays(first(d.getFullYear(), d.getMonth()), -1); }
  else if (quick.value === 'year') { from.value = first(d.getFullYear(), 0); to.value = t; }
  if (key.value) run();
}
const r = ref(null);
const busy = ref(false);
const current = computed(() => ALL.find((x) => x.key === key.value) || {});
const label = computed(() => current.value.label || '');
const desc = computed(() => (reports.value.find((x) => x.key === key.value) || {}).desc || '');

// libellés français des colonnes renvoyées par l'API
const COLS = {
  Date: 'Date', Bills: 'Factures', Subtotal: 'Sous-total', Discount: 'Remise', Tax: 'Taxe', Total: 'Total', Refunds: 'Remboursé', NetSales: 'Ventes nettes',
  BillNo: 'Facture', DateTime: 'Date / heure', CustomerName: 'Client', Cashier: 'Caissier', ItemCount: 'Articles', DiscountAmount: 'Remise', TaxAmount: 'Taxe',
  GrandTotal: 'Total', PaymentMode: 'Mode', Status: 'Statut', RxVerified: 'Rx vérifiée', PrescriptionRef: 'Ordonnance', Product: 'Produit', Category: 'Catégorie',
  Qty: 'Qté', Sales: 'Ventes', Margin: 'Marge brute', AvgBill: 'Panier moyen', Discounts: 'Remises', Type: 'Type', Count: 'Nombre', Amount: 'Montant',
  TaxRate: 'Taux %', Taxable: 'Base taxable', CartDiscount: 'Remise panier', ItemDiscounts: 'Remises lignes', RefundAmount: 'Remboursé', Reason: 'Motif',
  Counter: 'Comptoir', KOTNo: 'Ticket', OrderID: 'Commande', BillID: 'Facture', CreatedBy: 'Créé par', UpdatedAt: 'Mis à jour', ShiftID: 'Session',
  Username: 'Utilisateur', OpeningTime: 'Ouverture', ClosingTime: 'Clôture', OpeningCash: 'Fond', TotalSales: 'Ventes', CashSales: 'Espèces',
  ExpectedCash: 'Attendu', ActualCash: 'Compté', Difference: 'Écart', ProductCode: 'Code', ProductName: 'Produit', BatchNo: 'Lot', ExpiryDate: 'Péremption',
  CurrentStock: 'Stock (boîtes entières)', OpenedUnits: 'Boîte entamée (unités au détail)', Unit: 'Unité', ReorderLevel: 'Seuil', PurchasePrice: 'Prix de cession', SellingPrice: 'Prix public', StockValue: 'Valeur (prix de cession)', SaleValue: 'Valeur (prix public)', RackLocation: 'Rayon', ProductID: 'ID',
  ToOrder: 'À commander', DaysLeft: 'Jours restants', State: 'État', PurchaseID: 'Achat', SupplierName: 'Fournisseur', InvoiceNo: 'N° facture',
  PaidAmount: 'Payé', Balance: 'Solde', PaymentStatus: 'Statut paiement', Purchases: 'Achats', Paid: 'Payé', ExpenseID: 'Dépense', PaidTo: 'Payé à',
  Notes: 'Notes', Customer: 'Client', Mobile: 'Téléphone', Spend: 'Dépensé', AuditID: 'N°', Timestamp: 'Horodatage', Role: 'Rôle', Action: 'Action',
  Module: 'Module', RecordID: 'Enregistrement', Details: 'Détails', Insurer: 'Assureur', PatientPart: 'Part patient', InsurerPart: 'Part assureur',
  CoverageRef: 'N° bon', CoverageRate: 'Taux %', MemberNo: 'Matricule', InsurerStatus: 'État créance', ClaimID: 'Bordereau', ListPrice: 'Prix catalogue', Price: 'Prix vendu',
  Zone: 'Rayon', Boxes: 'Boîtes vendues', Stock: 'Stock', MinStock: 'Min', MaxStock: 'Max', PerDay: '/ jour', Per3Days: '/ 3 jours', PerWeek: '/ semaine', PerMonth: '/ mois',
  CoverageDays: 'Couverture (jours)', SuggestedMin: 'Min conseillé', SuggestedMax: 'Max conseillé', Cost: 'Coût', MarginPct: 'Marge %', Supplier: 'Fournisseur',
  ValueCurrentPrice: 'Valeur (prix actuel)', ValueLotCost: 'Valeur (coût des lots)', Value: 'Valeur', LastSale: 'Dernière vente', Excess: 'En trop', ExcessValue: 'Valeur en trop',
  ToSettle: 'Reste à régulariser', Lines: 'Lignes', LotNo: 'Lot', TxnType: 'Type', QtyIn: 'Entrée', QtyOut: 'Sortie', Reference: 'Réf.', Blocked: 'Bloqué', PreparedBy: 'Préparé par', DiscountReason: 'Motif', Info: 'Information'
};
const colLabel = (c) => (r.value && r.value.meta && r.value.meta.labels[c]) || COLS[c] || c;
const MONEY = ['Subtotal', 'Discount', 'Tax', 'Total', 'Refunds', 'NetSales', 'DiscountAmount', 'TaxAmount', 'GrandTotal', 'Sales', 'Margin', 'AvgBill', 'Discounts', 'Amount', 'Taxable', 'CartDiscount', 'ItemDiscounts', 'RefundAmount', 'OpeningCash', 'TotalSales', 'CashSales', 'ExpectedCash', 'ActualCash', 'Difference', 'PurchasePrice', 'SellingPrice', 'StockValue', 'SaleValue', 'PaidAmount', 'Balance', 'Paid', 'Spend', 'PatientPart', 'InsurerPart', 'ListPrice', 'Price', 'Cost', 'ValueCurrentPrice', 'ValueLotCost', 'Value', 'ExcessValue'];
const m = (v) => (v === null || v === '' || v === undefined ? '' : money(v, session.settings));
const fmtDay = (s) => (s ? fmtDate(String(s).slice(0, 10)) : '');
const fmtDateTime = (s) => { if (!s) return ''; const d = new Date(s); return isNaN(d) ? fmtDate(s) : d.toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }); };
const pct = (v) => (v === null || v === undefined || v === '' ? '' : fmtNum(v) + ' %');
const BY_TYPE = { money: m, pct, date: fmtDay, datetime: fmtDateTime, number: (v) => (v === null || v === undefined ? '' : fmtNum(v)) };
const columns = computed(() => {
  if (!r.value) return [];
  const types = r.value.meta ? r.value.meta.types : null;
  return r.value.columns.map((c) => {
    if (types) return { key: c, label: colLabel(c), num: ['money', 'number', 'pct'].includes(types[c]), format: BY_TYPE[types[c]] };
    return {
      key: c, label: colLabel(c), num: r.value.rows.length > 0 && typeof r.value.rows[0][c] === 'number',
      format: MONEY.includes(c) ? m : ['DateTime', 'Date', 'ExpiryDate', 'OpeningTime', 'ClosingTime', 'Timestamp', 'UpdatedAt', 'LastSale'].includes(c) ? fmtDate : ['Status', 'Type', 'TxnType'].includes(c) ? statusLabel : undefined
    };
  });
});
// impression : valeurs déjà formatées (montants, dates, pourcentages)
const printable = computed(() => {
  if (!r.value) return null;
  const cols = columns.value;
  return { ...r.value, summary: r.value.summary.map((s, i) => [s[0], fmtSummary(s, i)]),
    rows: r.value.rows.map((row) => Object.fromEntries(cols.map((c) => [c.key, c.format ? c.format(row[c.key], row) : row[c.key]]))) };
});
function fmtSummary(s, i) {
  const t = r.value && r.value.summaryTypes ? r.value.summaryTypes[i] : null;
  if (t === 'money') return m(s[1]);
  if (t === 'number') return fmtNum(s[1]);
  const v = s[1];
  return typeof v === 'number' && /vente|total|remise|taxe|base|marge|valeur|encaiss|rembours|dû|reste|écart|dépensé/i.test(s[0]) ? m(v) : typeof v === 'number' ? fmtNum(v) : v;
}

async function run() {
  if (!key.value) { ui.toast('Choisissez d\'abord un rapport.', true); return; }
  if (from.value > to.value) { ui.toast('La date de début est après la date de fin.', true); return; }
  busy.value = true;
  try { r.value = await api.get('/reports/' + key.value, { fromDate: from.value, toDate: to.value }); } catch (e) { ui.error(e); r.value = null; }
  busy.value = false;
}
async function serverExport(format) {
  const ext = format === 'XLSX' ? 'xlsx' : 'csv';
  await ui.run('Préparation du fichier...', () => download(`/reports/${key.value}/export?from=${from.value}&to=${to.value}&format=${format}`, `Rapport_${key.value}_${from.value}_${to.value}.${ext}`));
}
</script>

<style scoped>
.repFilters { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 12px; }
.repSearch { min-width: 220px; flex: 0 1 300px; }
.chipBtn { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 99px; padding: 6px 13px; font-weight: 700; font-size: 12.5px; cursor: pointer; }
.chipBtn.on { background: var(--brand); color: var(--brand-ink); border-color: var(--brand); }
.newTag { display: inline-block; margin-left: 6px; font-size: 10px; font-weight: 800; text-transform: uppercase; letter-spacing: .4px; color: var(--ok-ink); background: var(--ok-bg); border-radius: 99px; padding: 1px 7px; vertical-align: middle; }
.repTitle { font-family: 'Sora', sans-serif; font-size: 17px; margin: 4px 0 10px; }
.repTitle small { display: block; font-family: inherit; font-size: 12.5px; font-weight: 500; color: var(--muted); margin-top: 2px; }
</style>
