<template>
  <PageHead title="Tiers payant" sub="IPM, assurances et mutuelles : créances, bordereaux et règlements.">
    <button v-if="tab === 'insurers' && canW" class="btn primary" @click="edit = { Type: 'IPM', DefaultCoverage: 80, RequireRef: 'NO', Status: 'Active' }"><AppIcon name="plus" :size="15" />Nouvel assureur</button>
    <button v-if="tab === 'claims' && canW" class="btn primary" @click="openNewClaim"><AppIcon name="plus" :size="15" />Nouveau bordereau</button>
  </PageHead>

  <div class="tabs">
    <button :class="{ on: tab === 'settle' }" @click="tab = 'settle'">Relevé et règlements</button>
    <button :class="{ on: tab === 'receivables' }" @click="tab = 'receivables'">Créances</button>
    <button :class="{ on: tab === 'claims' }" @click="tab = 'claims'">Bordereaux</button>
    <button :class="{ on: tab === 'insurers' }" @click="tab = 'insurers'">Assureurs</button>
  </div>

  <!-- Relevé entre deux dates, règlement direct des ventes, facture et demande Wave -->
  <PayerSettlementTab v-if="tab === 'settle'" />

  <!-- Créances -->
  <template v-if="tab === 'receivables'">
    <div class="sumChips">
      <div class="sumChip">En attente de bordereau<b>{{ m(sum('Pending')) }}</b></div>
      <div class="sumChip">Sur bordereau, non réglé<b>{{ m(sum('Billed')) }}</b></div>
      <div class="sumChip">Déjà réglé<b style="color:var(--price)">{{ m(sum('Paid')) }}</b></div>
      <div class="sumChip">Reste dû total<b style="color:var(--danger)">{{ m(sum('Balance')) }}</b></div>
    </div>
    <div v-if="summary.length" class="card" style="margin-bottom:14px"><div class="tScroll"><table class="dt">
      <thead><tr><th>Assureur</th><th class="num">Factures ouvertes</th><th class="num">En attente</th><th class="num">Sur bordereau</th><th class="num">Réglé</th><th class="num">Reste dû</th></tr></thead>
      <tbody><tr v-for="x in summary" :key="x.InsurerID"><td><b>{{ x.InsurerName }}</b></td><td class="num">{{ x.OpenBills }}</td><td class="num">{{ m(x.Pending) }}</td><td class="num">{{ m(x.Billed) }}</td><td class="num">{{ m(x.Paid) }}</td><td class="num"><b>{{ m(x.Balance) }}</b></td></tr></tbody>
    </table></div></div>
    <div class="rowFlex" style="margin-bottom:10px;gap:8px;flex-wrap:wrap">
      <select v-model="f.insurerId" style="width:auto"><option value="">Tous les assureurs</option><option v-for="i in insurers" :key="i.InsurerID" :value="i.InsurerID">{{ i.Name }}</option></select>
      <select v-model="f.status" style="width:auto"><option value="open">Non soldées</option><option value="">Toutes</option><option v-for="(l, k) in INS_ST" :key="k" :value="k">{{ l }}</option></select>
      <input v-model="f.fromDate" type="date" style="width:auto"><input v-model="f.toDate" type="date" style="width:auto">
      <button class="btn secondary" @click="loadRec"><AppIcon name="search" :size="15" />Filtrer</button>
    </div>
    <div v-if="!rec" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="rec" :columns="recCols" export-name="Creances_tiers_payant" empty-icon="shield">
      <template #cell-InsurerStatus="{ value }"><span class="pill" :class="insPill(value)">{{ INS_ST[value] || value }}</span></template>
    </DataTable>
  </template>

  <!-- Bordereaux -->
  <template v-if="tab === 'claims'">
    <div v-if="!claims" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="claims" :columns="claimCols" export-name="Bordereaux" empty-icon="bill">
      <template #cell-ClaimID="{ value }"><b>{{ value }}</b></template>
      <template #cell-Status="{ value }"><span class="pill" :class="value === 'Paid' ? 'ok' : value === 'Cancelled' ? 'bad' : 'warn'">{{ CLAIM_ST[value] || value }}</span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Voir / régler" @click="openClaim(row.ClaimID)"><AppIcon name="eye" :size="14" /></button>
        <button class="rowBtn" title="Imprimer le bordereau" @click="printIt(row.ClaimID)"><AppIcon name="print" :size="14" /></button>
        <button v-if="canW && row.Status !== 'Annulé'" class="rowBtn" title="Transmettre par mail" @click="mailClaim(row)"><AppIcon name="mail" :size="14" /></button>
        <button v-if="canW && row.Status !== 'Annulé'" class="rowBtn" title="Envoyer le bordereau par WhatsApp (PDF joint)" @click="waClaim(row)"><AppIcon name="whatsapp" :size="14" /></button>
      </template>
    </DataTable>
  </template>

  <!-- Assureurs -->
  <template v-if="tab === 'insurers'">
    <DataTable :rows="insurers" :columns="insCols" export-name="Assureurs" empty-icon="shield">
      <template #cell-Name="{ value }"><b>{{ value }}</b></template>
      <template #cell-DefaultCoverage="{ value }">{{ value }} %</template>
      <template #cell-RequireRef="{ value }">{{ value === 'YES' ? 'Oui' : 'Non' }}</template>
      <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
      <template #cell-Email="{ value }"><a v-if="value" :href="'mailto:' + value">{{ value }}</a><span v-else class="sub">à renseigner</span></template>
      <template #actions="{ row }">
        <button v-if="canW" class="rowBtn" title="Transmettre par mail (bordereau, récap mensuel ou annuel)" @click="mailPayer(row)"><AppIcon name="mail" :size="14" /></button>
        <button v-if="canW" class="rowBtn" title="Envoyer le récapitulatif d'un mois par WhatsApp (PDF joint)" @click="waStatement(row)"><AppIcon name="whatsapp" :size="14" /></button>
        <button v-if="canW" class="rowBtn" title="Modifier" @click="edit = { ...row }"><AppIcon name="edit" :size="14" /></button>
        <button v-if="session.isAdmin" class="rowBtn del" title="Supprimer" @click="removeIns(row)"><AppIcon name="trash" :size="14" /></button>
      </template>
    </DataTable>
  </template>

  <AppModal v-if="edit" :title="(edit.InsurerID ? 'Modifier' : 'Nouvel') + ' assureur'" icon="shield" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Nom *</label><input v-model="edit.Name" type="text" placeholder="IPM ..."></div>
      <div class="field"><label>Type</label><select v-model="edit.Type"><option v-for="t in types" :key="t" :value="t">{{ t }}</option></select></div>
      <div class="field"><label>Taux de prise en charge par défaut %</label><input v-model.number="edit.DefaultCoverage" type="number" min="0" max="100"></div>
      <div class="field"><label>N° de bon obligatoire à la caisse</label><select v-model="edit.RequireRef"><option value="YES">Oui</option><option value="NO">Non</option></select></div>
      <div class="field"><label>Contact</label><input v-model="edit.ContactPerson" type="text"></div>
      <div class="field"><label>Téléphone</label><input v-model="edit.Phone" type="text"></div>
      <div class="field"><label>E-mail (bordereaux et récapitulatifs)</label><input v-model.trim="edit.Email" type="email" placeholder="facturation@ipm.sn"></div>
      <div class="field"><label>Délai de règlement</label><input v-model="edit.PaymentTerms" type="text" placeholder="60 jours"></div>
      <div class="field full"><label>Adresse</label><input v-model="edit.Address" type="text"></div>
      <div class="field"><label>Statut</label><select v-model="edit.Status"><option value="Active">Actif</option><option value="Inactive">Inactif</option></select></div>
      <div class="field"><label>Notes</label><input v-model="edit.Notes" type="text"></div>
      <div class="field full"><label class="switch"><input v-model="edit.AutoMonthly" type="checkbox" true-value="YES" false-value="NO"><span class="tr"></span>Envoi automatique en fin de mois</label>
        <div class="fHint">Le 1er du mois, IGS établit le bordereau du mois écoulé et l'envoie à l'e-mail ci-dessus, avec le récapitulatif détaillé par patient et les factures des patients. Sans cette case, vous êtes seulement prévenu du montant à facturer.</div></div>
    </div>
    <template #footer><button class="btn primary" @click="saveIns"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>

  <AppModal v-if="nc" title="Nouveau bordereau" icon="bill" @close="nc = null">
    <p class="fHint" style="margin-top:0">Regroupe les créances « En attente » de l'assureur sur la période. Elles passent « Sur bordereau ».</p>
    <div class="fGrid">
      <div class="field full"><label>Assureur *</label><select v-model="nc.insurerId"><option value="">Choisir...</option><option v-for="i in insurers" :key="i.InsurerID" :value="i.InsurerID">{{ i.Name }}</option></select></div>
      <div class="field"><label>Du</label><input v-model="nc.fromDate" type="date"></div>
      <div class="field"><label>Au</label><input v-model="nc.toDate" type="date"></div>
      <div class="field full"><label>Notes</label><input v-model="nc.notes" type="text"></div>
    </div>
    <div v-if="nc.insurerId" class="tRow" style="margin-top:10px"><span class="tl">Créances concernées</span><b>{{ ncPreview.n }} · {{ m(ncPreview.amount) }}</b></div>
    <template #footer><button class="btn primary" @click="createClaim"><AppIcon name="check" :size="15" />Créer le bordereau</button></template>
  </AppModal>

  <AppModal v-if="cl" :title="'Bordereau ' + cl.claim.ClaimID + ' - ' + cl.claim.InsurerName" icon="bill" size="lg" @close="cl = null">
    <div class="sumChips">
      <div class="sumChip">Factures<b>{{ cl.claim.BillCount }}</b></div>
      <div class="sumChip">Montant<b>{{ m(cl.claim.Amount) }}</b></div>
      <div class="sumChip">Réglé<b style="color:var(--price)">{{ m(cl.claim.PaidAmount) }}</b></div>
      <div class="sumChip">Reste dû<b style="color:var(--danger)">{{ m(r2(cl.claim.Amount - cl.claim.PaidAmount)) }}</b></div>
    </div>
    <p v-if="cl.claim.PaymentRefs" class="fHint">Règlements : {{ cl.claim.PaymentRefs }}</p>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Facture</th><th>Date</th><th>Patient</th><th>Matricule</th><th>N° bon</th><th class="num">Part assureur</th><th class="num">Réglé</th><th>État</th><th></th></tr></thead>
      <tbody><tr v-for="b in cl.bills" :key="b.BillID"><td>{{ b.BillNo }}</td><td>{{ fmtDate(b.DateTime) }}</td><td>{{ b.CustomerName }}</td><td>{{ b.MemberNo }}</td><td>{{ b.CoverageRef }}</td>
        <td class="num"><b>{{ m(b.InsurerShare) }}</b></td><td class="num">{{ m(b.InsurerPaid) }}</td><td><span class="pill" :class="insPill(b.InsurerStatus)">{{ INS_ST[b.InsurerStatus] || b.InsurerStatus }}</span></td>
        <td><button v-if="canW && !num(cl.claim.PaidAmount)" class="rowBtn del" title="Retirer du bordereau" @click="removeBill(b)"><AppIcon name="x" :size="14" /></button></td></tr></tbody>
    </table></div>
    <template #footer>
      <button class="btn secondary" @click="printClaim(cl, session.settings)"><AppIcon name="print" :size="15" />Imprimer</button>
      <button v-if="canW && cl.claim.Status !== 'Annulé'" class="btn secondary" @click="mailClaim(cl.claim)"><AppIcon name="mail" :size="15" />Transmettre par mail</button>
      <button v-if="canW && cl.claim.Status !== 'Annulé'" class="btn secondary" @click="waClaim(cl.claim)"><AppIcon name="whatsapp" :size="15" />WhatsApp</button>
      <button v-if="canW && cl.claim.Status !== 'Paid' && cl.claim.Status !== 'Cancelled'" class="btn primary" @click="pay"><AppIcon name="wallet" :size="15" />Enregistrer un règlement</button>
    </template>
  </AppModal>

  <PayerMailModal v-if="mail" :insurer="mail.insurer" :claim="mail.claim" :claims="claims || []" :can-save="canW" @saved="loadIns" @sent="onMailSent" @close="mail = null" />
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import PayerMailModal from '../components/PayerMailModal.vue';
import PayerSettlementTab from '../components/finance/PayerSettlementTab.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api, fetchBlob } from '../api.js';
import { money, fmtDate, num, r2 } from '../utils/format.js';
import { printClaim } from '../utils/print.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const canW = computed(() => session.canWrite('insurance'));
const INS_ST = { Pending: 'En attente', Billed: 'Sur bordereau', Partial: 'Payée en partie', Paid: 'Payée', Cancelled: 'Annulée' };
const CLAIM_ST = { Sent: 'Envoyé', Partial: 'Réglé en partie', Paid: 'Réglé', Cancelled: 'Annulé' };
const insPill = (v) => (v === 'Paid' ? 'ok' : v === 'Cancelled' ? 'bad' : 'warn');
const types = ['IPM', 'Assurance', 'Mutuelle', 'Entreprise', 'Autre'];

const tab = ref('settle');
const insurers = ref([]);
const summary = ref([]);
const rec = ref(null);
const claims = ref(null);
const edit = ref(null);
const nc = ref(null);
const cl = ref(null);
const mail = ref(null);
const f = reactive({ insurerId: '', status: 'open', fromDate: '', toDate: '' });
const sum = (k) => summary.value.reduce((a, x) => a + num(x[k]), 0);

const recCols = [
  { key: 'BillNo', label: 'Facture' }, { key: 'DateTime', label: 'Date', format: fmtDate }, { key: 'InsurerName', label: 'Assureur' },
  { key: 'CustomerName', label: 'Patient' }, { key: 'MemberNo', label: 'Matricule' }, { key: 'CoverageRef', label: 'N° bon' },
  { key: 'CoverageRate', label: 'Taux %', num: true }, { key: 'GrandTotal', label: 'Total', num: true, format: m },
  { key: 'PatientShare', label: 'Part patient', num: true, format: m }, { key: 'InsurerShare', label: 'Part assureur', num: true, format: m },
  { key: 'InsurerPaid', label: 'Réglé', num: true, format: m }, { key: 'ClaimID', label: 'Bordereau' }, { key: 'InsurerStatus', label: 'État' }
];
const claimCols = [
  { key: 'ClaimID', label: 'N°' }, { key: 'CreatedAt', label: 'Créé le', format: fmtDate }, { key: 'InsurerName', label: 'Assureur' },
  { key: 'PeriodFrom', label: 'Du', format: fmtDate }, { key: 'PeriodTo', label: 'Au', format: fmtDate }, { key: 'BillCount', label: 'Factures', num: true },
  { key: 'Amount', label: 'Montant', num: true, format: m }, { key: 'PaidAmount', label: 'Réglé', num: true, format: m }, { key: 'Status', label: 'Statut' }
];
const insCols = [
  { key: 'InsurerID', label: 'ID' }, { key: 'Name', label: 'Assureur' }, { key: 'Type', label: 'Type' }, { key: 'DefaultCoverage', label: 'Taux', num: true },
  { key: 'RequireRef', label: 'Bon obligatoire' }, { key: 'Phone', label: 'Téléphone' }, { key: 'Email', label: 'E-mail' }, { key: 'PaymentTerms', label: 'Délai' }, { key: 'Status', label: 'Statut' }
];

async function loadIns() { const r = await ui.run('Chargement...', () => api.get('/modules/insurers')); if (r) insurers.value = r.rows; }
async function loadRec() {
  const q = new URLSearchParams(Object.entries(f).filter(([, v]) => v !== '')).toString();
  const r = await ui.run('Chargement...', () => api.get('/insurance/receivables' + (q ? '?' + q : '')));
  if (r) { rec.value = r.rows; summary.value = r.summary; }
}
async function loadClaims() { const r = await ui.run('Chargement...', () => api.get('/insurance/claims')); if (r) claims.value = r.rows; }
watch(tab, (t) => { if (t === 'claims') loadClaims(); if (t === 'receivables') loadRec(); });

async function saveIns() {
  if (!String(edit.value.Name || '').trim()) { ui.toast('Le nom est obligatoire.', true); return; }
  const ok = await ui.run('Enregistrement...', () => api.post('/modules/insurers', edit.value));
  if (ok) { ui.toast('Assureur enregistré.'); edit.value = null; pos.invalidate(); loadIns(); }
}
async function removeIns(i) {
  if (!(await ui.confirm('Supprimer', `Supprimer <b>${i.Name}</b> ?`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => api.del('/modules/insurers/' + encodeURIComponent(i.InsurerID)));
  if (ok) { pos.invalidate(); loadIns(); }
}

// aperçu des créances en attente qui iront dans le bordereau
const pendingRows = ref([]);
const ncPreview = computed(() => {
  if (!nc.value) return { n: 0, amount: 0 };
  const rows = pendingRows.value.filter((b) => b.InsurerID === nc.value.insurerId && b.InsurerStatus === 'Pending' && b.Status !== 'Void' &&
    (!nc.value.fromDate || b.DateTime.slice(0, 10) >= nc.value.fromDate) && (!nc.value.toDate || b.DateTime.slice(0, 10) <= nc.value.toDate));
  return { n: rows.length, amount: r2(rows.reduce((a, b) => a + num(b.InsurerShare), 0)) };
});
async function openNewClaim() {
  nc.value = { insurerId: '', fromDate: '', toDate: '', notes: '' };
  try { pendingRows.value = (await api.get('/insurance/receivables?status=Pending')).rows; } catch (e) { pendingRows.value = []; }
}
async function createClaim() {
  if (!nc.value.insurerId) { ui.toast('Choisissez un assureur.', true); return; }
  const r = await ui.run('Création du bordereau...', () => api.post('/insurance/claims', nc.value));
  if (r) { ui.toast(`Bordereau ${r.claimId} créé : ${r.count} facture(s), ${m(r.amount)}.`); nc.value = null; loadClaims(); openClaim(r.claimId); }
}
async function openClaim(id) { const r = await ui.run('Chargement...', () => api.get('/insurance/claims/' + encodeURIComponent(id))); if (r) cl.value = r; }
async function printIt(id) { const r = await ui.run('Chargement...', () => api.get('/insurance/claims/' + encodeURIComponent(id))); if (r) printClaim(r, session.settings); }
async function pay() {
  const due = r2(cl.value.claim.Amount - cl.value.claim.PaidAmount);
  const v = await ui.form({ title: 'Règlement ' + cl.value.claim.ClaimID, icon: 'wallet', okLabel: 'Enregistrer', message: 'Reste dû : ' + m(due) + '. Le règlement est réparti des factures les plus anciennes aux plus récentes.', fields: [
    { key: 'amount', label: 'Montant reçu', type: 'number', value: due },
    { key: 'reference', label: 'Référence (chèque, virement...)', type: 'text', value: '' },
    { key: 'writeOff', label: 'Montant rejeté par l\'assureur (abandonné)', type: 'number', value: 0 }
  ] });
  if (!v) return;
  const r = await ui.run('Enregistrement...', () => api.post('/insurance/claims/' + encodeURIComponent(cl.value.claim.ClaimID) + '/payment', v));
  if (r) { cl.value = r; ui.toast('Règlement enregistré.'); loadClaims(); }
}
async function removeBill(b) {
  if (!(await ui.confirm('Retirer', `Retirer la facture <b>${b.BillNo}</b> du bordereau ? Elle redeviendra « En attente ».`, 'Retirer'))) return;
  const ok = await ui.run('Mise à jour...', async () => { await api.del('/insurance/claims/' + encodeURIComponent(cl.value.claim.ClaimID) + '/bills/' + encodeURIComponent(b.BillID)); return true; });
  if (ok) { openClaim(cl.value.claim.ClaimID); loadClaims(); }
}

// Transmettre par mail : bordereau, récapitulatif mensuel ou annuel (PDF joints), à l'adresse de la fiche de l'organisme
function mailPayer(row) { mail.value = { insurer: row, claim: null }; if (!claims.value) loadClaims(); }
function mailClaim(c) {
  const ins = insurers.value.find((i) => i.InsurerID === c.InsurerID) || { InsurerID: c.InsurerID, Name: c.InsurerName, Email: '' };
  mail.value = { insurer: ins, claim: c };
}
// WhatsApp : le PDF part joint au message (bordereau, ou récapitulatif détaillé d'un mois), au numéro de la fiche
const waPhone = (insurerId) => ((insurers.value || []).find((i) => i.InsurerID === insurerId) || {}).Phone || '';
function waClaim(c) {
  const id = c.ClaimUUID || c.ClaimID;
  ui.sendPdf({ title: 'Bordereau ' + c.ClaimID + ' par WhatsApp', phone: waPhone(c.InsurerID),
    make: async () => ({ blob: await fetchBlob('/api/v1/finance/payer-invoices/' + encodeURIComponent(id) + '/pdf'), name: 'Bordereau_' + c.ClaimID + '.pdf' }),
    caption: 'Bordereau de facturation ' + c.ClaimID + ' · ' + (session.settings.BusinessName || ''), ref: 'claim-' + id });
}
async function waStatement(row) {
  const d = new Date();
  d.setDate(1);
  d.setMonth(d.getMonth() - 1);
  const prev = d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0');
  const f = await ui.form({ title: 'Récapitulatif par WhatsApp', icon: 'whatsapp', okLabel: 'Continuer',
    message: 'Ventes du mois à la charge de ' + row.Name + ', détaillées par patient (PDF joint).',
    fields: [{ key: 'period', label: 'Mois', type: 'month', value: prev, required: true }] });
  if (!f || !/^\d{4}-\d{2}$/.test(String(f.period || ''))) return;
  ui.sendPdf({ title: 'Récapitulatif ' + f.period + ' par WhatsApp', phone: row.Phone || '',
    make: async () => ({ blob: await fetchBlob('/api/v1/third-party-payers/' + encodeURIComponent(row.InsurerID) + '/statement.pdf?period=' + f.period), name: 'Recapitulatif_' + f.period + '.pdf' }),
    caption: 'Récapitulatif ' + f.period + ' · ' + row.Name + ' · ' + (session.settings.BusinessName || ''), ref: 'payer-' + row.InsurerID + '-' + f.period });
}
function onMailSent() { if (tab.value === 'claims') loadClaims(); if (cl.value) openClaim(cl.value.claim.ClaimUUID || cl.value.claim.ClaimID); }

onMounted(() => { loadIns(); });
</script>

<style scoped>
.tabs { display: flex; gap: 6px; margin-bottom: 14px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
