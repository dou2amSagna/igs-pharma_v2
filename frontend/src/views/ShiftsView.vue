<template>
  <PageHead title="Caisse & sessions" sub="Ouverture comptée coupure par coupure, retraits vers le coffre, clôture à l'aveugle.">
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div class="card mb14">
    <template v-if="shift">
      <div class="cardHead"><h3><AppIcon name="clock" :size="16" /> Caisse en cours : {{ shift.ShiftID }}</h3><span class="pill ok">Ouverte par {{ pos.shiftMine ? 'vous' : shift.Username || '—' }} · depuis {{ fmtDate(shift.OpeningTime) }}</span></div>
      <div class="cardBody" style="display:flex;gap:9px;flex-wrap:wrap">
        <span class="sumChip">Fond de caisse de départ<b>{{ m(shift.OpeningCash) }}</b></span>
        <template v-if="session.canWrite('shifts')">
          <button class="btn secondary" @click="cashMove('Retrait coffre')"><AppIcon name="minus" :size="14" />Retrait vers le coffre</button>
          <button class="btn secondary" @click="cashMove('Dépense')"><AppIcon name="wallet" :size="14" />Dépense</button>
          <button class="btn secondary" @click="cashMove('Apport')"><AppIcon name="plus" :size="14" />Apport</button>
          <button v-if="pos.canCloseShift" class="btn primary" @click="openClose"><AppIcon name="check" :size="14" />Clôturer la caisse</button>
        </template>
        <button v-if="session.canWrite('pos')" class="btn secondary" @click="$router.push('/pos')"><AppIcon name="cart" :size="14" />Vendre dans cette caisse</button>
        <button v-if="session.canWrite('pos')" class="btn secondary" @click="salesOf = shift"><AppIcon name="list" :size="14" />Ventes de la caisse</button>
        <button v-if="owner" class="btn ghost" @click="showSummary(shift.ShiftID)"><AppIcon name="eye" :size="14" />Résumé en direct</button>
        <p class="fHint" style="margin:0;flex:1 1 100%">Caisse commune à toute la pharmacie : chaque vendeur y encaisse, la vente porte son nom. Il faut la clôturer avant d'en ouvrir une nouvelle<template v-if="!pos.canCloseShift"> : la clôture revient à {{ shift.Username || 'la personne qui l\'a ouverte' }} ou au titulaire</template>.</p>
      </div>
    </template>
    <!-- rien n'est annoncé avant la réponse du serveur : une caisse est peut-être ouverte -->
    <div v-else-if="!rows && !pos.loaded" class="skel" style="height:72px"></div>
    <div v-else class="cardBody" style="display:flex;align-items:center;gap:13px;flex-wrap:wrap">
      <AppIcon name="clock" :size="22" />
      <div style="flex:1"><b>Aucune caisse ouverte dans la pharmacie.</b><br><span style="color:var(--muted);font-size:12.5px">Comptez le fond coupure par coupure pour ouvrir la caisse : toute l'équipe pourra y vendre.</span></div>
      <button v-if="session.canWrite('shifts')" class="btn primary" @click="openShift"><AppIcon name="play" :size="15" />Ouvrir la caisse</button>
    </div>
  </div>

  <!-- option « espèces gardées dans le tiroir » : ce qui reste dans chaque tiroir, et la reprise par le propriétaire -->
  <div v-if="owner && drawers && (drawers.rows.length || keepInDrawer)" class="card mb14">
    <div class="cardHead"><h3><AppIcon name="wallet" :size="16" /> Espèces dans les tiroirs</h3><span class="pill">{{ m(drawers.total) }}</span></div>
    <div class="cardBody">
      <p v-if="!drawers.rows.length" class="fHint" style="margin:0">Aucune espèce gardée dans un tiroir.</p>
      <div v-for="d in drawers.rows" :key="d.username" class="tRow"><span class="tl">{{ d.username }} · clôture {{ d.shiftId }} du {{ fmtDate(d.closedAt) }}<template v-if="d.taken"> (déjà repris {{ m(d.taken) }})</template></span>
        <span style="display:flex;gap:8px;align-items:center"><b>{{ m(d.amount) }}</b><button class="btn secondary sm" @click="takeBack(d)">Reprendre</button></span></div>
      <details v-if="drawers.takebacks.length" style="margin-top:8px"><summary class="fHint">Reprises récentes</summary>
        <div v-for="t in drawers.takebacks" :key="t.TakeID" class="tRow" :style="{ opacity: t.Cancelled === 'YES' ? .5 : 1 }"><span class="tl">{{ fmtDate(t.Date) }} · {{ t.Username }} {{ t.Reason ? '· ' + t.Reason : '' }}<template v-if="t.Cancelled === 'YES'"> · annulée : {{ t.CancelReason }}</template></span>
          <span style="display:flex;gap:8px;align-items:center"><b>{{ m(t.Amount) }}</b><button v-if="t.Cancelled !== 'YES'" class="btn ghost sm" @click="cancelTake(t)">Annuler</button></span></div>
      </details>
    </div>
  </div>

  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Sessions" empty-icon="clock">
    <template #cell-ShiftID="{ row }"><b>{{ row.ShiftID }}</b><span v-if="row.Corrections" class="pill" style="margin-left:5px" :title="corrText(row)">corrigée</span></template>
    <template #cell-GapState="{ value }"><span v-if="value" class="pill" :class="value === 'Vérifiée' ? 'ok' : value === 'Écart à vérifier' ? 'warn' : ''">{{ value }}</span></template>
    <template #cell-Difference="{ value }"><b v-if="value !== null && value !== '' && value !== undefined" :style="{ color: num(value) < 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(value) }}</b><span v-else>-</span></template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Résumé" @click="showSummary(row.ShiftID)"><AppIcon name="eye" :size="14" /></button>
      <button v-if="owner && row.Status === 'Closed' && row.Verified !== 'YES'" class="rowBtn" title="Marquer vérifiée" @click="verify(row)"><AppIcon name="check" :size="14" /></button>
      <button v-if="owner && row.Status === 'Closed'" class="rowBtn" title="Corriger le comptage" @click="correctCount(row)"><AppIcon name="edit" :size="14" /></button>
      <button v-if="owner" class="rowBtn" title="Corriger le fond d'ouverture" @click="correctOpening(row)"><AppIcon name="wallet" :size="14" /></button>
      <button v-if="canCorrectSales && row.JavaStatus === 'OPEN' && row.CashierID !== (session.user && session.user.id)" class="rowBtn del" title="Fermer la caisse (restée ouverte par erreur ou oubliée)" :aria-label="'Fermer la caisse ' + row.ShiftID" @click="forceClose(row)"><AppIcon name="lock" :size="14" /></button>
      <button v-if="canCorrectSales || (row.JavaStatus === 'OPEN' && session.canWrite('pos'))" class="rowBtn" title="Ventes de la session, par vente ou par produit : stock avant et après, correction" :aria-label="'Ventes de la session ' + row.ShiftID" @click="salesOf = row"><AppIcon name="list" :size="14" /></button>
    </template>
  </DataTable>

  <ShiftOpenModal v-if="opening" @close="opening = false" @opened="onOpened" />
  <ShiftCloseModal v-if="closing" :shift="closing" @close="closing = null" @closed="onClosed" />
  <ShiftSummaryModal v-if="summaryId" :id="summaryId" @close="summaryId = null" />
  <ShiftSalesModal v-if="salesOf" :shift="salesOf" @close="salesOf = null" @changed="load" />
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import ShiftOpenModal from '../components/shifts/ShiftOpenModal.vue';
import ShiftCloseModal from '../components/shifts/ShiftCloseModal.vue';
import ShiftSummaryModal from '../components/shifts/ShiftSummaryModal.vue';
import ShiftSalesModal from '../components/shifts/ShiftSalesModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, fmtDate } from '../utils/format.js';

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const owner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
const rows = ref(null);
const closing = ref(null); // session à clôturer, figée au clic
const opening = ref(false);
const summaryId = ref(null);
const salesOf = ref(null); // session dont on affiche les ventes (correction)
// correction des ventes : droit « valider les caisses » (titulaire), vérifié aussi par le serveur
const canCorrectSales = computed(() => session.isAdmin || ((session.permissions || {}).javaPermissions || []).includes('cash:validate'));
const drawers = ref(null);
const keepInDrawer = computed(() => String(session.settings.KeepCashInDrawer || '').toUpperCase() === 'YES');
const corrText = (row) => String(row.Corrections || '').split(' ; ').join('\n');
const shift = computed(() => pos.openShift);
const TEAM_LABEL = { MATIN: 'Matin', SOIR: 'Soir', GARDE: 'Garde' };
const cols = computed(() => [
  { key: 'ShiftID', label: 'Session' }, { key: 'Username', label: 'Ouverte par' }, { key: 'Team', label: 'Équipe', format: (v) => TEAM_LABEL[v] || v || '-' }, { key: 'OpeningTime', label: 'Ouverture', format: fmtDate },
  { key: 'ClosingTime', label: 'Clôture', format: fmtDate }, { key: 'OpeningCash', label: 'Fond de départ', num: true, format: (v) => m(v) },
  ...(owner.value ? [{ key: 'TotalSales', label: 'Ventes', num: true, format: (v) => (v === null ? '-' : m(v)) }, { key: 'ExpectedCash', label: 'Attendu', num: true, format: (v) => (v === null ? '-' : m(v)) }] : []),
  { key: 'ActualCash', label: 'Fond de clôture', num: true, format: (v) => (v === null || v === undefined ? '-' : m(v)) },
  { key: 'NetTakings', label: 'Recette nette', num: true, format: (v) => (v === null || v === undefined ? '-' : m(v)) },
  { key: 'FloatMode', label: 'Comptage' },
  ...(owner.value ? [{ key: 'Difference', label: 'Écart', num: true }, { key: 'GapState', label: 'Vérification' }] : []), { key: 'Status', label: 'Statut' }
]);

async function load() {
  const r = await ui.run('Chargement...', async () => {
    if (session.has('pos')) await pos.load(true);
    return api.get('/shifts/list');
  });
  if (r) {
    rows.value = r.rows;
    if (owner.value) drawers.value = await api.get('/shifts/drawers').catch(() => null);
    if (!session.has('pos')) pos.openShift = r.rows.find((s) => s.Status === 'Open') || null;
  }
}
function openShift() { opening.value = true; }
function onOpened() { opening.value = false; load(); }
const MOVE_LABEL = { 'Retrait coffre': 'Retrait vers le coffre', Dépense: 'Dépense payée en espèces (Fonctionnement)', Apport: 'Apport de monnaie (pris dans le coffre)' };
async function cashMove(type) {
  const f = await ui.form({
    title: MOVE_LABEL[type], icon: 'wallet', okLabel: 'Enregistrer',
    fields: [{ key: 'amount', label: 'Montant *', type: 'number', required: true }, { key: 'reason', label: 'Motif *', required: true, placeholder: type === 'Dépense' ? 'Achat de fournitures' : type === 'Apport' ? 'Complément de fond' : 'Trop d\'espèces dans le tiroir' }, { key: 'notes', label: 'Notes' }]
  });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/shifts/cash-movement', { type, amount: num(f.amount), reason: f.reason, notes: f.notes }); return true; });
  if (ok) ui.toast('Mouvement enregistré.');
}
function openClose() { closing.value = shift.value; }
async function onClosed(id) { closing.value = null; await load(); if (owner.value) summaryId.value = id; }
async function verify(row) {
  const notes = await ui.prompt('Caisse vérifiée', 'Note sur la vérification de l\'écart (facultatif)', '');
  if (notes === null) return;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/shifts/' + encodeURIComponent(row.ShiftID) + '/verify', { notes }); return true; });
  if (ok) load();
}
async function correctCount(row) {
  const f = await ui.form({ title: 'Corriger le comptage · ' + row.ShiftID, icon: 'edit', okLabel: 'Corriger',
    fields: [{ key: 'actualCash', label: `Fond de caisse de clôture réel, fond compris * (caissier : ${m(row.OriginalClosing || row.ActualCash)})`, type: 'number', required: true, value: row.ActualCash }, { key: 'reason', label: 'Motif *', required: true }] });
  if (!f) return;
  const r = await ui.run('Correction...', () => api.post('/shifts/' + encodeURIComponent(row.ShiftID) + '/correct-count', { actualCash: num(f.actualCash), reason: f.reason }));
  if (r) { ui.toast('Comptage corrigé : écart ' + m(r.difference) + '. Le comptage du caissier est gardé.'); load(); }
}
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
// caisse d'un employé restée ouverte (ouverte par erreur, oubliée) : le titulaire la ferme, avec ou sans comptage du tiroir
async function forceClose(row) {
  const exp = row.ExpectedCash !== '' && row.ExpectedCash !== null && row.ExpectedCash !== undefined ? ' Espèces attendues : <b>' + m(row.ExpectedCash) + '</b>.' : '';
  const f = await ui.form({ title: 'Fermer la caisse ' + row.ShiftID, icon: 'lock', okLabel: 'Fermer la caisse',
    message: 'Caisse de <b>' + esc(row.Username || '—') + '</b> ouverte le ' + fmtDate(row.OpeningTime) + '.' + exp
      + ' Elle ne comptera plus parmi les caisses ouvertes (contrôle de stock, ventes en cours) ; le caissier est prévenu.',
    fields: [{ key: 'reason', label: 'Motif *', required: true, value: 'Caisse ouverte par erreur', options: ['Caisse ouverte par erreur', 'Oubli de fermeture', 'Employé absent'] },
      { key: 'counted', label: 'Espèces comptées dans le tiroir (fond compris)', type: 'number', value: '',
        hint: 'Laissez vide si personne n\'a compté le tiroir : la caisse est fermée sans écart (« tiroir non compté » au résumé).' }] });
  if (!f) return;
  const counted = String(f.counted ?? '').trim() === '' ? null : Math.round(num(f.counted));
  if (counted !== null && counted < 0) { ui.toast('Montant compté invalide.', true); return; }
  const r = await ui.run('Fermeture...', () => api.post('/shifts/' + encodeURIComponent(row.ShiftID) + '/force-close', { reason: f.reason, countedCash: counted }));
  if (!r) return;
  ui.toast('Caisse ' + row.ShiftID + ' fermée' + (counted === null ? ' (tiroir non compté).' : ' : écart ' + m(r.difference) + '.'));
  pos.invalidate();
  load();
}
async function correctOpening(row) {
  const f = await ui.form({ title: 'Corriger le fond d\'ouverture · ' + row.ShiftID, icon: 'wallet', okLabel: 'Corriger',
    fields: [{ key: 'openingCash', label: 'Fond réel *', type: 'number', required: true, value: row.OpeningCash }, { key: 'reason', label: 'Motif *', required: true }] });
  if (!f) return;
  const ok = await ui.run('Correction...', async () => { await api.post('/shifts/' + encodeURIComponent(row.ShiftID) + '/correct-opening', { openingCash: num(f.openingCash), reason: f.reason }); return true; });
  if (ok) { ui.toast('Fond corrigé : l\'attendu, l\'écart et le coffre suivent.'); load(); }
}
async function takeBack(d) {
  const f = await ui.form({ title: 'Reprendre les espèces de ' + d.username, icon: 'wallet', okLabel: 'Reprendre',
    fields: [{ key: 'amount', label: `Montant * (au plus ${m(d.amount)})`, type: 'number', required: true, value: d.amount }, { key: 'reason', label: 'Motif' }] });
  if (!f) return;
  const ok = await ui.run('Reprise...', async () => { await api.post('/shifts/takeback', { username: d.username, amount: num(f.amount), reason: f.reason }); return true; });
  if (ok) { ui.toast('Espèces portées au coffre.'); load(); }
}
async function cancelTake(t) {
  const reason = await ui.prompt('Annuler la reprise', 'Motif *', '');
  if (!reason) return;
  const ok = await ui.run('Annulation...', async () => { await api.post('/shifts/takeback/' + encodeURIComponent(t.TakeID) + '/cancel', { reason }); return true; });
  if (ok) load();
}
function showSummary(id) { summaryId.value = id; }
onMounted(async () => {
  await load();
  // arrivée depuis la caisse (« Ouvrir la caisse ») : formulaire d'ouverture direct
  if (new URLSearchParams(location.search).get('open') === '1' && !pos.openShift && session.canWrite('shifts')) openShift();
});
</script>
