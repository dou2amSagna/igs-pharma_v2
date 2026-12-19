<template>
  <PageHead title="Crédits clients" sub="Clients réguliers à qui la pharmacie vend à crédit : dettes, remboursements petit à petit, plafonds accordés.">
    <button v-if="session.canWrite('credits')" class="btn primary" @click="grant()"><AppIcon name="plus" :size="15" />Accorder un crédit</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div v-if="!data" class="skel" style="height:380px"></div>
  <template v-else>
    <div class="sumChips">
      <div class="sumChip">Encours (ce que les clients doivent)<b style="color:var(--danger)">{{ m(data.totals.debt) }}</b></div>
      <div class="sumChip">Clients débiteurs<b>{{ data.totals.debtors }}</b></div>
      <div class="sumChip">Crédits accordés<b>{{ data.totals.creditClients }}</b><small>plafonds {{ m(data.totals.limits) }}</small></div>
      <div class="sumChip">Dettes de plus de {{ data.totals.overdueDays }} jours<b :style="{ color: data.totals.overdue ? 'var(--warn-ink)' : '' }">{{ m(data.totals.overdue) }}</b><small>{{ data.totals.overdueClients }} client(s)</small></div>
      <div class="sumChip">Remboursé ce mois<b style="color:var(--price)">{{ m(data.totals.paidThisMonth) }}</b></div>
      <div v-if="data.totals.avoir" class="sumChip">Avoirs des clients<b>{{ m(data.totals.avoir) }}</b></div>
    </div>

    <div class="rowFlex" style="gap:6px;flex-wrap:wrap;margin:10px 0">
      <button v-for="(l, k) in FILTERS" :key="k" class="btn sm" :class="filter === k ? 'primary' : 'secondary'" @click="filter = k">{{ l }} <small>({{ count(k) }})</small></button>
    </div>

    <DataTable :rows="shown" :columns="cols" export-name="Crédits clients" :export-columns="exportCols" empty-icon="wallet" empty-text="Aucun client dans cette vue." sort="Debt">
      <template #cell-CustomerName="{ row }"><b>{{ row.CustomerName }}</b><br><small style="color:var(--muted)">{{ row.Mobile }}</small></template>
      <template #cell-Insurer="{ value }"><span v-if="value" class="pill">{{ value }}</span></template>
      <template #cell-CreditLimit="{ value }"><span v-if="value > 0">{{ m(value) }}</span><span v-else style="color:var(--muted)">non accordé</span></template>
      <template #cell-Debt="{ row }"><b :style="{ color: row.Debt ? 'var(--danger)' : '' }">{{ m(row.Debt) }}</b><br><span v-if="row.OverLimit" class="pill bad">plafond dépassé</span><span v-else-if="row.Avoir" class="pill ok">avoir {{ m(row.Avoir) }}</span></template>
      <template #cell-Available="{ row }"><span v-if="row.CreditLimit > 0">{{ m(row.Available) }}</span></template>
      <template #cell-DebtSince="{ row }"><span v-if="row.DebtSince">{{ fmtDate(row.DebtSince) }}<br><span v-if="row.Overdue" class="pill warn">{{ m(row.Overdue) }} en retard</span></span></template>
      <template #cell-LastPayment="{ value }">{{ value ? fmtDate(value) : '—' }}</template>
      <template #actions="{ row }">
        <button v-if="row.Debt > 0" class="rowBtn" title="Enregistrer un remboursement" @click="repay(row)"><AppIcon name="wallet" :size="14" /></button>
        <button class="rowBtn" title="Remboursements enregistrés (voir, modifier, supprimer, nouveau)" :aria-label="'Remboursements de ' + row.CustomerName" @click="open(row, 'payments')"><AppIcon name="clock" :size="14" /></button>
        <button class="rowBtn" title="Détail du crédit (ventes à payer, historique)" @click="open(row)"><AppIcon name="list" :size="14" /></button>
        <button v-if="session.canWrite('credits')" class="rowBtn" title="Modifier le crédit accordé (plafond)" @click="grant(row)"><AppIcon name="shield" :size="14" /></button>
        <a v-if="row.Debt > 0 && row.WhatsApp" class="rowBtn" target="_blank" rel="noopener" :href="reminder(row)" title="Rappel par WhatsApp"><AppIcon name="whatsapp" :size="14" /></a>
      </template>
    </DataTable>
    <p class="fHint">Vente à crédit : à la caisse, choisissez le client puis le mode « Crédit client ». Dans la limite de son plafond, toute caisse lui vend à crédit ; au-delà, ou pour un client sans crédit accordé, un responsable valide avec son PIN. Les remboursements en espèces entrent dans votre caisse ouverte.</p>
  </template>

  <AppModal v-if="det" :title="'Crédit - ' + det.customer.CustomerName" icon="wallet" size="lg" @close="det = null">
    <div class="sumChips">
      <div class="sumChip">Reste dû<b :style="{ color: det.debt ? 'var(--danger)' : '' }">{{ m(det.debt) }}</b><small v-if="det.debtSince">depuis le {{ fmtDate(det.debtSince) }}</small></div>
      <div class="sumChip">Crédit accordé<b>{{ det.creditLimit > 0 ? m(det.creditLimit) : 'non' }}</b><small v-if="det.creditLimit > 0">disponible {{ m(det.available) }}</small></div>
      <div v-if="det.avoir" class="sumChip">Avoir du client<b style="color:var(--price)">{{ m(det.avoir) }}</b></div>
      <div v-if="det.insurer" class="sumChip">Tiers payant<b>{{ det.insurer }}</b></div>
    </div>
    <div class="rowFlex" style="gap:6px;flex-wrap:wrap;margin:10px 0">
      <button class="btn primary sm" @click="repay(det)"><AppIcon name="wallet" :size="13" />Nouveau remboursement</button>
      <button v-if="session.canWrite('credits')" class="btn secondary sm" @click="grant(det)"><AppIcon name="shield" :size="13" />Modifier le crédit accordé</button>
      <button v-if="canCorrect" class="btn secondary sm" @click="adjust(det)"><AppIcon name="edit" :size="13" />Ajuster le solde</button>
      <button class="btn ghost sm" @click="printCreditStatement(det, session.settings)"><AppIcon name="print" :size="13" />Imprimer le relevé</button>
      <a v-if="det.debt > 0 && (det.customer.WhatsApp || det.customer.Mobile)" class="btn ghost sm" target="_blank" rel="noopener" :href="reminder({ CustomerName: det.customer.CustomerName, WhatsApp: det.customer.WhatsApp || det.customer.Mobile, Debt: det.debt })"><AppIcon name="whatsapp" :size="13" />Rappel WhatsApp</a>
    </div>
    <div class="rowFlex" style="gap:6px;flex-wrap:wrap;margin:4px 0 10px">
      <button class="btn sm" :class="detTab === 'payments' ? 'primary' : 'secondary'" @click="detTab = 'payments'">Remboursements <small>({{ detPayments.length }})</small></button>
      <button class="btn sm" :class="detTab === 'sales' ? 'primary' : 'secondary'" @click="detTab = 'sales'">Ventes à payer <small>({{ det.open.length }})</small></button>
      <button class="btn sm" :class="detTab === 'history' ? 'primary' : 'secondary'" @click="detTab = 'history'">Historique <small>({{ det.entries.length }})</small></button>
    </div>
    <template v-if="detTab === 'payments'">
      <div class="tScroll"><table class="dt">
        <thead><tr><th>Date</th><th class="num">Montant</th><th>Mode</th><th>Référence / note</th><th>Saisi par</th><th></th></tr></thead>
        <tbody><tr v-for="e in detPayments" :key="e.EntryID"><td>{{ fmtDate(e.DateTime) }}</td><td class="num"><b style="color:var(--price)">{{ m(e.Amount) }}</b></td>
          <td>{{ e.PaymentMode }}</td><td>{{ e.Notes }}</td><td>{{ e.Username }}</td>
          <td style="white-space:nowrap"><template v-if="canCorrect && e.MovementID">
            <button class="btn secondary sm" :aria-label="'Modifier le remboursement du ' + fmtDate(e.DateTime)" @click="editPayment(e)"><AppIcon name="edit" :size="13" />Modifier</button>
            <button class="btn ghost sm" style="color:var(--danger)" :aria-label="'Supprimer le remboursement du ' + fmtDate(e.DateTime)" @click="deletePayment(e)"><AppIcon name="trash" :size="13" />Supprimer</button></template></td></tr>
          <tr v-if="!detPayments.length"><td colspan="6"><div class="empty">Aucun remboursement enregistré pour ce client.</div></td></tr></tbody>
        <tfoot v-if="detPayments.length"><tr><td><b>Total</b></td><td class="num"><b>{{ m(detPayments.reduce((s, e) => s + num(e.Amount), 0)) }}</b></td><td colspan="4"></td></tr></tfoot>
      </table></div>
      <p class="fHint">{{ canCorrect ? 'Un remboursement saisi par erreur se modifie ou se supprime ici (motif demandé) : la dette du client suit ; en espèces, l\'attendu de la caisse où il est entré aussi (caisse clôturée : écart recalculé). Le titulaire est prévenu.' : 'Modifier ou supprimer un remboursement : réservé au titulaire (droit « Valider les caisses »).' }}</p>
    </template>
    <template v-if="detTab === 'sales' && !det.open.length"><div class="empty">Aucune vente à crédit restant à payer.</div></template>
    <template v-if="detTab === 'sales' && det.open.length">
      <h4 style="margin:6px 0">Ventes à crédit restant à payer</h4>
      <div class="tScroll"><table class="dt">
        <thead><tr><th>Date</th><th>Vente</th><th class="num">Montant</th><th class="num">Reste à payer</th><th v-if="canCorrect"></th></tr></thead>
        <tbody><tr v-for="(o, i) in det.open" :key="i"><td>{{ fmtDate(o.DateTime) }}</td><td>{{ o.SaleNo || o.Notes }}</td><td class="num">{{ m(o.Amount) }}</td><td class="num"><b>{{ m(o.Remaining) }}</b></td>
          <td v-if="canCorrect"><button v-if="o.SaleID" class="btn secondary sm" :aria-label="'Corriger la vente ' + o.SaleNo" @click="correctSale(o.SaleID)"><AppIcon name="edit" :size="13" />Corriger la vente</button></td></tr></tbody>
      </table></div>
      <p class="fHint">Les remboursements soldent d'abord les ventes à crédit les plus anciennes.</p>
    </template>
    <template v-if="detTab === 'history'">
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Date</th><th>Opération</th><th class="num">Montant</th><th>Mode</th><th>Détail</th><th>Par</th><th class="num">Solde</th><th></th></tr></thead>
      <tbody><tr v-for="e in det.entries" :key="e.EntryID"><td>{{ fmtDate(e.DateTime) }}</td><td>{{ e.KindLabel }}</td>
        <td class="num"><b :style="{ color: ['PAYMENT', 'CREDIT'].includes(e.Kind) ? 'var(--price)' : '' }">{{ ['PAYMENT', 'CREDIT'].includes(e.Kind) ? '−' : '' }}{{ m(e.Amount) }}</b></td>
        <td>{{ e.PaymentMode }}</td><td>{{ e.Notes }}</td><td>{{ e.Username }}</td><td class="num">{{ m(e.Balance) }}</td>
        <td style="white-space:nowrap"><template v-if="e.Kind === 'PAYMENT' && e.MovementID && canCorrect">
          <button class="rowBtn" title="Modifier le versement" :aria-label="'Modifier le versement du ' + fmtDate(e.DateTime)" @click="editPayment(e)"><AppIcon name="edit" :size="13" /></button>
          <button class="rowBtn del" title="Supprimer le versement" :aria-label="'Supprimer le versement du ' + fmtDate(e.DateTime)" @click="deletePayment(e)"><AppIcon name="trash" :size="13" /></button></template>
          <button v-else-if="e.Kind === 'CHARGE' && e.SaleID && canCorrect" class="rowBtn" title="Corriger la vente" @click="correctSale(e.SaleID)"><AppIcon name="edit" :size="13" /></button></td></tr>
        <tr v-if="!det.entries.length"><td colspan="8"><div class="empty">Aucun mouvement.</div></td></tr></tbody>
    </table></div>
    <p v-if="canCorrect" class="fHint">Un versement saisi par erreur se modifie ou se supprime ici (motif demandé) ; en espèces, l'attendu de la caisse où il est entré suit (caisse clôturée : écart recalculé). Une vente à crédit se corrige ligne par ligne avec « Corriger la vente ». Le titulaire est prévenu.</p>
    </template>
  </AppModal>

  <SaleFixModal v-if="fixSale" :sale="fixSale" :z-index="70" @close="fixSale = null" @done="saleFixed" />
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import SaleFixModal from '../components/shifts/SaleFixModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtDate, num, CASH_MODE } from '../utils/format.js';
import { printCreditReceipt, printCreditStatement } from '../utils/print.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const data = ref(null);
const det = ref(null);
const filter = ref('debtors');
const FILTERS = { debtors: 'Débiteurs', all: 'Tous les comptes', overdue: 'En retard', over: 'Plafond dépassé', granted: 'Crédit accordé', ipm: 'Avec IPM', regular: 'Clients réguliers (sans IPM)' };
const TEST = {
  debtors: (r) => r.Debt > 0, all: () => true, overdue: (r) => r.Overdue > 0, over: (r) => r.OverLimit,
  granted: (r) => r.CreditLimit > 0, ipm: (r) => !!r.Insurer, regular: (r) => !r.Insurer
};
const rows = computed(() => (data.value ? data.value.rows : []));
const shown = computed(() => rows.value.filter(TEST[filter.value]));
const count = (k) => rows.value.filter(TEST[k]).length;
const cols = [
  { key: 'CustomerName', label: 'Client' }, { key: 'Insurer', label: 'IPM / assurance' }, { key: 'CreditLimit', label: 'Crédit accordé', num: true },
  { key: 'Debt', label: 'Reste dû', num: true }, { key: 'Available', label: 'Disponible', num: true }, { key: 'DebtSince', label: 'Dette depuis' },
  { key: 'LastPayment', label: 'Dernier remboursement' }
];
const exportCols = [
  { key: 'CustomerName', label: 'Client' }, { key: 'Mobile', label: 'Téléphone' }, { key: 'Insurer', label: 'IPM / assurance' },
  { key: 'CreditLimit', label: 'Crédit accordé', num: true }, { key: 'Debt', label: 'Reste dû', num: true }, { key: 'Available', label: 'Disponible', num: true },
  { key: 'Overdue', label: 'En retard', num: true }, { key: 'DebtSince', label: 'Dette depuis', format: fmtDate },
  { key: 'LastCharge', label: 'Dernier achat à crédit', format: fmtDate }, { key: 'LastPayment', label: 'Dernier remboursement', format: fmtDate },
  { key: 'Charged', label: 'Total acheté à crédit', num: true }, { key: 'Paid', label: 'Total remboursé', num: true }
];

async function load() {
  const r = await ui.run('Chargement...', () => api.get('/customer-credits'));
  if (r) data.value = r;
}
async function open(row, tab) {
  const same = det.value && idOf(det.value) === row.CustomerID;
  const r = await ui.run('Chargement...', () => api.get('/customers/' + encodeURIComponent(row.CustomerID) + '/credit'));
  if (!r) return;
  // rouvert pour le même client (actualisation) : onglet gardé
  if (tab || !same) detTab.value = tab || (r.open.length ? 'sales' : 'payments');
  det.value = r;
}
// onglets du détail : remboursements enregistrés, ventes à payer, historique complet
const detTab = ref('payments');
const detPayments = computed(() => (det.value ? det.value.entries.filter((e) => e.Kind === 'PAYMENT') : []));
const idOf = (x) => x.CustomerID || (x.customer && x.customer.CustomerID);
const nameOf = (x) => x.CustomerName || (x.customer && x.customer.CustomerName);
const debtOf = (x) => num(x.Debt ?? x.debt);

const payModes = () => [...new Set([CASH_MODE, ...session.listOpts('Payment Mode', [CASH_MODE, 'Wave', 'Orange Money']).filter((v) => !['Autre', 'Crédit client', 'Tiers payant', 'Avoir'].includes(v)), 'Carte bancaire', 'Chèque', 'Virement'])];
// corriger une vente (droit de valider les caisses, comme depuis les sessions de caisse)
const canCorrect = computed(() => session.isAdmin || ((session.permissions || {}).javaPermissions || []).includes('cash:validate'));
const fixSale = ref(null);

async function repay(x) {
  const modes = payModes();
  const before = debtOf(x);
  const f = await ui.form({ title: 'Remboursement - ' + nameOf(x), icon: 'wallet', okLabel: 'Enregistrer',
    message: 'Reste dû : <b>' + m(before) + '</b>. Le client peut rembourser une partie seulement. En espèces, le montant entre dans votre caisse ouverte.',
    fields: [{ key: 'amount', label: 'Montant versé *', type: 'number', value: before, required: true }, { key: 'mode', label: 'Mode', type: 'select', options: modes, value: CASH_MODE },
      { key: 'reference', label: 'Référence (Wave, OM, chèque...)', value: '' }, { key: 'notes', label: 'Note', value: '' }] });
  if (!f) return;
  const amount = Math.round(num(f.amount));
  if (!(amount > 0)) { ui.toast('Montant invalide.', true); return; }
  if (amount > before && !(await ui.confirm('Montant supérieur à la dette', `Le client verse ${m(amount)} pour une dette de ${m(before)} : le surplus (${m(amount - before)}) devient un avoir à son nom. Continuer ?`, 'Continuer'))) return;
  const r = await ui.run('Enregistrement...', () => api.post('/customers/' + encodeURIComponent(idOf(x)) + '/credit-repayment', { amount, mode: f.mode, reference: f.reference, notes: f.notes }));
  if (!r) return;
  ui.toast('Remboursement enregistré : reste dû ' + m(r.debt) + '.');
  if (det.value) { det.value = r; detTab.value = 'payments'; }
  load();
  pos.invalidate();
  const go = await ui.ask({ title: 'Remboursement enregistré', icon: 'check', message: `${m(amount)} reçu de <b>${esc(nameOf(x))}</b> (${esc(f.mode)}). Reste dû : <b>${m(r.debt)}</b>.`,
    buttons: [{ label: 'Fermer', value: null, cls: 'secondary' }, { label: 'Imprimer le reçu', value: 'print', cls: 'primary' }] });
  if (go === 'print') printCreditReceipt({ at: new Date().toISOString(), customer: nameOf(x), amount, mode: f.mode, reference: f.reference, before, after: r.debt, by: session.user && session.user.name }, session.settings);
}

async function grant(x) {
  let id = x ? idOf(x) : '';
  let current = x ? num(x.CreditLimit ?? x.creditLimit) : 0;
  const fields = [];
  let customers = [];
  if (!x) {
    const r = await ui.run('Chargement des clients...', () => api.get('/modules/customers'));
    if (!r) return;
    customers = r.rows.filter((c) => c.Status === 'Active').sort((a, b) => a.CustomerName.localeCompare(b.CustomerName));
    if (!customers.length) { ui.toast('Aucun client enregistré : créez d\'abord la fiche du client (menu Clients).', true); return; }
    // champ avec liste de suggestions : on tape quelques lettres du nom ou du téléphone
    fields.push({ key: 'customer', label: 'Client enregistré * (tapez le nom)', type: 'text', options: customers.map((c) => c.CustomerName + (c.Mobile ? ' · ' + c.Mobile : '')), value: '', required: true });
  }
  fields.push({ key: 'limit', label: 'Crédit accordé (plafond) *', type: 'number', value: current || '', required: true });
  const f = await ui.form({ title: x ? 'Crédit accordé - ' + nameOf(x) : 'Accorder un crédit', icon: 'shield', okLabel: 'Enregistrer', fields,
    message: 'Montant que le client peut devoir au maximum. Dans cette limite, toute caisse lui vend à crédit ; au-delà, un responsable valide. 0 = retirer le crédit (la dette reste due).' });
  if (!f) return;
  if (!x) {
    const c = customers.find((c) => c.CustomerName + (c.Mobile ? ' · ' + c.Mobile : '') === f.customer);
    if (!c) { ui.toast('Choisissez le client.', true); return; }
    id = c.CustomerID;
  }
  const limit = Math.max(0, Math.round(num(f.limit)));
  const ok = await ui.run('Enregistrement...', () => api.post('/customers/' + encodeURIComponent(id) + '/credit-limit', { limit }));
  if (!ok) return;
  ui.toast(limit > 0 ? 'Crédit accordé : ' + m(limit) + '.' : 'Crédit retiré.');
  pos.invalidate();
  await load();
  if (det.value && idOf(det.value) === id) open({ CustomerID: id });
}

async function adjust(x) {
  const f = await ui.form({ title: 'Ajuster le solde - ' + nameOf(x), icon: 'edit', okLabel: 'Enregistrer',
    message: 'Reste dû : <b>' + m(debtOf(x)) + '</b>. Pour une dette oubliée ou mal reprise, une erreur de saisie ou un geste commercial. Le titulaire est prévenu.',
    fields: [{ key: 'way', label: 'Sens', type: 'select', options: ['Augmenter la dette', 'Diminuer la dette'], value: 'Augmenter la dette' },
      { key: 'amount', label: 'Montant *', type: 'number', value: '', required: true },
      { key: 'reason', label: 'Motif *', value: '', required: true, options: ['Reprise de l\'ancien cahier', 'Erreur de saisie', 'Geste commercial'] }] });
  if (!f) return;
  const amount = Math.round(num(f.amount));
  if (!(amount > 0)) { ui.toast('Montant invalide.', true); return; }
  const r = await ui.run('Enregistrement...', () => api.post('/customers/' + encodeURIComponent(idOf(x)) + '/credit-adjust',
    { amount: f.way === 'Diminuer la dette' ? -amount : amount, reason: f.reason }));
  if (!r) return;
  det.value = r;
  ui.toast('Solde ajusté : reste dû ' + m(r.debt) + '.');
  load();
  pos.invalidate();
}
async function editPayment(e) {
  const modes = payModes();
  if (e.PaymentMode && !modes.includes(e.PaymentMode)) modes.unshift(e.PaymentMode);
  const f = await ui.form({ title: 'Modifier le versement du ' + fmtDate(e.DateTime), icon: 'edit', okLabel: 'Enregistrer',
    message: 'Versement de <b>' + m(e.Amount) + '</b> (' + esc(e.PaymentMode) + '), saisi par ' + esc(e.Username || '—') + '. En espèces, l\'attendu de la caisse où il est entré suit ; caisse clôturée : son écart est recalculé.',
    fields: [{ key: 'amount', label: 'Montant versé *', type: 'number', value: e.Amount, required: true },
      { key: 'mode', label: 'Mode', type: 'select', options: modes, value: e.PaymentMode || CASH_MODE },
      { key: 'reference', label: 'Référence (Wave, OM, chèque...)', value: e.Reference },
      { key: 'notes', label: 'Note', value: e.Comment },
      { key: 'reason', label: 'Motif de la modification *', value: '', required: true, options: ['Montant mal saisi', 'Mauvais mode de paiement'] }] });
  if (!f) return;
  const amount = Math.round(num(f.amount));
  if (!(amount > 0)) { ui.toast('Montant invalide (pour annuler le versement, supprimez-le).', true); return; }
  const r = await ui.run('Enregistrement...', () => api.put('/customers/' + encodeURIComponent(idOf(det.value)) + '/credit-payments/' + encodeURIComponent(e.MovementID),
    { amount, mode: f.mode, reference: f.reference, notes: f.notes, reason: f.reason }));
  if (!r) return;
  det.value = r;
  ui.toast('Versement modifié : reste dû ' + m(r.debt) + '.');
  load();
  pos.invalidate();
}
async function deletePayment(e) {
  const f = await ui.form({ title: 'Supprimer le versement du ' + fmtDate(e.DateTime), icon: 'trash', okLabel: 'Supprimer',
    message: 'Le versement de <b>' + m(e.Amount) + '</b> (' + esc(e.PaymentMode) + ') est retiré : la dette du client remonte d\'autant. En espèces, la caisse où il est entré est recalculée. La suppression reste tracée au journal.',
    fields: [{ key: 'reason', label: 'Motif *', value: '', required: true, options: ['Versement saisi deux fois', 'Versement saisi sur le mauvais client', 'Chèque impayé'] }] });
  if (!f) return;
  const r = await ui.run('Suppression...', () => api.post('/customers/' + encodeURIComponent(idOf(det.value)) + '/credit-payments/' + encodeURIComponent(e.MovementID) + '/delete', { reason: f.reason }));
  if (!r) return;
  det.value = r;
  ui.toast('Versement supprimé : reste dû ' + m(r.debt) + '.');
  load();
  pos.invalidate();
}
async function correctSale(saleId) {
  const r = await ui.run('Chargement de la vente...', () => api.get('/sales/' + encodeURIComponent(saleId) + '/fix'));
  if (!r) return;
  if (r.sale.status !== 'COMPLETED') { ui.toast('Cette vente n\'est plus encaissée (annulée) : elle ne se corrige pas.', true); return; }
  fixSale.value = r.sale;
}
async function saleFixed() {
  const id = idOf(det.value);
  fixSale.value = null;
  pos.invalidate();
  load();
  await open({ CustomerID: id });
}

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const digits = (s) => String(s || '').replace(/[^0-9]/g, '');
function reminder(r) {
  const ph = digits(r.WhatsApp);
  const to = ph.length === 9 ? '221' + ph : ph;
  const text = `Bonjour ${r.CustomerName}, sauf erreur de notre part, il reste ${m(r.Debt)} à régler sur votre crédit à la ${session.settings.BusinessName || 'pharmacie'}. Vous pouvez rembourser en plusieurs fois, en espèces, Wave ou Orange Money. Merci.`;
  return 'https://wa.me/' + to + '?text=' + encodeURIComponent(text);
}
onMounted(load);
</script>
