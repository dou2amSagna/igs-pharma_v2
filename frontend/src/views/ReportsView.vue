<template>
  <PageHead title="Rapports" sub="Choisissez un rapport, une période, puis exportez ou imprimez.">
    <div style="display:flex;gap:8px;align-items:flex-end">
      <div class="field" style="margin:0"><label>Du</label><input v-model="from" type="date"></div>
      <div class="field" style="margin:0"><label>Au</label><input v-model="to" type="date"></div>
      <button class="btn primary" @click="run"><AppIcon name="play" :size="14" />Lancer</button>
    </div>
  </PageHead>
  <div class="repGrid">
    <button v-for="rp in reports" :key="rp.key" class="repCard" :class="{ active: key === rp.key }" @click="key = rp.key; run()">
      <span class="rIc"><AppIcon :name="rp.icon" :size="18" /></span>{{ rp.label }}
    </button>
  </div>
  <div v-if="r" class="sumChips">
    <div v-for="(s, i) in r.summary" :key="i" class="sumChip">{{ s[0] }}<b>{{ fmtVal(s[0], s[1]) }}</b></div>
    <div class="sumChip">Période<b>{{ fmtDate(r.from) }} au {{ fmtDate(r.to) }}</b></div>
  </div>
  <div v-if="busy" class="skel" style="height:380px"></div>
  <DataTable v-else-if="r" :key="key + r.from + r.to" :rows="r.rows" :columns="columns" :export-name="'Rapport_' + key" :per="15" empty-text="Aucune donnée pour cette période.">
    <template #tools>
      <template v-if="key === 'avg_sales' && session.canWrite('products')">
        <span class="fHint" style="margin:0">min <input v-model.number="minDays" type="number" style="width:52px"> j · max <input v-model.number="maxDays" type="number" style="width:52px"> j</span>
        <button class="btn primary sm" @click="applyThresholds">Appliquer les seuils conseillés ({{ sel.length }})</button>
      </template>
      <button class="btn secondary sm" @click="printReport(label, r, session.settings, colLabel)"><AppIcon name="print" :size="13" />Imprimer</button>
    </template>
    <template v-if="key === 'avg_sales'" #cell-Product="{ row }"><label style="display:flex;gap:6px;align-items:center"><input v-model="sel" type="checkbox" :value="row.ProductID"><b>{{ row.Product }}</b></label></template>
  </DataTable>
</template>

<script setup>
import { ref, computed } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtNum, fmtDate, todayStr, addDays, statusLabel } from '../utils/format.js';
import { printReport } from '../utils/print.js';

const session = useSession();
const ui = useUi();
const ALL = [
  { key: 'daily_sales', label: 'Ventes journalières', icon: 'chart' }, { key: 'bill_wise', label: 'Ventes par facture', icon: 'bill' },
  { key: 'item_wise', label: 'Ventes par produit (marge)', icon: 'box' }, { key: 'category_wise', label: 'Ventes par catégorie', icon: 'layers' },
  { key: 'cashier_wise', label: 'Ventes par caissier', icon: 'user' }, { key: 'payment_mode', label: 'Modes de paiement', icon: 'wallet' },
  { key: 'tax_summary', label: 'Récapitulatif des taxes', icon: 'bill' }, { key: 'discounts', label: 'Remises', icon: 'gift' },
  { key: 'void_refund', label: 'Annulations / remboursements', icon: 'alert' }, { key: 'table_sales', label: 'Ventes par comptoir', icon: 'table' },
  { key: 'kot_report', label: 'Tickets de dispensation', icon: 'kot' }, { key: 'shift_report', label: 'Clôtures de caisse', icon: 'clock' },
  { key: 'stock_report', label: 'État du stock (valorisé)', icon: 'box' }, { key: 'low_stock', label: 'Stock bas / à commander', icon: 'alert' },
  { key: 'expiry_report', label: 'Péremptions', icon: 'alert' }, { key: 'purchase_report', label: 'Achats', icon: 'cart' },
  { key: 'supplier_payments', label: 'Dettes fournisseurs', icon: 'truck' }, { key: 'expense_report', label: 'Dépenses', icon: 'wallet' },
  { key: 'customer_sales', label: 'Ventes par client', icon: 'users' },
  { key: 'insurer_receivables', label: 'Créances tiers payant', icon: 'shield' }, { key: 'insurer_bills', label: 'Factures tiers payant', icon: 'shield' },
  { key: 'price_edits', label: 'Prix modifiés en caisse', icon: 'edit' },
  // analyses : ventes, marges, stock, pertes
  { key: 'avg_sales', label: 'Ventes moyennes et seuils conseillés', icon: 'chart', sec: 'Ventes' }, { key: 'sales_by_zone', label: 'Chiffre d\'affaires par rayon', icon: 'layers', sec: 'Ventes' },
  { key: 'margins_product', label: 'Marges par produit', icon: 'chart', owner: true, sec: 'Marges' }, { key: 'margins_category', label: 'Marges par catégorie', icon: 'chart', owner: true, sec: 'Marges' },
  { key: 'margins_zone', label: 'Marges par rayon', icon: 'chart', owner: true, sec: 'Marges' }, { key: 'margins_supplier', label: 'Marges par fournisseur', icon: 'truck', owner: true, sec: 'Marges' },
  { key: 'sold_at_loss', label: 'Produits vendus à perte', icon: 'alert', owner: true, sec: 'Marges' },
  { key: 'stock_value', label: 'Valeur du stock', icon: 'box', owner: true, sec: 'Stock' }, { key: 'dormant_stock', label: 'Stock dormant (sans vente)', icon: 'clock', sec: 'Stock' },
  { key: 'overstock', label: 'Surstock', icon: 'box', sec: 'Stock' }, { key: 'out_of_stock_sales', label: 'Ventes hors stock', icon: 'alert', sec: 'Stock' },
  { key: 'losses', label: 'Pertes par motif', icon: 'alert', sec: 'Pertes' }, { key: 'loss_details', label: 'Détail des sorties', icon: 'list', sec: 'Pertes' },
  { key: 'expired_lots', label: 'Périmés encore en stock', icon: 'alert', sec: 'Pertes' }, { key: 'expiring_lots', label: 'Péremptions sous 90 jours', icon: 'clock', sec: 'Pertes' },
  { key: 'discount_reasons', label: 'Remises et motifs', icon: 'gift' }, { key: 'same_person', label: 'Préparées et encaissées par la même personne', icon: 'users' },
  { key: 'audit_report', label: 'Journal d\'audit', icon: 'shield', adminOnly: true }
];
const isOwner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
const reports = computed(() => ALL.filter((x) => (!x.adminOnly || session.isAdmin) && (!x.owner || isOwner.value)));
const sel = ref([]);
const minDays = ref(7);
const maxDays = ref(30);
async function applyThresholds() {
  if (!sel.value.length) { ui.toast('Cochez les produits.', true); return; }
  if (!(await ui.confirm('Appliquer les seuils conseillés', `Minimum = ${minDays.value} jours de ventes, maximum = ${maxDays.value} jours, sur ${sel.value.length} produit(s). Un produit en rupture pendant la période a vendu moins qu'il aurait pu : allongez la période avant d'appliquer.`, 'Appliquer'))) return;
  const x = await ui.run('Mise à jour...', () => api.post('/reports/apply-thresholds', { productIds: sel.value, fromDate: from.value, toDate: to.value, minDays: minDays.value, maxDays: maxDays.value }));
  if (x) { ui.toast(x.updated + ' produit(s) mis à jour.'); sel.value = []; run(); }
}
const key = ref('');
const from = ref(addDays(todayStr(), -6));
const to = ref(todayStr());
const r = ref(null);
const busy = ref(false);
const label = computed(() => (ALL.find((x) => x.key === key.value) || {}).label || '');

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
  CurrentStock: 'Stock', Unit: 'Unité', ReorderLevel: 'Seuil', PurchasePrice: 'Prix achat', StockValue: 'Valeur stock', RackLocation: 'Rayon', ProductID: 'ID',
  ToOrder: 'À commander', DaysLeft: 'Jours restants', State: 'État', PurchaseID: 'Achat', SupplierName: 'Fournisseur', InvoiceNo: 'N° facture',
  PaidAmount: 'Payé', Balance: 'Solde', PaymentStatus: 'Statut paiement', Purchases: 'Achats', Paid: 'Payé', ExpenseID: 'Dépense', PaidTo: 'Payé à',
  Notes: 'Notes', Customer: 'Client', Mobile: 'Téléphone', Spend: 'Dépensé', AuditID: 'N°', Timestamp: 'Horodatage', Role: 'Rôle', Action: 'Action',
  Module: 'Module', RecordID: 'Enregistrement', Details: 'Détails', Insurer: 'Assureur', PatientPart: 'Part patient', InsurerPart: 'Part assureur',
  CoverageRef: 'N° bon', CoverageRate: 'Taux %', MemberNo: 'Matricule', InsurerStatus: 'État créance', ClaimID: 'Bordereau', ListPrice: 'Prix catalogue', Price: 'Prix vendu', Difference: 'Écart',
  Zone: 'Rayon', Boxes: 'Boîtes vendues', Stock: 'Stock', MinStock: 'Min', MaxStock: 'Max', PerDay: '/ jour', Per3Days: '/ 3 jours', PerWeek: '/ semaine', PerMonth: '/ mois',
  CoverageDays: 'Couverture (jours)', SuggestedMin: 'Min conseillé', SuggestedMax: 'Max conseillé', Cost: 'Coût', MarginPct: 'Marge %', Supplier: 'Fournisseur',
  ValueCurrentPrice: 'Valeur (prix actuel)', ValueLotCost: 'Valeur (coût des lots)', Value: 'Valeur', LastSale: 'Dernière vente', Excess: 'En trop', ExcessValue: 'Valeur en trop',
  Lines: 'Lignes', LotNo: 'Lot', TxnType: 'Type', QtyIn: 'Entrée', QtyOut: 'Sortie', Reference: 'Réf.', Blocked: 'Bloqué', PreparedBy: 'Préparé par', DiscountReason: 'Motif'
};
const colLabel = (c) => COLS[c] || c;
const MONEY = ['Subtotal', 'Discount', 'Tax', 'Total', 'Refunds', 'NetSales', 'DiscountAmount', 'TaxAmount', 'GrandTotal', 'Sales', 'Margin', 'AvgBill', 'Discounts', 'Amount', 'Taxable', 'CartDiscount', 'ItemDiscounts', 'RefundAmount', 'OpeningCash', 'TotalSales', 'CashSales', 'ExpectedCash', 'ActualCash', 'Difference', 'PurchasePrice', 'StockValue', 'PaidAmount', 'Balance', 'Paid', 'Spend', 'PatientPart', 'InsurerPart', 'ListPrice', 'Price', 'Difference', 'Cost', 'ValueCurrentPrice', 'ValueLotCost', 'Value', 'ExcessValue'];
const columns = computed(() => (r.value ? r.value.columns.map((c) => ({
  key: c, label: colLabel(c), num: r.value.rows.length > 0 && typeof r.value.rows[0][c] === 'number',
  format: MONEY.includes(c) ? (v) => (v === null || v === '' ? '' : money(v, session.settings)) : ['DateTime', 'Date', 'ExpiryDate', 'OpeningTime', 'ClosingTime', 'Timestamp', 'UpdatedAt', 'LastSale'].includes(c) ? fmtDate : ['Status', 'Type', 'TxnType'].includes(c) ? statusLabel : undefined
})) : []));
const fmtVal = (lbl, v) => (typeof v === 'number' && /vente|total|remise|taxe|base|marge|valeur|encaiss|rembours|dû|reste|écart|dépensé/i.test(lbl) ? money(v, session.settings) : typeof v === 'number' ? fmtNum(v) : v);

async function run() {
  if (!key.value) { ui.toast('Choisissez d\'abord un rapport.', true); return; }
  busy.value = true;
  try { r.value = await api.get('/reports/' + key.value, { fromDate: from.value, toDate: to.value }); } catch (e) { ui.error(e); r.value = null; }
  busy.value = false;
}
</script>
