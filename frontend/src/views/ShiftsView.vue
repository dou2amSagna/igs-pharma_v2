<template>
  <PageHead title="Caisse & sessions" sub="Ouverture comptée coupure par coupure, retraits vers le coffre, clôture à l'aveugle.">
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div class="card mb14">
    <template v-if="shift">
      <div class="cardHead"><h3><AppIcon name="clock" :size="16" /> Session ouverte : {{ shift.ShiftID }}</h3><span class="pill ok">Depuis {{ fmtDate(shift.OpeningTime) }}</span></div>
      <div class="cardBody" style="display:flex;gap:9px;flex-wrap:wrap">
        <span class="sumChip">Fond de caisse<b>{{ m(shift.OpeningCash) }}</b></span>
        <template v-if="session.canWrite('shifts')">
          <button class="btn secondary" @click="cashMove('Retrait coffre')"><AppIcon name="minus" :size="14" />Retrait vers le coffre</button>
          <button class="btn secondary" @click="cashMove('Dépense')"><AppIcon name="wallet" :size="14" />Dépense</button>
          <button class="btn secondary" @click="cashMove('Apport')"><AppIcon name="plus" :size="14" />Apport</button>
          <button class="btn primary" @click="openClose"><AppIcon name="check" :size="14" />Clôturer la caisse</button>
        </template>
        <button v-if="owner" class="btn ghost" @click="showSummary(shift.ShiftID)"><AppIcon name="eye" :size="14" />Résumé en direct</button>
      </div>
    </template>
    <div v-else class="cardBody" style="display:flex;align-items:center;gap:13px;flex-wrap:wrap">
      <AppIcon name="clock" :size="22" />
      <div style="flex:1"><b>Aucune caisse ouverte pour {{ session.user.username }}.</b><br><span style="color:var(--muted);font-size:12.5px">Comptez le fond coupure par coupure pour ouvrir votre caisse et encaisser.</span></div>
      <button v-if="session.canWrite('shifts')" class="btn primary" @click="openShift"><AppIcon name="play" :size="15" />Ouvrir ma caisse</button>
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
    </template>
  </DataTable>

  <!-- Ouverture : fond compté coupure par coupure, avec confirmation -->
  <AppModal v-if="opening" title="Ouvrir ma caisse" icon="clock" @close="opening = null">
    <p class="fHint" style="margin-top:0">Comptez le fond de caisse billet par billet, pièce par pièce.<template v-if="opening.drawer"> Il est resté <b>{{ m(opening.drawer.amount) }}</b> dans votre tiroir à la dernière clôture : le fond compté y sera comparé.</template></p>
    <DenomGrid v-model="opening.d" :m="m" />
    <div class="tRow grand" style="margin-top:10px"><span class="tl">Fond compté</span><span>{{ m(denomTotal(opening.d)) }}</span></div>
    <p class="fHint words">{{ words(denomTotal(opening.d)) }}</p>
    <div class="field"><label>Notes</label><input v-model="opening.notes" type="text"></div>
    <template #footer><button class="btn primary" @click="doOpen"><AppIcon name="check" :size="15" />Ouvrir</button></template>
  </AppModal>

  <!-- Clôture à l'aveugle : le caissier compte sans voir l'attendu ; Wave, OM, carte préremplis -->
  <AppModal v-if="closing" :title="'Clôturer ' + closing.shift.ShiftID" icon="clock" size="lg" @close="closing = null">
    <p class="fHint" style="margin-top:0">Comptez votre tiroir coupure par coupure. {{ owner ? '' : 'Vous ne voyez pas l\'écart : le propriétaire, si.' }}</p>
    <DenomGrid v-model="closing.d" :m="m" />
    <div class="tRow grand" style="margin-top:10px"><span class="tl">Espèces comptées</span><span>{{ m(denomTotal(closing.d)) }}</span></div>
    <p class="fHint words">{{ words(denomTotal(closing.d)) }}</p>
    <div v-if="Object.keys(closing.electronic).length" class="fGrid" style="margin-top:10px">
      <div v-for="(v, k) in closing.electronic" :key="k" class="field"><label>{{ k }} (prérempli avec les paiements)</label><input v-model.number="closing.electronic[k]" type="number" step="any"></div>
    </div>
    <template v-if="owner && closing.summary.expectedCash !== undefined">
      <div class="sumChips" style="margin-top:12px">
        <div class="sumChip">Factures<b>{{ closing.summary.billCount }}</b></div>
        <div class="sumChip">Ventes<b>{{ m(closing.summary.totalSales) }}</b></div>
        <div class="sumChip">Attendu<b>{{ m(closing.summary.expectedCash) }}</b></div>
        <div class="sumChip">Écart<b :style="{ color: diff < 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(diff) }}</b></div>
      </div>
    </template>
    <div class="field"><label>Notes</label><input v-model="closing.notes" type="text"></div>
    <template #footer><button class="btn primary" @click="doClose"><AppIcon name="check" :size="15" />Clôturer</button></template>
  </AppModal>

  <AppModal v-if="summary" :title="'Résumé - ' + summary.id" icon="clock" @close="summary = null">
    <div v-for="(x, i) in summary.rows" :key="i" class="tRow"><span class="tl">{{ x[0] }}</span><b>{{ x[1] }}</b></div>
    <template #footer><button class="btn primary" @click="printShiftSummary(summary.id, summary.user, summary.rows, session.settings, { sign: summary.closed })"><AppIcon name="print" :size="15" />{{ summary.closed ? 'Imprimer le ticket de clôture' : 'Imprimer' }}</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted, h } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, r2, fmtDate } from '../utils/format.js';
import { printShiftSummary, numberToWords } from '../utils/print.js';

const DENOMS = [10000, 5000, 2000, 1000, 500, 250, 200, 100, 50, 25, 10, 5];
const denomTotal = (d) => DENOMS.reduce((a, k) => a + k * num(d[k]), 0);
// grille de comptage : billets et pièces FCFA
const DenomGrid = {
  props: { modelValue: Object, m: Function },
  emits: ['update:modelValue'],
  setup(props, { emit }) {
    return () => h('div', { class: 'denoms' }, DENOMS.map((k) => h('label', { class: 'denom' }, [
      h('span', props.m(k)),
      h('input', { type: 'number', min: 0, step: 1, value: props.modelValue[k] || '', placeholder: '0', onInput: (e) => emit('update:modelValue', { ...props.modelValue, [k]: e.target.value === '' ? '' : Math.max(0, Math.floor(Number(e.target.value))) }) }),
      h('small', props.m(k * num(props.modelValue[k])))
    ])));
  }
};

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const owner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
const rows = ref(null);
const closing = ref(null);
const opening = ref(null);
const summary = ref(null);
const drawers = ref(null);
const keepInDrawer = computed(() => String(session.settings.KeepCashInDrawer || '').toUpperCase() === 'YES');
const words = (v) => (num(v) > 0 ? numberToWords(v) + ' francs CFA' : '');
const corrText = (row) => { try { return JSON.parse(row.Corrections).map((c) => `${c.kind === 'count' ? 'Comptage' : 'Fond'} ${m(c.from)} → ${m(c.to)} par ${c.by} : ${c.reason}`).join('\n'); } catch (e) { return ''; } };
const shift = computed(() => pos.openShift);
const diff = computed(() => (closing.value && closing.value.summary.expectedCash !== undefined ? r2(denomTotal(closing.value.d) - closing.value.summary.expectedCash) : 0));
const cols = computed(() => [
  { key: 'ShiftID', label: 'Session' }, { key: 'Username', label: 'Utilisateur' }, { key: 'OpeningTime', label: 'Ouverture', format: fmtDate },
  { key: 'ClosingTime', label: 'Clôture', format: fmtDate }, { key: 'OpeningCash', label: 'Fond', num: true, format: (v) => m(v) },
  ...(owner.value ? [{ key: 'TotalSales', label: 'Ventes', num: true, format: (v) => (v === null ? '-' : m(v)) }, { key: 'ExpectedCash', label: 'Attendu', num: true, format: (v) => (v === null ? '-' : m(v)) }] : []),
  { key: 'ActualCash', label: 'Compté', num: true, format: (v) => (v === null || v === undefined ? '-' : m(v)) },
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
    if (!session.has('pos')) pos.openShift = r.rows.find((s) => s.Status === 'Open' && s.Username === session.user.username) || null;
  }
}
async function openShift() {
  const x = keepInDrawer.value ? await api.get('/shifts/my-drawer').catch(() => null) : null;
  opening.value = { d: {}, notes: '', drawer: x && x.drawer };
}
async function doOpen() {
  const total = denomTotal(opening.value.d);
  if (!(await ui.confirm('Ouvrir la caisse', `Fond de caisse compté : <b>${m(total)}</b><br><i>${words(total)}</i>. Confirmer ?`, 'Ouvrir'))) return;
  const r = await ui.run('Ouverture...', () => api.post('/shifts/open', { denominations: opening.value.d, notes: opening.value.notes }));
  if (r) {
    opening.value = null; pos.openShift = r.shift;
    ui.toast('Caisse ' + r.shift.ShiftID + ' ouverte.' + (r.openingGap ? ` Écart avec la dernière clôture : ${m(r.openingGap)}.` : ''));
    load();
  }
}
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
async function openClose() {
  const r = await ui.run('Préparation...', () => api.get('/shifts/' + encodeURIComponent(shift.value.ShiftID) + '/summary'));
  if (r) closing.value = { ...r, d: {}, notes: '', electronic: { ...(r.summary.electronic || {}) } };
}
async function doClose() {
  const total = denomTotal(closing.value.d);
  if (!(await ui.confirm('Clôturer', `Espèces comptées : <b>${m(total)}</b><br><i>${words(total)}</i>.<br>${keepInDrawer.value ? 'Les espèces restent dans le tiroir.' : 'Le compté moins le fond d\'ouverture part au coffre.'} La clôture est définitive.`, 'Clôturer'))) return;
  const id = closing.value.shift.ShiftID;
  const r = await ui.run('Clôture...', () => api.post('/shifts/' + encodeURIComponent(id) + '/close', { denominations: closing.value.d, electronic: closing.value.electronic, notes: closing.value.notes }));
  if (r) { closing.value = null; pos.openShift = null; ui.toast(r.blind ? 'Caisse clôturée : ' + m(r.counted) + ' comptés.' : `Caisse clôturée : écart ${m(r.difference)}.`); await load(); await notifyClose(id); if (owner.value) showSummary(id); }
}
/** Projet IGS : prévenir le propriétaire dès la clôture (WhatsApp ou SMS, numéro dans Paramètres). */
async function notifyClose(id) {
  const phone = String(session.settings.CloseNotifyPhone || '').replace(/[^\d]/g, '');
  if (!phone) return;
  let x;
  try { x = await api.get('/shifts/' + encodeURIComponent(id) + '/summary'); } catch (e) { return; }
  const sh = x.shift, sm = x.summary;
  const lines = [`${session.settings.BusinessName} · clôture de caisse ${sh.ShiftID}`, `Caissier : ${sh.Username}`, `${fmtDate(sh.OpeningTime)} → ${fmtDate(sh.ClosingTime)}`, `Factures : ${sm.billCount}`];
  if (!sm.blind) { (sm.byMode || []).forEach((b) => lines.push(`${b.mode} : ${m(b.total)}`)); lines.push(`Total ventes : ${m(sm.totalSales)}`, `Espèces attendues : ${m(sm.expectedCash)}`); }
  lines.push(`Espèces comptées : ${m(sh.ActualCash)}`);
  if (!sm.blind) lines.push(`Écart : ${m(sh.Difference)}`);
  const text = encodeURIComponent(lines.join('\n'));
  const ch = await ui.ask({ title: 'Prévenir le propriétaire', icon: 'whatsapp', message: 'Envoyer le résumé de la clôture au ' + session.settings.CloseNotifyPhone + ' ?',
    buttons: [{ label: 'Plus tard', value: null, cls: 'secondary' }, { label: 'SMS', value: 'sms', cls: 'secondary' }, { label: 'WhatsApp', value: 'wa', cls: 'primary' }] });
  if (ch === 'wa') window.open('https://wa.me/' + phone + '?text=' + text, '_blank', 'noopener');
  if (ch === 'sms') window.location.href = 'sms:+' + phone + '?body=' + text;
}
async function verify(row) {
  const notes = await ui.prompt('Caisse vérifiée', 'Note sur la vérification de l\'écart (facultatif)', '');
  if (notes === null) return;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/shifts/' + encodeURIComponent(row.ShiftID) + '/verify', { notes }); return true; });
  if (ok) load();
}
async function correctCount(row) {
  const f = await ui.form({ title: 'Corriger le comptage · ' + row.ShiftID, icon: 'edit', okLabel: 'Corriger',
    fields: [{ key: 'actualCash', label: `Espèces réellement comptées * (caissier : ${m(row.OriginalClosing || row.ActualCash)})`, type: 'number', required: true, value: row.ActualCash }, { key: 'reason', label: 'Motif *', required: true }] });
  if (!f) return;
  const r = await ui.run('Correction...', () => api.post('/shifts/' + encodeURIComponent(row.ShiftID) + '/correct-count', { actualCash: num(f.actualCash), reason: f.reason }));
  if (r) { ui.toast('Comptage corrigé : écart ' + m(r.difference) + '. Le comptage du caissier est gardé.'); load(); }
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
async function showSummary(id) {
  const r = await ui.run('Chargement...', () => api.get('/shifts/' + encodeURIComponent(id) + '/summary'));
  if (!r) return;
  const s = r.shift, x = r.summary;
  const out = [['Ouverture', fmtDate(s.OpeningTime) + ' par ' + s.Username], ['Clôture', fmtDate(s.ClosingTime) || '-'], ['Fond de caisse', m(s.OpeningCash)], ['Factures', x.billCount]];
  if (!x.blind) {
    out.push(...x.byMode.map((b) => ['Ventes ' + b.mode, m(b.total)]), ['Total ventes', m(x.totalSales)], ['Remboursements', m(x.refunds)], ['Acomptes / crédits (espèces)', m(x.cashOther)],
      ['Apports', m(x.cashIn)], ['Retraits vers le coffre', m(x.cashOut)], ['Dépenses espèces', m(x.cashExpenses)], ...(x.supplierCash ? [['Fournisseurs payés du tiroir', m(x.supplierCash)]] : []), ['Espèces attendues', m(x.expectedCash)]);
  }
  (r.movements || []).forEach((mv) => out.push([mv.Type + ' · ' + mv.Reason, m(mv.Amount)]));
  if (s.Status === 'Closed') {
    out.push(['Espèces comptées', m(s.ActualCash)], ['En lettres', words(s.ActualCash)]);
    if (s.OriginalClosing) out.push(['Comptage du caissier', m(s.OriginalClosing)]);
    if (!x.blind) { out.push(['Écart', m(s.Difference)]); if (num(s.OpeningGap)) out.push(['Écart à l\'ouverture', m(s.OpeningGap)]); }
    out.push(['Espèces', s.KeepInDrawer === 'YES' ? 'gardées dans le tiroir' : 'au coffre : ' + m(num(s.ActualCash) - num(s.OpeningCash))]);
  }
  summary.value = { id, user: s.Username, rows: out, closed: s.Status === 'Closed' };
}
onMounted(async () => {
  await load();
  // arrivée depuis la caisse (« Ouvrir ma caisse ») : formulaire d'ouverture direct
  if (new URLSearchParams(location.search).get('open') === '1' && !pos.openShift && session.canWrite('shifts')) openShift();
});
</script>

<style scoped>
:deep(.denoms) { display: grid; grid-template-columns: repeat(auto-fill, minmax(118px, 1fr)); gap: 8px; }
:deep(.denom) { display: grid; gap: 3px; background: var(--softer); border: 1px solid var(--line); border-radius: 10px; padding: 7px 8px; font-size: 12px; font-weight: 700; }
:deep(.denom input) { padding: 6px 8px; font-size: 14px; font-weight: 800; }
:deep(.denom small) { color: var(--muted); font-weight: 600; }
.words { margin: 2px 0 6px; font-style: italic; text-align: right; }
</style>
