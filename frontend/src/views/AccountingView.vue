<template>
  <PageHead title="Comptabilité" sub="SYSCOHADA : journaux automatiques (ventes, achats, caisse, trésorerie, paie), écritures diverses, grand livre, balance et états financiers.">
    <button v-if="W" class="btn primary" @click="newEntry"><AppIcon name="plus" :size="15" />Écriture diverse</button>
  </PageHead>
  <div class="tabs"><button v-for="(l, k) in TABS" :key="k" :class="{ on: tab === k }" @click="go(k)">{{ l }}</button></div>

  <div v-if="tab !== 'chart' && tab !== 'docs'" class="card"><div class="cardBody rowFlex" style="flex-wrap:wrap;gap:10px;align-items:flex-end">
    <div class="field" style="margin:0"><label>Du</label><input v-model="from" type="date"></div>
    <div class="field" style="margin:0"><label>Au</label><input v-model="to" type="date"></div>
    <div class="rowFlex" style="gap:4px">
      <button class="btn ghost sm" @click="preset('month')">Ce mois</button><button class="btn ghost sm" @click="preset('prev')">Mois dernier</button><button class="btn ghost sm" @click="preset('year')">Exercice</button>
    </div>
    <div v-if="tab === 'journal'" class="field" style="margin:0"><label>Journal</label><select v-model="jFilter"><option value="">Tous</option><option v-for="(l, k) in JOURNALS" :key="k" :value="k">{{ k }} · {{ l }}</option></select></div>
    <div v-if="tab === 'ledger'" class="field" style="margin:0;min-width:240px"><label>Compte</label><select v-model="account"><option v-for="a in chartRows" :key="a.Code" :value="a.Code">{{ a.Code }} · {{ a.Label }}</option></select></div>
    <button class="btn primary" @click="load"><AppIcon name="refresh" :size="15" />Afficher</button>
    <span class="spacer"></span>
    <span v-if="lock" class="pill warn" title="Aucune écriture manuelle possible avant cette date">Verrouillé au {{ fmtDate(lock) }}</span>
    <button v-if="session.isAdmin" class="btn ghost sm" @click="setLock"><AppIcon name="lock" :size="14" />Verrouillage</button>
  </div></div>

  <!-- JOURNAL -->
  <template v-if="tab === 'journal' && jr">
    <div class="kpiGrid" style="margin-top:12px">
      <div class="kpi"><span>Total débit</span><b>{{ m(jr.totals.debit) }}</b></div>
      <div class="kpi"><span>Total crédit</span><b>{{ m(jr.totals.credit) }}</b></div>
      <div class="kpi"><span>Équilibre</span><b :style="{ color: jr.totals.balanced ? 'var(--price)' : 'var(--danger)' }">{{ jr.totals.balanced ? 'Équilibré' : 'Écart ' + m(jr.totals.debit - jr.totals.credit) }}</b></div>
    </div>
    <DataTable :rows="jr.rows" :columns="jCols" export-name="Journal" empty-icon="list" empty-text="Aucune écriture sur la période.">
      <template #cell-Compte="{ row }"><b>{{ row.Compte }}</b><br><small style="color:var(--muted)">{{ row.CompteLibelle }}</small></template>
      <template #cell-Journal="{ value }"><span class="pill">{{ value }}</span></template>
      <template #cell-Debit="{ value }">{{ value ? fmtNum(value) : '' }}</template>
      <template #cell-Credit="{ value }">{{ value ? fmtNum(value) : '' }}</template>
      <template #cell-Source="{ value }"><span class="pill" :class="{ ok: value === 'manuel' }">{{ value }}</span></template>
      <template #actions="{ row }"><button v-if="W && row.Source === 'manuel'" class="rowBtn del" title="Annuler l'écriture" @click="cancelEntry(row)"><AppIcon name="trash" :size="14" /></button></template>
    </DataTable>
  </template>

  <!-- GRAND LIVRE -->
  <template v-if="tab === 'ledger' && gl">
    <div class="kpiGrid" style="margin-top:12px">
      <div class="kpi"><span>{{ gl.account }} · {{ gl.label }}</span><b>{{ m(gl.closing) }}</b><small>solde au {{ fmtDate(gl.to) }}</small></div>
      <div class="kpi"><span>Solde d'ouverture</span><b>{{ m(gl.opening) }}</b></div>
    </div>
    <DataTable :rows="gl.rows" :columns="glCols" :export-name="'GrandLivre_' + gl.account" empty-icon="list">
      <template #cell-Debit="{ value }">{{ value ? fmtNum(value) : '' }}</template>
      <template #cell-Credit="{ value }">{{ value ? fmtNum(value) : '' }}</template>
      <template #cell-Solde="{ value }"><b>{{ fmtNum(value) }}</b></template>
    </DataTable>
  </template>

  <!-- BALANCE -->
  <template v-if="tab === 'balance' && bal">
    <DataTable :rows="bal.rows" :columns="balCols" export-name="Balance" empty-icon="list" style="margin-top:12px">
      <template v-for="k in ['SoldeOuvertureDebit', 'SoldeOuvertureCredit', 'MouvementDebit', 'MouvementCredit', 'SoldeDebit', 'SoldeCredit']" :key="k" #[`cell-${k}`]="{ value }">{{ value ? fmtNum(value) : '' }}</template>
      <template #cell-Compte="{ row }"><a href="#" @click.prevent="account = row.Compte; go('ledger')"><b>{{ row.Compte }}</b></a></template>
    </DataTable>
    <p class="fHint">Totaux mouvements : {{ m(bal.totals.MouvementDebit) }} / {{ m(bal.totals.MouvementCredit) }} · soldes : {{ m(bal.totals.SoldeDebit) }} / {{ m(bal.totals.SoldeCredit) }}</p>
  </template>

  <!-- ÉTATS FINANCIERS -->
  <template v-if="tab === 'statements' && stt">
    <div class="stGrid">
      <div class="card"><div class="cardHead"><h3>Compte de résultat</h3></div><div class="cardBody">
        <table class="miniTable">
          <thead><tr><th colspan="2">Charges</th><th class="num">Montant</th></tr></thead>
          <tbody><tr v-for="c in stt.income.charges" :key="c.Compte"><td>{{ c.Compte }}</td><td>{{ c.Libelle }}</td><td class="num">{{ fmtNum(c.Montant) }}</td></tr>
            <tr><td colspan="2"><b>Total charges</b></td><td class="num"><b>{{ fmtNum(stt.income.totalCharges) }}</b></td></tr></tbody>
          <thead><tr><th colspan="2">Produits</th><th class="num">Montant</th></tr></thead>
          <tbody><tr v-for="c in stt.income.produits" :key="c.Compte"><td>{{ c.Compte }}</td><td>{{ c.Libelle }}</td><td class="num">{{ fmtNum(c.Montant) }}</td></tr>
            <tr><td colspan="2"><b>Total produits</b></td><td class="num"><b>{{ fmtNum(stt.income.totalProduits) }}</b></td></tr></tbody>
        </table>
        <div class="resBox" :class="{ neg: stt.income.result < 0 }"><span>{{ stt.income.result >= 0 ? 'Bénéfice' : 'Perte' }} de la période</span><b>{{ m(stt.income.result) }}</b></div>
      </div></div>
      <div class="card"><div class="cardHead"><h3>Bilan simplifié au {{ fmtDate(stt.to) }}</h3></div><div class="cardBody">
        <div class="bilan">
          <div><h4>Actif</h4><div v-for="x in stt.balanceSheet.actif" :key="x.Poste" class="bl"><span>{{ x.Poste }}</span><b>{{ fmtNum(x.Montant) }}</b></div><div class="bl tot"><span>Total actif</span><b>{{ fmtNum(stt.balanceSheet.totalActif) }}</b></div></div>
          <div><h4>Passif</h4><div v-for="x in stt.balanceSheet.passif" :key="x.Poste" class="bl"><span>{{ x.Poste }}</span><b>{{ fmtNum(x.Montant) }}</b></div><div class="bl tot"><span>Total passif</span><b>{{ fmtNum(stt.balanceSheet.totalPassif) }}</b></div></div>
        </div>
        <p class="fHint">Le stock n'est pas valorisé automatiquement : passez l'écriture d'inventaire (comptes 3110 / 6031) en fin d'exercice. Saisissez les à-nouveaux (capital, immobilisations, emprunts) au démarrage avec une écriture du journal AN.</p>
      </div></div>
    </div>
  </template>

  <!-- PLAN COMPTABLE -->
  <template v-if="tab === 'chart'">
    <DataTable :rows="chartRows" :columns="chartCols" export-name="PlanComptable" empty-icon="list">
      <template #tools><button v-if="W" class="btn secondary sm" @click="editAccount()"><AppIcon name="plus" :size="14" />Compte</button></template>
      <template #cell-UsedByAuto="{ value }"><span v-if="value" class="pill ok">écritures automatiques</span></template>
      <template #cell-Status="{ value }"><span class="pill" :class="value === 'Active' ? 'ok' : ''">{{ value === 'Active' ? 'Actif' : 'Inactif' }}</span></template>
      <template #actions="{ row }"><button v-if="W" class="rowBtn" @click="editAccount(row)"><AppIcon name="edit" :size="14" /></button></template>
    </DataTable>
    <p class="fHint">Les comptes utilisés par les écritures automatiques se règlent dans Finances → Comptabilité (plan SYSCOHADA modifiable).</p>
  </template>

  <!-- DOCUMENTS OFFICIELS -->
  <template v-if="tab === 'docs'">
    <p class="fHint">Quitus fiscal, attestations IPRES et CSS, attestation de l'Inspection du travail… photographiés ou en PDF. L'alerte « à renouveler » prévient 30 jours avant la fin de validité.</p>
    <DataTable :rows="docs" :columns="docCols" export-name="DocumentsOfficiels" empty-icon="bill" empty-text="Aucun document.">
      <template #tools><button v-if="W" class="btn secondary sm" @click="editDoc()"><AppIcon name="plus" :size="14" />Document</button></template>
      <template #cell-State="{ value }"><span v-if="value" class="pill" :class="{ ok: value === 'Valide', warn: value === 'À renouveler', bad: value === 'Expiré' }">{{ value }}</span></template>
      <template #cell-FileURL="{ value }"><a v-if="value" :href="assetUrl(value)" target="_blank" rel="noopener">Ouvrir</a></template>
      <template #actions="{ row }"><button v-if="W" class="rowBtn" @click="editDoc(row)"><AppIcon name="edit" :size="14" /></button><button v-if="W" class="rowBtn del" @click="delDoc(row)"><AppIcon name="trash" :size="14" /></button></template>
    </DataTable>
    <input ref="docEl" type="file" accept="image/*,.pdf" style="display:none" @change="pickDoc">
  </template>

  <!-- saisie d'une écriture -->
  <AppModal v-if="entry" title="Écriture diverse" icon="edit" sticky @close="entry = null">
    <div class="fGrid">
      <div class="field"><label>Date</label><input v-model="entry.date" type="date"></div>
      <div class="field"><label>Journal</label><select v-model="entry.journal"><option v-for="k in ['OD', 'AN', 'CA', 'TR', 'AC', 'VT']" :key="k" :value="k">{{ k }} · {{ JOURNALS[k] }}</option></select></div>
      <div class="field full"><label>Pièce / référence</label><input v-model="entry.piece" placeholder="ex. FACT-SENELEC-11"></div>
    </div>
    <table class="miniTable" style="margin-top:8px">
      <thead><tr><th style="width:38%">Compte</th><th>Libellé</th><th class="num">Débit</th><th class="num">Crédit</th><th></th></tr></thead>
      <tbody><tr v-for="(l, i) in entry.lines" :key="i">
        <td><input v-model="l.account" :list="'acc-list'" placeholder="6222"><small style="color:var(--muted)">{{ accLabel(l.account) }}</small></td>
        <td><input v-model="l.label"></td>
        <td><input v-model.number="l.debit" type="number" min="0" @input="l.debit && (l.credit = '')"></td>
        <td><input v-model.number="l.credit" type="number" min="0" @input="l.credit && (l.debit = '')"></td>
        <td><button class="rowBtn del" :disabled="entry.lines.length <= 2" @click="entry.lines.splice(i, 1)"><AppIcon name="trash" :size="13" /></button></td></tr></tbody>
      <tfoot><tr><td colspan="2"><button class="btn ghost sm" @click="entry.lines.push({ account: '', label: '', debit: '', credit: '' })"><AppIcon name="plus" :size="13" />Ligne</button></td>
        <td class="num"><b>{{ fmtNum(sumD) }}</b></td><td class="num"><b>{{ fmtNum(sumC) }}</b></td><td></td></tr></tfoot>
    </table>
    <datalist id="acc-list"><option v-for="a in chartRows" :key="a.Code" :value="a.Code">{{ a.Label }}</option></datalist>
    <p class="fHint" :style="{ color: Math.abs(sumD - sumC) < 0.01 ? '' : 'var(--danger)' }">{{ Math.abs(sumD - sumC) < 0.01 ? 'Écriture équilibrée.' : 'Écart à répartir : ' + fmtNum(sumD - sumC) }}</p>
    <template #footer><button class="btn primary" :disabled="Math.abs(sumD - sumC) >= 0.01 || !sumD" @click="saveEntry"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtNum, fmtDate, todayStr, addDays, assetUrl, fileToBase64 } from '../utils/format.js';

const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const W = computed(() => session.canWrite('accounting'));
const TABS = { journal: 'Journal', ledger: 'Grand livre', balance: 'Balance', statements: 'Résultat et bilan', chart: 'Plan comptable', docs: 'Documents officiels' };
const JOURNALS = { VT: 'Ventes', AC: 'Achats', CA: 'Caisse', BQ: 'Banque et mobile money', TR: 'Trésorerie', OD: 'Opérations diverses', AN: 'À-nouveaux' };
const tab = ref('journal');
const today = todayStr();
const from = ref(today.slice(0, 7) + '-01'), to = ref(today);
const jFilter = ref(''), account = ref('5711');
const jr = ref(null), gl = ref(null), bal = ref(null), stt = ref(null), lock = ref('');
const chartRows = ref([]);
const entry = ref(null);
const docs = ref([]), docEl = ref(null);
let docPending = null;
const docCols = [{ key: 'Name', label: 'Document' }, { key: 'Kind', label: 'Type' }, { key: 'ValidUntil', label: 'Valable jusqu\'au', format: fmtDate }, { key: 'State', label: 'État' }, { key: 'FileURL', label: 'Fichier' }, { key: 'Notes', label: 'Notes' }];
const jCols = [{ key: 'Date', label: 'Date', format: fmtDate }, { key: 'Journal', label: 'Jnl' }, { key: 'Piece', label: 'Pièce' }, { key: 'Compte', label: 'Compte' }, { key: 'Libelle', label: 'Libellé' },
  { key: 'Debit', label: 'Débit', num: true }, { key: 'Credit', label: 'Crédit', num: true }, { key: 'Source', label: 'Origine' }];
const glCols = [{ key: 'Date', label: 'Date', format: fmtDate }, { key: 'Journal', label: 'Jnl' }, { key: 'Piece', label: 'Pièce' }, { key: 'Libelle', label: 'Libellé' }, { key: 'Debit', label: 'Débit', num: true }, { key: 'Credit', label: 'Crédit', num: true }, { key: 'Solde', label: 'Solde', num: true }];
const balCols = [{ key: 'Compte', label: 'Compte' }, { key: 'Libelle', label: 'Intitulé' }, { key: 'SoldeOuvertureDebit', label: 'Ouv. débit', num: true }, { key: 'SoldeOuvertureCredit', label: 'Ouv. crédit', num: true },
  { key: 'MouvementDebit', label: 'Mvt débit', num: true }, { key: 'MouvementCredit', label: 'Mvt crédit', num: true }, { key: 'SoldeDebit', label: 'Solde débit', num: true }, { key: 'SoldeCredit', label: 'Solde crédit', num: true }];
const chartCols = [{ key: 'Code', label: 'Compte' }, { key: 'Label', label: 'Intitulé' }, { key: 'Class', label: 'Classe' }, { key: 'UsedByAuto', label: '' }, { key: 'Status', label: 'Statut' }];
const accLabel = (c) => (chartRows.value.find((a) => a.Code === String(c || '').trim()) || {}).Label || '';
const sumD = computed(() => (entry.value ? entry.value.lines.reduce((a, l) => a + num(l.debit), 0) : 0));
const sumC = computed(() => (entry.value ? entry.value.lines.reduce((a, l) => a + num(l.credit), 0) : 0));

function preset(k) {
  const t = todayStr();
  if (k === 'month') { from.value = t.slice(0, 7) + '-01'; to.value = t; }
  if (k === 'prev') { const last = addDays(t.slice(0, 7) + '-01', -1); from.value = last.slice(0, 7) + '-01'; to.value = last; }
  if (k === 'year') { from.value = t.slice(0, 4) + '-01-01'; to.value = t; }
  load();
}
async function loadChart() { const r = await api.get('/accounting/chart'); chartRows.value = r.rows; }
async function load() {
  const q = { from: from.value, to: to.value };
  if (tab.value === 'journal') { const r = await ui.run('Calcul des écritures...', () => api.get('/accounting/journal', { ...q, journal: jFilter.value })); if (r) { jr.value = r; lock.value = r.lockDate; } }
  if (tab.value === 'ledger') { const r = await ui.run('Grand livre...', () => api.get('/accounting/ledger', { ...q, account: account.value })); if (r) gl.value = r; }
  if (tab.value === 'balance') { const r = await ui.run('Balance...', () => api.get('/accounting/balance', q)); if (r) bal.value = r; }
  if (tab.value === 'statements') { const r = await ui.run('États financiers...', () => api.get('/accounting/statements', q)); if (r) stt.value = r; }
  if (tab.value === 'chart') await ui.run('Chargement...', loadChart);
  if (tab.value === 'docs') { const r = await ui.run('Documents...', () => api.get('/accounting/docs')); if (r) docs.value = r.rows; }
}
function go(k) { tab.value = k; load(); }
onMounted(async () => { const q = new URLSearchParams(location.search).get('tab'); if (q && TABS[q]) tab.value = q; try { await loadChart(); } catch (e) { ui.error(e); } load(); });

function newEntry() { entry.value = { date: todayStr(), journal: 'OD', piece: '', lines: [{ account: '', label: '', debit: '', credit: '' }, { account: '', label: '', debit: '', credit: '' }] }; }
async function saveEntry() {
  const e = entry.value;
  const r = await ui.run('Enregistrement...', () => api.post('/accounting/entries', { ...e, lines: e.lines.map((l) => ({ ...l, label: l.label || e.piece })) }));
  if (r) { ui.toast('Écriture enregistrée.'); entry.value = null; if (tab.value === 'chart') tab.value = 'journal'; load(); }
}
async function cancelEntry(row) {
  if (!(await ui.confirm('Annuler l\'écriture', `Annuler l'écriture ${row.EntryID} (toutes ses lignes) ?`, 'Annuler l\'écriture', true))) return;
  const r = await ui.run('Annulation...', () => api.post(`/accounting/entries/${row.EntryID}/cancel`));
  if (r) load();
}
async function editAccount(a) {
  const f = await ui.form({ title: a ? 'Compte ' + a.Code : 'Nouveau compte', icon: 'list', fields: [
    { key: 'code', label: 'Numéro (classe 1 à 9)', value: a ? a.Code : '' }, { key: 'label', label: 'Intitulé', value: a ? a.Label : '' },
    { key: 'status', label: 'Statut', type: 'select', value: a ? a.Status : 'Active', options: [{ value: 'Active', label: 'Actif' }, { value: 'Inactive', label: 'Inactif' }] }] });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => api.post('/accounting/chart', f));
  if (r) loadChart();
}
async function editDoc(d) {
  const f = await ui.form({ title: d ? d.Name : 'Document officiel', icon: 'bill', fields: [
    { key: 'Name', label: 'Nom', value: d ? d.Name : '', options: ['Quitus fiscal', 'Attestation IPRES', 'Attestation CSS', 'Attestation Inspection du travail', 'Registre de commerce', 'Autorisation d\'exercice'] },
    { key: 'Kind', label: 'Type', value: d ? d.Kind : '' }, { key: 'ValidUntil', label: 'Valable jusqu\'au', type: 'date', value: d ? d.ValidUntil : '' }, { key: 'Notes', label: 'Notes', value: d ? d.Notes : '' },
    { key: 'file', label: 'Joindre le fichier ensuite', type: 'select', value: d ? 'NO' : 'YES', options: [{ value: 'YES', label: 'Oui' }, { value: 'NO', label: 'Non' }] }] });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => api.post('/accounting/docs', { ...f, DocID: d ? d.DocID : '', FileURL: d ? d.FileURL : '' }));
  if (!r) return;
  if (f.file === 'YES') { docPending = { ...f, DocID: r.id }; docEl.value.click(); } else load();
}
async function pickDoc(e) {
  const fl = e.target.files[0]; if (!fl || !docPending) return;
  if (fl.size > 8 * 1024 * 1024) { ui.toast('8 Mo au plus.', true); return; }
  const b = await fileToBase64(fl);
  await ui.run('Envoi...', async () => { const up = await api.post('/uploads', { name: b.name, type: b.type, base64: b.base64 }); return api.post('/accounting/docs', { ...docPending, FileURL: up.url }); });
  docPending = null; load();
}
async function delDoc(d) { if (await ui.confirm('Supprimer', 'Supprimer « ' + d.Name + ' » ?', 'Supprimer', true) && await ui.run('...', () => api.del('/accounting/docs/' + d.DocID))) load(); }
async function setLock() {
  const v = await ui.prompt('Verrouiller la période', 'Aucune écriture manuelle jusqu\'au (vide = déverrouiller)', lock.value, { type: 'date' });
  if (v === null) return;
  const r = await ui.run('Enregistrement...', () => api.post('/accounting/lock', { date: v }));
  if (r) { lock.value = r.lockDate; ui.toast(v ? 'Période verrouillée.' : 'Période déverrouillée.'); }
}
</script>

<style scoped>
.stGrid { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; margin-top: 12px; }
@media (max-width: 1000px) { .stGrid { grid-template-columns: 1fr; } }
.resBox { display: flex; justify-content: space-between; align-items: center; margin-top: 12px; padding: 12px 14px; border-radius: 10px; background: var(--ok-bg); color: var(--ok-ink); }
.resBox.neg { background: var(--bad-bg); color: var(--bad-ink); }
.resBox b { font-size: 18px; }
.bilan { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.bilan h4 { margin: 0 0 8px; font-size: 13px; color: var(--brand); text-transform: uppercase; }
.bl { display: flex; justify-content: space-between; gap: 8px; padding: 6px 0; border-bottom: 1px solid var(--line); font-size: 13px; }
.bl.tot { border-top: 2px solid var(--brand); border-bottom: 0; font-weight: 800; }
td input { width: 100%; padding: 6px 8px; }
</style>
