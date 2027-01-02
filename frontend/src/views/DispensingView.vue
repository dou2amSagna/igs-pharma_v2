<template>
  <PageHead title="File de dispensation" :sub="tab === 'lines' ? 'Chaque produit vendu dans la caisse en cours, une ligne par vente, avec le stock du logiciel avant et après.' : tab === 'sold' ? 'Produits vendus dans la caisse en cours : détail des ventes, recherche par produit, annulation d\'une ligne ou de la vente. Les factures des caisses clôturées sont dans Factures.' : 'Tickets de préparation : À préparer → En préparation → Prêt → Délivré.'">
    <label class="switch" title="Actualisation automatique toutes les 30 s"><input v-model="auto" type="checkbox"><span class="tr"></span>Auto</label>
    <button v-if="tab !== 'tickets'" class="btn secondary" :disabled="!board" @click="printSold"><AppIcon name="print" :size="15" />Imprimer la liste</button>
    <button class="btn secondary" @click="reload()"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div class="rowFlex" style="gap:6px;margin-bottom:12px">
    <button class="btn sm" :class="tab === 'sold' ? 'primary' : 'secondary'" @click="tab = 'sold'"><AppIcon name="list" :size="13" />Ventes de la caisse en cours</button>
    <button class="btn sm" :class="tab === 'lines' ? 'primary' : 'secondary'" title="Une ligne par produit et par vente, avec le stock avant et après" @click="tab = 'lines'"><AppIcon name="pill" :size="13" />Liste par produit</button>
    <button class="btn sm" :class="tab === 'tickets' ? 'primary' : 'secondary'" @click="tab = 'tickets'; loadTickets()"><AppIcon name="kot" :size="13" />Tickets de préparation</button>
  </div>

  <!-- ===================== ventes et produits vendus de la caisse en cours ===================== -->
  <template v-if="tab !== 'tickets'">
    <div v-if="!board" class="skel" style="height:300px"></div>
    <template v-else>
      <div v-if="!board.sessions.length" class="empty"><div class="eIc"><AppIcon name="pos" :size="34" /></div>Aucune caisse ouverte en ce moment. Les ventes apparaissent ici dès l'ouverture de la caisse ; celles des caisses clôturées sont dans Caisse & sessions.</div>
      <template v-else>
        <div class="sessBar">
          <button v-if="board.sessions.length > 1" class="sessChip" :class="{ on: !sess }" @click="sess = ''"><b>Toutes les caisses en cours</b><small>{{ board.sessions.length }} ouverte(s)</small></button>
          <button v-for="x in board.sessions" :key="x.id" class="sessChip" :class="{ on: sess === x.id || board.sessions.length === 1 }" @click="sess = sess === x.id ? '' : x.id">
            <b>Caisse {{ x.number }}</b><small>ouverte par {{ x.mine ? 'vous' : x.cashier }}{{ x.team ? ' · ' + x.team : '' }} · depuis {{ hm(x.openedAt) }}</small></button>
        </div>

        <div class="card" style="margin:10px 0"><div class="cardBody slBar">
          <input v-model="q" type="search" placeholder="N° de vente, client, ou produit (nom, lot)" class="slQ">
          <select v-model="cashier"><option value="">Tous les vendeurs</option><option v-for="c in cashiers" :key="c">{{ c }}</option></select>
          <select v-model="mode"><option value="">Tous les modes</option><option v-for="mo in modes" :key="mo">{{ mo }}</option></select>
          <div class="rowFlex" style="gap:4px;flex-wrap:wrap">
            <button v-for="(l, k) in ST" :key="k" class="btn sm" :class="st === k ? 'primary' : 'secondary'" @click="st = k">{{ l }}</button>
          </div>
          <div v-if="tab === 'sold'" class="rowFlex" style="gap:4px;margin-left:auto">
            <button class="btn sm" :class="view === 'sales' ? 'primary' : 'secondary'" @click="view = 'sales'">Par vente</button>
            <button class="btn sm" :class="view === 'products' ? 'primary' : 'secondary'" @click="view = 'products'">Cumul par produit</button>
          </div>
        </div></div>

        <div class="sumChips">
          <div class="sumChip">Ventes<b>{{ stats.n }}</b></div>
          <div class="sumChip">Produits vendus<b>{{ fmtNum(stats.items) }}</b><small>{{ stats.refs }} référence(s)</small></div>
          <div v-if="seesRevenue" class="sumChip">Total encaissé<b>{{ m(stats.total) }}</b></div>
          <div v-if="stats.discount" class="sumChip">Remises<b>{{ m(stats.discount) }}</b></div>
          <div class="sumChip">Annulées<b :style="{ color: stats.voids ? 'var(--danger)' : '' }">{{ stats.voids }}</b></div>
          <div class="sumChip">Lignes retournées<b>{{ stats.lines }}</b></div>
          <div v-if="stats.refunds" class="sumChip">Remboursé<b>{{ m(stats.refunds) }}</b></div>
          <div v-if="prod" class="sumChip slPh">« {{ prod.names.slice(0, 3).join(', ') }}{{ prod.names.length > 3 ? '…' : '' }} »<b>{{ fmtNum(prod.qty) }} vendu(s) · {{ m(prod.amt) }}</b><small>dans {{ prod.n }} vente(s)</small></div>
        </div>

        <!-- liste par produit : une ligne par produit et par vente -->
        <ProductLinesTable v-if="tab === 'lines'" :rows="productLines" title="Produits vendus · caisse en cours" empty-text="Aucun produit vendu pour ces critères." />

        <!-- par vente -->
        <div v-else-if="view === 'sales'" class="tScroll"><table class="dt slT">
          <thead><tr><th></th><th>N° vente</th><th>Heure</th><th>Client</th><th>Vendu par</th><th class="num">Lignes</th><th class="num">Total</th><th>Mode</th><th>Statut</th><th>Actions</th></tr></thead>
          <tbody>
            <tr v-if="!rows.length"><td colspan="10"><div class="empty">Aucune vente pour ces critères.</div></td></tr>
            <template v-for="b in rows" :key="b.id">
              <tr :class="{ slOpen: isOpen(b) }" style="cursor:pointer" @click="open[b.id] = !open[b.id]">
                <td><span class="slChev" :class="{ on: isOpen(b) }">›</span></td><td><b>{{ b.no }}</b><small v-if="b.corrections.length" class="slFix" title="Vente corrigée"> · corrigée</small></td><td>{{ hm(b.at) }}</td>
                <td>{{ b.customer }}<br v-if="b.phone"><small v-if="b.phone" style="color:var(--muted)">{{ b.phone }}</small></td><td>{{ b.cashier }}</td>
                <td class="num">{{ b.lines.length }}<small v-if="b.lines.some((l) => l.returned)" style="color:var(--danger)"> ({{ b.lines.filter((l) => l.returned).length }} ret.)</small></td>
                <td class="num"><b :style="b.status === 'void' ? 'text-decoration:line-through;color:var(--muted)' : ''">{{ m(b.total) }}</b></td>
                <td>{{ b.mode }}</td>
                <td><span class="pill" :class="STC[b.status]">{{ STL[b.status] }}</span></td>
                <td @click.stop><div class="rowBtns">
                  <button class="rowBtn" title="Voir et imprimer le ticket" @click="viewId = b.id"><AppIcon name="print" :size="14" /></button>
                  <button v-if="canFix(b)" class="rowBtn" title="Corriger la vente : quantité, ligne retirée, article oublié" @click="fixSale(b)"><AppIcon name="edit" :size="14" /></button>
                  <button v-if="b.status !== 'void' && canAct" class="rowBtn del" title="Annuler toute la vente" @click="voidSale(b)"><AppIcon name="x" :size="14" /></button>
                </div></td>
              </tr>
              <tr v-if="isOpen(b)" class="slDet"><td></td><td colspan="9">
                <table class="slLines"><thead><tr><th>Produit</th><th>Lot</th><th class="num">Qté</th><th class="num">Prix</th><th class="num">Remise</th><th class="num">Montant</th><th></th></tr></thead>
                  <tbody><tr v-for="l in b.lines" :key="l.lineId" :class="{ hit: hit(l), vd: l.returned >= l.qty || b.status === 'void' }">
                    <td><b>{{ l.name }}</b><span v-if="l.unit"> ({{ l.unit }})</span><span v-if="l.rx" class="tag-rx">Rx</span>
                      <div v-if="l.returned" class="slVoid">{{ l.returned }} retourné(s)</div>
                      <div v-if="l.listPrice != null && l.listPrice !== l.price" class="slVoid" style="color:var(--warn-ink)">prix modifié (catalogue {{ fmtNum(l.listPrice) }})</div></td>
                    <td>{{ l.lots.join(', ') || '—' }}</td><td class="num">{{ l.qty }}</td><td class="num">{{ fmtNum(l.price) }}</td>
                    <td class="num">{{ l.disc ? fmtNum(l.disc) : '' }}</td><td class="num"><b>{{ fmtNum(l.amount) }}</b></td>
                    <td><button v-if="b.status !== 'void' && l.returned < l.qty && canAct" class="btn ghost sm" @click="returnLine(b, l)">Annuler la ligne</button></td>
                  </tr></tbody></table>
                <div class="slInfo">
                  <span v-if="b.discount">Remise : {{ m(b.discount) }}</span>
                  <span v-if="b.insurer">Tiers payant : {{ m(b.insurer) }} · patient {{ m(b.patient) }}</span>
                  <span>Payé : {{ b.pays.map((p) => p.mode + ' ' + fmtNum(p.amount)).join(' + ') || '—' }}</span>
                  <span v-if="b.status === 'void'" style="color:var(--danger)">Annulée{{ b.voidedBy ? ' par ' + b.voidedBy : '' }}{{ b.voidedAt ? ' à ' + hm(b.voidedAt) : '' }} · {{ b.voidReason }}</span>
                  <span v-for="r in b.refunds" :key="r.number" style="color:var(--danger)">Avoir {{ r.number }} : {{ m(r.amount) }} ({{ r.mode }}) à {{ hm(r.at) }} par {{ r.by }} · {{ r.reason }}</span>
                  <span v-for="(c, i) in b.corrections" :key="'c' + i" style="color:var(--warn-ink)">Corrigée à {{ hm(c.at) }} par {{ c.by }} : {{ m(c.before) }} → {{ m(c.after) }} · {{ c.reason }}</span>
                  <button v-if="canFix(b)" class="btn ghost sm" @click="fixSale(b)"><AppIcon name="edit" :size="13" />Corriger la vente</button>
                </div>
              </td></tr>
            </template>
          </tbody>
        </table></div>

        <!-- cumul par produit -->
        <div v-else class="tScroll"><table class="dt">
          <thead><tr><th>Produit</th><th class="num">Quantité vendue</th><th class="num">Retournée</th><th class="num">Montant</th><th class="num">Ventes</th><th>Lots</th><th>Vendeur(s)</th></tr></thead>
          <tbody>
            <tr v-if="!products.length"><td colspan="7"><div class="empty">Aucun produit pour ces critères.</div></td></tr>
            <tr v-for="p in products" :key="p.key" :class="{ hit: q && p.hit }">
              <td><b>{{ p.name }}</b><span v-if="p.unit"> ({{ p.unit }})</span></td><td class="num"><b>{{ fmtNum(p.qty) }}</b></td>
              <td class="num">{{ p.returned || '' }}</td><td class="num">{{ m(p.amount) }}</td><td class="num">{{ p.sales }}</td>
              <td>{{ [...p.lots].join(', ') || '—' }}</td><td>{{ [...p.cashiers].join(', ') }}</td>
            </tr>
          </tbody>
        </table></div>
        <p v-if="tab === 'sold'" class="fHint">Corriger la vente (crayon) : vente mal saisie (mauvaise quantité, article en trop, article oublié). Le stock et le paiement suivent, le titulaire est prévenu. Chaque vendeur corrige ses propres ventes tant que la caisse est ouverte, et la personne qui a ouvert la caisse les corrige toutes ; après la clôture, c'est le titulaire (droit « Valider les caisses »).
          Annuler une ligne : l'article est retourné (avoir), remboursé comme le client a payé et remis en stock. Annuler une vente ou une ligne demande le droit « annuler des ventes », sinon la validation d'un responsable (PIN). Mis à jour à {{ hm(board.at) }}.</p>
      </template>
    </template>
  </template>

  <!-- ===================== tickets de préparation ===================== -->
  <template v-else>
    <div class="rowFlex" style="margin-bottom:10px">
      <select v-model="show" style="width:auto" @change="loadTickets"><option value="active">En cours uniquement</option><option value="all">Inclure les délivrés</option></select>
    </div>
    <div class="kotGrid">
      <div v-if="!tickets" class="skel" style="height:200px;grid-column:1/-1"></div>
      <div v-else-if="!tickets.length" class="empty" style="grid-column:1/-1"><div class="eIc"><AppIcon name="kot" :size="34" /></div>Aucun ticket dans cette vue.</div>
      <div v-for="k in tickets" :key="k.KOTID" class="kotCard" :style="{ '--kc': KC[k.Status] || 'var(--warnc)' }">
        <div class="kTop"><span class="kNo">{{ k.KOTNo }}</span><StatusPill :status="k.Status" /></div>
        <div style="font-size:12px;color:var(--muted)">{{ fmtDate(k.DateTime) }}<template v-if="k.TableNumber"> | Comptoir <b style="color:var(--ink)">{{ k.TableNumber }}</b></template><template v-if="k.BillID"> | Facture {{ k.BillID }}</template></div>
        <div class="kotItems">
          <div v-for="(it, i) in items(k)" :key="i" class="ki"><span><b>{{ it.qty }}x</b> {{ it.name }}<span v-if="it.rx" class="tag-rx">Rx</span><small v-if="it.notes"> ({{ it.notes }})</small></span></div>
        </div>
        <div class="kotFoot">
          <button v-if="session.canWrite('kot') && FLOW[k.Status]" class="btn primary sm" @click="setStatus(k, FLOW[k.Status])"><AppIcon name="chevr" :size="13" />{{ statusLabel(FLOW[k.Status]) }}</button>
          <button v-if="session.canWrite('kot') && !['Served', 'Cancelled'].includes(k.Status)" class="btn secondary sm" @click="setStatus(k, 'Cancelled')">Annuler</button>
          <button class="btn ghost sm" @click="printTicket(k, session.settings)"><AppIcon name="print" :size="13" />Imprimer</button>
        </div>
      </div>
    </div>
  </template>

  <BillViewModal v-if="viewId" :bill-id="viewId" @close="viewId = ''" />
  <SaleFixModal v-if="fix" :sale="fix" @close="fix = null" @done="fixed" />
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onBeforeUnmount } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import StatusPill from '../components/StatusPill.vue';
import BillViewModal from '../components/BillViewModal.vue';
import SaleFixModal from '../components/shifts/SaleFixModal.vue';
import ProductLinesTable from '../components/shifts/ProductLinesTable.vue';
import { productLine } from '../utils/saleLines.js';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtNum, fmtDate, num, statusLabel } from '../utils/format.js';
import { printTicket, printList } from '../utils/print.js';
import { askApproval, approvalNeeded } from '../utils/approval.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const hm = (s) => String(s || '').slice(11, 16);
const tab = ref('sold');
const auto = ref(true);
let timer = null;
const seesRevenue = computed(() => session.permissions.seesRevenue !== false);
const canAct = computed(() => session.canWrite('kot'));
const javaPerms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const hasPerm = (p) => session.isAdmin || javaPerms.value.includes(p);

/* ------------------------------------------------ produits vendus (caisses en cours) */
const board = ref(null);
const sess = ref('');
const q = ref('');
const cashier = ref('');
const mode = ref('');
const st = ref('all');
const view = ref('sales');
const open = reactive({});
const viewId = ref('');
const ST = { all: 'Toutes', ok: 'Validées', part: 'Partiellement annulées', void: 'Annulées' };
const STL = { ok: 'Validée', part: 'Partiellement annulée', void: 'Annulée' };
const STC = { ok: 'ok', part: 'warn', void: 'bad' };

async function loadBoard(silent) {
  try { board.value = await api.get('/dispensing/open-sessions'); } catch (e) { if (!silent) ui.error(e); }
}
const inSess = computed(() => (board.value ? board.value.sales.filter((b) => !sess.value || b.sessionId === sess.value) : []));
const cashiers = computed(() => [...new Set(inSess.value.map((b) => b.cashier).filter(Boolean))]);
const modes = computed(() => [...new Set(inSess.value.flatMap((b) => [b.mode, ...b.pays.map((p) => p.mode)]).filter(Boolean))]);
const qn = computed(() => q.value.trim().toLowerCase());
const hit = (l) => !!qn.value && [l.name, ...l.lots].some((v) => v && String(v).toLowerCase().includes(qn.value));
const rows = computed(() => inSess.value.filter((b) => {
  if (cashier.value && b.cashier !== cashier.value) return false;
  if (mode.value && b.mode !== mode.value && !b.pays.some((p) => p.mode === mode.value)) return false;
  if (st.value !== 'all' && b.status !== st.value) return false;
  if (!qn.value) return true;
  return [b.no, b.customer, b.phone, b.cashier].some((v) => v && String(v).toLowerCase().includes(qn.value)) || b.lines.some(hit);
}));
const isOpen = (b) => !!open[b.id] || (!!qn.value && b.lines.some(hit));
const live = (b) => b.status !== 'void';
const netQty = (l) => Math.max(0, l.qty - l.returned);
const lineNet = (l) => (l.qty ? Math.round(l.amount * netQty(l) / l.qty) : 0);
const stats = computed(() => {
  const ok = rows.value.filter(live);
  const refs = new Set();
  let items = 0;
  ok.forEach((b) => b.lines.forEach((l) => { if (netQty(l)) { items += netQty(l); refs.add(l.name + '|' + l.unit); } }));
  return {
    n: rows.value.length, items, refs: refs.size, total: ok.reduce((a, b) => a + num(b.total) - num(b.refunded), 0),
    discount: ok.reduce((a, b) => a + num(b.discount), 0), voids: rows.value.filter((b) => b.status === 'void').length,
    lines: rows.value.reduce((a, b) => a + b.lines.filter((l) => l.returned).length, 0), refunds: rows.value.reduce((a, b) => a + num(b.refunded), 0)
  };
});
const prod = computed(() => {
  if (!qn.value) return null;
  let qty = 0, amt = 0, n = 0;
  const names = new Set();
  rows.value.filter(live).forEach((b) => {
    let found = false;
    b.lines.forEach((l) => { if (hit(l) && netQty(l)) { qty += netQty(l); amt += lineNet(l); names.add(l.name); found = true; } });
    if (found) n++;
  });
  return names.size ? { qty, amt, n, names: [...names] } : null;
});
// regroupement par produit : quantité nette (hors retours et ventes annulées), montant, ventes, lots, caissiers
const products = computed(() => {
  const map = new Map();
  rows.value.filter(live).forEach((b) => b.lines.forEach((l) => {
    const key = (l.productId || l.name) + '|' + l.unit;
    const p = map.get(key) || { key, name: l.name, unit: l.unit, qty: 0, returned: 0, amount: 0, sales: 0, lots: new Set(), cashiers: new Set(), hit: false };
    p.qty += netQty(l); p.returned += l.returned; p.amount += lineNet(l); p.sales++;
    l.lots.forEach((x) => p.lots.add(x)); if (b.cashier) p.cashiers.add(b.cashier); if (hit(l)) p.hit = true;
    map.set(key, p);
  }));
  let list = [...map.values()];
  if (qn.value) list = list.filter((p) => p.hit || p.name.toLowerCase().includes(qn.value));
  return list.sort((a, b) => b.qty - a.qty || a.name.localeCompare(b.name));
});

// une ligne par produit et par vente ; une recherche de produit ne garde que ses lignes
const productLines = computed(() => rows.value.flatMap((b) => {
  const found = b.lines.filter(hit);
  return (found.length ? found : b.lines).map((l) => productLine(b, { ...l, id: l.lineId, retail: !!l.unit }, (pos.product(l.productId) || {}).UnitName));
}));

/** Appel avec validation d'un responsable si le serveur la demande (droit « annuler des ventes »). */
async function withApproval(label, call) {
  let token = null;
  for (let i = 0; i < 4; i++) {
    ui.loading(true, label);
    try {
      return await call(token);
    } catch (e) {
      ui.loading(false);
      const perm = approvalNeeded(e);
      if (!perm) { ui.error(e); return null; }
      const a = await askApproval(perm, e.code === 'APPROVAL_INVALID' ? 'La validation précédente a expiré : à refaire.' : '');
      if (!a) return null;
      token = a.token;
    } finally {
      ui.loading(false);
    }
  }
  return null;
}
async function voidSale(b) {
  const reasons = session.listOpts('Void Reason', ['Erreur de saisie']);
  const f = await ui.form({ title: 'Annuler la vente ' + b.no, icon: 'alert', okLabel: 'Annuler la vente',
    message: `Toute la vente (${m(b.total)}) est annulée : le stock est remis à jour et le client remboursé.`,
    fields: [{ key: 'reason', label: 'Motif *', value: reasons[0], options: reasons, required: true }] });
  if (!f) return;
  const ok = await withApproval('Annulation...', (token) => api.post('/dispensing/sales/' + encodeURIComponent(b.id) + '/void', { reason: f.reason, approvalToken: token }));
  if (ok) { ui.toast('Vente ' + b.no + ' annulée.'); pos.invalidate(); loadBoard(); }
}
async function returnLine(b, l) {
  const reasons = session.listOpts('Refund Reason', ['Produit retourné', 'Erreur de délivrance']);
  const left = l.qty - l.returned;
  const fields = [];
  if (left > 1) fields.push({ key: 'qty', label: 'Quantité à annuler (sur ' + left + ')', type: 'number', value: left, required: true });
  fields.push({ key: 'reason', label: 'Motif *', value: reasons[0], options: reasons, required: true });
  fields.push({ key: 'restock', label: 'Remettre en stock ?', type: 'select', options: ['Oui', 'Non (produit abîmé, ouvert...)'], value: 'Oui' });
  const f = await ui.form({ title: 'Annuler la ligne « ' + l.name + ' »', icon: 'alert', okLabel: 'Annuler la ligne',
    message: `Vente ${b.no} : l'article est retourné (avoir) et remboursé comme le client a payé.`, fields });
  if (!f) return;
  const qty = left > 1 ? Math.round(num(f.qty)) : 1;
  if (!(qty >= 1 && qty <= left)) { ui.toast('Quantité invalide (1 à ' + left + ').', true); return; }
  const r = await withApproval('Annulation de la ligne...', (token) => api.post('/dispensing/sales/' + encodeURIComponent(b.id) + '/return-line',
    { lineId: l.lineId, qty, reason: f.reason, restock: f.restock === 'Oui', approvalToken: token }));
  if (r) { ui.toast('Ligne annulée : avoir ' + r.creditNote.number + ' (' + m(r.creditNote.total) + ').'); pos.invalidate(); loadBoard(); }
}
/* correction d'une vente : le vendeur, les siennes ; celui qui a ouvert la caisse, toutes ; le titulaire, même après la clôture */
const fix = ref(null);
const mineSession = (id) => !!(board.value && board.value.sessions.some((x) => x.id === id && x.mine));
const canFix = (b) => b.status !== 'void' && b.kind !== 'QUOTE' && (hasPerm('cash:validate') || (hasPerm('pos:sell') && (mineSession(b.sessionId) || (!!b.cashierId && b.cashierId === (session.user && session.user.id)))));
async function fixSale(b) {
  const r = await ui.run('Chargement de la vente...', () => api.get('/sales/' + encodeURIComponent(b.id) + '/fix'));
  if (!r) return;
  if (r.sale.status !== 'COMPLETED') { ui.toast('Cette vente n\'est plus encaissée (annulée) : elle ne se corrige pas.', true); loadBoard(); return; }
  fix.value = r.sale;
}
function fixed() { fix.value = null; pos.invalidate(); loadBoard(); }
function printSold() {
  const sub = (sess.value ? board.value.sessions.filter((x) => x.id === sess.value).map((x) => x.number + ' · ouverte par ' + x.cashier).join('') : board.value.sessions.map((x) => x.number).join(', '))
    + (q.value ? ' · recherche « ' + q.value + ' »' : '') + (cashier.value ? ' · ' + cashier.value : '') + (mode.value ? ' · ' + mode.value : '');
  if (tab.value === 'lines') {
    const list = productLines.value.slice().sort((a, b) => String(a.at).localeCompare(String(b.at)));
    printList('Produits vendus, une ligne par vente', sub, ['N° de vente', 'Produit', 'PPU', 'Heure', 'Quantité vendue', 'Stock avant', 'Stock après', 'Vendu par'],
      list.map((l) => [l.saleNo, l.name + (l.state === 'Vendu' ? '' : ' — ' + l.state), fmtNum(l.ppu), hm(l.at), l.qtyText, l.beforeText, l.afterText, l.seller]), session.settings, { num: [2, 4, 5, 6], landscape: true });
  } else if (view.value === 'products') {
    printList('Produits vendus · caisse en cours', sub, ['Produit', 'Quantité', 'Retournée', 'Montant', 'Ventes', 'Lots'],
      products.value.map((p) => [p.name + (p.unit ? ' (' + p.unit + ')' : ''), fmtNum(p.qty), p.returned || '', fmtNum(p.amount), p.sales, [...p.lots].join(', ')]), session.settings, { num: [1, 2, 3, 4] });
  } else {
    const out = [];
    rows.value.forEach((b) => {
      out.push([b.no + ' · ' + hm(b.at), b.customer, b.cashier, b.mode, STL[b.status], fmtNum(b.total)]);
      b.lines.forEach((l) => out.push(['   ' + l.qty + ' × ' + l.name + (l.unit ? ' (' + l.unit + ')' : '') + (l.returned ? ' — ' + l.returned + ' retourné(s)' : ''), l.lots.join(', '), '', '', '', fmtNum(l.amount)]));
    });
    printList('Produits vendus · caisse en cours', sub, ['Vente / produit', 'Client / lot', 'Vendu par', 'Mode', 'Statut', 'Montant'], out, session.settings, { num: [5], landscape: true });
  }
}

/* ------------------------------------------------ tickets de préparation */
const FLOW = { Pending: 'Preparing', Preparing: 'Ready', Ready: 'Served' };
const KC = { Pending: 'var(--warnc)', Preparing: 'var(--infoc)', Ready: 'var(--okc)', Served: 'var(--muted)', Cancelled: 'var(--danger)' };
const tickets = ref(null);
const show = ref('active');
const items = (k) => { try { return JSON.parse(k.ItemsJSON || '[]'); } catch (e) { return []; } };
async function loadTickets(silent) {
  try { const r = await api.get('/kots', { activeOnly: show.value === 'active' }); tickets.value = r.rows; } catch (e) { if (silent !== true) ui.error(e); }
}
async function setStatus(k, status) {
  const ok = await ui.run('Mise à jour du ticket...', () => api.post('/kots/' + encodeURIComponent(k.KOTID) + '/status', { status }));
  if (ok) loadTickets();
}

const reload = (silent) => (tab.value === 'tickets' ? loadTickets(silent) : loadBoard(silent));
const startTimer = () => { clearInterval(timer); if (auto.value) timer = setInterval(() => reload(true), 30000); };
watch(auto, startTimer);
onMounted(() => { loadBoard(); startTimer(); });
onBeforeUnmount(() => clearInterval(timer));
</script>

<style scoped>
.sessBar { display: flex; gap: 8px; flex-wrap: wrap; }
.sessChip { display: grid; gap: 2px; text-align: left; padding: 8px 12px; border: 1.5px solid var(--line2); border-radius: 12px; background: var(--card); color: var(--ink); font-size: 12.5px; }
.sessChip small { color: var(--muted); font-size: 11px; }
.sessChip.on { border-color: var(--brand); box-shadow: 0 0 0 2px var(--brand) inset; background: var(--softer); }
.slBar { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.slQ { flex: 1 1 260px; min-width: 200px; }
.slBar select { width: auto; }
.slChev { display: inline-block; transition: transform .15s; font-weight: 700; color: var(--muted); }
.slChev.on { transform: rotate(90deg); }
.slOpen > td { background: var(--softer); }
.slDet > td { background: var(--softer); padding-top: 0; }
.slLines { width: 100%; border-collapse: collapse; margin: 4px 0 6px; font-size: 12.5px; }
.slLines th { text-align: left; font-size: 10.5px; text-transform: uppercase; color: var(--muted); padding: 4px 6px; }
.slLines td { padding: 5px 6px; border-top: 1px solid var(--line); }
.slLines tr.hit td, tr.hit td { background: var(--warn-bg); }
.slLines tr.vd td { color: var(--muted); text-decoration: line-through; }
.slLines tr.vd td:last-child, .slLines tr.vd .slVoid { text-decoration: none; }
.slVoid { font-size: 11px; color: var(--danger); text-decoration: none; }
.slInfo { display: flex; flex-wrap: wrap; gap: 6px 16px; font-size: 12px; color: var(--muted); margin-bottom: 8px; }
.slPh b { white-space: normal; }
.rowBtns { display: flex; gap: 4px; }
.slFix { color: var(--warn-ink); font-weight: 600; }
</style>
