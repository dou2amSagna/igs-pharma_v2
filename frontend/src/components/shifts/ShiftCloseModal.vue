<template>
  <AppModal v-if="x && !done" :title="'Clôturer ' + shift.ShiftID" icon="clock" size="lg" @close="$emit('close')">
    <p class="fHint" style="margin-top:0">Comptez votre tiroir coupure par coupure. {{ owner ? '' : 'Vous ne voyez pas l\'écart : le titulaire, si.' }}</p>
    <!-- coupure : la clôture part dans le journal du poste, l'écart est calculé par le serveur au retour du réseau -->
    <div v-if="!off.online" class="blRemind"><AppIcon name="alert" :size="16" /><span><b>Pas de réseau.</b> La clôture est enregistrée sur ce poste et envoyée au retour du réseau, après les ventes de la coupure : le serveur calcule alors l'écart, que le titulaire vérifie.</span></div>
    <!-- rappel : BL reçus pendant la caisse à saisir avant de clôturer (commandes attendues, brouillons) -->
    <div v-if="blTodo" class="blRemind">
      <AppIcon name="truck" :size="16" />
      <span><b>BL à saisir ?</b> {{ blTodo }}. Les livraisons reçues pendant la caisse se saisissent avant la clôture, avec le BL prérempli de la commande.</span>
      <button class="btn secondary sm" type="button" @click="$emit('bl', shift.ShiftUUID)">Voir les BL de la caisse</button>
    </div>
    <!-- contrôle de stock de la caisse : écarts non corrigés, transmis au titulaire à la clôture -->
    <div v-if="ctlTodo.length" class="blRemind">
      <AppIcon name="alert" :size="16" />
      <span><b>{{ ctlGaps }} écart(s) de stock non corrigé(s)</b> ({{ ctlTodo.map((c) => c.number).join(', ') }} : {{ ctlNames }}).
        À la clôture, ils sont transmis au titulaire, qui les régularisera dans Gestion des stocks. Une vente mal saisie se corrige avant (« Contrôle stock » › Revérifier les écarts).</span>
    </div>
    <!-- fond de caisse : compté avec la recette, ou mis de côté avant de compter (selon l'usage de la pharmacie) -->
    <div class="floatBox">
      <div class="tRow"><span class="tl">Fond de caisse de départ</span><b>{{ m(opening) }}</b></div>
      <label class="dFld"><input v-model="floatIncluded" type="checkbox" @change="rememberChoice">Mon comptage inclut le fond de caisse (je compte tout l'argent du tiroir)</label>
      <div v-if="!floatIncluded" class="field" style="margin:8px 0 0"><label for="cl-aside">Fond mis de côté, non compté ci-dessous</label><input id="cl-aside" v-model.number="setAside" type="number" min="0" step="any"></div>
      <p class="fHint" style="margin:6px 0 0">{{ floatIncluded ? 'Comptez la totalité des espèces du tiroir, fond de départ compris.' : 'Comptez seulement la recette : le fond mis de côté est ajouté à votre comptage pour calculer l\'écart.' }}</p>
    </div>
    <DenomGrid v-model="d" :m="m" />
    <div class="tRow" style="margin-top:10px"><span class="tl">{{ floatIncluded ? 'Espèces comptées' : 'Recette comptée' }}</span><span>{{ m(total) }}</span></div>
    <div v-if="!floatIncluded" class="tRow"><span class="tl">+ Fond mis de côté</span><span>{{ m(aside) }}</span></div>
    <div class="tRow grand"><span class="tl">Fond de caisse de clôture</span><span>{{ m(closingCash) }}</span></div>
    <p class="fHint words">{{ cashWords(closingCash) }}</p>
    <div v-if="Object.keys(electronic).length" class="fGrid" style="margin-top:10px">
      <div v-for="(v, k) in electronic" :key="k" class="field"><label>{{ k }} (prérempli avec les paiements)</label><input v-model.number="electronic[k]" type="number" step="any"></div>
    </div>

    <!-- relevés de conservation demandés à la clôture (Paramètres → Relevés à la clôture) -->
    <template v-if="types.length">
      <h4 class="secT"><AppIcon name="alert" :size="14" />Relevés de conservation</h4>
      <p class="fHint" style="margin:0 0 8px">Les relevés marqués * sont obligatoires pour clôturer. Une valeur hors plage prévient le titulaire.</p>
      <div class="rGrid">
        <div v-for="t in types" :key="t.code" class="field" style="margin:0">
          <label :for="'rd-' + t.code">{{ t.label }}{{ t.requiredAtClose ? ' *' : '' }} <span class="unit">{{ rangeText(t) }}</span></label>
          <input :id="'rd-' + t.code" v-model="readings[t.code]" type="number" step="any" inputmode="decimal" :class="{ outIn: isOut(t) }" :aria-invalid="isOut(t) ? 'true' : 'false'">
          <div v-if="isOut(t)" class="fHint" style="color:var(--warn-ink)">Hors plage : le titulaire sera prévenu.</div>
        </div>
      </div>
    </template>

    <template v-if="owner && hasExpected">
      <div class="sumChips" style="margin-top:12px">
        <div class="sumChip">Factures<b>{{ x.summary.billCount }}</b></div>
        <div class="sumChip">Ventes<b>{{ m(x.summary.totalSales) }}</b></div>
        <div class="sumChip">Recette nette espèces<b>{{ m(netTakings) }}</b></div>
        <div class="sumChip">Attendu<b>{{ m(x.summary.expectedCash) }}</b></div>
        <div class="sumChip">Écart<b :style="{ color: diff < 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(diff) }}</b></div>
      </div>
      <div v-if="diff !== 0" class="field"><label for="cl-reason">Justification de l'écart *</label><input id="cl-reason" v-model="reason" type="text" placeholder="Monnaie rendue en trop, erreur de saisie..."></div>
    </template>
    <div class="field"><label>Notes</label><input v-model="notes" type="text"></div>
    <template #footer><button class="btn primary" :disabled="busy" @click="doClose"><AppIcon name="check" :size="15" />Clôturer</button></template>
  </AppModal>
</template>

<script setup>
// Clôture à l'aveugle : le caissier compte sans voir l'attendu ; relevés de conservation obligatoires ;
// justification demandée par le serveur si le comptage ne correspond pas à l'attendu.
import { ref, computed, onMounted } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import DenomGrid from './DenomGrid.vue';
import { useSession } from '../../stores/session.js';
import { usePos } from '../../stores/pos.js';
import { useUi } from '../../stores/ui.js';
import { useOffline } from '../../stores/offline.js';
import { api, java } from '../../api.js';
import { money, num, r2, fmtDate } from '../../utils/format.js';
import { denomTotal, cashWords, closeText, shiftSummaryRows, closeCaption } from '../../utils/cash.js';
import { makeShiftTicketPdf } from '../../utils/pdf.js';

const props = defineProps({ shift: { type: Object, required: true } });
const emit = defineEmits(['close', 'closed', 'bl']);
/** Commandes envoyées en attente de livraison et brouillons de BL (rappel à la clôture). */
const blTodo = ref('');
async function loadBlTodo() {
  if (!props.shift.ShiftUUID) return;
  try {
    const r = await java.get('/purchasing/session/' + props.shift.ShiftUUID + '/deliveries');
    const parts = [];
    if (r.awaited.length) parts.push(r.awaited.length + ' commande' + (r.awaited.length > 1 ? 's' : '') + ' fournisseur attendue' + (r.awaited.length > 1 ? 's' : ''));
    if (r.drafts.length) parts.push(r.drafts.length + ' brouillon' + (r.drafts.length > 1 ? 's' : '') + ' de BL');
    blTodo.value = parts.join(' et ');
  } catch (e) { blTodo.value = ''; }
}
const session = useSession();
const pos = usePos();
const ui = useUi();
const off = useOffline();
const m = (v) => money(v, session.settings);
const owner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
const x = ref(null);
const types = ref([]);
const d = ref({});
const electronic = ref({});
const readings = ref({});
const notes = ref('');
const reason = ref('');
const busy = ref(false);
const done = ref(false);
const total = computed(() => denomTotal(d.value));
// choix gardé sur le poste : chaque pharmacie a son habitude (fond compté avec la recette, ou mis de côté)
const FLOAT_KEY = 'igs.closeFloatIncluded';
const floatIncluded = ref(localStorage.getItem(FLOAT_KEY) !== 'NO');
const setAside = ref(0);
const opening = computed(() => num(x.value && x.value.shift && x.value.shift.OpeningCash));
const aside = computed(() => (floatIncluded.value ? 0 : Math.max(0, num(setAside.value))));
const closingCash = computed(() => r2(total.value + aside.value));
const sm = computed(() => (x.value && x.value.summary) || {});
const netTakings = computed(() => r2(closingCash.value - opening.value - num(sm.value.cashIn) + num(sm.value.cashOut)));
function rememberChoice() { try { localStorage.setItem(FLOAT_KEY, floatIncluded.value ? 'YES' : 'NO'); } catch (e) { /* stockage indisponible */ } }
const hasExpected = computed(() => !!x.value && x.value.summary.expectedCash !== undefined && x.value.summary.expectedCash !== null);
const diff = computed(() => (hasExpected.value ? r2(closingCash.value - num(x.value.summary.expectedCash)) : 0));
const sid = () => encodeURIComponent(props.shift.ShiftID);

const filled = (v) => v !== '' && v !== null && v !== undefined && !Number.isNaN(Number(v));
const bound = (v) => (v === null || v === undefined || v === '' ? null : Number(v));
function rangeText(t) {
  const lo = bound(t.minValue), hi = bound(t.maxValue);
  if (lo !== null && hi !== null) return `(${lo} à ${hi} ${t.unit})`;
  if (lo !== null) return `(au moins ${lo} ${t.unit})`;
  if (hi !== null) return `(au plus ${hi} ${t.unit})`;
  return '(' + t.unit + ')';
}
function isOut(t) {
  const v = readings.value[t.code];
  if (!filled(v)) return false;
  const lo = bound(t.minValue), hi = bound(t.maxValue);
  return (lo !== null && Number(v) < lo) || (hi !== null && Number(v) > hi);
}

onMounted(async () => {
  const r = await ui.run('Préparation de la clôture...', () => Promise.all([
    api.get('/shifts/' + sid() + '/summary'),
    api.get('/shifts/reading-types').catch(() => ({ rows: [] }))
  ]));
  if (!r) { emit('close'); return; }
  x.value = r[0];
  setAside.value = num(r[0].shift && r[0].shift.OpeningCash);
  electronic.value = { ...(r[0].summary.electronic || {}) };
  types.value = r[1].rows || [];
  loadBlTodo();
  loadCtlTodo();
});
// contrôles de stock vérifiés par cette caisse, avec des écarts encore ouverts
const ctlTodo = ref([]);
const ctlGaps = computed(() => ctlTodo.value.reduce((a, c) => a + (c.openGaps || 0), 0));
const ctlNames = computed(() => {
  const names = ctlTodo.value.flatMap((c) => (c.lines || []).filter((l) => Number(l.diff) && !l.resolution).map((l) => l.productName));
  return names.slice(0, 5).join(', ') + (names.length > 5 ? '…' : '');
});
async function loadCtlTodo() {
  if (!props.shift.ShiftUUID) return;
  try { ctlTodo.value = (await java.get('/stock/controls/review/' + props.shift.ShiftUUID)) || []; } catch (e) { ctlTodo.value = []; }
}

async function send(differenceReason) {
  ui.loading(true, 'Clôture...');
  try {
    return await api.post('/shifts/' + sid() + '/close', {
      denominations: d.value, electronic: electronic.value, notes: notes.value, differenceReason: differenceReason || null,
      floatIncluded: floatIncluded.value, floatSetAside: floatIncluded.value ? null : Math.round(aside.value),
      readings: types.value.filter((t) => filled(readings.value[t.code])).map((t) => ({ typeCode: t.code, value: Number(readings.value[t.code]) }))
    });
  } catch (e) {
    // clôture à l'aveugle : le serveur signale un écart sans que le caissier en voie le montant
    if (e && e.code === 'CASH_DIFFERENCE_REASON_REQUIRED' && !differenceReason) return 'reason';
    ui.error(e);
    return null;
  } finally { ui.loading(false); }
}

async function doClose() {
  const missing = types.value.filter((t) => t.requiredAtClose && !filled(readings.value[t.code]));
  if (missing.length) { ui.toast('Relevé obligatoire à saisir : ' + missing.map((t) => t.label).join(', ') + '.', true); return; }
  const ownerGap = owner.value && diff.value !== 0;
  if (ownerGap && !reason.value.trim()) { ui.toast('Justifiez l\'écart de caisse avant de clôturer.', true); return; }
  const keep = String(session.settings.KeepCashInDrawer || '').toUpperCase() === 'YES';
  if (!floatIncluded.value && aside.value <= 0 && !(await ui.confirm('Fond de caisse', 'Vous indiquez avoir mis le fond de côté, mais le montant est à 0. Continuer ?', 'Continuer'))) return;
  const detail = floatIncluded.value ? `Espèces comptées (fond compris) : <b>${m(total.value)}</b>` : `Recette comptée : <b>${m(total.value)}</b> + fond mis de côté : <b>${m(aside.value)}</b><br>Fond de caisse de clôture : <b>${m(closingCash.value)}</b>`;
  if (!(await ui.confirm('Clôturer', `${detail}<br><i>${cashWords(closingCash.value)}</i>.<br>${keep ? 'Les espèces restent dans le tiroir.' : 'Le compté moins le fond d\'ouverture part au coffre.'} La clôture est définitive.`, 'Clôturer'))) return;
  busy.value = true;
  try {
    let r = await send(ownerGap ? reason.value.trim() : null);
    if (r === 'reason') {
      const f = await ui.form({
        title: 'Écart de caisse', icon: 'alert', okLabel: 'Clôturer avec cet écart',
        message: 'Le comptage ne correspond pas aux espèces attendues. Recomptez votre tiroir (bouton Annuler) ; si votre comptage est juste, expliquez l\'écart : le titulaire le vérifiera.',
        fields: [{ key: 'reason', label: 'Justification de l\'écart *', required: true }]
      });
      if (!f || !String(f.reason || '').trim()) return;
      r = await send(String(f.reason).trim());
    }
    if (!r || r === 'reason') return;
    const id = props.shift.ShiftID;
    done.value = true;
    pos.openShift = null;
    // clôture à l'aveugle : seul le titulaire voit l'écart (le serveur le renvoie à tous)
    ui.toast(r.blind || !owner.value ? 'Caisse clôturée : ' + m(r.counted) + ' comptés.' : `Caisse clôturée : écart ${m(r.difference)}.`);
    await notifyClose(id);
    emit('closed', id, props.shift.ShiftUUID);
  } finally { busy.value = false; }
}

/** Prévenir le propriétaire dès la clôture (WhatsApp ou SMS, numéro dans Paramètres). */
async function notifyClose(id) {
  // WhatsApp Business configuré : le serveur a déjà mis le rapport en file pour le titulaire, rien à ouvrir sur le poste
  try {
    if (!off.online) throw new Error('hors ligne');
    const st = await java.get('/whatsapp/status');
    if (st && st.automatic && st.recipients > 0 && !(st.alerts && st.alerts.CASH_SESSION_CLOSED === false)) { ui.toast('Rapport de clôture envoyé automatiquement au titulaire par WhatsApp.'); return; }
  } catch (e) { /* pas de droit ou serveur injoignable : on garde le lien WhatsApp */ }
  const phone = String(session.settings.CloseNotifyPhone || '').replace(/[^\d]/g, '');
  if (!phone) return;
  let r;
  try { r = await api.get('/shifts/' + encodeURIComponent(id) + '/summary'); } catch (e) { return; }
  const ch = await ui.ask({ title: 'Prévenir le propriétaire', icon: 'whatsapp', message: 'Envoyer le ticket de clôture au ' + session.settings.CloseNotifyPhone + ' ? Par WhatsApp, le PDF du ticket est joint au message.',
    buttons: [{ label: 'Plus tard', value: null, cls: 'secondary' }, { label: 'SMS', value: 'sms', cls: 'secondary' }, { label: 'WhatsApp (PDF)', value: 'wa', cls: 'primary' }] });
  if (ch === 'wa') {
    const sum = { ...shiftSummaryRows(r, session.settings), id };
    ui.sendPdf({ title: 'Ticket de clôture ' + id + ' par WhatsApp', make: () => makeShiftTicketPdf(sum, session.settings), phone, caption: closeCaption(sum, session.settings), ref: 'shift-' + id });
  }
  // un SMS ne porte pas de fichier : le résumé y reste en texte
  if (ch === 'sms') window.location.href = 'sms:+' + phone + '?body=' + encodeURIComponent(closeText(r, session.settings));
}
</script>

<style scoped>
.words { margin: 2px 0 6px; font-style: italic; text-align: right; }
.floatBox { border: 1px solid var(--line); border-radius: 12px; padding: 10px 12px; margin-bottom: 12px; background: var(--card2, transparent); }
.blRemind { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; padding: 9px 12px; margin-bottom: 10px; border-radius: 12px; background: var(--warn-bg); color: var(--warn-ink); font-size: 13px; }
.blRemind span { flex: 1; min-width: 220px; }
.secT { display: flex; align-items: center; gap: 6px; margin: 16px 0 4px; font-size: 13.5px; }
.rGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(210px, 1fr)); gap: 10px; }
.unit { font-weight: 500; color: var(--muted); }
.outIn { border-color: var(--warnc, #d08a00) !important; box-shadow: 0 0 0 2px var(--warn-bg) inset; }
</style>
