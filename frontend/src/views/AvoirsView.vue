<template>
  <PageHead title="Avoirs clients" sub="Produit manquant déjà payé (ou avec acompte) : le client repart avec un bon d'avoir. Dès que le produit rentre en stock, prévenez-le sur WhatsApp ou appelez-le, puis remettez-le à la caisse ou faites-le livrer.">
    <button v-if="pos.cart.length && canWrite" class="btn secondary" @click="openNew(true)"><AppIcon name="cart" :size="15" />Depuis le panier</button>
    <button v-if="canWrite" class="btn secondary" @click="openMoney()"><AppIcon name="wallet" :size="15" />Avoir en argent</button>
    <button v-if="canWrite" class="btn primary" @click="openNew(false)"><AppIcon name="plus" :size="15" />Nouvel avoir</button>
  </PageHead>

  <div v-if="!off.online" class="offNote"><b>Hors ligne</b> : les avoirs se créent et se suivent sur ce poste (paiement, client prévenu, remise à la caisse, annulation) ; numéro BAV définitif au retour du réseau.
    Le bouton WhatsApp demande internet sur le téléphone ou l'ordinateur. Un avoir créé pendant la coupure pour un nouveau client se remet à la caisse une fois le réseau revenu.</div>
  <div v-if="ready.length" class="avBan"><span>🔔</span><div><b>{{ ready.length }} avoir(s) disponible(s) : prévenez les clients</b><small>{{ ready.map((a) => a.customerName).slice(0, 4).join(', ') }}{{ ready.length > 4 ? '…' : '' }}</small></div><button class="btn primary sm" @click="f = 'ready'">Voir</button></div>
  <div class="avTool">
    <div class="slSearch"><AppIcon name="search" :size="16" /><input v-model="q" type="search" placeholder="Client, téléphone, produit, n° d'avoir"></div>
    <div class="shChips"><button v-for="x in FILTERS" :key="x[0]" :class="{ on: f === x[0] }" @click="f = x[0]">{{ x[1] }}<b v-if="count(x[0])" class="avN">{{ count(x[0]) }}</b></button></div>
  </div>
  <div class="avAuto" style="cursor:default"><AppIcon name="whatsapp" :size="18" /><span><b>{{ settings.autoNotify ? 'Prévenir automatiquement par WhatsApp : actif' : 'Prévenir automatiquement par WhatsApp : coupé' }}</b>
    <small>{{ settings.autoNotify ? 'Dès que tous les produits sont en stock (vérifié toutes les 10 minutes), le client reçoit le message « Bonne nouvelle » par le WhatsApp de la pharmacie. Sinon l\'avoir reste « à prévenir » et vous l\'envoyez d\'un clic.' : (settings.whatsappReady ? 'L\'envoi « Avoir client disponible » est coupé dans Paramètres › WhatsApp : la page prépare le message et vous l\'envoyez d\'un clic.' : 'WhatsApp Business n\'est pas configuré (Paramètres › WhatsApp) : la page prépare le message et vous l\'envoyez d\'un clic.') }}</small></span></div>

  <div v-if="!rows" class="skel" style="height:300px"></div>
  <template v-else-if="f === 'money'">
    <div v-if="canWrite" class="rowFlex" style="justify-content:flex-end;margin-bottom:8px"><button class="btn primary sm" @click="openMoney()"><AppIcon name="plus" :size="13" />Ajouter un avoir en argent</button></div>
    <div class="tableWrap"><div class="tScroll"><table class="dt"><thead><tr><th>Client</th><th class="num">Avoir en argent</th><th>Téléphone</th><th></th></tr></thead>
      <tbody><tr v-if="!money.length"><td colspan="4" class="empty">Aucun client n'a d'avoir en argent.</td></tr>
        <tr v-for="x in money" :key="x.customerId"><td><b>{{ x.name }}</b></td><td class="num"><b>{{ m(x.avoir) }}</b></td><td>{{ x.phone || '—' }}</td>
          <td style="white-space:nowrap"><a v-if="x.phone" class="btn waBtn sm" :href="waLink(x.phone, moneyMsg(x))" target="_blank" rel="noopener"><AppIcon name="whatsapp" :size="13" />Message</a> <button v-if="session.has('pos')" class="btn secondary sm" @click="useAtTill(x)">Utiliser à la caisse</button></td></tr></tbody></table></div></div>
    <p class="fHint">Ces montants viennent des acomptes, des avoirs payés d'avance et des remboursements gardés au nom du client. Ils se déduisent à la caisse avec le mode « Avoir client ».</p>
  </template>
  <template v-else>
    <div v-if="!shown.length" class="card"><div class="cardBody empty">Aucun avoir {{ f === 'all' ? '' : 'dans cette liste' }}.</div></div>
    <div class="avGrid">
      <div v-for="a in shown" :key="a.id" class="card avCard" :class="'s-' + K[a.state]">
        <div class="avHead"><div><b>{{ a.number }}</b><small>{{ fdt(a.createdAt) }} · {{ a.createdBy }}</small></div><span class="avSt" :class="K[a.state]">{{ ST[a.state] }}</span></div>
        <div class="avCli"><span class="avAv">{{ initials(a.customerName) }}</span><div><b>{{ a.customerName }}</b><a v-if="a.phone" :href="'tel:' + a.phone">{{ a.phone }}</a><small v-else style="color:var(--danger)">pas de téléphone</small>
          <small v-if="a.delivery === 'DELIVERY'">🛵 Livraison{{ a.deliveryAddress ? ' : ' + a.deliveryAddress : '' }}</small></div></div>
        <div class="avLines"><div v-for="(l, i) in a.lines" :key="i" class="avLine"><span><b>{{ l.quantity }} ×</b> {{ l.name }}<small v-if="l.served" style="color:var(--muted)"> · {{ l.served }} remis</small></span>
          <span v-if="!l.remaining" class="avAvail ok">remis</span><span v-else class="avAvail" :class="l.available ? 'ok' : 'no'">{{ l.available ? 'en stock (' + fmtNum(l.stockBoxes) + ')' : 'en rupture' }}</span></div></div>
        <div class="avMoney"><div><small>Total</small><b>{{ m(a.total) }}</b></div><div><small>Payé</small><b style="color:#17784A">{{ m(a.deposit) }}</b></div><div><small>Reste</small><b :style="rest(a) > 0 ? 'color:var(--warnc)' : ''">{{ m(rest(a)) }}</b></div></div>
        <div v-if="a.contacts.length" class="avHist"><div v-for="(n, i) in a.contacts.slice(-3)" :key="i">{{ ICON[n.how] || '💬' }} {{ n.text }} <small>{{ fdt(n.at) }}{{ n.by ? ' · ' + n.by : '' }}</small></div></div>
        <div v-if="a.notes" class="avNote">« {{ a.notes }} »</div>
        <div class="avActs">
          <template v-if="open(a)">
            <a v-if="a.phone" class="btn waBtn sm" :href="waLink(a.phone, msg(a))" target="_blank" rel="noopener" @click="contact(a, 'WHATSAPP')"><AppIcon name="whatsapp" :size="13" />{{ allOk(a) ? 'Prévenir sur WhatsApp' : 'Message WhatsApp' }}</a>
            <a v-if="a.phone" class="btn secondary sm" :href="waLink(a.phone)" target="_blank" rel="noopener" title="Ouvre la discussion WhatsApp : touchez l'icône d'appel" @click="contact(a, 'CALL', 'Appel WhatsApp')"><AppIcon name="phone" :size="13" />Appel WhatsApp</a>
            <a v-if="a.phone" class="btn ghost sm" :href="'tel:' + a.phone" @click="contact(a, 'CALL', 'Appel téléphonique')">Appeler</a>
            <button v-if="(a.state === 'READY' || a.state === 'TOLD' || a.state === 'PART') && session.has('pos')" class="btn primary sm" @click="serve(a)"><AppIcon name="pos" :size="13" />Remettre au client</button>
            <button v-if="rest(a) > 0 && canWrite" class="btn secondary sm" @click="pay(a)">Encaisser</button>
          </template>
          <span v-else-if="a.state === 'DONE'" class="fHint" style="margin:0">Remis {{ servedAt(a) }}</span>
          <span v-else class="fHint" style="margin:0">Annulé{{ a.cancelReason ? ' : ' + a.cancelReason : '' }}</span>
          <span style="flex:1"></span>
          <button v-if="open(a) && canWrite" class="rowBtn" title="Retrait ou livraison" @click="delivery(a)"><AppIcon name="truck" :size="14" /></button>
          <button class="rowBtn" title="Imprimer le bon d'avoir" @click="printBon(a)"><AppIcon name="print" :size="14" /></button>
          <button v-if="open(a) && canWrite" class="rowBtn del" title="Annuler l'avoir" @click="cancel(a)"><AppIcon name="x" :size="14" /></button>
        </div>
      </div>
    </div>
  </template>

  <!-- avoir en argent : client enregistré ou de passage (nom + téléphone), argent reçu ou accordé par le titulaire -->
  <AppModal v-if="mv" title="Avoir en argent" icon="wallet" @close="mv = null">
    <div class="fGrid">
      <div class="field"><label>Client * <small class="sub">(enregistré ou de passage)</small></label><ComboBox v-model="mv.name" :options="custOpts" placeholder="Nom du client de passage, ou choisir un client enregistré" @pick="pickMoneyCustomer" /></div>
      <div class="field"><label>Téléphone *</label><input v-model="mv.phone" type="tel" placeholder="77 123 45 67"></div>
      <div class="field"><label>Montant de l'avoir *</label><input v-model.number="mv.amount" type="number" min="1"></div>
      <div class="field"><label>Origine</label><select v-model="mv.received"><option :value="true">Argent reçu du client (entre dans la caisse)</option><option v-if="canGrant" :value="false">Avoir accordé sans encaissement</option></select></div>
      <div v-if="mv.received" class="field"><label>Mode</label><select v-model="mv.mode"><option v-for="x in modes" :key="x">{{ x }}</option></select></div>
      <div v-if="mv.received && mv.mode !== CASH_MODE" class="field"><label>Référence (Wave, OM, chèque...)</label><input v-model="mv.reference" type="text"></div>
    </div>
    <div class="field"><label>Motif *</label><input v-model="mv.reason" type="text" list="mvReasons" placeholder="Ex. acompte, produit rendu, monnaie non rendue"><datalist id="mvReasons"><option v-for="x in MONEY_REASONS" :key="x" :value="x" /></datalist></div>
    <p class="fHint">{{ mv.received ? 'Le montant entre dans votre caisse ouverte (espèces : caisse ouverte obligatoire) et reste au nom du client.' : 'Aucun encaissement : le titulaire accorde l\'avoir (geste, produit repris hors vente) et il est prévenu.' }} Un client de passage est retrouvé par son téléphone, sinon sa fiche est créée. L'avoir se déduit à la caisse avec le mode « Avoir client ». S'il a une dette, elle est soldée d'abord.</p>
    <template #footer><button class="btn primary" :disabled="busy" @click="saveMoney"><AppIcon name="check" :size="15" />Enregistrer l'avoir</button></template>
  </AppModal>

  <AppModal v-if="nv" title="Nouvel avoir client" icon="wallet" size="lg" @close="nv = null">
    <div class="fGrid">
      <div class="field"><label>Client * <small class="sub">(enregistré ou de passage)</small></label><ComboBox v-model="nv.name" :options="custOpts" placeholder="Nom du client de passage, ou choisir un client enregistré" @pick="pickCustomer" /></div>
      <div class="field"><label>Téléphone WhatsApp *</label><input v-model="nv.phone" type="tel" placeholder="77 123 45 67"></div>
    </div>
    <div class="field"><label>Produit dû</label><ComboBox v-model="nv.prodLabel" :options="prodOpts" :free="false" placeholder="Rechercher un produit (même en rupture)..." @pick="addLine" /></div>
    <div v-for="(l, i) in nv.lines" :key="l.productId" class="tRow" style="margin-top:8px"><span class="tl" style="color:var(--ink);font-weight:600">{{ l.name }} · {{ m(l.price) }}<small v-if="l.promo" class="pill bad" style="margin-left:6px">promo -{{ l.promo.pct }} %</small></span>
      <span class="rowFlex" style="gap:6px"><input v-model.number="l.qty" type="number" min="1" style="width:70px" @input="syncPaid"><button class="rowBtn del" @click="nv.lines.splice(i, 1); syncPaid()"><AppIcon name="trash" :size="13" /></button></span></div>
    <div class="tRow grand"><span class="tl">Total</span><span>{{ m(nvTotal) }}</span></div>
    <div class="fGrid">
      <div class="field"><label>Payé maintenant</label><input v-model.number="nv.paid" type="number" min="0"></div>
      <div class="field"><label>Mode</label><select v-model="nv.mode"><option v-for="x in modes" :key="x">{{ x }}</option></select></div>
      <div class="field"><label>Remise</label><select v-model="nv.delivery"><option value="PICKUP">Retrait à la pharmacie</option><option value="DELIVERY">Livraison</option></select></div>
      <div v-if="nv.delivery === 'DELIVERY'" class="field"><label>Adresse de livraison</label><input v-model="nv.address" type="text"></div>
    </div>
    <div class="field"><label>Remarque</label><input v-model="nv.notes" type="text" placeholder="Ex. revient vendredi, à livrer le soir"></div>
    <label style="display:flex;gap:8px;align-items:center;margin-top:8px"><input v-model="nv.send" type="checkbox"> Envoyer le bon d'avoir au client sur WhatsApp</label>
    <p class="fHint">Le paiement entre dans votre caisse ouverte et reste au nom du client (avoir). Le prix est celui du jour, promotion en cours comprise. À la remise, la caisse déduit ce qui est déjà payé avec « Avoir client ».</p>
    <template #footer><button class="btn primary" :disabled="busy" @click="save"><AppIcon name="check" :size="15" />Créer l'avoir</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { useOffline } from '../stores/offline.js';
import { money as fmtMoney, num, fmtNum, fmtDate, CASH_MODE } from '../utils/format.js';
// horodatage du serveur (ISO) -> « JJ/MM/AAAA HH:MM » en heure locale
const fdt = (iso) => fmtDate(dt(iso)).slice(0, 16);
import { payMethod, alias, dt } from '../backend/mappers.js';
import { printA4, printDepositReceipt } from '../utils/print.js';

const FILTERS = [['open', 'En cours'], ['ready', 'À prévenir'], ['wait', 'En attente du produit'], ['told', 'Prévenus'], ['done', 'Remis'], ['cancel', 'Annulés'], ['all', 'Tous'], ['money', 'Avoirs en argent']];
const ST = { WAIT: 'En attente du produit', PART: 'En partie disponible', READY: 'Disponible : à prévenir', TOLD: 'Client prévenu', DONE: 'Remis', CANCELLED: 'Annulé' };
const K = { WAIT: 'wait', PART: 'part', READY: 'ready', TOLD: 'told', DONE: 'done', CANCELLED: 'cancel' };
const ICON = { CALL: '📞', AUTO: '🤖', ERROR: '⚠️', PAY: '💰', SERVE: '📦', WHATSAPP: '💬', OTHER: '📝' };
const session = useSession();
const pos = usePos();
const ui = useUi();
const off = useOffline();
const router = useRouter();
const m = (v) => fmtMoney(v, session.settings);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const canWrite = computed(() => session.canWrite('avoirs'));
const rows = ref(null);
const money = ref([]);
const settings = ref({ autoNotify: false, whatsappReady: false });
const q = ref('');
const f = ref('open');
const nv = ref(null);
const mv = ref(null); // avoir en argent en cours de saisie
const MONEY_REASONS = ['Acompte du client', 'Produit rendu (vente non retrouvée)', 'Monnaie non rendue', 'Geste commercial'];
const canGrant = computed(() => session.isAdmin || ((session.permissions || {}).javaPermissions || []).includes('cash:validate'));
const busy = ref(false);
const modes = computed(() => session.listOpts('Payment Mode', [CASH_MODE, 'Wave', 'Orange Money']).filter((x) => x !== 'Autre' && !/cr[ée]dit|avoir|tiers/i.test(x)));

const rest = (a) => Math.max(0, num(a.total) - num(a.deposit));
const open = (a) => !['DONE', 'CANCELLED'].includes(a.state);
const allOk = (a) => a.state === 'READY' || a.state === 'TOLD';
const msg = (a) => (allOk(a) ? a.readyMessage : a.waitMessage) || '';
const initials = (n) => String(n || '?').split(' ').filter(Boolean).map((x) => x[0]).join('').slice(0, 2).toUpperCase();
const waNum = (p) => { let d = String(p || '').replace(/\D/g, ''); if (d.length === 9) d = '221' + d; return d; };
const waLink = (p, text) => 'https://wa.me/' + waNum(p) + (text ? '?text=' + encodeURIComponent(text) : '');
const moneyMsg = (x) => `Bonjour ${x.name}, ici ${session.settings.BusinessName || 'la pharmacie'}. Vous disposez d'un avoir de ${m(x.avoir)} à utiliser sur vos prochains achats à la pharmacie. À bientôt !`;
const servedAt = (a) => { const s = [...a.contacts].reverse().find((c) => c.how === 'SERVE'); return s ? 'le ' + fdt(s.at) : ''; };

function inFilter(a, k) {
  const s = a.state;
  return k === 'all' || (k === 'open' && open(a)) || (k === 'ready' && s === 'READY') || (k === 'wait' && (s === 'WAIT' || s === 'PART'))
    || (k === 'told' && s === 'TOLD') || (k === 'done' && s === 'DONE') || (k === 'cancel' && s === 'CANCELLED');
}
const ready = computed(() => (rows.value || []).filter((a) => a.state === 'READY'));
const shown = computed(() => {
  const t = q.value.trim().toLowerCase();
  return (rows.value || []).filter((a) => inFilter(a, f.value) && (!t || [a.number, a.customerName, a.phone, ...a.lines.map((l) => l.name)].some((v) => v && String(v).toLowerCase().includes(t))));
});
const count = (k) => (k === 'money' ? money.value.length : k === 'all' ? 0 : (rows.value || []).filter((a) => inFilter(a, k)).length);

async function load() {
  const r = await ui.run('Chargement...', async () => {
    const [list, st, cr] = await Promise.all([api.get('/avoirs').then((x) => x.rows), api.get('/avoirs/settings').then((x) => x.settings).catch(() => null),
      api.get('/avoirs/credits').then((x) => x.credits).catch(() => null)]);
    return { list, st, cr };
  });
  if (!r) return;
  rows.value = r.list;
  if (r.st) settings.value = r.st;
  money.value = r.cr ? (r.cr.rows || []).filter((x) => num(x.avoir) > 0).map((x) => ({ customerId: x.customerId, name: x.name, avoir: x.avoir, phone: x.whatsapp || x.phone || '' })).sort((x, y) => y.avoir - x.avoir) : [];
}
const replace = (o) => { const i = (rows.value || []).findIndex((x) => x.id === o.id); if (i >= 0) rows.value.splice(i, 1, o); else rows.value.unshift(o); };

/* ---------------------------------------------------------------- nouvel avoir */
const custOpts = computed(() => pos.customers.map((c) => ({ label: c.CustomerName + (c.Mobile ? ' | ' + c.Mobile : ''), row: c })));
const prodOpts = computed(() => pos.products.filter((p) => num(p.SellingPrice) > 0).map((p) => ({ label: `${p.ProductName} · ${m(p.SellingPrice)} (stock ${fmtNum(p.CurrentStock)})`, row: p })));
const nvTotal = computed(() => (nv.value ? nv.value.lines.reduce((s, l) => s + num(l.qty) * num(l.price), 0) : 0));
function syncPaid() { if (nv.value) nv.value.paid = nvTotal.value; }
async function openNew(fromCart) {
  await ui.run('Chargement...', () => pos.load());
  const lines = [];
  if (fromCart) {
    let skipped = 0;
    pos.cart.forEach((c) => {
      if ((c.unit || 'box') !== 'box' || !c.productId) { skipped++; return; }
      const p = pos.product(c.productId) || {};
      lines.push({ productId: c.productId, name: c.name, qty: num(c.qty) || 1, price: num(p.SellingPrice) || num(c.price), promo: p.Promo || null });
    });
    if (skipped) ui.toast(skipped + ' ligne(s) vendue(s) au détail non reprise(s) : un avoir se fait à la boîte.', true);
  }
  const c = fromCart && pos.customerId ? pos.customers.find((x) => x.CustomerID === pos.customerId) : null;
  nv.value = { name: c ? c.CustomerName : '', customerId: c ? c.CustomerID : null, phone: c ? c.Mobile || '' : '', prodLabel: '', lines, paid: 0, mode: modes.value[0] || CASH_MODE,
    delivery: 'PICKUP', address: '', notes: '', send: true, fromCart };
  syncPaid();
}
async function openMoney() {
  await ui.run('Chargement...', () => pos.load());
  mv.value = { name: '', customerId: null, phone: '', amount: '', received: true, mode: modes.value[0] || CASH_MODE, reference: '', reason: '' };
}
function pickMoneyCustomer(o) { mv.value.customerId = o.row.CustomerID; mv.value.name = o.row.CustomerName; if (o.row.Mobile) mv.value.phone = o.row.Mobile; }
async function saveMoney() {
  const d = mv.value;
  const name = String(d.name || '').split(' | ')[0].trim();
  const picked = d.customerId && pos.customers.some((c) => c.CustomerID === d.customerId && c.CustomerName === name) ? d.customerId : null;
  if (name.length < 2) { ui.toast('Indiquez le nom du client.', true); return; }
  if (!picked && String(d.phone).replace(/\D/g, '').length < 9) { ui.toast('Indiquez le téléphone du client (9 chiffres au moins).', true); return; }
  const amount = Math.round(num(d.amount));
  if (!(amount > 0)) { ui.toast('Indiquez le montant de l\'avoir.', true); return; }
  if (!String(d.reason || '').trim()) { ui.toast('Indiquez le motif.', true); return; }
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement...', () => api.post('/avoirs/money', {
      customerId: picked, customerName: name, phone: d.phone || null, amount, received: d.received !== false,
      method: d.received !== false ? payMethod(d.mode) : null, reference: d.reference || null, reason: String(d.reason).trim()
    }).then((x) => x.result));
    if (!r) return;
    mv.value = null;
    ui.toast(r.debtSettled > 0 ? `Dette de ${r.name} soldée de ${m(r.debtSettled)} ; avoir disponible : ${m(r.avoir)}.` : `Avoir de ${m(r.avoir)} disponible pour ${r.name}.`);
    pos.invalidate();
    f.value = 'money';
    await load();
  } finally { busy.value = false; }
}
function pickCustomer(o) { nv.value.customerId = o.row.CustomerID; nv.value.name = o.row.CustomerName; if (o.row.Mobile) nv.value.phone = o.row.Mobile; }
function addLine(o) {
  const l = nv.value.lines.find((x) => x.productId === o.row.ProductID);
  if (l) l.qty = num(l.qty) + 1;
  else nv.value.lines.push({ productId: o.row.ProductID, name: o.row.ProductName, qty: 1, price: num(o.row.SellingPrice), promo: o.row.Promo || null });
  nv.value.prodLabel = '';
  syncPaid();
}
async function save() {
  const d = nv.value;
  const name = String(d.name || '').split(' | ')[0].trim();
  if (name.length < 2) { ui.toast('Indiquez le nom du client.', true); return; }
  if (!d.lines.length) { ui.toast('Ajoutez au moins un produit.', true); return; }
  if (String(d.phone).replace(/\D/g, '').length < 9) { ui.toast('Indiquez le téléphone WhatsApp du client pour pouvoir le prévenir.', true); return; }
  // client choisi puis renommé à la main : c'est un autre client
  const picked = d.customerId && pos.customers.some((c) => c.CustomerID === d.customerId && c.CustomerName === name) ? d.customerId : null;
  const paid = Math.max(0, Math.min(nvTotal.value, Math.round(num(d.paid))));
  busy.value = true;
  try {
    const a = await ui.run('Enregistrement...', () => api.post('/avoirs', {
      customerId: picked, customerName: name, phone: d.phone, notes: d.notes || null, delivery: d.delivery, deliveryAddress: d.delivery === 'DELIVERY' ? d.address || null : null,
      lines: d.lines.filter((l) => num(l.qty) > 0).map((l) => ({ productId: l.productId, quantity: Math.max(1, Math.round(num(l.qty))) })),
      paid, method: paid > 0 ? payMethod(d.mode) : null
    }).then((x) => x.avoir));
    if (!a) return;
    nv.value = null;
    if (d.fromCart) pos.resetCart();
    f.value = 'open';
    replace(a);
    if (d.send && a.phone) {
      window.open(waLink(a.phone, a.state === 'READY' ? a.readyMessage : a.waitMessage), '_blank', 'noopener');
      contact(a, 'WHATSAPP', 'Bon d\'avoir envoyé');
    }
    ui.toast('Avoir ' + a.number + ' créé.' + (a.state === 'READY' ? ' Le produit est déjà en stock.' : ' Le client sera à prévenir dès l\'arrivée du produit.')
      + (a.offline ? ' Numéro BAV définitif au retour du réseau.' : ''));
  } finally { busy.value = false; }
}

/* ---------------------------------------------------------------- actions */
async function contact(a, how, text) {
  try { replace((await api.post('/avoirs/' + encodeURIComponent(a.id) + '/contacts', { how, text: text || null })).avoir); } catch (e) { ui.error(e); }
}
async function pay(a) {
  const ff = await ui.form({ title: 'Encaisser sur l\'avoir ' + a.number, icon: 'wallet', okLabel: 'Encaisser', message: `Total ${m(a.total)} · déjà payé ${m(a.deposit)}. Le paiement entre dans votre caisse ouverte.`,
    fields: [{ key: 'amount', label: 'Montant', type: 'number', value: rest(a) }, { key: 'mode', label: 'Mode', type: 'select', options: modes.value, value: modes.value[0] }, { key: 'ref', label: 'Référence (Wave, OM…)', type: 'text', value: '' }] });
  if (!ff) return;
  const v = Math.min(Math.round(num(ff.amount)), rest(a));
  if (v <= 0) { ui.toast('Montant invalide.', true); return; }
  const o = await ui.run('Encaissement...', () => api.post('/avoirs/' + encodeURIComponent(a.id) + '/deposits', { amount: v, method: payMethod(ff.mode), reference: ff.ref || null }).then((x) => x.avoir));
  if (!o) return;
  replace(o);
  printDepositReceipt({ at: new Date().toISOString(), customer: o.customerName, custOrderId: o.number, mode: ff.mode, amount: v, balances: { avoir: o.customerAvoir } }, session.settings);
  ui.toast('Paiement enregistré sur ' + o.number + '.');
}
/** Remise : le panier reprend les produits disponibles ; le paiement déjà fait passe en « Avoir client ». */
async function serve(a) {
  // avoir de la coupure pour un client pas encore enregistré : sa fiche client n'existe qu'au retour du réseau
  if (a.offline && !a.customerId) { ui.toast('Avoir créé pendant la coupure pour un nouveau client : il se remet à la caisse une fois le réseau revenu.', true); return; }
  if (pos.cart.length && !(await ui.confirm('Panier en cours', 'Le panier n\'est pas vide. Le remplacer par les produits de l\'avoir ' + esc(a.number) + ' ?', 'Remplacer'))) return;
  await ui.run('Chargement...', () => pos.load(true));
  const items = [];
  let miss = 0;
  a.lines.forEach((l) => {
    if (!l.remaining) return;
    const p = pos.product(l.productId);
    if (!p || !l.available) { miss++; return; }
    items.push({ productId: l.productId, name: l.name, qty: l.remaining, price: num(p.SellingPrice) });
  });
  if (!items.length) { ui.toast('Aucun produit de cet avoir n\'est en stock pour le moment.', true); return; }
  pos.resetCart();
  pos.cart = pos.linesFrom(items);
  const c = pos.customers.find((x) => x.CustomerID === a.customerId);
  pos.pickCustomer(c || { CustomerID: a.customerId, CustomerName: a.customerName, Mobile: a.phone });
  // n° BAV- affiché dans le panier ; le serveur rattache la vente à l'avoir (produits remis, reste dû)
  pos.custOrderId = alias(a.number, a.id);
  pos.notes = 'Avoir ' + a.number;
  router.push('/pos');
  ui.toast('Avoir ' + a.number + ' dans le panier' + (miss ? ' (' + miss + ' produit(s) encore en rupture : ils restent dus)' : '') + '. Le montant déjà payé se déduit avec « Avoir client ».');
}
async function delivery(a) {
  const ff = await ui.form({ title: 'Remise de ' + a.number, icon: 'truck', okLabel: 'Enregistrer',
    fields: [{ key: 'd', label: 'Remise', type: 'select', options: [{ value: 'PICKUP', label: 'Retrait à la pharmacie' }, { value: 'DELIVERY', label: 'Livraison' }], value: a.delivery },
      { key: 'addr', label: 'Adresse de livraison', type: 'text', value: a.deliveryAddress || '' }] });
  if (!ff) return;
  const o = await ui.run('Enregistrement...', () => api.post('/avoirs/' + encodeURIComponent(a.id) + '/delivery', { delivery: ff.d, address: ff.addr || null }).then((x) => x.avoir));
  if (o) replace(o);
}
async function cancel(a) {
  const ff = await ui.form({ title: 'Annuler l\'avoir ' + a.number, icon: 'alert', okLabel: 'Continuer',
    fields: [{ key: 'why', label: 'Motif', type: 'select', options: ['Le client a renoncé', 'Produit introuvable chez les grossistes', 'Erreur de saisie', 'Autre'], value: 'Le client a renoncé' }] });
  if (!ff) return;
  const left = Math.max(0, num(a.deposit) - num(a.served));
  let refund = false;
  if (left > 0) {
    const ch = await ui.ask({ title: 'Annuler l\'avoir ' + esc(a.number), icon: 'alert', message: `Le client a payé <b>${m(left)}</b> (non remis). Remboursez-le (l'argent sort de votre caisse ouverte), ou gardez la somme comme avoir en argent à utiliser plus tard.`,
      buttons: [{ label: 'Retour', value: null, cls: 'ghost' }, { label: 'Rembourser ' + m(left), value: 'cash', cls: 'danger' }, { label: 'Garder en avoir argent', value: 'keep', cls: 'primary' }] });
    if (!ch) return;
    refund = ch === 'cash';
  } else if (!(await ui.confirm('Annuler l\'avoir ' + esc(a.number), 'Aucun paiement à rendre. Annuler cet avoir ?', 'Annuler l\'avoir', true))) return;
  const o = await ui.run('Annulation...', () => api.post('/avoirs/' + encodeURIComponent(a.id) + '/cancel', { reason: ff.why, refund }).then((x) => x.avoir));
  if (o) { replace(o); ui.toast('Avoir ' + a.number + ' annulé.'); load(); }
}
function useAtTill(x) {
  pos.load().then(() => {
    const c = pos.customers.find((y) => y.CustomerID === x.customerId);
    pos.pickCustomer(c || { CustomerID: x.customerId, CustomerName: x.name, Mobile: x.phone });
    router.push('/pos');
    ui.toast('Client choisi : payez avec « Avoir client ».');
  });
}
function printBon(a) {
  const s = session.settings;
  const body = `<p style="margin:14px 0"><b>Client :</b> ${esc(a.customerName)}${a.phone ? ' · ' + esc(a.phone) : ''}${a.delivery === 'DELIVERY' ? '<br><b>Livraison :</b> ' + esc(a.deliveryAddress || 'adresse à convenir') : ''}</p>` +
    '<table><thead><tr><th>Produit dû</th><th class="num">Qté</th><th class="num">Remis</th><th class="num">Prix</th><th class="num">Montant</th></tr></thead><tbody>' +
    a.lines.map((l) => `<tr><td>${esc(l.name)}</td><td class="num">${l.quantity}</td><td class="num">${l.served || ''}</td><td class="num">${m(l.unitPrice)}</td><td class="num">${m(l.quantity * l.unitPrice)}</td></tr>`).join('') +
    `</tbody></table><table style="width:45%;margin-left:55%"><tr><td>Total</td><td class="num">${m(a.total)}</td></tr><tr><td>Payé</td><td class="num">${m(a.deposit)}</td></tr><tr class="grand"><td>Reste à payer</td><td class="num">${m(rest(a))}</td></tr></table>` +
    (a.notes ? `<p class="note">Remarque : ${esc(a.notes)}</p>` : '') +
    '<p style="font-size:12px;margin-top:16px">Ce bon donne droit aux produits ci-dessus dès leur arrivée. Nous vous prévenons par WhatsApp. Présentez ce bon (ou son numéro) à la caisse.</p>' +
    '<div style="display:flex;gap:30px;margin-top:40px"><div style="flex:1;border-top:1px solid #333;padding-top:6px;font-size:12px">Pour la pharmacie</div><div style="flex:1;border-top:1px solid #333;padding-top:6px;font-size:12px">Client</div></div>';
  printA4(s, 'BON D\'AVOIR', `<p>N° ${esc(a.number)}</p><p>${esc(fdt(a.createdAt))}</p>`, body);
}

let timer = null;
onMounted(() => { load(); timer = setInterval(() => { if (!nv.value && document.visibilityState === 'visible') api.get('/avoirs').then((l) => { rows.value = l.rows; }).catch(() => {}); }, 120000); });
onUnmounted(() => clearInterval(timer));
</script>

<style scoped>
.offNote { background: var(--warn-bg); color: var(--warn-ink); border-radius: 12px; padding: 11px 13px; line-height: 1.5; font-size: 13.5px; margin-bottom: 12px; }
</style>
