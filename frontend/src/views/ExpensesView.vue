<template>
  <PageHead title="Dépenses" sub="Dépenses courantes : motif, catégorie, origine de l'argent et justificatif.">
    <button v-if="session.canWrite('expenses')" class="btn secondary" @click="catModal = true"><AppIcon name="tag" :size="15" />Catégories</button>
    <button v-if="session.canWrite('expenses')" class="btn primary" @click="openNew"><AppIcon name="plus" :size="15" />Nouvelle dépense</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Depenses" empty-icon="wallet">
    <template #cell-Label="{ row }"><span :class="{ cancelled: row.Cancelled === 'YES' }">{{ row.Label }}</span><small v-if="row.Cancelled === 'YES'" class="cxl" :title="row.CancelReason">annulée</small></template>
    <template #cell-Amount="{ value, row }"><b :class="{ cancelled: row.Cancelled === 'YES' }">{{ m(value) }}</b></template>
    <template #cell-PaymentMode="{ value }"><span class="modeChip"><AppIcon :name="modeIcon(value)" :size="13" />{{ value }}</span></template>
    <template #cell-AttachmentURL="{ value }"><a v-if="value" :href="assetUrl(value)" target="_blank" rel="noopener">Voir</a><span v-else>-</span></template>
    <template #actions="{ row }">
      <button v-if="session.canWrite('expenses') && row.Cancelled !== 'YES' && row.Source !== 'payroll'" class="rowBtn" title="Corriger" @click="startEdit(row)"><AppIcon name="edit" :size="14" /></button>
      <button v-if="session.isAdmin && row.Cancelled !== 'YES'" class="rowBtn del" title="Annuler la dépense" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="edit" :title="(edit.ExpenseID ? 'Corriger la' : 'Nouvelle') + ' dépense'" icon="wallet" size="lg" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Date *</label><input v-model="edit.Date" type="date"></div>
      <div class="field"><label>Catégorie *</label>
        <div class="rowFlex" style="gap:6px">
          <select v-model="edit.CategoryID" style="flex:1"><option value="">Choisir…</option><option v-for="c in activeCats" :key="c.id" :value="c.id">{{ c.label }}</option></select>
          <button type="button" class="btn secondary sm" title="Nouvelle catégorie" @click="quickCat"><AppIcon name="plus" :size="14" /></button>
        </div></div>
      <div class="field full"><label>Motif de la dépense *</label><input v-model="edit.Label" type="text" maxlength="300" placeholder="ex. Achat d'eau et de produits d'entretien, recharge Woyofal, réparation climatiseur…"></div>
      <div class="field"><label>Payé à</label><input v-model="edit.PaidTo" type="text" maxlength="150" placeholder="Bénéficiaire (fournisseur, prestataire…)"></div>
      <div class="field"><label>Montant TTC *</label><input v-model.number="edit.Amount" type="number" step="any" min="0"></div>
      <div class="field full"><label>D'où vient l'argent dépensé ? *</label>
        <div class="srcGrid">
          <button v-for="(lab, k) in sources" :key="k" type="button" class="srcBtn" :class="{ on: edit.PaidFrom === k }" @click="setSource(k)">
            <AppIcon :name="SRC_ICON[k]" :size="16" /><span><b>{{ lab }}</b><small>{{ SRC_HINT[k] }}</small></span>
          </button>
        </div></div>
      <div v-if="edit.PaidFrom === 'BANK'" class="field"><label>Compte bancaire *</label><select v-model="edit.AccountID"><option value="">Choisir…</option><option v-for="a in accounts" :key="a.AccountID" :value="a.AccountID">{{ a.Name }}</option></select>
        <small v-if="!accounts.length" class="fHint">Aucun compte : créez-le dans Finances › Trésorerie.</small></div>
      <div class="field"><label>Mode de paiement *</label>
        <div class="modeGrid">
          <button v-for="mo in modes" :key="mo" type="button" class="modeBtn" :class="{ on: edit.PaymentMode === mo }" @click="edit.PaymentMode = mo"><AppIcon :name="modeIcon(mo)" :size="15" />{{ mo }}</button>
        </div></div>
      <div v-if="edit.PaymentMode !== CASH_MODE" class="field"><label>{{ edit.PaymentMode === 'Chèque' ? 'N° de chèque' : 'Référence (n° de transaction)' }}</label><input v-model="edit.Reference" type="text" maxlength="60"></div>
      <div class="field"><label>dont TVA</label><input v-model.number="edit.VatAmount" type="number" step="any" min="0"><small class="fHint">Saisissez-la à la réception de la facture : elle compte dans la TVA déductible.</small></div>
      <div v-if="edit.ExpenseID" class="field full"><label>Motif de la correction *</label><input v-model="edit.reason" type="text" placeholder="Facture définitive, erreur de saisie…"><small class="fHint">L'ancienne dépense est annulée (gardée dans l'historique) puis ressaisie.</small></div>
    </div>
    <div class="field full" style="margin-top:12px">
      <label>Justificatif (optionnel)</label>
      <div class="dropZone" style="padding:13px" @click="fileEl.click()"><AppIcon :name="pending ? 'check' : 'upload'" :size="16" />
        {{ pending ? ' ' + pending.name + ' prêt' : edit.AttachmentURL ? ' Remplacer la pièce jointe' : ' Joindre un reçu (image ou PDF)' }}</div>
      <input ref="fileEl" type="file" accept="image/*,.pdf" style="display:none" @change="pick">
      <div class="fHint">{{ drawerSource ? 'L\'argent sort du tiroir : la dépense est rattachée à votre session de caisse ouverte et déduite des espèces attendues à la clôture.' : edit.PaidFrom === 'BANK' ? 'Le compte bancaire est débité (un chèque est émis si le mode est « Chèque »).' : 'La dépense est notée avec son origine ; aucun tiroir ni compte bancaire n\'est mouvementé.' }}</div>
    </div>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>

  <AppModal v-if="catModal" title="Catégories de dépenses" icon="tag" @close="catModal = false">
    <div class="catNew">
      <input v-model="newCat.label" type="text" maxlength="100" placeholder="Nouvelle catégorie (ex. Entretien, Transport, Internet…)" @keydown.enter="addCat">
      <select v-model="newCat.kind"><option v-for="(lab, k) in KINDS" :key="k" :value="k">{{ lab }}</option></select>
      <button class="btn primary sm" :disabled="!newCat.label.trim()" @click="addCat"><AppIcon name="plus" :size="14" />Ajouter</button>
    </div>
    <div class="catList">
      <div v-for="c in cats" :key="c.id" class="catRow" :class="{ off: !c.active }">
        <span class="nm"><b>{{ c.label }}</b><small>{{ KINDS[c.kind] || c.kind }}{{ c.active ? '' : ' · désactivée' }}</small></span>
        <button class="rowBtn" title="Renommer" @click="renameCat(c)"><AppIcon name="edit" :size="14" /></button>
        <button class="btn ghost sm" @click="toggleCat(c)">{{ c.active ? 'Désactiver' : 'Réactiver' }}</button>
      </div>
    </div>
    <p class="fHint">Une catégorie désactivée n'est plus proposée ; les dépenses déjà saisies la gardent. Le type sert à la comptabilité (compte de charge).</p>
  </AppModal>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtDate, todayStr, assetUrl, fileToBase64, CASH_MODE } from '../utils/format.js';
import { FUND_SOURCES, EXPENSE_KINDS as KINDS } from '../backend/routes/finance.js';

const SRC_ICON = { CASH_REGISTER: 'pos', CASH_FLOAT: 'drawer', WORKING_CAPITAL: 'wallet', BANK: 'bill', MOBILE_MONEY: 'phone', DEPOSITS: 'transfer', OTHER: 'info' };
const SRC_HINT = { CASH_REGISTER: 'tiroir, session ouverte', CASH_FLOAT: 'monnaie du tiroir', WORKING_CAPITAL: 'réserve de la pharmacie', BANK: 'carte, chèque, virement', MOBILE_MONEY: 'Wave, Orange Money', DEPOSITS: 'argent déjà remis', OTHER: 'avance du titulaire, hors caisse et banque' };
const ALL_MODES = [CASH_MODE, 'Wave', 'Orange Money', 'Free Money', 'Carte bancaire', 'Chèque', 'Virement'];
const MODES_OF = { CASH_REGISTER: [CASH_MODE], CASH_FLOAT: [CASH_MODE], BANK: ['Carte bancaire', 'Chèque', 'Virement'], MOBILE_MONEY: ['Wave', 'Orange Money', 'Free Money'] };

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const edit = ref(null);
const pending = ref(null);
const fileEl = ref(null);
const accounts = ref([]);
const cats = ref([]);
const catModal = ref(false);
const newCat = reactive({ label: '', kind: 'OPERATING' });
const activeCats = computed(() => cats.value.filter((c) => c.active || (edit.value && c.id === edit.value.CategoryID)));
// sans le droit finance (caissier), seules les petites dépenses prises dans le tiroir sont permises
const sources = computed(() => (session.permissions.finance === false ? { CASH_REGISTER: FUND_SOURCES.CASH_REGISTER, CASH_FLOAT: FUND_SOURCES.CASH_FLOAT } : FUND_SOURCES));
const modes = computed(() => MODES_OF[edit.value && edit.value.PaidFrom] || ALL_MODES);
const drawerSource = computed(() => edit.value && ['CASH_REGISTER', 'CASH_FLOAT'].includes(edit.value.PaidFrom));
const modeIcon = (mo) => ({ Wave: 'phone', 'Orange Money': 'phone', 'Free Money': 'phone', 'Carte bancaire': 'bill', 'Chèque': 'edit', Virement: 'transfer' }[mo] || 'wallet');
const cols = [
  { key: 'ExpenseID', label: 'N°' }, { key: 'Date', label: 'Date', format: fmtDate }, { key: 'Category', label: 'Catégorie' }, { key: 'Label', label: 'Motif' },
  { key: 'PaidTo', label: 'Payé à' }, { key: 'Amount', label: 'Montant', num: true }, { key: 'PaymentMode', label: 'Mode' },
  { key: 'PaidFromLabel', label: 'Origine de l\'argent' }, { key: 'AttachmentURL', label: 'Justificatif' }
];

async function loadCats() { const r = await api.get('/finance/expense-categories').catch(() => null); if (r) cats.value = r.rows; }
async function load() {
  const r = await ui.run('Chargement...', () => api.get('/modules/expenses'));
  if (r) rows.value = r.rows;
  loadCats();
  if (session.has('finance') && !accounts.value.length) accounts.value = ((await api.get('/finance/accounts').catch(() => ({ rows: [] }))).rows || []).filter((a) => a.Status === 'Active');
}
function setSource(k) {
  edit.value.PaidFrom = k;
  const allowed = MODES_OF[k] || ALL_MODES;
  if (!allowed.includes(edit.value.PaymentMode)) edit.value.PaymentMode = allowed[0];
  if (k === 'BANK' && !edit.value.AccountID && accounts.value.length === 1) edit.value.AccountID = accounts.value[0].AccountID;
}
function openNew() {
  pending.value = null;
  edit.value = { Date: todayStr(), CategoryID: '', Label: '', PaidTo: '', Amount: '', VatAmount: 0, PaidFrom: pos.openShift ? 'CASH_REGISTER' : 'OTHER', PaymentMode: pos.openShift ? CASH_MODE : 'Wave', AccountID: '', Reference: '', AttachmentURL: '' };
  if (session.permissions.finance === false) { edit.value.PaidFrom = 'CASH_REGISTER'; edit.value.PaymentMode = CASH_MODE; }
}
function startEdit(row) {
  pending.value = null;
  edit.value = { ...row, PaidFrom: FUND_SOURCES[row.PaidFrom] ? row.PaidFrom : 'OTHER', reason: '' };
}
async function pick(e) {
  const f = e.target.files[0];
  if (!f) return;
  if (f.size > 8 * 1024 * 1024) { ui.toast('Le fichier doit faire moins de 8 Mo.', true); return; }
  pending.value = await fileToBase64(f);
}
async function save() {
  const x = edit.value;
  if (!x.CategoryID) { ui.toast('La catégorie est obligatoire.', true); return; }
  if (!String(x.Label || '').trim()) { ui.toast('Le motif de la dépense est obligatoire.', true); return; }
  if (!(num(x.Amount) > 0)) { ui.toast('Le montant doit être supérieur à zéro.', true); return; }
  if (x.PaidFrom === 'BANK' && !x.AccountID) { ui.toast('Choisissez le compte bancaire.', true); return; }
  if (drawerSource.value && !pos.openShift) { ui.toast('Argent pris dans le tiroir : ouvrez d\'abord votre caisse.', true); return; }
  const ok = await ui.run('Enregistrement...', async () => {
    if (pending.value) {
      const up = await api.post('/uploads', { name: pending.value.name, type: pending.value.type, base64: pending.value.base64 });
      x.AttachmentURL = up.url;
    }
    const rec = { Date: x.Date, CategoryID: x.CategoryID, Label: x.Label.trim(), PaidTo: String(x.PaidTo || '').trim(), Amount: num(x.Amount), VatAmount: num(x.VatAmount),
      PaidFrom: x.PaidFrom, PaymentMode: x.PaymentMode, AccountID: x.PaidFrom === 'BANK' ? x.AccountID : '', Reference: x.Reference || '', AttachmentURL: x.AttachmentURL || '' };
    if (x.ExpenseID) {
      if (!String(x.reason || '').trim()) throw new Error('Le motif de la correction est obligatoire.');
      return api.post('/finance/expenses/' + encodeURIComponent(x.ExpenseUUID || x.ExpenseID) + '/correct', { ...rec, reason: x.reason });
    }
    return api.post('/modules/expenses', rec);
  });
  if (ok) { ui.toast('Dépense enregistrée.'); edit.value = null; load(); }
}
async function remove(x) {
  const reason = await ui.prompt('Annuler la dépense ' + x.ExpenseID, 'Motif de l\'annulation', '', { required: true, okLabel: 'Annuler la dépense' });
  if (!reason || !reason.trim()) return;
  const ok = await ui.run('Annulation...', () => api.post('/finance/expenses/' + encodeURIComponent(x.ExpenseUUID || x.ExpenseID) + '/cancel', { reason: reason.trim() }));
  if (ok) { ui.toast('Dépense annulée (gardée dans l\'historique).'); load(); }
}

/* ---------------------------------------------------------------- catégories */
async function addCat() {
  const label = newCat.label.trim();
  if (!label) return;
  const c = await ui.run('Création...', () => api.post('/finance/expense-categories', { label, kind: newCat.kind }));
  if (c) { newCat.label = ''; await loadCats(); if (edit.value && !edit.value.CategoryID) edit.value.CategoryID = c.id; ui.toast('Catégorie « ' + label + ' » créée.'); }
}
async function quickCat() {
  const f = await ui.form({ title: 'Nouvelle catégorie de dépense', icon: 'tag', fields: [
    { key: 'label', label: 'Nom', required: true },
    { key: 'kind', label: 'Type (comptabilité)', type: 'select', value: 'OPERATING', options: Object.entries(KINDS).map(([value, label]) => ({ value, label })) }
  ], okLabel: 'Créer' });
  if (!f || !String(f.label || '').trim()) return;
  const c = await ui.run('Création...', () => api.post('/finance/expense-categories', { label: f.label.trim(), kind: f.kind }));
  if (c) { await loadCats(); edit.value.CategoryID = c.id; }
}
async function renameCat(c) {
  const label = await ui.prompt('Renommer la catégorie', 'Nom', c.label, { required: true });
  if (!label || !label.trim() || label.trim() === c.label) return;
  const r = await ui.run('Enregistrement...', () => api.put('/finance/expense-categories/' + c.id, { ...c, label: label.trim() }));
  if (r) loadCats();
}
async function toggleCat(c) {
  const r = await ui.run('Enregistrement...', () => api.put('/finance/expense-categories/' + c.id, { ...c, active: !c.active }));
  if (r) loadCats();
}
onMounted(load);
</script>

<style scoped>
.cancelled { text-decoration: line-through; color: var(--muted); }
.cxl { margin-left: 6px; font-size: 10.5px; font-weight: 800; color: var(--danger); text-transform: uppercase; }
.modeChip { display: inline-flex; align-items: center; gap: 5px; }
.srcGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: 7px; }
.srcBtn, .modeBtn { display: flex; align-items: center; gap: 8px; text-align: left; border: 1.5px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 11px; padding: 8px 10px; cursor: pointer; font: inherit; }
.srcBtn span { display: flex; flex-direction: column; line-height: 1.2; min-width: 0; }
.srcBtn b { font-size: 12.5px; }
.srcBtn small { font-size: 11px; color: var(--muted); }
.srcBtn.on, .modeBtn.on { border-color: var(--brand); background: var(--soft); box-shadow: inset 0 -3px 0 var(--brand); }
.modeGrid { display: flex; flex-wrap: wrap; gap: 6px; }
.modeBtn { padding: 7px 10px; font-size: 12.5px; font-weight: 700; }
.catNew { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 10px; }
.catNew input { flex: 1; min-width: 200px; }
.catList { max-height: 50vh; overflow: auto; border: 1px solid var(--line); border-radius: 10px; }
.catRow { display: flex; align-items: center; gap: 8px; padding: 8px 10px; border-bottom: 1px solid var(--line); }
.catRow.off { opacity: .6; }
.catRow .nm { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.catRow .nm small { color: var(--muted); font-size: 11.5px; }
</style>
