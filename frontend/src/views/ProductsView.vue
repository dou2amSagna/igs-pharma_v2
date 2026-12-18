<template>
  <PageHead title="Produits" sub="Fiches produits : photo, prix, taxe, lot, péremption, ordonnance et stock.">
    <template v-if="session.canWrite('products')">
      <button class="btn primary" @click="edit = {}"><AppIcon name="plus" :size="15" />Nouveau produit</button>
      <button class="btn secondary" @click="cats = true"><AppIcon name="layers" :size="15" />Catégories</button>
    </template>
    <button class="btn secondary" :disabled="!rows" @click="labels = true"><AppIcon name="print" :size="15" />Étiquettes</button>
    <button class="btn secondary" @click="load(true)"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <div v-if="rows && pfActive.length" class="pfChips">
    <span v-for="f in pfActive" :key="f.k" class="pfChip">{{ f.chip }}<button type="button" :aria-label="'Retirer le filtre ' + f.chip" title="Retirer ce filtre" @click="f.clr">×</button></span>
    <button type="button" class="pfReset" style="margin:0" @click="pfReset">⊗ Réinitialiser</button>
  </div>
  <DataTable v-if="rows" :rows="shownRows" :columns="cols" :export-columns="PRODUCT_EXPORT_COLUMNS" export-name="Produits" export-title="Liste des produits" :per="10" sort="ProductName" :initial-dir="1" compact :filters="false">
    <template #lead>
      <button type="button" class="btn sm" :class="pfActive.length ? 'primary' : 'secondary'" :aria-expanded="pf.open" @click="pf.open = true"><AppIcon name="filter" :size="14" />Filtres<span v-if="pfActive.length" class="pfBadge" style="background:#fff;color:var(--brand)">{{ pfActive.length }}</span></button>
    </template>
    <template #cell-ImageURL="{ row }"><div class="prodImg" style="width:32px;height:32px;margin:0;border-radius:8px"><ProductImage :url="row.ImageURL" :category="row.Category" :icon-size="16" /></div></template>
    <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><span v-if="row.PrescriptionRequired === 'YES'" class="tag-rx">Rx</span><span v-if="row.ReturnFlag" class="pill bad setupPill" :title="'À retourner au fournisseur : ' + row.ReturnFlag + ' (Alertes produits)'">à retourner</span><span v-if="row.UnitSetupRequired === 'YES'" class="pill warn setupPill" :title="row.UnitSetupNote + ' — ouvrez la fiche, réglez les unités par boîte puis enregistrez.'"><span aria-hidden="true">⚠</span> Unités par boîte à configurer</span><br><small class="sub">{{ [row.ProductCode, row.Category, row.SubCategory, row.SizeVolume].filter(Boolean).join(' · ') }}</small></template>
    <template #cell-SellingPrice="{ row, value }"><b style="color:var(--price)">{{ money(value, session.settings) }}</b>
      <br><small class="sub" :title="'Taxe : ' + taxTxt(row) + ' · vente au détail : ' + retailTxt(row)">cession {{ row.PurchasePrice ? money(row.PurchasePrice, session.settings) : '—' }}<template v-if="packLevels(row)[0]"> · détail {{ money(packLevels(row)[0].price || num(row.SellingPrice) / packLevels(row)[0].per, session.settings) }}</template></small></template>
    <template #cell-CurrentStock="{ row }">
      <span v-if="row.StockTracking !== 'YES'" class="pill">n/a</span>
      <span v-else class="pill" :class="num(row.CurrentStock) <= num(row.ReorderLevel) ? 'bad' : 'ok'">{{ stockLabel(row, row.CurrentStock) }}</span>
    </template>
    <template #cell-ExpiryDate="{ row }">
      <span v-if="row.ExpiryDate" class="pill" :class="expCls(row)">{{ fmtDate(row.ExpiryDate) }}</span>
    </template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button v-if="session.canWrite('products')" class="rowBtn" title="Modifier" @click="edit = row"><AppIcon name="edit" :size="14" /></button>
      <button v-if="session.isAdmin" class="rowBtn del" title="Supprimer" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>
  <!-- filtres des produits, panneau de droite (modèle IGS v2) -->
  <FilterDrawer :open="pf.open" title="Filtres des produits" :count="shownRows.length" noun="produit(s)" :active="pfActive.length" @close="pf.open = false" @reset="pfReset">
    <template v-for="g in PF_GROUPS" :key="g">
      <div class="pfSec">{{ g }}</div>
      <template v-for="d in PF_DEFS.filter((x) => x.g === g)" :key="d.k">
        <label class="pfRow"><span class="pfL"><span class="pfI" aria-hidden="true">{{ d.i }}</span><span>{{ d.k === 'cess' ? 'Prix de cession ≥ ' + fmtNum(pf.cess) + ' F' : d.l }} <small>({{ pfCount[d.k] }})</small></span></span>
          <span class="switch"><input v-model="pf.on[d.k]" type="checkbox"><span class="tr"></span></span></label>
        <div v-if="d.k === 'cess'" class="pfAmt">Seuil <input v-model.number="pf.cess" type="number" min="0" step="500" aria-label="Seuil du prix de cession"> F CFA</div>
      </template>
      <template v-if="g === 'Stock'">
        <div class="pfQty"><input v-model.number="pf.qmin" type="number" placeholder="Min" aria-label="Stock minimum"><b>Quantité en stock</b><input v-model.number="pf.qmax" type="number" placeholder="Max" aria-label="Stock maximum"></div>
        <div class="pfRange"><div class="pfTrack"><div class="pfFill" :style="{ left: (pfQ.lo / pfQ.top * 100) + '%', right: (100 - pfQ.hi / pfQ.top * 100) + '%' }"></div></div>
          <input type="range" min="0" :max="pfQ.top" :value="pfQ.lo" aria-label="Quantité minimale" @input="pf.qmin = Math.min(+$event.target.value, pfQ.hi) || ''">
          <input type="range" min="0" :max="pfQ.top" :value="pfQ.hi" aria-label="Quantité maximale" @input="pf.qmax = (+$event.target.value >= pfQ.top ? '' : Math.max(+$event.target.value, pfQ.lo))"></div>
      </template>
    </template>
    <div class="pfSec">Catégorie</div>
    <select v-model="pf.cat" class="pfSel" aria-label="Catégorie"><option value="">Toutes les catégories...</option><option value="-">Sans catégorie</option><option v-for="c in pfLists.cats" :key="c.v" :value="c.v">{{ c.v }} ({{ c.n }})</option></select>
    <div class="pfSec">Rayon</div>
    <select v-model="pf.rack" class="pfSel" aria-label="Rayon"><option value="">Tous les rayons...</option><option value="-">Sans rayon</option><option v-for="r in pfLists.racks" :key="r.v" :value="r.v">{{ r.v }} ({{ r.n }})</option></select>
    <div class="pfSec">TVA</div>
    <select v-model="pf.tva" class="pfSel" aria-label="TVA"><option value="">Toutes...</option><option v-for="t in pfLists.tvas" :key="t.v" :value="t.v">{{ t.v === '0' ? 'Exonéré (0 %)' : t.v + ' %' }} ({{ t.n }})</option></select>
  </FilterDrawer>
  <LabelsModal v-if="labels" :products="rows || []" @close="labels = false" />
  <ProductModal v-if="edit" :product="edit.ProductID ? edit : null" @close="edit = null" @saved="edit = null; load()" />
  <CategoriesModal v-if="cats" @close="cats = false" />
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import FilterDrawer from '../components/FilterDrawer.vue';
import StatusPill from '../components/StatusPill.vue';
import ProductImage from '../components/ProductImage.vue';
import ProductModal from '../components/ProductModal.vue';
import LabelsModal from '../components/LabelsModal.vue';
import CategoriesModal from '../components/CategoriesModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtNum, fmtDate, daysUntil } from '../utils/format.js';
import { packLevels, stockLabel } from '../utils/packaging.js';
import { PRODUCT_EXPORT_COLUMNS } from '../utils/productExport.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const rows = ref(null);
const labels = ref(false);
const edit = ref(null);
const cats = ref(false);
// colonnes resserrées (pas de barre de défilement horizontale) : code, catégorie, prix de cession, détail et taxe passent
// sous le nom et le prix ; ils restent cherchables, filtrables et exportés (colonnes masquées)
const cols = [
  { key: 'ImageURL', label: 'Photo', width: '40px', filter: false }, { key: 'ProductName', label: 'Produit', wrap: true },
  { key: 'ProductCode', label: 'Code', hidden: true }, { key: 'Category', label: 'Catégorie', hidden: true },
  { key: 'SellingPrice', label: 'Prix public', num: true }, { key: 'PurchasePrice', label: 'Prix de cession', num: true, hidden: true },
  { key: 'Packaging', label: 'Vente au détail', format: (v, r) => retailTxt(r), hidden: true }, { key: 'TaxRate', label: 'Taxe', num: true, hidden: true },
  { key: 'CurrentStock', label: 'Stock', num: true }, { key: 'ExpiryDate', label: 'Péremption' },
  { key: 'RackLocation', label: 'Rayon', clip: '110px' }, { key: 'Status', label: 'Statut' }
];
const taxTxt = (p) => (p.TaxRate === null || p.TaxRate === '' || p.TaxRate === undefined ? 'défaut' : p.TaxRate + ' %');
function retailTxt(p) {
  const l = packLevels(p)[0];
  return l ? `${l.name} · ${l.per}/boîte · ${money(l.price || num(p.SellingPrice) / l.per)}` : 'Non';
}
function expCls(p) {
  const d = daysUntil(p.ExpiryDate);
  return d < 0 ? 'bad' : d <= num(session.settings.NearExpiryDays || 90) ? 'warn' : '';
}
/* ---------- filtres (panneau de droite) : interrupteurs par rubrique, quantité en stock, catégorie, rayon, TVA ---------- */
const pf = reactive({ open: false, on: {}, qmin: '', qmax: '', cess: 5000, cat: '', rack: '', tva: '' });
const PF_GROUPS = ['Type', 'Péremption', 'Stock', 'Prix'];
const dleft = (p) => (p.ExpiryDate ? daysUntil(p.ExpiryDate) : null);
const tracked = (p) => p.StockTracking === 'YES';
const PF_DEFS = [
  { g: 'Type', k: 'inactive', i: '🗄', l: 'Produits inactifs', t: (p) => p.Status === 'Inactive' },
  { g: 'Type', k: 'rx', i: '℞', l: 'Sur ordonnance', t: (p) => p.PrescriptionRequired === 'YES' },
  { g: 'Type', k: 'ctrl', i: '⚠', l: 'Médicaments contrôlés (listes, stupéfiants)', chip: 'Contrôlés', t: (p) => !!p.DrugSchedule && p.DrugSchedule !== 'NONE' },
  { g: 'Type', k: 'retail', i: '📦', l: 'Avec vente au détail', t: (p) => p.RetailEnabled === 'YES' },
  { g: 'Type', k: 'ref', i: '📖', l: 'Produits du référentiel IGS', chip: 'Référentiel', t: (p) => !!p.GlobalProductID },
  { g: 'Type', k: 'setup', i: '🛠', l: 'Unités par boîte à configurer', chip: 'Unités à configurer', t: (p) => p.UnitSetupRequired === 'YES' },
  { g: 'Type', k: 'incomplete', i: '✎', l: 'Fiche incomplète', t: (p) => (p.MissingFields || []).length > 0 },
  { g: 'Péremption', k: 'exp', i: '⛔', l: 'Périmés', t: (p) => dleft(p) !== null && dleft(p) < 0 },
  { g: 'Péremption', k: 'exp1', i: '⏱', l: 'Périment dans 1 mois', t: (p) => dleft(p) !== null && dleft(p) >= 0 && dleft(p) <= 30 },
  { g: 'Péremption', k: 'exp3', i: '⏱', l: 'Périment dans 3 mois', t: (p) => dleft(p) !== null && dleft(p) >= 0 && dleft(p) <= 90 },
  { g: 'Péremption', k: 'expGt3', i: '📆', l: 'Périment dans plus de 3 mois', t: (p) => dleft(p) !== null && dleft(p) > 90 },
  { g: 'Péremption', k: 'withExp', i: '📅', l: 'Avec date de péremption', t: (p) => !!p.ExpiryDate },
  { g: 'Péremption', k: 'noExp', i: '🚫', l: 'Sans date de péremption', t: (p) => !p.ExpiryDate },
  { g: 'Stock', k: 'alert', i: '⚠', l: 'Sous le seuil de commande', chip: 'Sous le seuil', t: (p) => tracked(p) && num(p.CurrentStock) <= num(p.ReorderLevel) },
  { g: 'Stock', k: 'zero', i: '0', l: 'Stock zéro ou négatif', t: (p) => tracked(p) && num(p.CurrentStock) <= 0 },
  { g: 'Stock', k: 'inStock', i: '✓', l: 'En stock', t: (p) => num(p.CurrentStock) > 0 },
  { g: 'Stock', k: 'untracked', i: '∅', l: 'Stock non suivi', t: (p) => !tracked(p) },
  { g: 'Prix', k: 'cess', i: '💰', l: 'Prix de cession ≥ seuil', t: (p) => num(p.PurchasePrice) >= num(pf.cess) },
  { g: 'Prix', k: 'noCess', i: '❔', l: 'Sans prix de cession', t: (p) => !num(p.PurchasePrice) },
  { g: 'Prix', k: 'noPrice', i: '❔', l: 'Sans prix public', t: (p) => !num(p.SellingPrice) }
];
const pfActive = computed(() => {
  const a = PF_DEFS.filter((d) => pf.on[d.k]).map((d) => ({ k: d.k, t: d.t, chip: d.k === 'cess' ? 'Cession ≥ ' + fmtNum(pf.cess) + ' F' : d.chip || d.l, clr: () => { pf.on[d.k] = false; } }));
  const qmin = pf.qmin === '' || pf.qmin === null ? null : num(pf.qmin), qmax = pf.qmax === '' || pf.qmax === null ? null : num(pf.qmax);
  if (qmin !== null || qmax !== null) a.push({ k: 'qty', chip: 'Stock ' + (qmin !== null ? '≥ ' + qmin : '') + (qmin !== null && qmax !== null ? ' et ' : '') + (qmax !== null ? '≤ ' + qmax : ''),
    t: (p) => (qmin === null || num(p.CurrentStock) >= qmin) && (qmax === null || num(p.CurrentStock) <= qmax), clr: () => { pf.qmin = ''; pf.qmax = ''; } });
  if (pf.cat) a.push({ k: 'cat', chip: pf.cat === '-' ? 'Sans catégorie' : 'Catégorie ' + pf.cat, t: (p) => (pf.cat === '-' ? !p.Category : p.Category === pf.cat), clr: () => { pf.cat = ''; } });
  if (pf.rack) a.push({ k: 'rack', chip: pf.rack === '-' ? 'Sans rayon' : 'Rayon ' + pf.rack, t: (p) => (pf.rack === '-' ? !p.RackLocation : p.RackLocation === pf.rack), clr: () => { pf.rack = ''; } });
  if (pf.tva !== '') a.push({ k: 'tva', chip: pf.tva === '0' ? 'TVA exonéré' : 'TVA ' + pf.tva + ' %', t: (p) => String(num(p.TaxRate)) === pf.tva, clr: () => { pf.tva = ''; } });
  return a;
});
const shownRows = computed(() => {
  const all = rows.value || [];
  const act = pfActive.value;
  return act.length ? all.filter((p) => act.every((f) => f.t(p))) : all;
});
// nombre de produits de chaque interrupteur (calculé seulement panneau ouvert : catalogue de plusieurs milliers d'articles)
const pfCount = computed(() => {
  const c = {};
  if (!pf.open) return c;
  const all = rows.value || [];
  PF_DEFS.forEach((d) => { c[d.k] = all.filter(d.t).length; });
  return c;
});
const pfQ = computed(() => {
  const top = Math.max(10, ...(rows.value || []).map((p) => Math.ceil(num(p.CurrentStock)) || 0));
  const lo = pf.qmin === '' ? 0 : Math.min(num(pf.qmin), top);
  const hi = pf.qmax === '' ? top : Math.min(num(pf.qmax), top);
  return { top, lo, hi };
});
const pfLists = computed(() => {
  const count = (key) => { const m = new Map(); (rows.value || []).forEach((p) => { const v = p[key]; if (v !== '' && v !== null && v !== undefined) m.set(String(v), (m.get(String(v)) || 0) + 1); }); return [...m].map(([v, n]) => ({ v, n })).sort((a, b) => a.v.localeCompare(b.v, 'fr', { numeric: true })); };
  return { cats: pf.open ? count('Category') : [], racks: pf.open ? count('RackLocation') : [], tvas: pf.open ? count('TaxRate').map((t) => ({ ...t, v: String(num(t.v)) })) : [] };
});
function pfReset() { pf.on = {}; pf.qmin = ''; pf.qmax = ''; pf.cat = ''; pf.rack = ''; pf.tva = ''; }

async function load(fresh = false) {
  const r = await ui.run('Chargement...', async () => {
    if (!pos.categories.length) await pos.ensureCatalog().catch(() => {});
    return api.get('/modules/products', fresh === true ? { fresh: 1 } : undefined);
  });
  if (r) rows.value = r.rows;
}
async function remove(p) {
  if (!(await ui.confirm('Supprimer le produit', `Supprimer définitivement <b>${p.ProductName}</b> ? Cette action est irréversible.`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => api.del('/modules/products/' + encodeURIComponent(p.ProductID)));
  if (ok) { ui.toast('Produit supprimé.'); pos.invalidate(); load(); }
}
onMounted(load);
</script>
