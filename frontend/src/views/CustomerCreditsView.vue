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
      <button v-if="det.debt > 0" class="btn primary sm" @click="repay(det)"><AppIcon name="wallet" :size="13" />Enregistrer un remboursement</button>
      <button v-if="session.canWrite('credits')" class="btn secondary sm" @click="grant(det)"><AppIcon name="shield" :size="13" />Modifier le crédit accordé</button>
      <button class="btn ghost sm" @click="printCreditStatement(det, session.settings)"><AppIcon name="print" :size="13" />Imprimer le relevé</button>
      <a v-if="det.debt > 0 && (det.customer.WhatsApp || det.customer.Mobile)" class="btn ghost sm" target="_blank" rel="noopener" :href="reminder({ CustomerName: det.customer.CustomerName, WhatsApp: det.customer.WhatsApp || det.customer.Mobile, Debt: det.debt })"><AppIcon name="whatsapp" :size="13" />Rappel WhatsApp</a>
    </div>
    <template v-if="det.open.length">
      <h4 style="margin:6px 0">Ventes à crédit restant à payer</h4>
      <div class="tScroll"><table class="dt">
        <thead><tr><th>Date</th><th>Vente</th><th class="num">Montant</th><th class="num">Reste à payer</th></tr></thead>
        <tbody><tr v-for="(o, i) in det.open" :key="i"><td>{{ fmtDate(o.DateTime) }}</td><td>{{ o.SaleNo || o.Notes }}</td><td class="num">{{ m(o.Amount) }}</td><td class="num"><b>{{ m(o.Remaining) }}</b></td></tr></tbody>
      </table></div>
      <p class="fHint">Les remboursements soldent d'abord les ventes à crédit les plus anciennes.</p>
    </template>
    <h4 style="margin:10px 0 6px">Historique</h4>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Date</th><th>Opération</th><th class="num">Montant</th><th>Mode</th><th>Détail</th><th>Par</th><th class="num">Solde</th></tr></thead>
      <tbody><tr v-for="e in det.entries" :key="e.EntryID"><td>{{ fmtDate(e.DateTime) }}</td><td>{{ e.KindLabel }}</td>
        <td class="num"><b :style="{ color: ['PAYMENT', 'CREDIT'].includes(e.Kind) ? 'var(--price)' : '' }">{{ ['PAYMENT', 'CREDIT'].includes(e.Kind) ? '−' : '' }}{{ m(e.Amount) }}</b></td>
        <td>{{ e.PaymentMode }}</td><td>{{ e.Notes }}</td><td>{{ e.Username }}</td><td class="num">{{ m(e.Balance) }}</td></tr>
        <tr v-if="!det.entries.length"><td colspan="7"><div class="empty">Aucun mouvement.</div></td></tr></tbody>
    </table></div>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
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
async function open(row) {
  const r = await ui.run('Chargement...', () => api.get('/customers/' + encodeURIComponent(row.CustomerID) + '/credit'));
  if (r) det.value = r;
}
const idOf = (x) => x.CustomerID || (x.customer && x.customer.CustomerID);
const nameOf = (x) => x.CustomerName || (x.customer && x.customer.CustomerName);
const debtOf = (x) => num(x.Debt ?? x.debt);

async function repay(x) {
  const modes = [...new Set([CASH_MODE, ...session.listOpts('Payment Mode', [CASH_MODE, 'Wave', 'Orange Money']).filter((v) => !['Autre', 'Crédit client', 'Tiers payant', 'Avoir'].includes(v)), 'Carte bancaire', 'Chèque', 'Virement'])];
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
  if (det.value) det.value = r;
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
