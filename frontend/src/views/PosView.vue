<template>
  <div v-if="!pos.loaded" style="display:grid;grid-template-columns:1fr 360px;gap:16px">
    <div><div class="skel" style="height:46px;margin-bottom:14px"></div>
      <div class="prodGrid"><div v-for="i in 10" :key="i" class="skel" style="height:170px"></div></div></div>
    <div class="skel" style="height:480px"></div>
  </div>

  <div v-else class="posWrap">
    <!-- ===== colonne produits ===== -->
    <div class="posLeft">
      <div class="posTop">
        <button v-if="session.canWrite('products')" class="addItemLink" @click="productModal = true"><AppIcon name="plus" :size="15" />NOUVEAU PRODUIT</button>
        <button class="heldChip" @click="heldModal = true"><AppIcon name="hold" :size="14" />En attente : {{ pos.heldCount }}</button>
        <div class="posSearch">
          <span class="lead"><AppIcon name="search" :size="16" /></span>
          <input ref="searchEl" v-model="pos.search" type="text" placeholder="Nom, DCI, code ou code-barres..." @keydown.enter.prevent="barcodeHit">
          <button class="goBtn" @click="barcodeHit"><AppIcon name="search" :size="16" /></button>
        </div>
        <button class="btn sm phoneBtn" :class="scanner.phoneConnected ? 'teal' : 'secondary'" title="Scanner les boîtes avec un téléphone" @click="phoneModal = true">
          <AppIcon name="pos" :size="15" />{{ scanner.phoneConnected ? (scanner.phones.length > 1 ? scanner.phones.length + ' téléphones' : 'Téléphone connecté') + (scanner.count ? ' · ' + scanner.count : '') : 'Téléphone' }}
        </button>
      </div>
      <div v-for="code in scanner.unknown" :key="code" class="unknownBar">
        <AppIcon name="alert" :size="15" /><span>Code scanné inconnu : <b>{{ code }}</b></span>
        <button v-if="session.canWrite('products')" class="btn primary sm" @click="newFromCode(code)"><AppIcon name="plus" :size="13" />Créer le produit</button>
        <button class="btn ghost sm iconOnly" title="Ignorer" @click="scanner.dismissUnknown(code)"><AppIcon name="x" :size="13" /></button>
      </div>
      <PosDayBar ref="dayBar" @open-shift="shiftOpen = { resumePay: false }" @close-shift="shiftClose = pos.openShift" @refresh="refresh" />

      <div class="prodScroll">
        <div class="prodGrid">
          <button v-for="p in shownProducts" :key="p.ProductID" class="prodCard" :style="isOut(p) ? 'opacity:.55' : ''" @click="pos.addToCart(p.ProductID)">
            <span v-if="pos.qtyInCart[p.ProductID]" class="qtyTag" :title="'Dans le panier : ' + describeStock(p, pos.qtyInCart[p.ProductID])">{{ fmtNum(Math.round(pos.qtyInCart[p.ProductID] * 100) / 100) }}</span>
            <span v-else-if="yes(p.PrescriptionRequired)" class="rxTag">Rx</span>
            <span v-if="yes(p.StockTracking)" class="prodStock" :class="{ low: num(p.CurrentStock) <= num(p.ReorderLevel) }" :title="describeStock(p, p.CurrentStock)">{{ stockShort(p) }}</span>
            <span v-if="expiry(p)" class="expTag" :class="expiry(p).cls">{{ expiry(p).txt }}</span>
            <span v-if="yes(p.UnitSetupRequired)" class="setupTag" title="Unités par boîte à configurer sur la fiche avant de vendre cet article"><span aria-hidden="true">⚠</span> À configurer</span>
            <div class="prodImg"><ProductImage :url="p.ImageURL" :category="p.Category" /></div>
            <div class="prodName">{{ p.ProductName }}</div>
            <div v-if="toFix(p)" class="prodPrice" style="color:var(--danger)">Prix à fixer</div>
            <div v-else class="prodPrice">{{ m(p.SellingPrice) }}</div>
            <!-- FEFO : lot qui sort en premier et quantité qui y reste (moins le panier) -->
            <div v-if="F[p.ProductID]" class="prodLot" :class="F[p.ProductID].cls" :title="F[p.ProductID].title">
              <template v-if="F[p.ProductID].exp">Exp. {{ F[p.ProductID].exp }} · </template>reste <b>{{ F[p.ProductID].restTxt }}</b><template v-if="F[p.ProductID].more"> (+{{ F[p.ProductID].more }})</template>
            </div>
            <span v-if="pos.countingLots[p.ProductID]" class="invTag" :title="'Lot en cours d\'inventaire · prévenez ' + pos.countingLots[p.ProductID].counter">⚠ Inventaire</span>
            <!-- vente au détail selon le conditionnement : la boîte s'ouvre automatiquement -->
            <div v-if="PK[p.ProductID].length && !toFix(p)" class="packRow">
              <span class="packBtn box" role="button" :title="'Vendre la boîte entière : ' + m(p.SellingPrice)" @click.stop="pos.addToCart(p.ProductID, 'box')">+ boîte <small>{{ m(p.SellingPrice) }}</small></span>
              <span v-for="u in PK[p.ProductID]" :key="u.key" class="packBtn" role="button" :title="'Vendre à la ' + u.name + ' : ' + m(u.price) + ' (' + u.perBox + ' par boîte)'" @click.stop="pos.addToCart(p.ProductID, u.key)">+ {{ u.name }} <small>{{ m(u.price) }}</small></span>
            </div>
          </button>
          <button v-if="visible.length > limit" class="btn secondary" style="grid-column:1/-1" @click="limit += 60">Afficher {{ visible.length - limit }} de plus...</button>
          <div v-if="!visible.length" class="empty" style="grid-column:1/-1"><div class="eIc"><AppIcon name="search" :size="34" /></div>Aucun produit trouvé. Essayez une autre recherche ou catégorie.</div>
        </div>
      </div>

      <div class="catBar">
        <button v-for="c in catButtons" :key="c.CategoryName" class="catBtn" :class="{ active: pos.category === c.CategoryName }" @click="pos.category = c.CategoryName; limit = 60">
          <span class="cIc"><AppIcon :name="ICONS[c.Icon] ? c.Icon : 'pill'" :size="22" /></span>{{ c.CategoryName }}
        </button>
      </div>
    </div>

    <!-- ===== panier ===== -->
    <div class="cartPanel" :class="{ mOpen: pos.mobileCartOpen }">
      <div class="cartHead">
        <h3>Encaissement</h3>
        <div style="display:flex;gap:6px">
          <button class="btn ghost sm" title="Client" @click="customerModal = true"><AppIcon name="user" :size="14" />{{ pos.customerName === 'Client de passage' ? 'Client de passage' : pos.customerName }}</button>
          <button class="btn ghost sm iconOnly mobileOnly" title="Retour aux produits" @click="pos.mobileCartOpen = false"><AppIcon name="x" :size="15" /></button>
        </div>
      </div>
      <div class="cartCtx">
        <select v-model="pos.orderType">
          <option v-for="o in orderTypes" :key="o" :value="o">{{ o }}</option>
        </select>
        <select v-if="pos.needsCounter" v-model="pos.tableNumber">
          <option value="">Choisir un comptoir...</option>
          <option v-for="t in pos.tables" :key="t.TableID" :value="t.TableNumber" :disabled="t.Status === 'Occupied' && t.CurrentOrderID !== pos.sourceOrderId">
            {{ t.TableNumber }} - {{ t.Area }}{{ t.Status === 'Occupied' && t.CurrentOrderID !== pos.sourceOrderId ? ' (occupé)' : t.Status === 'On Hold' ? ' (réservé)' : '' }}
          </option>
        </select>
      </div>
      <div v-if="pos.sourceOrderId" class="hint" style="padding:6px 16px 0">Commande reprise : <b>{{ pos.sourceOrderId }}</b></div>
      <div v-if="pos.quoteId" class="hint" style="padding:6px 16px 0">Proforma : <b>{{ pos.quoteId }}</b> (transformée en vente à l'encaissement)</div>
      <div v-if="pos.custOrderId" class="hint" style="padding:6px 16px 0">Commande client : <b>{{ pos.custOrderId }}</b> (l'acompte est déduit à l'encaissement)</div>
      <div class="cartCols"><span>Article</span><span style="text-align:center">Qté</span><span style="text-align:right">Montant</span></div>
      <div class="cartItems">
        <div v-if="!pos.cart.length" class="empty"><div class="eIc"><AppIcon name="cart" :size="32" /></div>Panier vide.<br><small>Touchez un produit pour l'ajouter.</small><small v-if="pos.canEditPrice" class="eTip"><AppIcon name="edit" :size="11" /> Le prix d'une ligne se modifie avec son bouton crayon.</small></div>
        <div v-for="c in pos.cart" :key="c.key" class="cartRow">
          <button class="del" title="Retirer" @click="pos.removeLine(c.key)"><AppIcon name="trash" :size="15" /></button>
          <div class="cn" :title="c.name">{{ c.name }}<select v-if="(PK[c.productId] || []).length" class="unitSel" :value="c.unit || 'box'" title="Vendre à la boîte, à la plaquette, au sachet…" @click.stop @change="pos.setUnit(c.key, $event.target.value)"><option value="box">boîte · {{ m(boxPrice(c.productId)) }}</option><option v-for="u in PK[c.productId]" :key="u.key" :value="u.key">{{ u.name }} · {{ m(u.price) }}</option></select><span v-else-if="c.unit && c.unit !== 'box'" class="pill lime" style="margin-left:4px">{{ c.unitName }}</span><span v-if="yes(c.prescriptionRequired)" class="tag-rx">Rx</span><span v-if="c.drugList" class="tag-rx" style="background:var(--danger)">Liste {{ c.drugList }}</span>
            <span class="pRow">
              <button v-if="pos.canEditPrice" type="button" class="pBtn" :class="{ on: c.priceEdited }" :aria-label="'Modifier le prix de ' + c.name + ', actuellement ' + m(c.price) + (c.unitName ? ' le ' + c.unitName : ' la boîte')" title="Modifier le prix" @click.stop="editLine(c)"><AppIcon name="edit" :size="11" />{{ m(c.price) }}<span v-if="c.unitName" class="pU">/{{ c.unitName }}</span></button>
              <span v-else class="pBtn off" title="Modification du prix réservée (Paramètres > Caisse)"><AppIcon name="lock" :size="10" />{{ m(c.price) }}</span>
              <template v-if="c.priceEdited">
                <s class="pOld" :title="'Prix catalogue : ' + m(c.listPrice)"><span class="srOnly">prix catalogue </span>{{ m(c.listPrice) }}</s>
                <span class="pTag">Prix modifié</span>
                <button type="button" class="pUndo" :aria-label="'Rétablir le prix catalogue de ' + c.name" title="Rétablir le prix catalogue" @click.stop="pos.resetPrice(c.key)"><AppIcon name="refresh" :size="10" />Rétablir</button>
              </template>
            </span>
            <small v-if="c.priceEdited && c.priceNote" class="edited">Motif : {{ c.priceNote }}</small>
            <small v-if="lotsOfLine(c)" style="color:var(--muted)">{{ lotsOfLine(c) }}</small>
            <small v-if="c.outOfStock" style="color:var(--warn-ink)">Vendu hors stock (stock logiciel 0)</small>
            <small v-if="pos.countingLots[c.productId]" style="color:var(--warn-ink)">⚠ Lot en cours d'inventaire · prévenez {{ pos.countingLots[c.productId].counter }}</small>
            <small v-if="num(c.itemDiscount)">Remise ligne : {{ m(c.itemDiscount) }}</small>
            <small v-if="pos.insurerId && !c.reimbursable" style="color:var(--warn-ink)">Non pris en charge</small></div>
          <div class="qtyCtl">
            <button @click="pos.setQty(c.key, -1)"><AppIcon name="minus" :size="12" /></button>
            <span class="qv">{{ c.qty }}</span>
            <button @click="pos.setQty(c.key, 1)"><AppIcon name="plus" :size="12" /></button>
          </div>
          <button type="button" class="lp" :class="{ edited: c.priceEdited }" :aria-label="'Montant de la ligne ' + m(c.qty * c.price - num(c.itemDiscount)) + ' : modifier le prix ou la remise'" title="Modifier le prix ou faire une remise" @click="editLine(c)">{{ m(c.qty * c.price - num(c.itemDiscount)) }}<AppIcon name="edit" :size="10" class="lpIc" /></button>
        </div>
      </div>
      <div v-if="pos.editedLines.length" class="priceNotice" role="status">
        <AppIcon name="edit" :size="14" />
        <span><b>{{ pos.editedLines.length }} prix modifié{{ pos.editedLines.length > 1 ? 's' : '' }}</b> ·
          <template v-if="pos.hasPricePerm">tracé{{ pos.editedLines.length > 1 ? 's' : '' }} sur la facture et dans le journal</template>
          <template v-else-if="pos.approvals['price:write']">validé par {{ pos.approvals['price:write'].by }}</template>
          <template v-else>validation d'un responsable demandée à l'encaissement</template></span>
      </div>
      <div class="cartTotals">
        <div v-if="yes(s.AllowDiscount)" class="tRow">
          <span class="tl">Remise
            <select v-model="pos.discountType"><option value="Percent">%</option><option value="Amount">Montant</option></select></span>
          <input v-model.number="pos.discountValue" type="number" min="0" step="any">
        </div>
        <div v-if="hasDiscount && yes(s.DiscountReasonRequired)" class="tRow"><span class="tl">Motif de la remise *</span>
          <select v-model="pos.discountReason" style="max-width:180px"><option value="">Choisir...</option><option v-for="r in discountReasons" :key="r" :value="r">{{ r }}</option></select></div>
        <div class="tRow"><span class="tl">Sous-total</span><b>{{ m(t.subtotal) }}</b></div>
        <div v-if="t.discount" class="tRow"><span class="tl">Remise appliquée</span><b style="color:var(--danger)">-{{ m(t.discount) }}</b></div>
        <div v-if="yes(s.TaxEnabled)" class="tRow"><span class="tl">{{ String(s.PricesIncludeTax ?? 'YES').toUpperCase() !== 'NO' ? 'dont ' : '' }}{{ s.TaxName || 'Taxe' }} <span class="pill lime">{{ taxLabel }}</span></span><b>{{ m(t.tax) }}</b></div>
        <div v-if="yes(s.ServiceChargeEnabled)" class="tRow"><span class="tl">Frais de livraison</span><input v-model.number="pos.serviceCharge" type="number" min="0" step="any"></div>
        <div class="tRow grand"><span class="tl">Total</span><span>{{ m(t.total) }}</span></div>

        <!-- Tiers payant : IPM / assurance / mutuelle -->
        <div v-if="pos.insurers.length" class="tRow tp">
          <span class="tl"><AppIcon name="shield" :size="14" />Tiers payant</span>
          <select :value="pos.insurerId" @change="pos.setInsurer($event.target.value)">
            <option value="">Aucun</option>
            <option v-for="i in pos.insurers" :key="i.InsurerID" :value="i.InsurerID">{{ i.Name }} ({{ i.Type }})</option>
          </select>
        </div>
        <template v-if="pos.insurerId">
          <div class="tRow"><span class="tl">Prise en charge</span><span class="rowFlex" style="gap:4px"><input v-model.number="pos.coverageRate" type="number" min="0" max="100" step="1" style="width:62px"> %</span></div>
          <div class="tRow"><span class="tl">Part assureur</span><b style="color:var(--infoc)">-{{ m(t.insurerShare) }}</b></div>
          <div class="tRow grand"><span class="tl">Part patient</span><span>{{ m(t.patientShare) }}</span></div>
        </template>

        <!-- Montant remis et monnaie, visibles avant la validation -->
        <div class="cashBox">
          <div class="tRow" style="margin:0"><span class="tl"><AppIcon name="wallet" :size="14" />Montant encaissé</span>
            <input v-model="pos.received" type="number" min="0" step="any" placeholder="0" class="recv" @focus="$event.target.select()"></div>
          <div class="tRow changeRow" :class="{ neg: pos.change !== null && pos.change < 0 }" style="margin:0">
            <span class="tl">{{ pos.change !== null && pos.change < 0 ? 'Reste à payer' : 'Monnaie à rendre' }}</span>
            <b>{{ pos.change === null ? '-' : m(Math.abs(pos.change)) }}</b>
          </div>
        </div>
      </div>
      <div class="cartBtns">
        <button class="btn danger" @click="cancelOrder"><AppIcon name="x" :size="15" />Annuler</button>
        <button class="btn secondary" @click="holdOrder"><AppIcon name="pause" :size="15" />{{ session.permissions.canCash === false ? 'Envoyer à la caisse' : 'Mettre en attente' }}</button>
        <button v-if="off.online" class="btn ghost" title="Facture proforma (devis) : aucun stock ne bouge" @click="makeQuote"><AppIcon name="bill" :size="15" />Proforma</button>
        <button v-if="session.permissions.canCash !== false" class="payBtn" @click="openPay"><AppIcon name="check" :size="18" /><span>Encaisser ({{ m(t.patientShare) }})</span></button>
        <div v-else class="fHint" style="text-align:center;margin:4px 0 0">Vous préparez le panier, la caisse encaisse. « Peut aussi encaisser » se coche dans Administration → Équipe.</div>
      </div>
    </div>
  </div>

  <ProductModal v-if="productModal" :product="productDraft" @close="productModal = false; productDraft = null" @saved="onProductSaved" />
  <PhoneScannerModal v-if="phoneModal" @close="phoneModal = false" />
  <HeldOrdersModal v-if="heldModal" @close="heldModal = false" />
  <CustomerPickModal v-if="customerModal" @close="customerModal = false" />
  <PayModal v-if="payModal" @close="payModal = false" @paid="onPaid" @open-shift="payModal = false; shiftOpen = { resumePay: true }" />
  <BillSuccessModal v-if="lastSale" :sale="lastSale" @close="lastSale = null" />
  <ShiftOpenModal v-if="shiftOpen" @close="shiftOpen = null" @opened="onShiftOpened" />
  <ShiftCloseModal v-if="shiftClose" :shift="shiftClose" @close="shiftClose = null" @closed="onShiftClosed" />
  <ShiftSummaryModal v-if="shiftSummary" :id="shiftSummary" @close="shiftSummary = null" />
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch, shallowRef, markRaw, toRaw } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import ProductImage from '../components/ProductImage.vue';
import ProductModal from '../components/ProductModal.vue';
import HeldOrdersModal from '../components/pos/HeldOrdersModal.vue';
import CustomerPickModal from '../components/pos/CustomerPickModal.vue';
import PayModal from '../components/pos/PayModal.vue';
import BillSuccessModal from '../components/pos/BillSuccessModal.vue';
import PhoneScannerModal from '../components/pos/PhoneScannerModal.vue';
import PosDayBar from '../components/pos/PosDayBar.vue';
import ShiftOpenModal from '../components/shifts/ShiftOpenModal.vue';
import ShiftCloseModal from '../components/shifts/ShiftCloseModal.vue';
import ShiftSummaryModal from '../components/shifts/ShiftSummaryModal.vue';
import { useScanner } from '../stores/scanner.js';
import { ICONS } from '../utils/icons.js';
import { usePos } from '../stores/pos.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { useOffline } from '../stores/offline.js';
import { printQuote } from '../utils/print.js';
import { askApproval } from '../utils/approval.js';
import { packLevels, unitInfo, describeStock } from '../utils/packaging.js';
import { money, num, yes, fmtNum, fmtDate, daysUntil, r2 } from '../utils/format.js';

const pos = usePos();
const session = useSession();
const ui = useUi();
const s = computed(() => session.settings || {});
const m = (v) => money(v, s.value);
const t = computed(() => pos.totals);
const searchEl = ref(null);
const limit = ref(60);
const productModal = ref(false);
const heldModal = ref(false);
const customerModal = ref(false);
const payModal = ref(false);
const lastSale = ref(null);
const phoneModal = ref(false);
const productDraft = ref(null);
const dayBar = ref(null);
const shiftOpen = ref(null); // { resumePay } : ouverture demandée depuis l'encaissement -> on y revient ensuite
const shiftClose = ref(null); // session figée au clic : la fenêtre reste montée quand pos.openShift passe à null
const shiftSummary = ref(null);
const owner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
const dayRefresh = () => setTimeout(() => dayBar.value && dayBar.value.refresh(true), 800);
function onShiftOpened() {
  const resume = shiftOpen.value && shiftOpen.value.resumePay;
  shiftOpen.value = null;
  dayRefresh();
  if (resume && pos.cart.length) payModal.value = true;
}
function onShiftClosed(id) {
  shiftClose.value = null;
  dayRefresh();
  if (owner.value) shiftSummary.value = id;
}
const scanner = useScanner();
const off = useOffline();
const toFix = (p) => num(p.SellingPrice) <= 0 && !(p.ProductType === 'Service' || p.ProductType === 'Prestation');
// conditionnements vendables au détail (plaquette, sachet, comprimé...) de chaque produit
const boxPrice = (id) => { const p = pos.product(id); return p ? Number(p.SellingPrice) || 0 : 0; };
const PK = computed(() => Object.fromEntries(pos.products.map((p) => [p.ProductID, packLevels(p).map((l, i) => unitInfo(p, 'L' + (i + 1)))])));
/** Badge de stock : boîtes entières, « + » si une boîte est ouverte (détail au survol). */
function stockShort(p) {
  const v = num(p.CurrentStock);
  if (!packLevels(p).length || Math.abs(v - Math.round(v)) < 1e-6) return fmtNum(v);
  return Math.floor(v + 1e-6) + '+';
}
const hasDiscount = computed(() => num(pos.discountValue) > 0 || pos.cart.some((c) => num(c.itemDiscount) > 0));
const discountReasons = computed(() => session.listOpts('Discount Reason', ['Fidélité', 'Personnel', 'Geste commercial', 'Produit abîmé', 'Accord du propriétaire']));
function needReason() {
  if (hasDiscount.value && yes(s.value.DiscountReasonRequired) && !pos.discountReason) { ui.toast('Choisissez le motif de la remise.', true); return true; }
  return false;
}
async function makeQuote() {
  if (!pos.cart.length) { ui.toast('Le panier est vide.', true); return; }
  if (needReason()) return;
  const r = await ui.run('Création de la proforma...', () => api.post('/quotes', pos.payload()));
  if (!r) return;
  const ch = await ui.ask({ title: 'Proforma ' + r.quote.QuoteID, icon: 'bill', message: `Devis de <b>${m(r.quote.GrandTotal)}</b> valable jusqu'au ${fmtDate(r.quote.ValidUntil)}. Aucun stock n'a bougé.`,
    buttons: [{ label: 'Garder le panier', value: 'keep', cls: 'secondary' }, { label: 'Imprimer et vider', value: 'print', cls: 'primary' }] });
  printQuote(r.quote, s.value);
  if (ch === 'print') pos.resetCart();
}
// produit inconnu scanné par le téléphone : fiche pré-remplie avec le code-barres
function newFromCode(code) { productDraft.value = { Barcode: code }; productModal.value = true; scanner.dismissUnknown(code); }

onMounted(async () => {
  if (!pos.loaded) { try { await pos.load(); } catch (e) { ui.error(e); } }
  document.addEventListener('keydown', onKey);
});
onBeforeUnmount(() => document.removeEventListener('keydown', onKey));
/*
 * Recherche rapide : chaque article a son texte de recherche calculé une fois par chargement du catalogue (minuscules,
 * sans accents, nom + DCI + code + code-barres + laboratoire...), hors réactivité. Une frappe ne parcourt plus que des
 * chaînes simples (quelques ms pour 7 000 articles) au lieu de relire chaque champ de chaque article. La saisie est
 * prise en compte après une courte pause (120 ms) ; Entrée (code-barres) agit tout de suite.
 */
const fold = (v) => String(v ?? '').toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '');
const SEARCH_FIELDS = ['ProductName', 'DCI', 'ProductCode', 'Barcode', 'Brand', 'Category', 'SubCategory', 'SizeVolume'];
const searchIndex = shallowRef([]);
let codeIndex = new Map();
watch([() => pos.products, () => pos.products.length], () => {
  const codes = new Map();
  searchIndex.value = markRaw(pos.products.map((p) => {
    const r = toRaw(p);
    [r.Barcode, r.ProductCode].forEach((c) => { const k = String(c || '').trim().toLowerCase(); if (k && !codes.has(k)) codes.set(k, p); });
    return { p, cat: r.Category, hay: fold(SEARCH_FIELDS.map((k) => r[k] || '').join(' ')) };
  }));
  codeIndex = codes;
}, { immediate: true });
const query = ref(String(pos.search || '').trim());
let queryTimer = null;
watch(() => pos.search, (v) => {
  limit.value = 60;
  clearTimeout(queryTimer);
  const q = String(v || '').trim();
  if (!q) { query.value = ''; return; }
  queryTimer = setTimeout(() => { query.value = q; }, 120);
});
onBeforeUnmount(() => clearTimeout(queryTimer));

const orderTypes = computed(() => session.listOpts('Order Type', ['Vente directe', 'Comptoir', 'Livraison', 'Retrait']));
const catButtons = computed(() => [{ CategoryName: 'Tous', Icon: 'layers' }, ...pos.categories]);
const visible = computed(() => {
  // recherche mot par mot, dans n'importe quel ordre et sans accents (« aclav 1g » trouve « ACLAV SACHET 1G/125MG »)
  const words = fold(query.value).split(/s+/).filter(Boolean);
  const cat = pos.category;
  const out = [];
  for (const x of searchIndex.value) {
    if (cat !== 'Tous' && x.cat !== cat) continue;
    if (words.length && !words.every((w) => x.hay.includes(w))) continue;
    out.push(x.p);
  }
  // articles en stock d'abord : le catalogue de base compte des milliers d'articles jamais reçus
  const inStock = (p) => num(toRaw(p).CurrentStock) > 0;
  return out.sort((a, b) => inStock(b) - inStock(a));
});
const shownProducts = computed(() => visible.value.slice(0, limit.value));
const taxLabel = computed(() => {
  const rates = [...new Set(pos.cart.map((c) => (c.taxRate === null || c.taxRate === undefined || c.taxRate === '' ? num(s.value.DefaultTaxRate) : num(c.taxRate))))];
  return rates.length > 1 ? 'taux mixtes' : (rates.length ? rates[0] : num(s.value.DefaultTaxRate)) + ' %';
});

const isOut = (p) => yes(p.StockTracking) && num(p.CurrentStock) <= 0 && !yes(s.value.AllowNegativeStock);
/** Répartit les boîtes du panier sur les lots dans l'ordre FEFO (péremption la plus proche d'abord). */
function allocate(p) {
  let need = pos.qtyInCart[p.ProductID] || 0;
  return (p.Lots || []).map((l) => {
    const take = Math.min(num(l.Qty), need);
    need = Math.round((need - take) * 10000) / 10000;
    return { ...l, take, rest: Math.round((num(l.Qty) - take) * 10000) / 10000 };
  });
}
function fefo(p) {
  if (!yes(p.StockTracking) || !(p.Lots || []).length) return null;
  const lots = allocate(p);
  const i = lots.findIndex((l) => l.rest > 0.00001);
  if (i === -1) return { lotNo: '', exp: 'tout est dans le panier', rest: 0, more: 0, cls: 'out', title: '' };
  const l = lots[i];
  const d = daysUntil(l.ExpiryDate);
  return { lotNo: l.LotNo || 'sans n°', exp: l.ExpiryDate ? l.ExpiryDate.slice(5, 7) + '/' + l.ExpiryDate.slice(2, 4) : '', rest: l.rest, restTxt: packLevels(p).length ? describeStock(p, l.rest) : fmtNum(l.rest), more: lots.length - i - 1, cls: d !== null && d <= 90 ? 'near' : '',
    title: 'Lots dans l\'ordre FEFO :\n' + lots.slice(i).map((x) => `${x.ExpiryDate ? 'Exp. ' + x.ExpiryDate : 'sans date'} · reste ${packLevels(p).length ? describeStock(p, x.rest) : fmtNum(x.rest)}`).join('\n') };
}
// lot FEFO des seuls articles affichés (pas des milliers du catalogue) : recalculé au changement de panier ou d'affichage
const F = computed(() => Object.fromEntries(shownProducts.value.map((p) => [p.ProductID, fefo(p)])));
/** Ligne du panier : lots pris (FEFO) et ce qui reste dans le lot en cours. */
function lotsOfLine(c) {
  const p = pos.product(c.productId);
  if (!p || !(p.Lots || []).length) return '';
  const lots = allocate(p).filter((l) => l.take > 0);
  if (!lots.length) return '';
  const last = lots[lots.length - 1];
  const fx = (v) => (packLevels(p).length ? describeStock(p, v) : fmtNum(v));
  const ex = (l) => (l.ExpiryDate ? 'exp. ' + l.ExpiryDate.slice(5, 7) + '/' + l.ExpiryDate.slice(2, 4) : 'sans date');
  return 'FEFO : ' + lots.map((l) => `${ex(l)} ×${fx(l.take)}`).join(', ') + ` · reste ${fx(last.rest)}`;
}
function expiry(p) {
  const d = daysUntil(p.ExpiryDate);
  if (d === null) return null;
  if (d < 0) return { cls: 'exp', txt: 'PÉRIMÉ' };
  if (d <= num(s.value.NearExpiryDays || 90)) return { cls: 'near', txt: 'Exp. ' + d + ' j' };
  return null;
}

function barcodeHit() {
  const q = String(pos.search || '').trim().toLowerCase();
  if (!q) return;
  // Entrée : pas d'attente de la pause de saisie
  clearTimeout(queryTimer);
  query.value = String(pos.search || '').trim();
  const hit = codeIndex.get(q);
  if (hit) { pos.addToCart(hit.ProductID); pos.search = ''; searchEl.value && searchEl.value.focus(); }
  else if (visible.value.length === 1) { pos.addToCart(visible.value[0].ProductID); pos.search = ''; }
}

async function refresh() {
  await ui.run('Actualisation de la caisse...', async () => { await pos.load(true); ui.toast('Caisse actualisée.'); });
}


const PRICE_REASONS = ['Prix étiquette', 'Prix négocié', 'Geste commercial', 'Erreur de prix catalogue', 'Alignement sur la concurrence'];
const SCOPE_SALE = 'Cette vente seulement';
const SCOPE_CATALOG = 'Cette vente et la fiche article (nouveau prix catalogue)';

/**
 * Modifier le prix d'une ligne (et/ou sa remise). Le prix modifié vaut pour cette vente : le prix catalogue reste sur la
 * ligne, le motif et le valideur sont tracés. Sans le droit « Modifier les prix », un responsable valide avec son PIN.
 * Avec le droit, le nouveau prix peut aussi être enregistré sur la fiche article (historique des prix).
 */
async function editLine(c) {
  const priceOk = pos.canEditPrice && (off.online || pos.hasPricePerm);
  const unitLabel = c.unitName || 'boîte';
  const fields = [];
  if (priceOk) {
    fields.push({ key: 'price', label: 'Prix unitaire (' + unitLabel + ')', type: 'number', value: c.price,
      hint: 'Prix catalogue : ' + m(c.listPrice) + (pos.hasPricePerm ? '' : ' · validation d\'un responsable (PIN) si le prix change') });
    fields.push({ key: 'note', label: 'Motif du prix modifié', value: c.priceNote || '', options: PRICE_REASONS, placeholder: 'Ex. prix étiquette' });
    if (pos.hasPricePerm && off.online && (!c.unit || c.unit === 'box' || c.unit === 'L1')) fields.push({ key: 'scope', label: 'Appliquer à', type: 'select', value: SCOPE_SALE, options: [SCOPE_SALE, SCOPE_CATALOG] });
  }
  if (yes(s.value.AllowDiscount)) fields.push({ key: 'disc', label: 'Remise sur la ligne (montant)', type: 'number', value: c.itemDiscount || 0 });
  if (!fields.length) { ui.toast(pos.canEditPrice ? 'Hors ligne : seul un utilisateur ayant le droit « Modifier les prix » peut changer un prix.' : 'Modification du prix et remises non autorisées.', true); return; }
  const why = !pos.canEditPrice ? ' · modification du prix réservée (Paramètres)' : !priceOk ? ' · hors ligne : prix modifiable seulement avec le droit « Modifier les prix »' : '';
  const f = await ui.form({ title: c.name, icon: 'edit', okLabel: 'Appliquer', fields, message: 'Quantité ' + fmtNum(c.qty) + ' ' + unitLabel + (c.qty > 1 ? 's' : '') + why });
  if (!f) return;
  if (f.price !== undefined && String(f.price).trim() !== '') {
    const np = Math.round(num(f.price));
    if (!(np >= 0) || String(f.price).trim() === '' || Number.isNaN(Number(f.price))) { ui.toast('Prix invalide.', true); return; }
    const note = String(f.note || '').trim();
    const toCatalog = f.scope === SCOPE_CATALOG;
    if (Math.abs(np - num(c.listPrice)) > 0.001) {
      if (!note) { ui.toast('Indiquez le motif du prix modifié (il figure dans le journal et le rapport « Prix modifiés »).', true); return; }
      if (toCatalog) {
        const r = await ui.run('Nouveau prix de l\'article...', () => api.put('/products/' + encodeURIComponent(c.productId) + '/sale-price', { price: np, unit: c.unit || 'box', reason: note }));
        if (!r) return;
        pos.applyCatalogPrice(c.productId, c.unit || 'box', np);
        ui.toast('Nouveau prix catalogue de ' + c.name + ' : ' + m(np) + '.');
      } else {
        if (!pos.hasPricePerm && !pos.approvals['price:write']) {
          const a = await askApproval('price:write', c.name + ' : ' + m(c.listPrice) + ' → ' + m(np) + ' (' + note + ').');
          if (!a) return;
          pos.setApproval('price:write', a.token, a.by);
        }
        pos.setPrice(c.key, np, note);
      }
    } else {
      pos.setPrice(c.key, np, '');
    }
  }
  if (f.disc !== undefined) {
    const n = r2(f.disc);
    if (n < 0 || n > c.qty * c.price) { ui.toast('Remise invalide.', true); return; }
    c.itemDiscount = n;
  }
}

async function cancelOrder() {
  if (!pos.cart.length && !pos.sourceOrderId) { pos.resetCart(); return; }
  const msg = pos.sourceOrderId ? `Annuler la commande reprise <b>${pos.sourceOrderId}</b> et vider le panier ?` : 'Retirer tous les articles du panier ?';
  if (!(await ui.confirm('Annuler la commande', msg, 'Oui, annuler', true))) return;
  if (pos.sourceOrderId) {
    const reasons = session.listOpts('Void Reason', ['Client a renoncé']);
    const reason = await ui.prompt('Motif d\'annulation', 'Motif', reasons[0], { options: reasons });
    if (reason === null) return;
    const ok = await ui.run('Annulation...', async () => {
      const r = await api.post('/orders/' + encodeURIComponent(pos.sourceOrderId) + '/cancel', { reason });
      pos.heldOrders = r.heldOrders;
      return true;
    });
    if (!ok) return;
    pos.invalidate();
    ui.toast('Commande annulée.');
  }
  pos.resetCart();
  if (!pos.loaded) await pos.load();
}

async function holdOrder() {
  if (!pos.cart.length) { ui.toast('Le panier est vide.', true); return; }
  if (pos.needsCounter && !pos.tableNumber) { ui.toast('Choisissez un comptoir pour ce type de commande.', true); return; }
  if (needReason()) return;
  // Correction : on peut désormais renoncer (l'ancienne version mettait en attente même sur « Annuler »)
  const choice = await ui.ask({
    title: 'Mettre en attente', icon: 'hold',
    message: 'Enregistrer cette commande' + (pos.needsCounter ? ` sur le comptoir <b>${pos.tableNumber}</b>` : '') + ' ?<br>Vous pouvez aussi envoyer un ticket à la file de dispensation.',
    buttons: [{ label: 'Retour', value: null, cls: 'ghost' }, { label: 'En attente', value: 'hold', cls: 'secondary' }, { label: 'En attente + ticket', value: 'kot', cls: 'primary' }]
  });
  if (!choice) return;
  await ui.run('Enregistrement...', async () => {
    const r = await api.post('/orders/hold', pos.payload({ sendKot: choice === 'kot', orderId: pos.sourceOrderId }));
    pos.heldOrders = r.heldOrders;
    ui.toast(`Commande ${r.orderId} enregistrée${r.kotNumbers.length ? ' | Ticket : ' + r.kotNumbers.join(', ') : ''}.`);
    pos.resetCart();
    await pos.load(true);
  });
}

function openPay() {
  if (!pos.cart.length) { ui.toast('Le panier est vide.', true); return; }
  if (needReason()) return;
  if (pos.needsCounter && !pos.tableNumber) { ui.toast('Choisissez un comptoir pour ce type de commande.', true); return; }
  payModal.value = true;
}

function onPaid(r) {
  payModal.value = false;
  pos.applySale(r.items);
  if (pos.sourceOrderId) pos.heldOrders = pos.heldOrders.filter((o) => o.OrderID !== pos.sourceOrderId);
  const wasCounter = !!pos.sourceOrderId;
  pos.resetCart();
  if (wasCounter) pos.load(true).catch(() => {});
  lastSale.value = r;
  dayRefresh();
}

async function onProductSaved() {
  productModal.value = false;
  productDraft.value = null;
  await ui.run('Actualisation...', () => pos.load(true));
}

const onKey = (e) => {
  if (e.key === 'F4' && pos.cart.length && !(window.__modalStack || []).length) { e.preventDefault(); openPay(); }
};
</script>

<style scoped>
/* prix d'une ligne : bouton visible (crayon), prix catalogue barré, badge et retour au prix catalogue */
.pRow { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; margin-top: 3px; }
.pBtn { display: inline-flex; align-items: center; gap: 3px; min-height: 24px; padding: 1px 7px; border: 1px dashed var(--line2); border-radius: 7px; background: var(--card); color: var(--ink); font: inherit; font-size: 11px; font-weight: 700; cursor: pointer; }
.pBtn:hover, .pBtn:focus-visible { border-style: solid; border-color: var(--price); color: var(--price); }
.pBtn.on { border-style: solid; border-color: var(--warn-ink); color: var(--warn-ink); background: var(--warn-bg); }
.pBtn.off { cursor: default; color: var(--muted); border-style: solid; }
.pU { font-weight: 500; color: var(--muted); }
.pOld { font-size: 10.5px; color: var(--muted); }
.pTag { padding: 1px 6px; border-radius: 999px; background: var(--warn-bg); color: var(--warn-ink); border: 1px solid var(--warn-ink); font-size: 9.5px; font-weight: 800; letter-spacing: .2px; text-transform: uppercase; }
.pUndo { display: inline-flex; align-items: center; gap: 2px; min-height: 24px; padding: 0 6px; border: none; border-radius: 6px; background: none; color: var(--brand); font: inherit; font-size: 10.5px; font-weight: 700; text-decoration: underline; cursor: pointer; }
.pUndo:hover, .pUndo:focus-visible { background: var(--softer); }
.cartRow .lp { display: inline-flex; align-items: center; justify-content: flex-end; gap: 3px; border: none; background: none; padding: 4px 2px; border-radius: 7px; font: inherit; font-weight: 700; font-size: 13px; color: inherit; }
.cartRow .lp:focus-visible { outline: 2px solid var(--brand); outline-offset: 1px; }
.cartRow .lp.edited { color: var(--warn-ink); }
.lpIc { opacity: .45; flex: none; }
.cartRow .lp:hover .lpIc, .cartRow .lp:focus-visible .lpIc { opacity: 1; }
.priceNotice { display: flex; align-items: center; gap: 7px; margin: 6px 12px 0; padding: 6px 10px; border-radius: 9px; background: var(--warn-bg); border: 1px solid var(--warn-ink); color: var(--ink); font-size: 11.5px; }
.priceNotice :deep(svg) { color: var(--warn-ink); flex: none; }
.eTip { display: flex; align-items: center; justify-content: center; gap: 4px; margin-top: 6px; color: var(--muted); }
.tp select { width: auto; max-width: 190px; padding: 5px 7px; border-radius: 8px; font-size: 12.5px; }
.edited { color: var(--infoc) !important; font-weight: 700 !important; }
.cashBox { background: var(--softer); border: 1px solid var(--line); border-radius: 12px; padding: 9px 10px; margin-top: 8px; display: grid; gap: 7px; }
.cashBox .recv { width: 110px !important; font-size: 15px !important; font-weight: 800; text-align: right; }
.quick { display: flex; gap: 5px; flex-wrap: wrap; }
.quick button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 8px; padding: 4px 8px; font-size: 11.5px; font-weight: 700; }
.changeRow b { font-family: 'Sora', sans-serif; font-size: 17px; color: var(--price); }
.changeRow.neg b, .changeRow.neg .tl { color: var(--danger); }
.phoneBtn { min-height: 40px; border-radius: 99px; }
.prodLot { font-size: 10.5px; color: var(--muted); margin-top: 3px; line-height: 1.3; }
.prodLot b { color: var(--ink); font-weight: 800; }
.prodLot.near, .prodLot.near b { color: var(--warn-ink); }
.prodLot.out, .prodLot.out b { color: var(--danger); }
.packRow { display: flex; gap: 4px; flex-wrap: wrap; margin-top: 5px; }
.packBtn { background: var(--brand); color: #fff; font-size: 10.5px; font-weight: 800; border-radius: 99px; padding: 3px 8px; cursor: pointer; }
.packBtn small { opacity: .85; font-weight: 600; }
.packBtn.box { background: var(--ink, #1f2937); }
.unitSel { margin-left: 4px; font-size: 11px; font-weight: 700; padding: 1px 4px; border-radius: 8px; border: 1px solid var(--line, #d0d5dd); background: #eef8d8; max-width: 150px; }
.packBtn:hover { filter: brightness(1.1); }
.unitBtn { position: absolute; left: 8px; bottom: 8px; background: var(--brand); color: #fff; font-size: 10.5px; font-weight: 800; border-radius: 99px; padding: 3px 8px; }
.invTag { position: absolute; left: 8px; top: 34px; background: var(--warn-bg); color: var(--warn-ink); font-size: 10px; font-weight: 800; border-radius: 6px; padding: 2px 5px; }
.unknownBar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; background: var(--warn-bg); color: var(--warn-ink); border-radius: 11px; padding: 7px 10px; margin-bottom: 8px; font-size: 13px; }
.unknownBar span { flex: 1; }
.mobileOnly { display: none; }
@media (max-width: 900px) { .mobileOnly { display: inline-flex; } }
</style>
