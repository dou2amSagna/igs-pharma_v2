<template>
  <AppModal title="Encaissement" icon="wallet" sticky @close="$emit('close')">
    <template v-if="pos.insurerId">
      <div class="card" style="margin-bottom:12px;border-color:var(--infoc)"><div class="cardBody">
        <div style="font-weight:700;margin-bottom:8px;display:flex;gap:7px;align-items:center"><AppIcon name="shield" :size="16" />Tiers payant : {{ pos.insurer ? pos.insurer.Name : '' }} ({{ pos.coverageRate }} %)</div>
        <div class="tRow"><span class="tl">Total de la facture</span><b>{{ m(t.total) }}</b></div>
        <div class="tRow"><span class="tl">Part assureur (créance)</span><b style="color:var(--infoc)">{{ m(serverDue !== null ? Math.max(0, t.total - serverDue) : t.insurerShare) }}</b></div>
        <div class="fGrid" style="margin-top:8px">
          <div class="field"><label>Matricule / n° d'adhérent *</label><input v-model="pos.memberNo" type="text"></div>
          <div class="field"><label>N° bon de prise en charge{{ pos.insurer && pos.insurer.RequireRef === 'YES' ? ' *' : '' }}</label><input v-model="pos.coverageRef" type="text"></div>
        </div>
      </div></div>
    </template>
    <div class="tRow grand" style="margin-bottom:14px"><span class="tl">{{ pos.insurerId ? 'Part patient à payer' : 'Montant dû' }}</span><span>{{ m(due) }}</span></div>

    <!-- Contrôle d'ordonnance : enregistré sur la facture -->
    <div v-if="needRx" class="card" style="margin-bottom:14px;border-color:var(--warnc)">
      <div class="cardBody">
        <div style="font-weight:700;margin-bottom:8px;display:flex;gap:7px;align-items:center"><AppIcon name="rx" :size="16" />Médicaments sur ordonnance : {{ rxNames }}</div>
        <label class="switch"><input v-model="rx.verified" type="checkbox"><span class="tr"></span>J'ai vu et vérifié une ordonnance valide</label>
        <div class="fGrid" style="margin-top:10px">
          <div class="field"><label>N° / référence d'ordonnance</label><input v-model="rx.ref" type="text" placeholder="optionnel"></div>
          <div v-if="!listed.length" class="field"><label>Prescripteur</label><input v-model="pos.prescriberName" type="text" placeholder="Dr ..."></div>
        </div>
      </div>
    </div>

    <!-- Ordonnancier : médicaments sur liste I, II ou stupéfiant -->
    <div v-if="listed.length" class="card" style="margin-bottom:14px;border-color:var(--danger)">
      <div class="cardBody">
        <div style="font-weight:700;margin-bottom:6px;display:flex;gap:7px;align-items:center"><AppIcon name="list" :size="16" />Ordonnancier : {{ listed.map((c) => c.name + ' (liste ' + c.drugList + ')').join(', ') }}</div>
        <p class="fHint" style="margin:0 0 8px">La délivrance est inscrite au registre numéroté, non modifiable.</p>
        <p v-if="noPrescriber && !narcotic" class="rxAlert" role="status"><AppIcon name="alert" :size="14" />Sans prescripteur : la vente n'est pas bloquée, mais le titulaire est prévenu (notification et WhatsApp).</p>
        <p v-if="narcotic" class="fHint" style="margin:0 0 8px;color:var(--danger)">Stupéfiant : prescripteur et patient obligatoires (réglementation).</p>
        <div class="fGrid">
          <div class="field"><label>Prescripteur{{ narcotic ? ' *' : '' }}</label>
            <select v-model="pos.prescriberId"><option value="">Autre (saisir le nom)</option><option v-for="d in pos.prescribers" :key="d.PrescriberID" :value="d.PrescriberID">{{ d.Name }}{{ d.Specialty ? ' · ' + d.Specialty : '' }}</option></select></div>
          <div v-if="!pos.prescriberId" class="field"><label>Nom du prescripteur{{ narcotic ? ' *' : '' }}</label><input v-model="pos.prescriberName" type="text" placeholder="Dr ..."></div>
          <div class="field"><label>Patient{{ narcotic ? ' *' : '' }}</label><input v-model="pos.patientName" type="text" :placeholder="pos.customerName !== 'Client de passage' ? pos.customerName : 'Nom du patient'"></div>
          <div class="field"><label>Adresse du patient</label><input v-model="pos.patientAddress" type="text"></div>
          <div class="field"><label>Date de l'ordonnance *</label><input v-model="pos.rxDate" type="date"></div>
        </div>
      </div>
    </div>

    <!-- Avoir du client (acompte d'une commande, avoir gardé) et crédit -->
    <div v-if="acc && (acc.balances.avoir > 0 || acc.creditAllowed || acc.balances.debt > 0 || creditChosen)" class="hint" style="margin-bottom:10px">
      <span v-if="acc.balances.avoir > 0">Avoir du client : <b>{{ m(acc.balances.avoir) }}</b> (déjà proposé ci-dessous ; rien n'entre en caisse pour cette part). </span>
      <span v-if="acc.creditAllowed">Crédit possible : <b>{{ m(creditLeft) }}</b> (crédit accordé {{ m(acc.customer.CreditLimit) }}, dette {{ m(acc.balances.debt) }}).</span>
      <span v-else-if="acc.balances.debt > 0">Dette en cours : <b>{{ m(acc.balances.debt) }}</b>. </span>
      <span v-if="creditChosen && creditOver" style="color:var(--warn-ink)"> {{ acc.creditAllowed ? 'Au-delà du crédit accordé' : 'Aucun crédit accordé à ce client' }} : un responsable valide la vente à crédit avec son PIN.</span>
    </div>
    <div v-else-if="creditChosen && !pos.customerId" class="hint" style="margin-bottom:10px;color:var(--warn-ink)">Vente à crédit : choisissez d'abord le client enregistré dans le panier (la dette est mise sur son compte).</div>

    <!-- modes de paiement avec leur icône : un appui choisit le mode de la ligne en cours -->
    <div class="modeTiles">
      <button v-for="md in modes" :key="md" type="button" class="modeTile" :class="{ on: lines[cur] && lines[cur].mode === md }" @click="lines[cur].mode = md">
        <PayModeIcon :mode="md" :size="30" /><span>{{ md }}</span>
      </button>
    </div>
    <div v-for="(p, i) in lines" :key="i" class="fGrid" :class="{ curLine: cur === i && lines.length > 1 }" style="grid-template-columns:1.1fr 1fr 1fr auto;align-items:end;margin-bottom:9px" @click="cur = i">
      <div class="field" style="margin:0"><label v-if="i === 0">Mode</label>
        <div class="modeSel"><PayModeIcon :mode="p.mode" :size="26" /><select v-model="p.mode"><option v-for="md in modes" :key="md" :value="md">{{ md }}</option></select></div></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Montant</label><input v-model.number="p.amount" type="number" min="0" step="any" @focus="$event.target.select()" @input="balance(i)"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Référence</label><input v-model="p.reference" type="text" placeholder="N° transaction"></div>
      <button class="rowBtn del" :disabled="lines.length === 1" :style="lines.length === 1 ? 'opacity:.3' : ''" @click.stop="lines.splice(i, 1); cur = 0"><AppIcon name="trash" :size="14" /></button>
    </div>
    <div class="rowFlex">
      <button class="btn secondary sm" @click="addLine"><AppIcon name="split" :size="14" />Fractionner (espèces + Wave / OM)</button>
      <span v-if="split" class="fHint" style="margin:0">Paiement combiné : saisissez le montant en espèces, le reste passe sur l'autre mode. Pas de monnaie à rendre.</span>
    </div>

    <div style="margin-top:14px;border-top:1px dashed var(--line2);padding-top:12px">
      <div class="tRow"><span class="tl">Total payé</span><b>{{ m(paid) }}</b></div>
      <div class="tRow"><span class="tl">{{ paid + 0.0001 < due ? 'Reste à payer' : split || !changeOk ? (paid > due + 0.0001 ? 'Trop perçu (non autorisé)' : 'Équilibré') : 'Monnaie à rendre' }}</span>
        <b :style="{ color: paid + 0.0001 < due || ((split || !changeOk) && paid > due + 0.0001) ? 'var(--danger)' : 'var(--price)' }">{{ m(Math.abs(r2(paid - due))) }}</b></div>
      <div class="field"><label>Note sur la facture (optionnel)</label><input v-model="pos.notes" type="text"></div>
    </div>
    <template #footer>
      <button class="btn secondary" @click="$emit('close')">Annuler</button>
      <button class="btn secondary" :disabled="busy" title="Mettre la vente en attente" @click="$emit('hold')"><AppIcon name="pause" :size="15" />En attente</button>
      <button v-if="off.online" class="btn ghost" :disabled="busy" title="Facture proforma : aucun stock ne bouge" @click="$emit('quote')"><AppIcon name="bill" :size="15" />Proforma</button>
      <button class="btn primary" :disabled="busy" title="Valider (touche Ctrl)" @click="confirm"><AppIcon name="check" :size="16" />Valider (Ctrl)</button>
    </template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, computed, nextTick, onMounted, watch } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import PayModeIcon from '../PayModeIcon.vue';
import { usePos } from '../../stores/pos.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { useOffline } from '../../stores/offline.js';
import { api } from '../../api.js';
import { askApproval, approvalNeeded } from '../../utils/approval.js';
import { money, num, r2, yes, CASH_MODE } from '../../utils/format.js';
import { openDrawerForCash } from '../../utils/drawer.js';

/** Texte inséré dans un message HTML (nom d'article). */
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

const AVOIR = 'Avoir client';
const CREDIT = 'Crédit client';
const emit = defineEmits(['close', 'paid', 'open-shift', 'hold', 'quote']);
const pos = usePos();
const session = useSession();
const ui = useUi();
const off = useOffline();
const s = computed(() => session.settings);
const m = (v) => money(v, s.value);
const t = computed(() => pos.totals);
const busy = ref(false);
const acc = ref(null);

const modes = computed(() => {
  let list = session.listOpts('Payment Mode', [CASH_MODE, 'Wave', 'Orange Money', 'Carte bancaire', 'Autre']);
  if (s.value.CardPaymentEnabled === 'NO') list = list.filter((x) => x !== 'Carte bancaire');
  if (acc.value && acc.value.balances.avoir > 0) list = [...list, AVOIR];
  // vente à crédit (client enregistré) : toujours proposée en ligne, sauf si le crédit client est désactivé dans les Paramètres
  if (off.online && s.value.CustomerCreditEnabled !== 'NO') list = [...list, CREDIT];
  return list;
});
const creditLeft = computed(() => (acc.value ? Math.max(0, r2(num(acc.value.customer.CreditLimit) - acc.value.balances.debt)) : 0));
const creditAmount = computed(() => lines.value.filter((l) => l.mode === CREDIT).reduce((a, l) => a + num(l.amount), 0));
const creditChosen = computed(() => creditAmount.value > 0);
// hors du crédit accordé : le serveur demande la validation d'un responsable (PIN) si le vendeur n'a pas le droit
const creditOver = computed(() => !!acc.value && (!acc.value.creditAllowed || creditAmount.value > creditLeft.value + 0.001));
// part patient : ce qu'il reste à payer après la part de l'assureur (montant du serveur s'il a corrigé celui de l'écran)
const serverDue = ref(null);
const due = computed(() => (serverDue.value !== null ? serverDue.value : t.value.patientShare));
// panier ou taux changé : la correction du serveur ne vaut plus
watch(() => [t.value.patientShare, pos.coverageRate, pos.insurerId], () => { serverDue.value = null; });
// le montant saisi dans le panier (« Montant encaissé ») est repris ici
const recv = Number(pos.received);
// commande de la boutique en ligne : le mode choisi par le client (Wave, Orange Money) est proposé
const lines = ref([{ mode: pos.shopPay && pos.shopPay !== CASH_MODE ? pos.shopPay : CASH_MODE, amount: pos.received !== '' && recv >= due.value && !(pos.shopPay && pos.shopPay !== CASH_MODE) ? recv : due.value, reference: '' }]);
const cashLine = computed(() => lines.value.find((l) => l.mode === CASH_MODE) || lines.value[0]);
const cur = ref(0);
const paid = computed(() => r2(lines.value.reduce((a, p) => a + num(p.amount), 0)));
const split = computed(() => lines.value.length > 1);
// monnaie rendue seulement en espèces, et jamais en paiement combiné
const changeOk = computed(() => !split.value && lines.value[0] && lines.value[0].mode === CASH_MODE);
/** Ligne qui reçoit le reste : la dernière autre ligne, de préférence hors espèces (Wave, OM...). */
function balanceLine(i) {
  const others = lines.value.map((l, k) => k).filter((k) => k !== i);
  return others.reverse().find((k) => lines.value[k].mode !== CASH_MODE) ?? others[0];
}
/** Paiement combiné : le montant saisi est plafonné au dû, le reste passe automatiquement sur l'autre mode. */
function balance(i) {
  if (!split.value) return;
  const k = balanceLine(i);
  if (k === undefined) return;
  const fixed = lines.value.reduce((a, l, j) => (j === k || j === i ? a : a + num(l.amount)), 0);
  const max = Math.max(0, r2(due.value - fixed));
  if (num(lines.value[i].amount) > max) lines.value[i].amount = max;
  lines.value[k].amount = Math.max(0, r2(due.value - fixed - num(lines.value[i].amount)));
}
// un seul mode hors espèces (Wave, OM, carte...) : le montant est le dû exact
watch(() => lines.value.map((l) => l.mode).join('|'), () => {
  if (lines.value.length === 1 && lines.value[0].mode !== CASH_MODE) lines.value[0].amount = due.value;
});
const addLine = () => {
  // première séparation : espèces d'abord, l'autre mode reçoit le reste dès que le montant en espèces est saisi
  if (lines.value.length === 1 && num(lines.value[0].amount) > due.value) lines.value[0].amount = due.value;
  const rest = Math.max(0, r2(due.value - paid.value));
  const nextMode = ['Wave', 'Orange Money'].find((x) => modes.value.includes(x) && !lines.value.some((l) => l.mode === x))
    || modes.value.find((x) => !lines.value.some((l) => l.mode === x)) || modes.value[0];
  lines.value.push({ mode: nextMode, amount: rest, reference: '' });
  cur.value = 0;
};

const rxItems = computed(() => pos.cart.filter((c) => yes(c.prescriptionRequired)));
const needRx = computed(() => rxItems.value.length > 0 && yes(s.value.RxVerificationEnabled));
const rxNames = computed(() => rxItems.value.map((c) => c.name).join(', '));
const listed = computed(() => pos.listedLines);
// stupéfiants : prescripteur et patient restent obligatoires ; listes I et II : vente possible, titulaire prévenu
const narcotic = computed(() => listed.value.some((c) => c.drugList === 'Stupéfiant'));
const noPrescriber = computed(() => !pos.prescriberId && !String(pos.prescriberName || '').trim());
const rx = reactive({ verified: false, ref: '' });

onMounted(async () => {
  if (listed.value.length && !pos.rxDate) pos.rxDate = new Date().toISOString().slice(0, 10);
  // patient enregistré : son avoir (acompte, avoir gardé) est proposé déjà rempli ; seul le reste se paie
  // (pendant une coupure : solde de la copie du poste, revérifié par le serveur au retour du réseau)
  if (!pos.customerId) return;
  try {
    acc.value = await api.get('/customers/' + encodeURIComponent(pos.customerId) + '/account');
    const av = Math.min(acc.value.balances.avoir, due.value);
    if (av > 0) {
      lines.value = [{ mode: AVOIR, amount: av, reference: pos.custOrderId || '' }];
      if (due.value - av > 0) lines.value.push({ mode: CASH_MODE, amount: r2(due.value - av), reference: '' });
    }
  } catch (e) { acc.value = null; }
});

async function confirm() {
  if (paid.value + 0.0001 < due.value) { ui.toast(pos.insurerId ? 'Le montant payé est inférieur à la part patient.' : 'Le montant payé est inférieur au total dû.', true); return; }
  if (!changeOk.value && paid.value > due.value + 0.0001) { ui.toast(split.value ? 'Paiement combiné : le total doit être égal au montant dû (pas de monnaie à rendre).' : 'Monnaie rendue seulement en espèces : le montant doit être égal au montant dû.', true); return; }
  if (pos.insurerId && !String(pos.memberNo || '').trim()) { ui.toast('Saisissez le matricule / n° d\'adhérent du patient.', true); return; }
  if (pos.insurer && pos.insurer.RequireRef === 'YES' && !String(pos.coverageRef || '').trim()) { ui.toast(pos.insurer.Name + ' exige le numéro de bon de prise en charge.', true); return; }
  if (needRx.value && !rx.verified) { ui.toast('Confirmez la vérification de l\'ordonnance.', true); return; }
  if (listed.value.length) {
    if (narcotic.value && noPrescriber.value) { ui.toast('Stupéfiant : choisissez ou saisissez le prescripteur.', true); return; }
    if (narcotic.value && !String(pos.patientName || '').trim() && pos.customerName === 'Client de passage') { ui.toast('Stupéfiant : nom du patient obligatoire.', true); return; }
    if (!pos.rxDate) { ui.toast('Ordonnancier : date de l\'ordonnance obligatoire.', true); return; }
  }
  const av = lines.value.filter((l) => l.mode === AVOIR).reduce((a, l) => a + num(l.amount), 0);
  if (acc.value && av > acc.value.balances.avoir + 0.001) { ui.toast('Avoir du client insuffisant : ' + m(acc.value.balances.avoir) + '.', true); return; }
  // vente à crédit : client enregistré obligatoire ; au-delà du crédit accordé, le serveur demande le PIN d'un responsable
  if (creditAmount.value > 0 && !pos.customerId) { ui.toast('Vente à crédit : choisissez d\'abord le client enregistré dans le panier.', true); return; }
  // vente sans caisse ouverte (en ligne comme pendant une coupure) : la vente serait refusée, on propose d'ouvrir la caisse
  if (!pos.openShift) {
    if (!session.canWrite('shifts')) { ui.toast('Aucune caisse ouverte dans la pharmacie : demandez à un caissier ou au titulaire de l\'ouvrir. Le panier est conservé.', true); return; }
    const go = await ui.ask({ title: 'Aucune caisse ouverte', icon: 'alert', message: 'Ouvrez la caisse de la pharmacie (fond de caisse compté) pour enregistrer des ventes : toute l\'équipe y vendra. Le panier est conservé.',
      buttons: [{ label: 'Plus tard', value: null, cls: 'secondary' }, { label: 'Ouvrir la caisse', value: 'open', cls: 'primary' }] });
    // ouverture sur place : la page de vente rouvre l'encaissement une fois la caisse ouverte
    if (go === 'open') emit('open-shift');
    return;
  }
  busy.value = true;
  const body = () => pos.payload({
    payments: lines.value.filter((l) => Number(l.amount) > 0), sourceOrderId: pos.sourceOrderId,
    rxVerified: needRx.value ? rx.verified : listed.value.length > 0, prescriptionRef: rx.ref,
    // montant montré au caissier : un autre montant calculé par le serveur n'est jamais encaissé sans le dire
    expectedDue: due.value
  });
  let r;
  // remise au-delà du plafond (ou action réservée) : le serveur demande la validation d'un responsable (PIN), puis la vente repart
  // stock du logiciel dépassé (autre poste, livraison pas encore saisie) : « Vendre quand même » puis la vente repart
  for (let attempt = 0; attempt < 8 && !r; attempt++) {
    ui.loading(true, 'Enregistrement de la facture...');
    try {
      r = await api.post('/sales', body());
    } catch (e) {
      ui.loading(false);
      // part patient corrigée par le serveur (tiers payant) : montant repris dans l'encaissement, le caissier revalide
      if (e.code === 'PATIENT_SHARE_CHANGED' && e.details) {
        serverDue.value = e.details.due;
        if (lines.value.length === 1) lines.value[0].amount = e.details.due;
        else balance(0);
        ui.toast(e.message, true);
        break;
      }
      // prix changé depuis l'ajout au panier : prix et montant du serveur repris, le caissier prévient le client et revalide
      if (e.code === 'SALE_DUE_CHANGED' && e.details) {
        const before = due.value;
        const changed = pos.applyServerPrices(e.details.lines);
        await nextTick(); // le panier corrigé remet serverDue à null : le montant du serveur est posé après
        serverDue.value = e.details.due;
        if (split.value) balance(0);
        // espèces : le montant remis par le client est gardé s'il suffit encore
        else if (!changeOk.value || num(lines.value[0].amount) < due.value) lines.value[0].amount = due.value;
        pos.load(true).catch(() => {}); // catalogue de la caisse périmé : relu pour les ventes suivantes
        await ui.ask({ title: 'Montant à payer mis à jour', icon: 'alert',
          message: `Montant à payer : <b>${m(due.value)}</b> au lieu de ${m(before)}.`
            + (changed.length ? '<br><br>Prix changé depuis l\'ajout au panier :<br>' + changed.map((x) => `${esc(x.name)} : ${m(x.from)} → <b>${m(x.to)}</b>`).join('<br>') : '')
            + '<br><br>Vérifiez le paiement puis validez à nouveau.',
          buttons: [{ label: 'Compris', value: 'ok', cls: 'primary' }] });
        break;
      }
      const short = ['STOCK_INSUFFICIENT', 'BATCH_EXPIRED'].includes(e.code) && e.details && e.details.productId;
      if (short) {
        const name = e.details.productName || 'cet article';
        const go = await ui.ask({ title: 'Stock soldé à 0', icon: 'alert',
          message: `Le stock du logiciel ne suffit pas pour <b>${esc(name)}</b>${e.code === 'BATCH_EXPIRED' ? ' (seuls des lots périmés restent en stock)' : ''}. Une livraison n'a peut-être pas encore été saisie.<br><br>« Vendre quand même » : la vente est enregistrée, sans code PIN, le stock de l'article passe en <b>négatif</b> (régularisé à la saisie du BL) et le titulaire est prévenu. Il la retrouve dans Gestion des stocks › Ventes hors stock.`,
          buttons: [{ label: 'Annuler', value: null, cls: 'secondary' }, { label: 'Vendre quand même', value: 'sell', cls: 'primary' }] });
        if (go !== 'sell') break;
        pos.markOutOfStock(e.details.productId);
        continue;
      }
      const perm = approvalNeeded(e);
      if (!perm) { ui.error(e); break; }
      const why = e.code === 'APPROVAL_INVALID' ? 'La validation précédente a expiré : à refaire.'
        : perm === 'credit:manage' ? (acc.value && acc.value.creditAllowed ? 'Vente à crédit au-delà du crédit accordé à ce client.' : 'Vente à crédit à un client sans crédit accordé.') : '';
      const a = await askApproval(perm, why);
      if (!a) break;
      pos.setApproval(perm, a.token, a.by);
    } finally {
      ui.loading(false);
    }
  }
  busy.value = false;
  if (r) {
    if (lines.value.some((l) => l.mode === CASH_MODE && num(l.amount) > 0)) openDrawerForCash();
    emit('paid', r);
  }
}
// raccourci de la caisse : Ctrl seul valide l'encaissement ouvert
defineExpose({ confirm, busy });
</script>

<style scoped>
.modeTiles { display: grid; grid-template-columns: repeat(auto-fill, minmax(92px, 1fr)); gap: 7px; margin-bottom: 12px; }
.modeTile { display: grid; justify-items: center; gap: 5px; padding: 9px 6px; border: 1.5px solid var(--line2); border-radius: 12px; background: var(--card); color: var(--ink); font-size: 11.5px; font-weight: 700; text-align: center; line-height: 1.2; }
.modeTile.on { border-color: var(--brand); box-shadow: 0 0 0 2px var(--brand) inset; background: var(--softer); }
.modeSel { display: flex; gap: 7px; align-items: center; }
.modeSel select { flex: 1; min-width: 0; }
.curLine { background: var(--softer); border-radius: 10px; padding: 4px; }
.rxAlert { display: flex; gap: 6px; align-items: center; margin: 0 0 8px; padding: 6px 9px; border-radius: 9px; background: var(--warn-bg); color: var(--warn-ink); font-size: 12px; font-weight: 700; }
</style>
