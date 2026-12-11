<template>
  <PageHead title="Finances" sub="Ventes, dépenses, trésorerie, rapprochement, TVA et comptabilité (réservé au propriétaire et aux responsables).">
    <button class="btn secondary" @click="reload"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div class="tabs">
    <button v-for="(l, k) in TABS" :key="k" :class="{ on: tab === k }" @click="go(k)">{{ l }}</button>
  </div>

  <!-- ===== vue d'ensemble ===== -->
  <template v-if="tab === 'overview' && ov">
    <div class="kpiGrid">
      <div class="kpi"><span>Ventes du mois</span><b>{{ m(ov.month.Sales) }}</b><small>{{ ov.result.bills }} facture(s)</small></div>
      <div class="kpi"><span>Dépenses du mois</span><b>{{ m(ov.month.Expenses) }}</b><small>achats {{ m(ov.month.Purchases) }}</small></div>
      <div class="kpi"><span>Ventes − dépenses</span><b :style="{ color: ov.month.SalesMinusSpend < 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(ov.month.SalesMinusSpend) }}</b><small>TTC, sans valorisation du stock</small></div>
      <div class="kpi"><span>Résultat estimé du mois (HT)</span><b :style="{ color: ov.result.result < 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(ov.result.result) }}</b><small>marge {{ ov.result.marginPct }} %</small></div>
      <div class="kpi"><span>Résultat de l'exercice</span><b>{{ m(ov.fiscalYear.result) }}</b><small>depuis le {{ fmtDate(ov.fiscalYear.from) }}</small></div>
      <div class="kpi"><span>Dû par les organismes</span><b>{{ m(ov.receivables.insurers) }}</b></div>
      <div class="kpi"><span>Dû aux fournisseurs</span><b>{{ m(supDue ? supDue.due : ov.receivables.suppliers) }}</b><small v-if="supDue">en retard {{ m(supDue.late) }} · sous 7 j {{ m(supDue.within7) }}</small></div>
      <div class="kpi"><span>Total disponible</span><b>{{ m(ov.available !== undefined ? ov.available : ov.accounts.filter((a) => a.Status === 'Active').reduce((s, a) => s + a.Balance, 0)) }}</b><small>{{ ov.accounts.length }} compte(s){{ ov.drawers ? ' + tiroirs ' + m(ov.drawers) : '' }}</small></div>
    </div>
    <div class="card"><div class="cardHead"><h3><AppIcon name="chart" :size="16" /> 12 mois</h3><button class="btn ghost sm" @click="exportOv"><AppIcon name="download" :size="14" />Excel</button></div>
      <div class="cardBody">
        <div class="bars"><div v-for="x in ov.months" :key="x.Month" class="bar" :title="x.Month + ' : ' + m(x.Sales)"><div class="bS" :style="{ height: pct(x.Sales) + '%' }"></div><div class="bE" :style="{ height: pct(x.Expenses + x.Purchases) + '%' }"></div><small>{{ x.Month.slice(5) }}</small></div></div>
        <p class="fHint"><span class="dot s"></span> ventes <span class="dot e"></span> dépenses + achats</p>
      </div></div>
  </template>

  <!-- ===== résumé financier (document du mois ou de l'année) ===== -->
  <FinancialStatement v-if="tab === 'statement'" />

  <!-- ===== résultat ===== -->
  <template v-if="tab === 'result'">
    <div class="rowFlex" style="gap:8px;margin-bottom:10px;flex-wrap:wrap"><input v-model="per.from" type="date" style="width:auto"><input v-model="per.to" type="date" style="width:auto"><button class="btn primary" @click="loadResult">Calculer</button></div>
    <div v-if="res" class="tScroll"><table class="dt">
      <thead><tr><th></th><th class="num">Période</th><th class="num">Période précédente</th><th class="num">Il y a un an</th></tr></thead>
      <tbody><tr v-for="r in RES_ROWS" :key="r[0]" :class="{ grandRow: r[0] === 'result' }"><td>{{ r[1] }}</td><td class="num">{{ fv(res.current, r[0]) }}</td><td class="num">{{ fv(res.previous, r[0]) }}</td><td class="num">{{ fv(res.lastYear, r[0]) }}</td></tr></tbody>
    </table>
      <p class="fHint">Résultat HT = marge brute (ventes HT − coût vendu, nets des avoirs) + autres revenus − charges (hors achats, hors TVA, dépenses annulées exclues) − pertes de stock.<span v-if="res.current.linesWithoutCost" style="color:var(--warn-ink)"> ⚠ {{ res.current.linesWithoutCost }} ligne(s) vendue(s) sans coût d'achat : la marge est surestimée.</span></p></div>
  </template>

  <!-- ===== trésorerie ===== -->
  <template v-if="tab === 'treasury'">
    <div class="rowFlex" style="gap:8px;margin-bottom:10px;flex-wrap:wrap">
      <button class="btn primary" @click="editAcc({ Kind: 'Banque' })"><AppIcon name="plus" :size="15" />Nouveau compte</button>
      <button class="btn secondary" @click="moveForm('move')"><AppIcon name="wallet" :size="15" />Mouvement</button>
      <button class="btn secondary" @click="moveForm('adjust')"><AppIcon name="updown" :size="15" />Ajuster au solde réel</button>
      <button class="btn secondary" @click="moveForm('transfer')"><AppIcon name="split" :size="15" />Transfert</button>
    </div>
    <div class="accGrid">
      <div v-for="a in accounts" :key="a.AccountID" class="acc" :class="{ off: a.Status !== 'Active' }" @click="openStatement(a)">
        <small>{{ a.Kind }}{{ a.IsMain === 'YES' ? ' · principal' : '' }}</small><b>{{ a.Name }}</b><span :style="{ color: a.Balance < 0 ? 'var(--danger)' : '' }">{{ m(a.Balance) }}</span>
        <button class="rowBtn" title="Modifier" @click.stop="editAcc(a)"><AppIcon name="edit" :size="13" /></button>
      </div>
    </div>
    <p class="fHint">Chaque type a un compte principal : il reçoit les encaissements Wave, Orange Money et carte, les caisses clôturées et les retraits vers le coffre. Les paiements des fournisseurs et des organismes vont sur le compte choisi.</p>
    <div v-if="stmt" class="card" style="margin-top:12px">
      <div class="cardHead"><h3>Relevé : {{ stmt.account.Name }}</h3><span>Solde <b>{{ m(stmt.balance) }}</b></span></div>
      <div class="cardBody">
        <div class="rowFlex" style="gap:8px;margin-bottom:8px;flex-wrap:wrap">
          <input v-model="sf.from" type="date" style="width:auto"><input v-model="sf.to" type="date" style="width:auto">
          <select v-model="sf.direction" style="width:auto"><option value="">Entrées et sorties</option><option value="in">Entrées</option><option value="out">Sorties</option></select>
          <select v-model="sf.origin" style="width:auto"><option value="">Automatiques et saisies</option><option value="auto">Automatiques</option><option value="manual">Saisies</option></select>
          <select v-model="sf.type" style="width:auto"><option value="">Tous les types</option><option v-for="t in stmt.types || []" :key="t">{{ t }}</option></select>
          <input v-model="sf.q" type="text" placeholder="Rechercher..." style="max-width:200px">
          <button class="btn secondary sm" @click="openStatement(stmt.account)">Filtrer</button>
          <button class="btn ghost sm" @click="exportStmt('csv')"><AppIcon name="download" :size="14" />CSV</button>
          <button class="btn ghost sm" @click="exportStmt()"><AppIcon name="download" :size="14" />Excel</button>
        </div>
        <p v-if="stmt.truncated" class="fHint" style="color:var(--warn-ink)">Plus de 500 lignes : seules les 500 plus récentes sont affichées et exportées. Réduisez la période.</p>
        <p v-if="stmt.account.StartDate" class="fHint">Compte suivi depuis le {{ fmtDate(stmt.account.StartDate) }} (solde de départ {{ m(stmt.account.OpeningBalance) }}).</p>
        <div class="sumChips"><div class="sumChip">Entrées<b style="color:var(--price)">{{ m(stmt.totals.in) }}</b></div><div class="sumChip">Sorties<b style="color:var(--danger)">{{ m(stmt.totals.out) }}</b></div></div>
        <div class="tScroll"><table class="dt">
          <thead><tr><th>Date</th><th>Opération</th><th>Libellé</th><th>Réf.</th><th class="num">Montant</th><th class="num">Solde</th><th></th></tr></thead>
          <tbody><tr v-for="l in stmt.rows" :key="l.id" :style="l.cancelled ? 'opacity:.45;text-decoration:line-through' : ''">
            <td>{{ fmtDate(l.date) }}</td><td>{{ l.type }}<span v-if="l.counted" class="pill" style="margin-left:4px">compté</span></td><td>{{ l.label }}<small v-if="l.cancelled" style="display:block">annulé : {{ l.cancelReason }}</small></td><td>{{ l.ref }}</td>
            <td class="num" :style="{ color: l.amount < 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(l.amount) }}</td><td class="num">{{ l.cancelled ? '' : m(l.balance) }}</td>
            <td style="white-space:nowrap"><button v-if="(l.editable || l.source === 'expense') && !l.cancelled" class="rowBtn" title="Corriger" @click="editLine(l)"><AppIcon name="edit" :size="13" /></button><button v-if="(l.editable || l.source === 'expense') && !l.cancelled" class="rowBtn del" title="Annuler avec un motif" @click="cancelLine(l)"><AppIcon name="x" :size="13" /></button></td></tr></tbody>
        </table></div>
      </div>
    </div>
  </template>

  <!-- ===== rapprochement ===== -->
  <template v-if="tab === 'reconcile'">
    <div class="card"><div class="cardBody">
      <p class="fHint" style="margin-top:0">Importez le relevé Wave ou Orange Money (Excel ou CSV) : il est comparé aux paiements enregistrés en caisse. Les colonnes sont reconnues par leur nom ; seules la date, le montant et la référence sont lus (aucun nom ni numéro de client n'est envoyé).</p>
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap">
        <select v-model="rc.mode" style="width:auto"><option>Wave</option><option>Orange Money</option><option>Carte bancaire</option></select>
        <input type="file" accept=".xlsx,.xls,.csv,.tsv" @change="pickStatement">
      </div>
      <div v-if="rc.cols.length" class="fGrid" style="margin-top:10px">
        <div class="field"><label>Colonne date</label><select v-model="rc.map.date"><option v-for="c in rc.cols" :key="c">{{ c }}</option></select></div>
        <div class="field"><label>Colonne montant</label><select v-model="rc.map.amount"><option v-for="c in rc.cols" :key="c">{{ c }}</option></select></div>
        <div class="field"><label>Colonne référence</label><select v-model="rc.map.ref"><option value="">(aucune)</option><option v-for="c in rc.cols" :key="c">{{ c }}</option></select></div>
      </div>
      <button v-if="rc.cols.length" class="btn primary" style="margin-top:8px" @click="runReconcile">Comparer</button>
    </div></div>
    <template v-if="rc.result">
      <div class="sumChips" style="margin-top:12px"><div class="sumChip">Relevé<b>{{ m(rc.result.totals.statement) }}</b></div><div class="sumChip">Enregistré en caisse<b>{{ m(rc.result.totals.recorded) }}</b></div>
        <div class="sumChip">Écart<b :style="{ color: rc.result.totals.diff ? 'var(--danger)' : 'var(--price)' }">{{ m(rc.result.totals.diff) }}</b></div><div class="sumChip">Retrouvés<b>{{ rc.result.matched }}</b></div></div>
      <div class="tScroll"><table class="dt"><thead><tr><th>Jour</th><th class="num">Relevé</th><th class="num">Caisse</th><th class="num">Écart</th></tr></thead>
        <tbody><tr v-for="d in rc.result.byDay" :key="d.date" :style="d.diff ? 'background:rgba(176,87,60,.07)' : ''"><td>{{ fmtDate(d.date) }}</td><td class="num">{{ m(d.statement) }}</td><td class="num">{{ m(d.recorded) }}</td><td class="num"><b>{{ m(d.diff) }}</b></td></tr></tbody></table></div>
      <div class="fGrid" style="margin-top:12px">
        <div class="card"><div class="cardHead"><h3>Sur le relevé, non enregistrés en caisse ({{ rc.result.notRecorded.length }})</h3></div><div class="cardBody"><div v-for="r in rc.result.notRecorded" :key="r.i" class="tRow"><span class="tl">{{ fmtDate(r.date) }} {{ r.ref }}</span><b>{{ m(r.amount) }}</b></div></div></div>
        <div class="card"><div class="cardHead"><h3>En caisse, absents du relevé ({{ rc.result.missing.length }})</h3></div><div class="cardBody"><div v-for="p in rc.result.missing" :key="p.PaymentID" class="tRow"><span class="tl">{{ fmtDate(p.DateTime) }} {{ p.BillNo || p.Type }} · {{ p.Username }} {{ p.Reference }}</span><b>{{ m(p.amount) }}</b></div></div></div>
      </div>
    </template>
  </template>

  <!-- ===== charges récurrentes ===== -->
  <template v-if="tab === 'recurring' && ov">
    <button class="btn primary" style="margin-bottom:10px" @click="editRec({ DayOfMonth: 1, Status: 'Active' })"><AppIcon name="plus" :size="15" />Nouvelle charge récurrente</button>
    <DataTable :rows="ov.recurring" :columns="recCols" empty-icon="wallet">
      <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
      <template #actions="{ row }"><button class="rowBtn" @click="editRec(row)"><AppIcon name="edit" :size="14" /></button></template>
    </DataTable>
    <p class="fHint">Loyer, salaires… inscrits seuls chaque mois en dépense (avec le compte payeur choisi). Un mois se corrige ou s'annule depuis le relevé du compte.</p>
  </template>

  <!-- ===== TVA et comptabilité ===== -->
  <template v-if="tab === 'vat'">
    <div class="rowFlex" style="gap:8px;margin-bottom:10px;flex-wrap:wrap"><input v-model="per.from" type="date" style="width:auto"><input v-model="per.to" type="date" style="width:auto">
      <button class="btn primary" @click="loadVat">TVA</button>
      <button v-if="session.isAdmin" class="btn ghost" @click="editPlan">Plan comptable</button></div>
    <div class="card" style="margin-bottom:12px"><div class="cardHead"><h3><AppIcon name="bill" :size="16" /> Déclaration de TVA du mois (DGID)</h3>
      <div class="rowFlex" style="gap:6px"><input v-model="decl.month" type="month" style="width:auto"><input v-model="decl.credit" type="number" placeholder="crédit précédent (auto)" style="width:170px"><button class="btn secondary sm" @click="loadDeclaration">Remplir</button></div></div>
      <div v-if="decl.r" class="cardBody"><table class="miniTable"><tbody><tr v-for="l in decl.r.lines" :key="l.line" :style="{ fontWeight: [110, 115].includes(l.line) ? 800 : 400 }"><td style="width:50px">{{ l.line }}</td><td>{{ l.label }}</td><td class="num">{{ m(l.value) }}</td><td class="num" style="color:var(--muted)">{{ l.vat !== undefined ? 'TVA ' + m(l.vat) : '' }}</td></tr></tbody></table>
        <p class="fHint">{{ decl.r.note }} La paie n'a pas de TVA : elle a sa VRS (Espace RH → Déclarations).</p></div></div>
    <template v-if="vat">
      <div class="sumChips"><div class="sumChip">TVA collectée<b>{{ m(vat.totals.collected) }}</b></div><div class="sumChip">TVA déductible<b>{{ m(vat.totals.deductible) }}</b></div>
        <div class="sumChip">{{ vat.totals.payable < 0 ? 'Crédit de TVA' : 'TVA à payer' }}<b>{{ m(Math.abs(vat.totals.payable)) }}</b></div></div>
      <div class="tScroll"><table class="dt"><thead><tr><th>Mois</th><th class="num">Collectée</th><th class="num">Déductible</th><th class="num">À payer</th></tr></thead>
        <tbody><tr v-for="r in vat.rows" :key="r.Month"><td>{{ r.Month }}</td><td class="num">{{ m(r.Collected) }}</td><td class="num">{{ m(r.Deductible) }}</td><td class="num"><b>{{ m(r.Payable) }}</b></td></tr></tbody></table></div>
      <p class="fHint">Collectée : lignes de vente (taux figé à la vente), nette des avoirs. Déductible : TVA saisie sur les factures fournisseurs et les dépenses.</p>
    </template>
    <div class="card" style="margin-top:12px"><div class="cardHead"><h3><AppIcon name="download" :size="16" /> Export comptable</h3>
      <div class="rowFlex" style="gap:6px;flex-wrap:wrap"><input v-model="ex.from" type="date" style="width:auto"><input v-model="ex.to" type="date" style="width:auto">
        <select v-model="ex.detail" style="width:auto"><option value="day">Une écriture par jour</option><option value="sale">Une écriture par vente</option></select>
        <button class="btn secondary sm" @click="previewAccounting">Voir</button></div></div>
      <div v-if="ex.r" class="cardBody">
        <p v-if="ex.r.pendingGaps.count" class="fHint" style="color:var(--warn-ink);font-weight:700">⚠ {{ ex.r.pendingGaps.count }} caisse(s) avec un écart à vérifier ({{ m(ex.r.pendingGaps.amount) }}) : pas encore dans le fichier. Il y entre dès que la caisse est marquée « Vérifiée ».</p>
        <table class="miniTable"><thead><tr><th>Journal</th><th class="num">Écritures</th><th class="num">Débit</th><th class="num">Crédit</th></tr></thead>
          <tbody><tr v-for="j in ex.r.byJournal" :key="j.journal"><td><b>{{ j.journal }}</b> {{ JOURNALS[j.journal] || '' }}</td><td class="num">{{ j.entries }}</td><td class="num">{{ m(j.debit) }}</td><td class="num">{{ m(j.credit) }}</td></tr></tbody></table>
        <p class="fHint" :style="{ color: ex.r.totals.balanced ? 'var(--price)' : 'var(--danger)', fontWeight: 700 }">{{ ex.r.byJournal.every((j) => j.balanced) ? 'Chaque journal est équilibré.' : '⚠ Un journal est déséquilibré.' }}</p>
        <button class="btn primary" @click="exportAccounting"><AppIcon name="download" :size="15" />Télécharger les écritures (CSV)</button>
      </div></div>
    <p v-if="acctInfo" class="fHint">{{ acctInfo }}</p>
  </template>

  <!-- ===== clients ===== -->
  <template v-if="tab === 'clients'">
    <DataTable :rows="clients || []" :columns="cliCols" export-name="Comptes_clients" empty-icon="users">
      <template #cell-CustomerName="{ row }"><b>{{ row.CustomerName }}</b><span v-if="row.IsStaff === 'YES'" class="pill" style="margin-left:5px">Personnel</span></template>
    </DataTable>
    <p class="fHint">Avoirs et acomptes : ce que la pharmacie garde pour ses clients (elle le leur doit). Dettes : achats à crédit pas encore remboursés.</p>
  </template>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue';
import { useRoute } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import FinancialStatement from '../components/finance/FinancialStatement.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtDate, todayStr } from '../utils/format.js';
import { exportObjects, readFirstSheet } from '../utils/excel.js';

const TABS = { overview: 'Vue d\'ensemble', statement: 'Résumé financier', result: 'Résultat', treasury: 'Trésorerie', reconcile: 'Rapprochement', recurring: 'Charges récurrentes', vat: 'TVA & comptabilité', clients: 'Avoirs & dettes clients' };
const KINDS = ['Coffre', 'Banque', 'Wave', 'Orange Money'];
const RES_ROWS = [['salesTtc', 'Ventes TTC'], ['salesHt', 'Ventes HT (nettes des avoirs)'], ['costOfSales', 'Coût des produits vendus'], ['grossMargin', 'Marge brute'], ['marginPct', 'Taux de marge %'], ['otherRevenue', 'Autres revenus'], ['charges', 'Charges'], ['stockLosses', 'Pertes de stock'], ['result', 'Résultat estimé (HT)']];
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const tab = ref('overview');
const ov = ref(null);
const res = ref(null);
const accounts = ref([]);
const stmt = ref(null);
const vat = ref(null);
const clients = ref(null);
const acctInfo = ref('');
const first = todayStr().slice(0, 8) + '01';
const per = reactive({ from: first, to: todayStr() });
const sf = reactive({ from: '', to: '', direction: '', q: '', origin: '', type: '' });
const JOURNALS = { VT: 'Ventes', AC: 'Achats', CA: 'Caisse', BQ: 'Banque et mobile money', OD: 'Opérations diverses' };
const prevMonth = (() => { const d = new Date(); d.setDate(0); const e = d.toISOString().slice(0, 10); return { from: e.slice(0, 8) + '01', to: e }; })();
const ex = reactive({ ...prevMonth, detail: 'day', r: null });
const supDue = ref(null);
const rc = reactive({ mode: 'Wave', rows: [], cols: [], map: { date: '', amount: '', ref: '' }, result: null });
const recCols = [{ key: 'Label', label: 'Charge' }, { key: 'Category', label: 'Catégorie' }, { key: 'Amount', label: 'Montant', num: true, format: m }, { key: 'DayOfMonth', label: 'Jour', num: true }, { key: 'LastPeriod', label: 'Dernier mois inscrit' }, { key: 'Status', label: 'Statut' }];
const cliCols = [{ key: 'CustomerName', label: 'Client' }, { key: 'Mobile', label: 'Téléphone' }, { key: 'avoir', label: 'Avoir (on lui doit)', num: true, format: m }, { key: 'debt', label: 'Dette (il doit)', num: true, format: m }, { key: 'CreditLimit', label: 'Plafond', num: true, format: m }];
const fv = (o, k) => (k === 'marginPct' ? o[k] + ' %' : m(o[k]));
const maxBar = () => Math.max(1, ...ov.value.months.map((x) => Math.max(x.Sales, x.Expenses + x.Purchases)));
const pct = (v) => Math.round((num(v) / maxBar()) * 100);

async function loadOv() {
  const r = await ui.run('Chargement...', () => api.get('/finance/overview'));
  if (r) { ov.value = r; accounts.value = r.accounts; }
  const inv = await api.get('/purchases/invoices?filter=due').catch(() => null);
  supDue.value = inv ? inv.totals : null;
}
async function loadResult() { const r = await ui.run('Calcul...', () => api.get(`/finance/result?from=${per.from}&to=${per.to}`)); if (r) res.value = r; }
async function loadAccounts() { const r = await ui.run('Chargement...', () => api.get('/finance/accounts')); if (r) accounts.value = r.rows; }
async function loadVat() { const r = await ui.run('Calcul...', () => api.get(`/finance/vat?from=${per.from}&to=${per.to}`)); if (r) vat.value = r; }
async function loadClients() { const r = await ui.run('Chargement...', () => api.get('/finance/customer-accounts')); if (r) clients.value = r.rows; }
const decl = reactive({ month: (() => { const d = new Date(); d.setDate(0); return d.toISOString().slice(0, 7); })(), credit: '', r: null });
async function loadDeclaration() { const r = await ui.run('Déclaration...', () => api.get('/finance/vat-declaration', { month: decl.month, previousCredit: decl.credit })); if (r) decl.r = r; }
function go(k) {
  tab.value = k;
  if (k === 'result' && !res.value) loadResult();
  if (k === 'treasury') loadAccounts();
  if (k === 'vat' && !vat.value) loadVat();
  if (k === 'clients') loadClients();
  if ((k === 'overview' || k === 'recurring') && !ov.value) loadOv();
}
function reload() { ov.value = null; go(tab.value); if (tab.value !== 'overview') loadOv(); }

async function editAcc(a) {
  const f = await ui.form({ title: a.AccountID ? 'Compte ' + a.Name : 'Nouveau compte', icon: 'wallet', okLabel: 'Enregistrer', fields: [
    { key: 'name', label: 'Nom', type: 'text', value: a.Name || '' }, { key: 'kind', label: 'Type', type: 'select', options: KINDS, value: a.Kind || 'Banque' },
    { key: 'opening', label: 'Solde au départ', type: 'number', value: a.OpeningBalance || 0 }, { key: 'start', label: 'Date de départ (le solde ci-dessus est celui de ce jour)', type: 'date', value: a.StartDate || '' }, { key: 'code', label: 'Compte comptable (facultatif)', type: 'text', value: a.AccountingCode || '' },
    { key: 'main', label: 'Compte principal du type ?', type: 'select', options: ['Non', 'Oui'], value: a.IsMain === 'YES' ? 'Oui' : 'Non' },
    { key: 'status', label: 'État', type: 'select', options: ['Actif', 'Fermé'], value: a.Status === 'Closed' ? 'Fermé' : 'Actif' }] });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', () => api.post('/finance/accounts', { accountId: a.AccountID, name: f.name, kind: f.kind, openingBalance: num(f.opening), startDate: f.start, accountingCode: f.code, isMain: f.main === 'Oui', status: f.status === 'Fermé' ? 'Closed' : 'Active' }));
  if (ok) loadAccounts();
}
async function moveForm(kind) {
  if (!accounts.value.length) await loadAccounts();
  const act = accounts.value.filter((a) => a.Status === 'Active');
  const opts = act.map((a) => ({ value: a.AccountID, label: `${a.Name} (${m(a.Balance)})` }));
  const cur = stmt.value ? stmt.value.account.AccountID : (act[0] || {}).AccountID;
  const fields = [{ key: 'from', label: kind === 'transfer' ? 'Depuis le compte' : 'Compte', type: 'select', options: opts, value: cur }];
  if (kind === 'transfer') fields.push({ key: 'to', label: 'Vers le compte', type: 'select', options: opts, value: (act.find((a) => a.AccountID !== cur) || {}).AccountID }, { key: 'amount', label: 'Montant *', type: 'number', required: true });
  if (kind === 'move') fields.push({ key: 'direction', label: 'Sens', type: 'select', options: [{ value: 'in', label: 'Entrée d\'argent' }, { value: 'out', label: 'Sortie d\'argent' }], value: 'out' }, { key: 'amount', label: 'Montant *', type: 'number', required: true }, { key: 'date', label: 'Date', type: 'date', value: todayStr() });
  if (kind === 'adjust') fields.push({ key: 'real', label: 'Solde réel (relevé, coffre compté) *', type: 'number', required: true });
  fields.push({ key: 'label', label: 'Motif *', type: 'text', required: true }, { key: 'ref', label: 'Référence', type: 'text' });
  if (kind === 'move') fields.push({ key: 'acc', label: 'Envoyer au comptable (compte d\'attente 4711) ?', type: 'select', options: ['Oui', 'Non'], value: 'Oui' });
  const TITLES = { transfer: 'Transfert entre comptes', move: 'Mouvement de trésorerie', adjust: 'Ajuster au solde réel' };
  const f = await ui.form({ title: TITLES[kind], icon: 'split', okLabel: 'Enregistrer', message: kind === 'adjust' ? 'L\'écart avec le solde calculé est écrit sur le compte et toujours envoyé au comptable.' : kind === 'move' ? 'Pour une dépense ou un revenu, utilisez plutôt une transaction : elle compte dans le résultat et la TVA.' : '', fields });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/finance/moves', { kind, accountId: f.from, toAccountId: f.to, amount: num(f.amount), direction: f.direction, date: f.date, realBalance: kind === 'adjust' ? num(f.real) : undefined, label: f.label, reference: f.ref, toAccounting: f.acc !== 'Non' }); return true; });
  if (ok) { loadAccounts(); if (stmt.value) openStatement(stmt.value.account); }
}
async function editLine(l) {
  if (l.source === 'expense') {
    if (!accounts.value.length) await loadAccounts();
    const e = (await api.get('/modules/expenses').catch(() => ({ rows: [] }))).rows.find((x) => x.ExpenseID === l.id) || {};
    const f = await ui.form({ title: 'Corriger la transaction ' + l.id, icon: 'edit', okLabel: 'Corriger', fields: [
      { key: 'date', label: 'Date', type: 'date', value: e.Date }, { key: 'category', label: 'Catégorie', type: 'text', value: e.Category, options: session.listOpts('Expense Category') },
      { key: 'paidTo', label: 'Libellé / payé à', type: 'text', value: e.PaidTo }, { key: 'amount', label: 'Montant TTC', type: 'number', value: e.Amount }, { key: 'vatAmount', label: 'dont TVA', type: 'number', value: e.VatAmount || 0 },
      { key: 'accountId', label: 'Payé depuis le compte', type: 'select', options: [{ value: '', label: 'Aucun compte (charge seulement)' }, ...accounts.value.map((a) => ({ value: a.AccountID, label: a.Name }))], value: e.AccountID || '' },
      { key: 'reason', label: 'Motif *', type: 'text', required: true }] });
    if (!f) return;
    const ok = await ui.run('Correction...', async () => { await api.post('/finance/expenses/' + encodeURIComponent(l.id) + '/correct', { ...f, amount: num(f.amount), vatAmount: num(f.vatAmount) }); return true; });
    if (ok) { openStatement(stmt.value.account); loadAccounts(); }
    return;
  }
  const f = await ui.form({ title: 'Corriger la ligne', icon: 'edit', okLabel: 'Corriger', fields: [
    { key: 'amount', label: 'Montant', type: 'number', value: Math.abs(l.amount) }, { key: 'date', label: 'Date', type: 'date', value: String(l.date).slice(0, 10) },
    { key: 'label', label: 'Libellé', type: 'text', value: l.label }, { key: 'reason', label: 'Motif *', type: 'text', required: true }] });
  if (!f) return;
  const ok = await ui.run('Correction...', async () => { await api.post('/finance/moves/' + encodeURIComponent(l.id) + '/edit', { ...f, amount: num(f.amount) }); return true; });
  if (ok) { openStatement(stmt.value.account); loadAccounts(); }
}
async function openStatement(a) {
  const q = new URLSearchParams(Object.entries(sf).filter(([, v]) => v)).toString();
  const r = await ui.run('Chargement...', () => api.get('/finance/accounts/' + encodeURIComponent(a.AccountID) + '/statement' + (q ? '?' + q : '')));
  if (r) stmt.value = r;
}
async function cancelLine(l) {
  const reason = await ui.prompt('Annuler la ligne', 'La ligne reste visible, grisée, hors du solde. Motif :', '', { required: true });
  if (!reason) return;
  const url = l.source === 'expense' ? '/finance/expenses/' + encodeURIComponent(l.id) + '/cancel' : '/finance/moves/' + encodeURIComponent(l.id) + '/cancel';
  const ok = await ui.run('Annulation...', async () => { await api.post(url, { reason }); return true; });
  if (ok) { openStatement(stmt.value.account); loadAccounts(); }
}
function exportStmt(fmt) {
  const rows = stmt.value.rows.map((l) => ({ Date: l.date, Opération: l.type, Libellé: l.label, 'Réf.': l.ref, Montant: l.amount, Solde: l.cancelled ? '' : l.balance, Origine: l.auto ? 'automatique' : 'saisie', Annulée: l.cancelled ? 'oui : ' + (l.cancelReason || '') : '' }));
  const head = ['Date', 'Opération', 'Libellé', 'Réf.', 'Montant', 'Solde', 'Origine', 'Annulée'];
  if (fmt === 'csv') return downloadCsv('Releve_' + stmt.value.account.Name + '.csv', head, rows);
  exportObjects('Releve_' + stmt.value.account.Name, head, rows);
}
function downloadCsv(name, head, rows) {
  const q = (v) => { const x = String(v ?? ''); return /[;"\n]/.test(x) ? '"' + x.replace(/"/g, '""') + '"' : x; };
  const txt = '\ufeff' + [head.join(';'), ...rows.map((r) => head.map((h) => q(typeof r[h] === 'number' ? String(r[h]).replace('.', ',') : r[h])).join(';'))].join('\r\n');
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([txt], { type: 'text/csv;charset=utf-8' }));
  a.download = name; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}
function exportOv() { exportObjects('Finances_12_mois', ['Month', 'Sales', 'Expenses', 'Purchases', 'SalesMinusSpend'], ov.value.months); }

async function pickStatement(e) {
  const file = e.target.files[0];
  if (!file) return;
  const rows = await readFirstSheet(file);
  rc.rows = rows;
  rc.cols = rows.length ? Object.keys(rows[0]) : [];
  const find = (re) => rc.cols.find((c) => re.test(c.toLowerCase())) || '';
  rc.map = { date: find(/date|jour/), amount: find(/montant|amount|somme|crédit|credit/), ref: find(/r[ée]f|transaction|id/) };
  rc.result = null;
}
const toIso = (v) => {
  const s = String(v || '').trim();
  let x = s.match(/^(\d{4})-(\d{2})-(\d{2})/);
  if (x) return `${x[1]}-${x[2]}-${x[3]}`;
  x = s.match(/^(\d{1,2})[/.-](\d{1,2})[/.-](\d{2,4})/);
  if (x) return `${x[3].length === 2 ? '20' + x[3] : x[3]}-${x[2].padStart(2, '0')}-${x[1].padStart(2, '0')}`;
  return '';
};
async function runReconcile() {
  const rows = rc.rows.map((r) => ({ date: toIso(r[rc.map.date]), amount: num(String(r[rc.map.amount]).replace(/\s/g, '').replace(',', '.')), ref: rc.map.ref ? String(r[rc.map.ref]) : '' }));
  const r = await ui.run('Comparaison...', () => api.post('/finance/reconcile', { mode: rc.mode, rows }));
  if (r) rc.result = r;
}
async function editRec(r) {
  if (!accounts.value.length) await loadAccounts();
  const names = ['(aucun)', ...accounts.value.map((a) => a.Name)];
  const f = await ui.form({ title: r.RecurringID ? r.Label : 'Nouvelle charge récurrente', icon: 'wallet', okLabel: 'Enregistrer', fields: [
    { key: 'Label', label: 'Libellé', type: 'text', value: r.Label || '' }, { key: 'Category', label: 'Catégorie', type: 'text', value: r.Category || '', options: session.listOpts('Expense Category') },
    { key: 'Amount', label: 'Montant mensuel', type: 'number', value: r.Amount || '' }, { key: 'VatAmount', label: 'Dont TVA', type: 'number', value: r.VatAmount || 0 },
    { key: 'DayOfMonth', label: 'Jour du mois (1-28)', type: 'number', value: r.DayOfMonth || 1 }, { key: 'StartMonth', label: 'À partir du mois (AAAA-MM)', type: 'text', value: r.StartMonth || todayStr().slice(0, 7) },
    { key: 'account', label: 'Compte payeur', type: 'select', options: names, value: (accounts.value.find((a) => a.AccountID === r.AccountID) || {}).Name || '(aucun)' },
    { key: 'Status', label: 'État', type: 'select', options: ['Active', 'Inactive'], value: r.Status || 'Active' }] });
  if (!f) return;
  const acc = accounts.value.find((a) => a.Name === f.account);
  const ok = await ui.run('Enregistrement...', () => api.post('/finance/recurring', { ...f, RecurringID: r.RecurringID, AccountID: acc ? acc.AccountID : '' }));
  if (ok) loadOv();
}
async function previewAccounting() {
  const r = await ui.run('Préparation des écritures...', () => api.get(`/finance/accounting?from=${ex.from}&to=${ex.to}&detail=${ex.detail}`));
  if (r) ex.r = r;
  return r;
}
async function exportAccounting() {
  const r = ex.r && ex.r.from === ex.from && ex.r.to === ex.to && ex.r.detail === ex.detail ? ex.r : await previewAccounting();
  if (!r) return;
  acctInfo.value = `${r.rows.length} écriture(s) · débit ${m(r.totals.debit)} · crédit ${m(r.totals.credit)} ${r.totals.balanced ? '(équilibré)' : '⚠ déséquilibré'}. Les acomptes et avoirs passent par le ${r.plan.advances}, les retenues sur salaire par le ${r.plan.salary}.`;
  downloadCsv(`Ecritures_${r.from}_${r.to}.csv`, ['Journal', 'Date', 'N° pièce', 'Compte', 'Tiers', 'Libellé', 'Débit', 'Crédit'], r.rows.map((x) => ({ Journal: x.Journal, Date: x.Date, 'N° pièce': x.Piece, Compte: x.Compte, Tiers: x.Tiers, Libellé: x.Libelle, Débit: x.Debit, Crédit: x.Credit })));
}
async function editPlan() {
  const r = await api.get('/finance/accounting?from=' + todayStr() + '&to=' + todayStr()).catch(() => null);
  const plan = r ? r.plan : {};
  const LAB = { sales: 'Ventes', vatCollected: 'TVA collectée', vatDeductible: 'TVA récupérable', purchases: 'Achats de marchandises', suppliers: 'Fournisseurs', customers: 'Clients', insurers: 'Tiers payants (IPM, assurances)', advances: 'Acomptes et avoirs clients', salary: 'Personnel, rémunérations dues', suspense: "Compte d'attente", Caisse: 'Caisse', Coffre: 'Coffre', Banque: 'Banque', Wave: 'Wave', 'Orange Money': 'Orange Money', transfers: 'Virements de fonds', bankFees: 'Frais bancaires et mobile money', cashShortage: 'Écart de caisse (manquant)', otherIncome: 'Autres produits (excédent, retenues)', expLoyer: 'Loyer', expEnergie: 'Eau, électricité', expTelecom: 'Téléphone, internet', expTransport: 'Transport', expFournitures: 'Fournitures de bureau', expEntretien: 'Entretien', expImpots: 'Impôts et taxes', expAssurance: 'Assurances', expCotisations: 'Cotisations (Ordre)', expAutres: 'Autres charges', wages: 'Salaires bruts', socialCharges: 'Charges sociales patronales', payrollTax: 'CFCE', staffAdvances: 'Avances au personnel', ipres: 'IPRES', css: 'CSS', ipm: 'IPM', stateWithholding: 'État : IR, TRIMF, CFCE, BRS', staffSavings: 'Épargne du personnel', externalStaff: 'Prestataires' };
  const f = await ui.form({ title: 'Plan comptable (SYSCOHADA)', icon: 'gear', okLabel: 'Enregistrer', message: 'À faire valider par votre comptable.', fields: Object.keys(LAB).map((k) => ({ key: k, label: LAB[k], type: 'text', value: plan[k] || '' })) });
  if (!f) return;
  if (await ui.run('Enregistrement...', () => api.put('/accounting/plan', { ...plan, ...f }))) ui.toast('Plan comptable enregistré.');
}
// lien d'une notification (ex. résumé financier du mois : /finance?tab=statement)
const route = useRoute();
onMounted(() => { if (TABS[route.query.tab] && route.query.tab !== 'overview') go(route.query.tab); else loadOv(); });
</script>

<style scoped>
.tabs { display: flex; gap: 6px; margin-bottom: 14px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
.kpiGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 10px; margin-bottom: 14px; }
.kpi { background: var(--card); border: 1px solid var(--line); border-radius: 14px; padding: 12px 14px; display: grid; gap: 3px; }
.kpi span { font-size: 12px; color: var(--muted); font-weight: 700; }
.kpi b { font-family: 'Sora', sans-serif; font-size: 19px; }
.kpi small { color: var(--muted); font-size: 11.5px; }
.bars { display: grid; grid-template-columns: repeat(12, 1fr); gap: 6px; align-items: end; height: 170px; }
.bar { display: grid; grid-template-columns: 1fr 1fr; gap: 2px; align-items: end; height: 100%; position: relative; padding-bottom: 16px; }
.bar small { position: absolute; bottom: 0; left: 0; right: 0; text-align: center; font-size: 10.5px; color: var(--muted); }
.bS { background: var(--brand); border-radius: 4px 4px 0 0; min-height: 2px; }
.bE { background: var(--accent2); border-radius: 4px 4px 0 0; min-height: 2px; }
.dot { display: inline-block; width: 10px; height: 10px; border-radius: 3px; margin: 0 4px 0 10px; }
.dot.s { background: var(--brand); } .dot.e { background: var(--accent2); }
.accGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 10px; }
.acc { position: relative; background: var(--card); border: 1px solid var(--line); border-radius: 14px; padding: 12px 14px; display: grid; gap: 3px; cursor: pointer; }
.acc.off { opacity: .5; }
.acc small { color: var(--muted); font-size: 11.5px; } .acc span { font-family: 'Sora', sans-serif; font-size: 18px; font-weight: 800; }
.acc .rowBtn { position: absolute; top: 8px; right: 8px; }
.grandRow td { font-weight: 800; border-top: 2px solid var(--brand); }
</style>
