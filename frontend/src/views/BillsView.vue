<template>
  <PageHead title="Factures" :sub="session.permissions.seesRevenue === false ? 'Les ventes que vous avez préparées ou encaissées.' : 'Rechercher, réimprimer, annuler ou rembourser une facture.'">
    <div class="filters" style="margin:0;border:none;padding:0;background:none">
      <PeriodFilter :from="from" :to="to" @change="setPeriod" />
      <div class="field"><label>Statut</label>
        <select v-model="status" @change="load"><option value="">Tous</option><option v-for="s in ['Completed', 'Void', 'Refunded', 'Partial Refund']" :key="s" :value="s">{{ statusLabel(s) }}</option></select></div>
      <button class="btn primary" style="align-self:flex-end" @click="load"><AppIcon name="refresh" :size="14" />Actualiser</button>
    </div>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <!-- chiffre d'affaires et encaissements par mode de la période choisie : même calcul que le tableau de bord et la caisse -->
  <section v-if="rows && kpi" class="payBand" aria-label="Chiffre d'affaires et encaissements de la période">
    <div class="payCard tot">
      <span class="pcL">Chiffre d'affaires {{ periodLabel }}</span>
      <b class="pcV">{{ money(kpi.revenue, session.settings) }}</b>
      <small>{{ fmtNum(kpi.sales) }} vente(s)<template v-if="kpi.refundAmount"> · {{ money(kpi.refundAmount, session.settings) }} de retours déduits</template></small>
    </div>
    <div v-for="p in pay" :key="p.method" class="payCard">
      <span class="pcL"><PayModeIcon :mode="p.label" :size="16" />{{ p.label }}</span>
      <b class="pcV">{{ money(p.net, session.settings) }}</b>
      <small v-if="p.refunded">encaissé {{ money(p.received, session.settings) }} · remboursé {{ money(p.refunded, session.settings) }}</small>
      <small v-else>{{ fmtNum(p.sales) }} vente(s)</small>
    </div>
  </section>
  <div v-if="rows && selfCount && session.permissions.seesRevenue !== false" class="selfNote"><AppIcon name="alert" :size="15" />{{ selfCount }} vente(s) préparée(s) et encaissée(s) par la même personne sur la période. <button class="btn ghost sm" @click="onlySelf = !onlySelf">{{ onlySelf ? 'Tout afficher' : 'Les afficher' }}</button></div>
  <DataTable v-if="rows" :rows="shownRows" :columns="cols" export-name="Factures" empty-icon="bill" row-key="BillID" search-placeholder="Facture, client, produit...">
    <template #cell-BillNo="{ value }"><b>{{ value }}</b></template>
    <template #cell-Products="{ row }">
      <div class="prods">
        <template v-if="open[row.BillID]">
          <ul class="pList" :aria-label="'Produits de la facture ' + row.BillNo">
            <li v-for="(it, i) in row.Lines" :key="i" :class="{ back: it.returned && it.returned >= it.qty }">
              <span class="pn">{{ it.name }}</span>
              <span class="pq">×{{ fmtNum(it.qty) }}{{ it.unit ? ' ' + it.unit : '' }}</span>
              <span class="pt">{{ money(it.total, session.settings) }}</span>
              <small v-if="it.returned" class="ret">{{ it.returned >= it.qty ? 'retourné' : fmtNum(it.returned) + ' retourné(s)' }}</small>
            </li>
          </ul>
          <button type="button" class="lnk" aria-expanded="true" @click="toggle(row)">Réduire</button>
        </template>
        <template v-else>
          <span class="pShort" :title="row.Products">{{ shortProducts(row) || '-' }}</span>
          <button v-if="row.Lines && row.Lines.length" type="button" class="lnk" aria-expanded="false" :aria-label="'Voir les ' + row.Lines.length + ' produit(s) de la facture ' + row.BillNo" @click="toggle(row)">{{ row.Lines.length > 2 ? '+' + (row.Lines.length - 2) + ' · voir tout' : 'détail' }}</button>
        </template>
      </div>
    </template>
    <template #cell-GrandTotal="{ value }"><b>{{ money(value, session.settings) }}</b></template>
    <template #cell-PaymentMode="{ row }">{{ row.PaymentMode }}<small v-if="row.PaymentDetail" class="payDet">{{ row.PaymentDetail }}</small></template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #cell-RxVerified="{ value }"><span v-if="value === 'YES'" class="tag-rx">Rx</span></template>
    <template #cell-SelfCashed="{ row }"><span v-if="row.SelfCashed === 'YES'" class="selfTag" title="Panier préparé et encaissé par la même personne (pharmacien qui encaisse aussi)">Préparée et encaissée par {{ row.Cashier }}</span><span v-else-if="row.PreparedBy && row.PreparedBy !== row.Cashier" style="font-size:12px;color:var(--muted)">{{ row.PreparedBy }}</span></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Voir / imprimer" @click="viewId = row.BillID"><AppIcon name="eye" :size="14" /></button>
      <template v-if="session.permissions.canVoidRefund">
        <button v-if="row.Status === 'Completed'" class="rowBtn" title="Annuler la facture" @click="voidBill(row)"><AppIcon name="x" :size="14" /></button>
        <button v-if="['Completed', 'Partial Refund'].includes(row.Status)" class="rowBtn del" title="Rembourser" @click="refund(row)"><AppIcon name="wallet" :size="14" /></button>
      </template>
    </template>
  </DataTable>
  <BillViewModal v-if="viewId" :bill-id="viewId" @close="viewId = ''" />
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import BillViewModal from '../components/BillViewModal.vue';
import PayModeIcon from '../components/PayModeIcon.vue';
import PeriodFilter from '../components/PeriodFilter.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtDate, fmtNum, statusLabel, todayStr, num } from '../utils/format.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const rows = ref(null);
const viewId = ref('');
// par défaut : les factures du jour
const from = ref(todayStr());
const to = ref(todayStr());
const status = ref('');
const cols = [
  { key: 'BillNo', label: 'Facture' }, { key: 'DateTime', label: 'Date / heure', format: fmtDate }, { key: 'OrderType', label: 'Type' },
  { key: 'CustomerName', label: 'Client' }, { key: 'Products', label: 'Produits' }, { key: 'Cashier', label: 'Caissier' }, { key: 'GrandTotal', label: 'Total', num: true },
  { key: 'PaymentMode', label: 'Mode' }, { key: 'RxVerified', label: 'Ordonnance' }, { key: 'SelfCashed', label: 'Préparée par' }, { key: 'Status', label: 'Statut' }
];
const onlySelf = ref(false);
// produits vendus : aperçu des deux premiers, détail complet dépliable sur la ligne
const open = ref({});
const toggle = (row) => { open.value = { ...open.value, [row.BillID]: !open.value[row.BillID] }; };
const cut = (t, n = 30) => (String(t).length > n ? String(t).slice(0, n - 1) + '…' : String(t));
const shortProducts = (row) => (row.Lines || []).slice(0, 2).map((l) => cut(l.name) + ' ×' + fmtNum(l.qty)).join(', ');
const selfCount = computed(() => (rows.value || []).filter((r) => r.SelfCashed === 'YES').length);
const shownRows = computed(() => (onlySelf.value ? rows.value.filter((r) => r.SelfCashed === 'YES') : rows.value));

// encaissements par mode (profils qui voient le chiffre d'affaires) : net = encaissé moins remboursé
const pay = ref(null);
const kpi = ref(null);
const periodLabel = computed(() => (from.value === to.value ? (from.value === todayStr() ? 'du jour' : 'du ' + fmtDate(from.value)) : 'du ' + fmtDate(from.value) + ' au ' + fmtDate(to.value)));
let asked = 0; // une période choisie pendant un chargement : seule la dernière réponse compte
async function loadPay(turn) {
  if (session.permissions.seesRevenue === false) { pay.value = null; kpi.value = null; return; }
  const r = await api.get('/bills/payments', { fromDate: from.value, toDate: to.value }).catch(() => null);
  if (turn !== asked) return;
  pay.value = r ? r.rows.filter((p) => p.received || p.refunded) : null;
  kpi.value = r ? r.total : null;
}
async function load() {
  const turn = ++asked;
  const [r] = await Promise.all([
    ui.run('Chargement...', () => api.get('/modules/bills', { fromDate: from.value, toDate: to.value, status: status.value, limit: 5000 })), loadPay(turn)]);
  if (r && turn === asked) rows.value = r.rows;
}
function setPeriod(p) { from.value = p.from; to.value = p.to; kpi.value = null; pay.value = null; load(); }
async function voidBill(b) {
  const reasons = session.listOpts('Void Reason', ['Erreur de saisie']);
  const f = await ui.form({
    title: 'Annuler la facture ' + b.BillNo, icon: 'alert', okLabel: 'Annuler la facture',
    message: 'Le stock sera remis à jour et la facture exclue des ventes.',
    fields: [{ key: 'reason', label: 'Motif *', value: reasons[0], options: reasons, required: true }]
  });
  if (!f) return;
  const ok = await ui.run('Annulation...', () => api.post('/bills/' + encodeURIComponent(b.BillID) + '/void', { reason: f.reason }));
  if (ok) { ui.toast('Facture annulée.'); pos.invalidate(); load(); }
}
// rembourser : par défaut comme le client a payé (paiement combiné : chaque mode récupère sa part), ou par un mode choisi
const ORIGINAL = 'Comme le client a payé';
const KEEP = 'Avoir gardé au nom du client';
async function refund(b) {
  const reasons = session.listOpts('Refund Reason', ['Produit retourné']);
  const remaining = (num(b.InsurerShare) > 0 ? num(b.PatientShare) : num(b.GrandTotal)) - num(b.RefundAmount);
  const paidWith = b.PaymentDetail || b.PaymentMode;
  // avoir gardé : client de la vente, ou client de passage (nom et téléphone : retrouvé ou créé, l'avoir reste à son nom)
  const modes = [ORIGINAL, 'Espèces', 'Wave', 'Orange Money', 'Free Money', 'Carte bancaire', KEEP];
  const walkIn = b.CustomerID ? [] : [
    { key: 'custName', label: 'Nom du client *', value: '', required: true, placeholder: 'Client de passage', when: (v) => v.method === KEEP },
    { key: 'custPhone', label: 'Téléphone du client *', type: 'tel', value: '', required: true, placeholder: '77 123 45 67', when: (v) => v.method === KEEP,
      hint: 'Déjà enregistré : retrouvé par son téléphone. Sinon sa fiche client est créée et l\'avoir reste à son nom (à utiliser à la caisse avec « Avoir client »).' }
  ];
  const f = await ui.form({
    title: 'Rembourser ' + b.BillNo, icon: 'wallet', okLabel: 'Rembourser',
    message: 'Reste remboursable : <b>' + money(remaining, session.settings) + '</b><br>Payé : <b>' + paidWith + '</b>',
    fields: [
      { key: 'amount', label: 'Montant (vide = totalité)', type: 'number', value: '' },
      { key: 'method', label: 'Rembourser par', type: 'select', value: ORIGINAL, options: modes, hint: b.PaymentDetail ? '« ' + ORIGINAL + ' » rend à chaque mode sa part (' + b.PaymentDetail + ').' : '' },
      ...walkIn,
      { key: 'reason', label: 'Motif *', value: reasons[0], options: reasons, required: true },
      { key: 'restock', label: 'Remettre les articles en stock ?', type: 'select', value: 'Oui', options: ['Oui', 'Non'] }
    ]
  });
  if (!f) return;
  const method = f.method === ORIGINAL ? 'ORIGINAL' : f.method === KEEP ? 'CUSTOMER_CREDIT' : f.method;
  if (method === 'CUSTOMER_CREDIT' && !b.CustomerID && String(f.custPhone || '').replace(/\D/g, '').length < 9) { ui.toast('Indiquez le téléphone du client (9 chiffres au moins).', true); return; }
  const r = await ui.run('Remboursement...', () => api.post('/bills/' + encodeURIComponent(b.BillID) + '/refund', { amount: f.amount, reason: f.reason, restock: f.restock === 'Oui', method,
    customerName: f.custName || null, customerPhone: f.custPhone || null }));
  if (r) { ui.toast('Avoir ' + r.creditNote.number + ' : ' + money(r.creditNote.total, session.settings) + ' remboursé (' + r.creditNote.detail + ').'); pos.invalidate(); load(); }
}
onMounted(load);
</script>

<style scoped>
.selfTag { font-size: 11.5px; font-weight: 700; color: #8A4B00; background: #FDF0D5; border-radius: 99px; padding: 2px 8px; white-space: nowrap; }
.payBand { display: flex; flex-wrap: wrap; gap: 8px; margin: 0 0 12px; }
.payCard { display: grid; gap: 2px; min-width: 150px; padding: 8px 12px; background: var(--card); border: 1px solid var(--line); border-radius: 12px; }
.payCard.tot { border-color: var(--brand); background: var(--softer); }
.pcL { display: flex; align-items: center; gap: 6px; font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: .4px; color: var(--muted); }
.pcV { font-family: 'Sora', sans-serif; font-size: 16px; color: var(--ink); }
.payCard small { font-size: 11px; color: var(--muted); }
.payDet { display: block; font-size: 11px; color: var(--muted); white-space: nowrap; }
.prods { min-width: 220px; max-width: 340px; white-space: normal; font-size: 12.5px; line-height: 1.35; }
.pShort { color: var(--ink); }
.lnk { background: none; border: none; padding: 0 0 0 6px; color: var(--price); font-weight: 700; font-size: 12px; cursor: pointer; white-space: nowrap; }
.lnk:hover, .lnk:focus-visible { text-decoration: underline; }
.pList { list-style: none; margin: 0 0 4px; padding: 0; display: grid; gap: 3px; }
.pList li { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 1px 10px; align-items: baseline; padding-bottom: 3px; border-bottom: 1px dashed var(--line); }
.pList .pn { grid-column: 1 / -1; }
.pList .pq { color: var(--muted); font-weight: 700; white-space: nowrap; }
.pList .pt { font-weight: 700; white-space: nowrap; text-align: right; }
.pList .ret { grid-column: 1 / -1; color: var(--danger); font-weight: 700; }
.pList li.back .pn, .pList li.back .pt { text-decoration: line-through; color: var(--muted); }
.selfNote { display: flex; align-items: center; gap: 8px; padding: 9px 14px; margin-bottom: 10px; border-radius: 10px; background: #FDF0D5; color: #5A3E00; font-size: 13px; }
</style>
