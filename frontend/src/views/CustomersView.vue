<template>
  <PageHead title="Clients" sub="Patients réguliers, clients IPM (tiers payant) et clients à crédit.">
    <button v-if="session.has('credits')" class="btn secondary" @click="router.push('/customer-credits')"><AppIcon name="wallet" :size="15" />Crédits clients</button>
    <button v-if="session.canWrite('customers')" class="btn primary" @click="edit = { Status: 'Active', LoyaltyPoints: 0 }"><AppIcon name="plus" :size="15" />Nouveau client</button>
    <button class="btn secondary" @click="bdays = true"><AppIcon name="gift" :size="15" />Anniversaires</button>
  </PageHead>
  <div v-if="rows" class="rowFlex" style="gap:6px;flex-wrap:wrap;margin-bottom:10px">
    <button v-for="(l, k) in KINDS" :key="k" class="btn sm" :class="kind === k ? 'primary' : 'secondary'" @click="kind = k">{{ l }} <small>({{ rows.filter(KIND_TEST[k]).length }})</small></button>
  </div>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="shownRows" :columns="cols" export-name="Clients" empty-icon="users">
    <template #cell-CustomerName="{ value }"><b>{{ value }}</b></template>
    <template #cell-InsurerName="{ row }"><span v-if="row.InsurerName">{{ row.InsurerName }}<br><small style="color:var(--muted)">{{ row.MemberNo }}</small></span></template>
    <template #cell-LoyaltyPoints="{ value }"><span class="pill lime">{{ fmtNum(value) }}</span></template>
    <template #cell-CreditLimit="{ value }"><span v-if="value > 0">{{ m(value) }}</span></template>
    <template #cell-Balance="{ value }"><b v-if="value > 0" style="color:var(--danger)">{{ m(value) }}</b><span v-else-if="value < 0" class="pill ok">avoir {{ m(-value) }}</span></template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Historique" @click="history(row)"><AppIcon name="clock" :size="14" /></button>
      <button class="rowBtn" title="Compte client (avoir, acompte, crédit)" @click="openAccount(row)"><AppIcon name="wallet" :size="14" /></button>
      <a v-if="row.Mobile || row.WhatsApp" class="rowBtn" target="_blank" rel="noopener" :href="'https://wa.me/' + digits(row.WhatsApp || row.Mobile)" title="WhatsApp"><AppIcon name="whatsapp" :size="14" /></a>
      <a v-if="row.Email" class="rowBtn" :href="'mailto:' + row.Email" title="E-mail"><AppIcon name="mail" :size="14" /></a>
      <button v-if="session.canWrite('customers')" class="rowBtn" title="Modifier" @click="edit = { ...row }"><AppIcon name="edit" :size="14" /></button>
      <button v-if="session.isAdmin" class="rowBtn del" title="Supprimer" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="edit" :title="(edit.CustomerID ? 'Modifier' : 'Nouveau') + ' client'" icon="users" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Nom *</label><input v-model="edit.CustomerName" type="text"></div>
      <div class="field"><label>Téléphone</label><input v-model="edit.Mobile" type="text" placeholder="+221 ..."></div>
      <div class="field"><label>WhatsApp</label><input v-model="edit.WhatsApp" type="text"></div>
      <div class="field"><label>E-mail</label><input v-model="edit.Email" type="email"></div>
      <div class="field"><label>Date de naissance</label><input v-model="edit.DateOfBirth" type="date"></div>
      <div class="field"><label>Adresse</label><input v-model="edit.Address" type="text"></div>
      <div class="field"><label>Points de fidélité</label><input v-model.number="edit.LoyaltyPoints" type="number"></div>
      <div class="field"><label>IPM / assurance / mutuelle</label>
        <select v-model="edit.InsurerID"><option value="">Aucune</option><option v-for="i in insurers" :key="i.InsurerID" :value="i.InsurerID">{{ i.Name }} ({{ i.Type }})</option></select></div>
      <template v-if="edit.InsurerID">
        <div class="field"><label>Matricule / n° d'adhérent</label><input v-model="edit.MemberNo" type="text"></div>
        <div class="field"><label>Employeur</label><input v-model="edit.Employer" type="text"></div>
        <div class="field"><label>Taux de prise en charge %</label><input v-model="edit.Coverage" type="number" min="0" max="100" :placeholder="'Par défaut : ' + defaultRate(edit.InsurerID) + ' %'"></div>
      </template>
      <div class="field"><label>Statut</label><select v-model="edit.Status"><option value="Active">Actif</option><option value="Inactive">Inactif</option></select></div>
      <div class="field"><label>Notes</label><input v-model="edit.Notes" type="text"></div>
    </div>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>

  <AppModal v-if="hist" :title="hist.customer.CustomerName + ' - historique'" icon="users" size="lg" @close="hist = null">
    <div class="sumChips">
      <div class="sumChip">Passages<b>{{ hist.totals.visits }}</b></div><div class="sumChip">Total dépensé<b>{{ m(hist.totals.spend) }}</b></div>
      <div class="sumChip">Points<b>{{ fmtNum(hist.customer.LoyaltyPoints) }}</b></div>
    </div>
    <div v-if="!hist.bills.length" class="empty">Aucune facture pour ce client.</div>
    <div v-else class="tScroll"><table class="dt">
      <thead><tr><th>Facture</th><th>Date</th><th class="num">Total</th><th>Mode</th><th>Statut</th></tr></thead>
      <tbody><tr v-for="b in hist.bills" :key="b.BillID"><td>{{ b.BillNo }}</td><td>{{ fmtDate(b.DateTime) }}</td><td class="num"><b>{{ m(b.GrandTotal) }}</b></td><td>{{ b.PaymentMode }}</td><td><StatusPill :status="b.Status" /></td></tr></tbody>
    </table></div>
  </AppModal>

  <AppModal v-if="acc" :title="'Compte - ' + acc.customer.CustomerName" icon="wallet" size="lg" @close="acc = null">
    <div class="sumChips">
      <div class="sumChip">Avoir du client (on lui doit)<b style="color:var(--price)">{{ m(acc.balances.avoir) }}</b></div>
      <div class="sumChip">Dette (il doit)<b :style="{ color: acc.balances.debt ? 'var(--danger)' : '' }">{{ m(acc.balances.debt) }}</b></div>
      <div class="sumChip">Crédit autorisé<b>{{ acc.creditAllowed ? m(acc.customer.CreditLimit) : 'non' }}</b></div>
      <div v-if="acc.customer.IsStaff === 'YES'" class="sumChip">Statut<b>Personnel</b></div>
    </div>
    <div class="rowFlex" style="gap:6px;flex-wrap:wrap;margin-bottom:10px">
      <button v-if="session.canWrite('customers')" class="btn secondary sm" @click="accAction('deposit')"><AppIcon name="plus" :size="13" />Verser un acompte</button>
      <button v-if="session.canWrite('customers') && acc.balances.avoir > 0" class="btn secondary sm" @click="accAction('cash-back')"><AppIcon name="minus" :size="13" />Rendre l'argent</button>
      <button v-if="session.canWrite('customers') && acc.balances.debt > 0" class="btn secondary sm" @click="accAction('credit-payment')"><AppIcon name="wallet" :size="13" />Rembourser le crédit</button>
      <button v-if="owner && acc.customer.IsStaff === 'YES' && acc.balances.debt > 0" class="btn secondary sm" @click="accAction('salary-deduction')"><AppIcon name="users" :size="13" />Retenue sur salaire</button>
      <button v-if="owner || session.canWrite('credits')" class="btn primary sm" @click="grantCredit"><AppIcon name="shield" :size="13" />Accorder un crédit</button>
      <button class="btn ghost sm" @click="statement"><AppIcon name="print" :size="13" />Relevé du mois</button>
    </div>
    <p class="fHint">« Verser un acompte », « Rendre l'argent » et les remboursements de crédit passent par votre caisse ouverte.</p>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Date</th><th>Opération</th><th class="num">Montant</th><th>Mode</th><th>Détail</th><th>Par</th></tr></thead>
      <tbody><tr v-for="e in acc.entries" :key="e.EntryID"><td>{{ fmtDate(e.DateTime) }}</td><td>{{ e.KindLabel }}</td><td class="num"><b>{{ m(e.Amount) }}</b></td><td>{{ e.PaymentMode }}</td><td>{{ e.Notes }} {{ e.CustOrderID }}</td><td>{{ e.Username }}</td></tr>
        <tr v-if="!acc.entries.length"><td colspan="6"><div class="empty">Aucun mouvement.</div></td></tr></tbody>
    </table></div>
  </AppModal>

  <AppModal v-if="bdays" title="Anniversaires du mois" icon="gift" @close="bdays = false">
    <div v-if="!birthdays.length" class="empty">Aucun anniversaire ce mois-ci.</div>
    <div v-for="c in birthdays" :key="c.CustomerID" class="tRow"><span class="tl"><AppIcon name="gift" :size="15" />{{ c.CustomerName }}</span><b>{{ fmtDate(c.DateOfBirth) }}</b></div>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtNum, fmtDate, num, CASH_MODE } from '../utils/format.js';
import { printDepositReceipt, printStatement } from '../utils/print.js';

const session = useSession();
const router = useRouter();
// clients IPM (rattachés à un tiers payant), clients réguliers, clients à crédit (crédit accordé) et débiteurs
const KINDS = { all: 'Tous', ipm: 'Avec IPM / assurance', regular: 'Clients réguliers', credit: 'Crédit accordé', debtors: 'Débiteurs' };
const KIND_TEST = { all: () => true, ipm: (c) => !!c.InsurerID, regular: (c) => !c.InsurerID, credit: (c) => num(c.CreditLimit) > 0, debtors: (c) => num(c.Balance) > 0 };
const kind = ref('all');
const shownRows = computed(() => (rows.value || []).filter(KIND_TEST[kind.value]));
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const edit = ref(null);
const hist = ref(null);
const bdays = ref(false);
const acc = ref(null);
const owner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
async function openAccount(c) { const r = await ui.run('Chargement...', () => api.get('/customers/' + encodeURIComponent(c.CustomerID) + '/account')); if (r) acc.value = r; }
const ACC = {
  deposit: { title: 'Verser un acompte', label: 'Montant', modes: true },
  'cash-back': { title: 'Rendre l\'argent', label: 'Montant rendu (sort de la caisse)' },
  'credit-payment': { title: 'Remboursement du crédit', label: 'Montant remboursé', modes: true },
  'salary-deduction': { title: 'Retenue sur salaire', label: 'Montant retenu (aucun argent en caisse)', period: true }
};
async function accAction(kind) {
  const d = ACC[kind];
  const modes = session.listOpts('Payment Mode', [CASH_MODE, 'Wave', 'Orange Money']).filter((x) => x !== 'Autre');
  const fields = [{ key: 'amount', label: d.label, type: 'number', value: kind === 'cash-back' ? acc.value.balances.avoir : kind !== 'deposit' ? acc.value.balances.debt : '' }];
  if (d.modes) fields.push({ key: 'mode', label: 'Mode', type: 'select', options: modes, value: modes[0] });
  if (d.period) fields.push({ key: 'period', label: 'Mois de paie', type: 'text', value: new Date().toISOString().slice(0, 7) });
  fields.push({ key: 'notes', label: 'Note', type: 'text', value: '' });
  const f = await ui.form({ title: d.title, icon: 'wallet', okLabel: 'Enregistrer', fields });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => api.post('/customers/' + encodeURIComponent(acc.value.customer.CustomerID) + '/' + kind, { ...f, amount: num(f.amount) }));
  if (!r) return;
  if (kind === 'deposit' && r.receipt) printDepositReceipt(r.receipt, session.settings);
  openAccount(acc.value.customer);
}
async function grantCredit() {
  const f = await ui.form({ title: 'Accorder un crédit', icon: 'shield', okLabel: 'Enregistrer', message: 'Montant autorisé (0 = retirer le crédit). Le crédit client doit être activé dans les Paramètres ; sinon seul le crédit du personnel est possible.',
    fields: [{ key: 'limit', label: 'Plafond', type: 'number', value: acc.value.customer.CreditLimit || 0 }, { key: 'staff', label: 'Membre du personnel ?', type: 'select', options: ['Non', 'Oui'], value: acc.value.customer.IsStaff === 'YES' ? 'Oui' : 'Non' }] });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => api.post('/customers/' + encodeURIComponent(acc.value.customer.CustomerID) + '/credit-limit', { limit: num(f.limit), isStaff: f.staff === 'Oui' }));
  if (r) { acc.value = r; load(); }
}
async function statement() {
  const month = await ui.prompt('Relevé du mois', 'Mois (AAAA-MM)', new Date().toISOString().slice(0, 7));
  if (!month) return;
  const r = await ui.run('Chargement...', () => api.get('/customers/' + encodeURIComponent(acc.value.customer.CustomerID) + '/statement?month=' + encodeURIComponent(month)));
  if (r) printStatement(r, session.settings);
}
const digits = (s) => String(s || '').replace(/[^0-9]/g, '');
const cols = [
  { key: 'CustomerID', label: 'ID' }, { key: 'CustomerName', label: 'Client' }, { key: 'Mobile', label: 'Téléphone' },
  { key: 'InsurerName', label: 'Tiers payant' }, { key: 'CreditLimit', label: 'Crédit accordé', num: true }, { key: 'Balance', label: 'Reste dû', num: true },
  { key: 'DateOfBirth', label: 'Naissance', format: fmtDate }, { key: 'LoyaltyPoints', label: 'Points', num: true }, { key: 'Status', label: 'Statut' }
];
const birthdays = computed(() => { const mo = new Date().getMonth() + 1; return (rows.value || []).filter((c) => c.DateOfBirth && Number(String(c.DateOfBirth).split('-')[1]) === mo); });
const insurers = ref([]);
const defaultRate = (id) => { const i = insurers.value.find((x) => x.InsurerID === id); return i ? i.DefaultCoverage : ''; };
async function load() {
  const r = await ui.run('Chargement...', () => api.get('/modules/customers'));
  if (r) rows.value = r.rows;
  // liste des assureurs : page Tiers payant (responsables) ou données de caisse (caissiers)
  try { insurers.value = (await api.get('/modules/insurers')).rows.filter((i) => i.Status === 'Active'); }
  catch (e) { try { await pos.load(); insurers.value = pos.insurers; } catch (e2) { insurers.value = []; } }
}
async function save() {
  if (!String(edit.value.CustomerName || '').trim()) { ui.toast('Le nom est obligatoire.', true); return; }
  const ok = await ui.run('Enregistrement...', () => api.post('/modules/customers', edit.value));
  if (ok) { ui.toast('Client enregistré.'); edit.value = null; pos.invalidate(); load(); }
}
async function remove(c) {
  if (!(await ui.confirm('Supprimer', `Supprimer définitivement <b>${c.CustomerName}</b> ?`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => api.del('/modules/customers/' + encodeURIComponent(c.CustomerID)));
  if (ok) load();
}
async function history(c) { const r = await ui.run('Chargement...', () => api.get('/customers/' + encodeURIComponent(c.CustomerID) + '/history')); if (r) hist.value = r; }
onMounted(load);
</script>
