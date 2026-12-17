<template>
  <AppModal title="Fin de caisse : commande et BL" icon="truck" size="xl" sticky @close="$emit('close')">
    <div class="topBar">
      <label class="sessLbl">Caisse
        <select v-model="sid" :disabled="!sessions.length">
          <option v-for="s in sessions" :key="s.id" :value="s.id">{{ cap(s.label) }}</option>
        </select>
      </label>
      <div class="seg">
        <button type="button" :class="{ on: tab === 'restock' }" @click="tab = 'restock'"><AppIcon name="cart" :size="13" />Commander les ventes</button>
        <button type="button" :class="{ on: tab === 'bl' }" @click="tab = 'bl'"><AppIcon name="truck" :size="13" />BL de la caisse<b v-if="blBadge" class="badge">{{ blBadge }}</b></button>
      </div>
    </div>
    <div v-if="!sessions.length && loaded" class="empty" style="padding:18px">Aucune caisse récente.</div>

    <!-- ============ commande de fin de caisse ============ -->
    <template v-else-if="tab === 'restock'">
      <p class="fHint" style="margin-top:0">Les produits vendus pendant la caisse sont proposés au réassort, en boîtes entières (boîtes vendues et boîtes ouvertes pour le détail, retours déduits), chez leur dernier fournisseur.
        Ce qui est déjà commandé pour cette caisse est déduit ; un produit qui atteint son stock maximum n'est pas proposé. Un bon de commande brouillon est préparé par fournisseur{{ canPurchase ? '' : ' ; il est vérifié et envoyé par un responsable (Approvisionnement)' }}.</p>
      <div v-if="rs && rs.orders.length" class="doneBox">
        <AppIcon name="check" :size="15" /><span>Déjà préparé pour cette caisse :
          <template v-for="(o, i) in rs.orders" :key="o.id">{{ i ? ' · ' : ' ' }}<b>{{ o.number }}</b> {{ o.supplierName }} ({{ ORDER_FR[o.status] || o.status }}, {{ m(o.totalTtc) }})</template></span>
        <button v-if="canPurchase" class="btn ghost sm" type="button" @click="go('/procurement', { tab: 'orders' })">Ouvrir les bons de commande</button>
      </div>
      <div v-if="!rs" class="empty" style="padding:18px">Chargement…</div>
      <div v-else-if="!rs.rows.length" class="empty" style="padding:18px"><div class="eIc"><AppIcon name="cart" :size="26" /></div>Aucun produit suivi en stock vendu pendant cette caisse.</div>
      <template v-else>
        <div class="rowFlex" style="gap:10px;flex-wrap:wrap;align-items:flex-end;margin-bottom:8px">
          <div class="field" style="margin:0;min-width:240px"><label>Fournisseur des produits sans fournisseur habituel</label>
            <select v-model="defSupplier"><option value="">À choisir</option><option v-for="s in rs.suppliers" :key="s.id" :value="s.id">{{ s.name }}</option></select></div>
          <label class="chk"><input v-model="onlyProposed" type="checkbox"> Seulement les produits à commander</label>
        </div>
        <div class="tScroll"><table class="dt">
          <thead><tr><th>Produit</th><th>Vendu</th><th class="num">En stock</th><th class="num">En commande</th><th class="num">À commander</th><th>Fournisseur</th></tr></thead>
          <tbody>
            <tr v-for="r in shown" :key="r.productId" :class="{ off: !num(r.qty) }">
              <td><b>{{ r.productName }}</b><small v-if="r.reason" class="sub">{{ r.reason }}</small></td>
              <td>{{ soldTxt(r) }}<small v-if="r.consumedBoxes !== r.soldBoxes" class="sub">{{ r.consumedBoxes }} boîte{{ r.consumedBoxes > 1 ? 's' : '' }} sortie{{ r.consumedBoxes > 1 ? 's' : '' }}</small></td>
              <td class="num">{{ r.stockBoxes }}<small v-if="r.reorderMax" class="sub">max {{ r.reorderMax }}</small></td>
              <td class="num">{{ r.pendingBoxes || '-' }}</td>
              <td class="num"><input v-model.number="r.qty" type="number" min="0" step="1" style="width:70px;text-align:right" :aria-label="'Boîtes à commander de ' + r.productName"></td>
              <td><select v-model="r.supplier" :aria-label="'Fournisseur de ' + r.productName"><option value="">{{ defSupplier ? 'Par défaut (' + supName(defSupplier) + ')' : 'À choisir' }}</option><option v-for="s in rs.suppliers" :key="s.id" :value="s.id">{{ s.name }}</option></select></td>
            </tr>
          </tbody>
        </table></div>
        <div class="sumChips" style="margin-top:10px">
          <div v-for="g in plan" :key="g.supplierId" class="sumChip">{{ supName(g.supplierId) }}<b>{{ g.lines.length }} ligne(s) · {{ m(g.total) }}</b></div>
          <div v-if="unassigned" class="sumChip warn">Sans fournisseur<b>{{ unassigned }}</b></div>
        </div>
      </template>
    </template>

    <!-- ============ BL de la caisse ============ -->
    <template v-else>
      <p class="fHint" style="margin-top:0">Avant de clôturer : saisissez les BL reçus pendant la caisse. Une commande envoyée se réceptionne avec son BL prérempli (quantités restantes et prix) : il reste à pointer les boîtes, les lots et les péremptions.</p>
      <div v-if="!canPurchase" class="annBar warning" style="margin-bottom:10px"><AppIcon name="info" :size="15" /><span>La saisie des BL demande le droit « Commandes fournisseurs et BL ». Le titulaire peut vous l'accorder (Administration › Équipe et droits).</span></div>
      <div v-if="!bl" class="empty" style="padding:18px">Chargement…</div>
      <template v-else>
        <div v-if="canPurchase" class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:10px">
          <button class="btn primary sm" type="button" @click="go('/purchasing', { tab: 'purchases', new: '1' })"><AppIcon name="plus" :size="13" />Saisir un BL</button>
          <button class="btn secondary sm" type="button" @click="go('/purchasing', { tab: 'import' })"><AppIcon name="upload" :size="13" />Charger un BL (PDF, CSV, Excel)</button>
        </div>
        <h4 class="secT">Commandes attendues ({{ bl.awaited.length }})</h4>
        <div v-if="!bl.awaited.length" class="fHint">Aucune commande envoyée en attente de livraison.</div>
        <table v-else class="dt">
          <thead><tr><th>Commande</th><th>Fournisseur</th><th>Envoyée</th><th class="num">Reste à livrer</th><th></th></tr></thead>
          <tbody><tr v-for="o in bl.awaited" :key="o.id">
            <td><b>{{ o.number }}</b><small v-if="o.session" class="sub">Réassort de la {{ o.session }}</small></td>
            <td>{{ o.supplierName }}</td>
            <td>{{ dt(o.sentAt) }}<small v-if="o.expectedAt" class="sub">attendue le {{ fmtDate(o.expectedAt) }}</small></td>
            <td class="num">{{ o.remainingBoxes }} boîte{{ o.remainingBoxes > 1 ? 's' : '' }}<small class="sub">{{ o.status === 'PARTIAL' ? 'reçue en partie' : o.lines + ' ligne(s)' }}</small></td>
            <td><button v-if="canPurchase" class="btn primary sm" type="button" :disabled="busy" @click="receive(o)">Saisir le BL</button></td>
          </tr></tbody>
        </table>
        <h4 class="secT">Brouillons de BL ({{ bl.drafts.length }})</h4>
        <div v-if="!bl.drafts.length" class="fHint">Aucun brouillon.</div>
        <table v-else class="dt">
          <thead><tr><th>Fournisseur</th><th>N° BL</th><th class="num">Lignes</th><th class="num">Total</th><th>Par</th><th></th></tr></thead>
          <tbody><tr v-for="d in bl.drafts" :key="d.id">
            <td>{{ d.supplierName || 'Fournisseur à choisir' }}</td><td>{{ d.reference || '-' }}</td><td class="num">{{ d.lines }}</td><td class="num">{{ m(d.totalTtc) }}</td>
            <td>{{ d.updatedBy || '-' }}<small class="sub">{{ dt(d.updatedAt) }}</small></td>
            <td><button v-if="canPurchase" class="btn secondary sm" type="button" @click="go('/purchasing', { tab: 'purchases', draft: d.id })">Reprendre</button></td>
          </tr></tbody>
        </table>
        <h4 class="secT">BL saisis pendant la caisse ({{ bl.deliveries.length }})</h4>
        <div v-if="!bl.deliveries.length" class="fHint">Aucun BL saisi pendant cette caisse.</div>
        <table v-else class="dt">
          <thead><tr><th>Achat</th><th>Fournisseur</th><th>N° BL</th><th class="num">Lignes</th><th class="num">Total TTC</th><th>Par</th></tr></thead>
          <tbody><tr v-for="d in bl.deliveries" :key="d.id">
            <td><b>{{ d.number }}</b><small v-if="d.orderNumber" class="sub">commande {{ d.orderNumber }}</small></td>
            <td>{{ d.supplierName }}</td><td>{{ d.reference || '-' }}</td>
            <td class="num">{{ d.lines }}<small v-if="d.awaitingLines" class="sub warnTxt">{{ d.awaitingLines }} à compléter</small></td>
            <td class="num">{{ m(d.totalTtc) }}</td><td>{{ d.createdBy || '-' }}<small class="sub">{{ dt(d.createdAt) }}</small></td>
          </tr></tbody>
        </table>
      </template>
    </template>

    <template #footer>
      <template v-if="tab === 'restock' && rs && rs.rows.length">
        <button class="btn ghost" type="button" @click="$emit('close')">Fermer</button>
        <button class="btn primary" type="button" :disabled="busy || !plan.length" @click="createOrders"><AppIcon name="check" :size="15" />Préparer {{ plan.length > 1 ? 'les ' + plan.length + ' bons de commande' : 'le bon de commande' }}</button>
      </template>
      <button v-else class="btn primary" type="button" @click="$emit('close')">Fermer</button>
    </template>
  </AppModal>
</template>

<script setup>
// Fin de caisse : commande des produits vendus pendant la caisse (BC brouillons par fournisseur) et point sur les BL
// (commandes attendues à réceptionner avec un BL prérempli, brouillons, BL saisis pendant la caisse).
import { ref, computed, watch, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { java } from '../../api.js';
import { usePos } from '../../stores/pos.js';
import { useUi } from '../../stores/ui.js';
import { useSession } from '../../stores/session.js';
import { money, fmtDate } from '../../utils/format.js';

const props = defineProps({ sessionId: { type: String, default: '' }, initialTab: { type: String, default: 'restock' } });
const emit = defineEmits(['close']);
const router = useRouter();
const pos = usePos();
const ui = useUi();
const session = useSession();
const ORDER_FR = { DRAFT: 'brouillon', SENT: 'envoyée', PARTIAL: 'reçue en partie', RECEIVED: 'reçue', CANCELLED: 'annulée' };
const m = (v) => money(v, session.settings);
const num = (v) => (Number.isFinite(Number(v)) ? Math.max(0, Math.round(Number(v))) : 0);
const cap = (t) => (t ? t.charAt(0).toUpperCase() + t.slice(1) : '');
const dt = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' }) : '-');
const canPurchase = computed(() => session.isAdmin || ((session.permissions && session.permissions.javaPermissions) || []).includes('purchase:manage'));

const tab = ref(props.initialTab === 'bl' ? 'bl' : 'restock');
const sessions = ref([]);
const loaded = ref(false);
const sid = ref('');
const rs = ref(null);
const bl = ref(null);
const busy = ref(false);
const defSupplier = ref('');
const onlyProposed = ref(false);

const supName = (id) => { const s = rs.value && rs.value.suppliers.find((x) => x.id === id); return s ? s.name : '?'; };
function soldTxt(r) {
  const p = pos.product(r.productId);
  const unit = String((p && p.UnitName) || 'unité').trim() || 'unité';
  const pl = (w, k) => (k > 1 && !/[sxz]$/i.test(w) ? w + 's' : w);
  const parts = [];
  if (r.soldBoxes) parts.push(r.soldBoxes + ' ' + pl('boîte', r.soldBoxes));
  if (r.soldUnits) parts.push(r.soldUnits + ' ' + pl(unit, r.soldUnits));
  return parts.join(' + ') || '0';
}
const shown = computed(() => (rs.value ? rs.value.rows.filter((r) => !onlyProposed.value || num(r.qty) > 0) : []));
/** Lignes à commander groupées par fournisseur (celui de la ligne, sinon le fournisseur par défaut). */
const plan = computed(() => {
  if (!rs.value) return [];
  const by = {};
  rs.value.rows.forEach((r) => {
    const q = num(r.qty);
    const s = r.supplier || defSupplier.value;
    if (!q || !s) return;
    (by[s] = by[s] || { supplierId: s, lines: [], total: 0 }).lines.push({ productId: r.productId, quantity: q, unitPrice: r.unitPrice || null });
    by[s].total += q * (r.unitPrice || 0);
  });
  return Object.values(by);
});
const unassigned = computed(() => (rs.value ? rs.value.rows.filter((r) => num(r.qty) && !(r.supplier || defSupplier.value)).length : 0));
const blBadge = computed(() => (bl.value ? bl.value.awaited.length + bl.value.drafts.length : 0));

async function loadSessions() {
  try {
    sessions.value = (await java.get('/stock/controls/sessions')) || [];
    const mine = pos.openShift && pos.openShift.ShiftUUID;
    sid.value = props.sessionId || (sessions.value.find((s) => s.id === mine) || sessions.value.find((s) => s.closedAt) || sessions.value[0] || {}).id || '';
    if (props.sessionId && !sessions.value.some((s) => s.id === props.sessionId)) sessions.value.unshift({ id: props.sessionId, label: 'caisse choisie' });
  } catch (e) { ui.error(e); } finally { loaded.value = true; }
}
async function loadRestock() {
  if (!sid.value) return;
  rs.value = null;
  try {
    const r = await java.get('/purchasing/session/' + sid.value + '/restock');
    r.rows.forEach((x) => { x.qty = x.proposedBoxes; x.supplier = x.supplierId || ''; });
    rs.value = r;
    onlyProposed.value = r.rows.some((x) => !x.proposedBoxes) && r.rows.some((x) => x.proposedBoxes);
  } catch (e) { ui.error(e); }
}
async function loadBl() {
  if (!sid.value) return;
  bl.value = null;
  try { bl.value = await java.get('/purchasing/session/' + sid.value + '/deliveries'); } catch (e) { ui.error(e); }
}
watch(sid, () => { loadRestock(); loadBl(); });
onMounted(async () => { if (!pos.products.length) pos.ensureCatalog().catch(() => {}); await loadSessions(); });

async function createOrders() {
  if (unassigned.value && !(await ui.confirm('Produits sans fournisseur', unassigned.value + ' produit(s) n\'ont pas de fournisseur : ils ne seront pas commandés. Choisissez un fournisseur par défaut pour les inclure.', 'Continuer sans eux'))) return;
  busy.value = true;
  try {
    const list = await java.post('/purchasing/session/' + sid.value + '/restock', { orders: plan.value });
    const txt = list.map((o) => o.number + ' (' + o.supplierName + ')').join(', ');
    ui.toast((list.length > 1 ? 'Bons de commande préparés : ' : 'Bon de commande préparé : ') + txt + (canPurchase.value ? '. Vérifiez-les puis envoyez-les depuis Approvisionnement.' : '. Un responsable les envoie depuis Approvisionnement.'));
    await loadRestock();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
/** Réception d'une commande : saisie du BL préremplie (fournisseur, quantités restantes, prix), reliée à la commande. */
async function receive(o) {
  busy.value = true;
  try {
    const full = await java.get('/purchasing/orders/' + o.id);
    const lines = (full.lines || []).map((l) => ({ productId: l.productId, qty: Math.max(0, (l.quantity || 0) - (l.receivedQty || 0)), rate: l.unitPrice })).filter((l) => l.qty > 0);
    sessionStorage.setItem('igs.blPrefill', JSON.stringify({ supplierId: o.supplierId, orderId: o.id, orderNumber: o.number, invoiceNo: '', notes: 'BL de la commande ' + o.number, lines }));
    go('/purchasing', { tab: 'purchases' });
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
function go(path, query) { emit('close'); router.push({ path, query }); }
</script>

<style scoped>
.topBar { display: flex; gap: 10px 16px; flex-wrap: wrap; align-items: center; margin-bottom: 10px; }
.sessLbl { display: flex; gap: 8px; align-items: center; font-weight: 700; font-size: 13px; }
.sessLbl select { max-width: 420px; }
.seg { display: inline-flex; border: 1px solid var(--line2); border-radius: 10px; overflow: hidden; }
.seg button { display: inline-flex; gap: 6px; align-items: center; border: none; background: var(--card); padding: 7px 12px; font: inherit; font-size: 13px; font-weight: 700; color: var(--muted); cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; }
.badge { background: var(--warn-bg); color: var(--warn-ink); border-radius: 99px; padding: 0 7px; font-size: 11.5px; }
.doneBox { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; padding: 9px 12px; border-radius: 12px; background: #e9f8ee; color: #136c35; margin-bottom: 10px; font-size: 13px; }
.doneBox span { flex: 1; min-width: 240px; }
.sub { display: block; color: var(--muted); font-size: 11.5px; font-weight: 400; }
tr.off td { opacity: .6; }
.secT { margin: 14px 0 6px; }
.warnTxt { color: var(--warn-ink) !important; }
.chk { display: inline-flex; gap: 6px; align-items: center; font-size: 13px; }
</style>
