<template>
  <AppModal :title="'Transmettre par mail · ' + insurer.Name" icon="mail" @close="$emit('close')">
    <p class="fHint" style="margin-top:0">Le PDF part en pièce jointe, au nom de la pharmacie ; l'organisme répond directement à l'adresse de la pharmacie.</p>

    <div class="pmKinds" role="radiogroup" aria-label="Document à transmettre">
      <button v-for="k in kinds" :key="k.v" type="button" :class="{ on: kind === k.v }" role="radio" :aria-checked="kind === k.v" @click="kind = k.v">
        <AppIcon :name="k.icon" :size="18" /><span><b>{{ k.l }}</b><small>{{ k.s }}</small></span>
      </button>
    </div>

    <div class="fGrid">
      <div v-if="kind === 'CLAIM'" class="field full">
        <label>Bordereau *</label>
        <select v-model="claimId">
          <option value="">Choisir...</option>
          <option v-for="c in claimList" :key="c.ClaimUUID" :value="c.ClaimUUID">{{ c.ClaimID }} · {{ fmtDate(c.FromDate) }} au {{ fmtDate(c.ToDate) }} · {{ m(c.Amount) }} ({{ c.Status }})</option>
        </select>
      </div>
      <div v-else-if="kind === 'MONTH'" class="field"><label>Mois</label><input v-model="month" type="month" :max="thisMonth"></div>
      <div v-else class="field"><label>Année</label><select v-model="year"><option v-for="y in years" :key="y" :value="y">{{ y }}</option></select></div>
      <div class="field full">
        <label class="chk"><input v-model="bills" type="checkbox">Joindre les factures des patients (réunies en un seul PDF, 150 au plus)</label>
      </div>
      <div class="field full">
        <label>Destinataire *</label>
        <input v-model.trim="to" type="email" placeholder="facturation@ipm.sn" autocomplete="email">
        <label v-if="canSave && to && to !== insurer.Email" class="chk" style="margin-top:6px"><input v-model="saveEmail" type="checkbox">Enregistrer cette adresse sur la fiche de {{ insurer.Name }}</label>
      </div>
      <div class="field full"><label>Message (facultatif)</label><textarea v-model="message" rows="3" :placeholder="defaultMessage"></textarea></div>
    </div>

    <div v-if="history.length" class="pmHist">
      <div class="pmHistH">Derniers envois</div>
      <div v-for="(h, i) in history" :key="i" class="pmHistRow">
        <span>{{ fmtDate(h.createdAt) }} · {{ h.to }}</span>
        <small>{{ h.files || h.subject }}</small>
        <span class="pill" :class="h.status === 'SENT' ? 'ok' : h.status === 'FAILED' ? 'bad' : 'warn'">{{ ST[h.status] || h.status }}</span>
      </div>
    </div>

    <template #footer>
      <button class="btn secondary" :disabled="!ready" @click="preview"><AppIcon name="eye" :size="15" />Aperçu PDF</button>
      <button class="btn primary" :disabled="!ready || !to" @click="send"><AppIcon name="mail" :size="15" />Transmettre par mail</button>
    </template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted, watch } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import { api, fetchBlob } from '../api.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { money, fmtDate } from '../utils/format.js';

// insurer : ligne Assureurs (InsurerID, Name, Email...) ; claim : bordereau ouvert (ClaimUUID...) ; claims : bordereaux connus
const props = defineProps({ insurer: { type: Object, required: true }, claim: { type: Object, default: null }, claims: { type: Array, default: () => [] }, canSave: { type: Boolean, default: false } });
const emit = defineEmits(['close', 'sent', 'saved']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const ST = { PENDING: 'En file', SENT: 'Envoyé', FAILED: 'Échec' };

const now = new Date();
const thisMonth = now.toISOString().slice(0, 7);
const prev = new Date(now.getFullYear(), now.getMonth() - 1, 1);
const years = Array.from({ length: 6 }, (_, i) => String(now.getFullYear() - i));

const kinds = [
  { v: 'CLAIM', l: 'Bordereau', s: 'facture de l\'organisme', icon: 'bill' },
  { v: 'MONTH', l: 'Récap mensuel', s: 'ventes du mois', icon: 'calendar' },
  { v: 'YEAR', l: 'Récap annuel', s: 'ventes de l\'année', icon: 'chart' }
];
const kind = ref(props.claim ? 'CLAIM' : 'MONTH');
const claimId = ref(props.claim ? props.claim.ClaimUUID : '');
const month = ref(`${prev.getFullYear()}-${String(prev.getMonth() + 1).padStart(2, '0')}`);
const year = ref(String(now.getFullYear()));
const bills = ref(false);
const to = ref(props.insurer.Email || '');
const saveEmail = ref(!props.insurer.Email);
const message = ref('');
const history = ref([]);

const claimList = computed(() => {
  const list = props.claims.filter((c) => c.InsurerID === props.insurer.InsurerID && c.Status !== 'Annulé');
  if (props.claim && !list.some((c) => c.ClaimUUID === props.claim.ClaimUUID)) list.unshift(props.claim);
  return list;
});
const period = computed(() => (kind.value === 'MONTH' ? month.value : kind.value === 'YEAR' ? year.value : ''));
const ready = computed(() => (kind.value === 'CLAIM' ? !!claimId.value : /^\d{4}(-\d{2})?$/.test(period.value)));
const periodText = computed(() => {
  if (kind.value === 'YEAR') return 'de l\'année ' + year.value;
  const [y, mo] = month.value.split('-');
  return 'du mois de ' + new Date(Number(y), Number(mo) - 1, 1).toLocaleDateString('fr-FR', { month: 'long', year: 'numeric' });
});
const defaultMessage = computed(() => (kind.value === 'CLAIM' ? 'Veuillez trouver ci-joint notre bordereau de facturation.'
  : 'Veuillez trouver ci-joint le récapitulatif ' + periodText.value + ' des ventes à votre charge.'));

async function preview() {
  const path = kind.value === 'CLAIM' ? '/finance/payer-invoices/' + claimId.value + '/pdf'
    : '/third-party-payers/' + props.insurer.InsurerID + '/statement.pdf?period=' + period.value;
  const blob = await ui.run('Préparation du PDF...', () => fetchBlob(path));
  if (!blob) return;
  const url = URL.createObjectURL(blob);
  const w = window.open(url, '_blank');
  if (!w) ui.toast('Fenêtre bloquée par le navigateur : autorisez les fenêtres pour ce site.', true);
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}

async function send() {
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(to.value)) { ui.toast('Adresse e-mail invalide.', true); return; }
  const body = { to: to.value, kind: kind.value, claimId: kind.value === 'CLAIM' ? claimId.value : null, period: period.value || null, includeBills: bills.value, message: message.value.trim() || null };
  const r = await ui.run('Envoi...', () => api.post('/insurance/payers/' + encodeURIComponent(props.insurer.InsurerID) + '/email', body));
  if (!r) return;
  if (props.canSave && saveEmail.value && to.value !== props.insurer.Email) {
    const ok = await ui.run('Enregistrement de l\'adresse...', async () => { await api.post('/modules/insurers', { ...props.insurer, Email: to.value }); return true; });
    if (ok) emit('saved', to.value);
  }
  ui.toast((r.attachments || []).length + ' pièce(s) jointe(s) transmise(s) à ' + r.to + ' (départ dans la minute).');
  emit('sent', r);
  emit('close');
}

async function loadHistory() {
  const target = kind.value === 'CLAIM' && claimId.value ? { t: 'PayerInvoice', id: claimId.value } : { t: 'ThirdPartyPayer', id: props.insurer.InsurerID };
  try { history.value = (await api.get('/insurance/mail-history?refType=' + target.t + '&refId=' + encodeURIComponent(target.id))).rows || []; } catch (e) { history.value = []; }
}
watch([kind, claimId], loadHistory);
onMounted(loadHistory);
</script>

<style scoped>
.pmKinds { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin-bottom: 12px; }
.pmKinds button { display: flex; align-items: center; gap: 8px; padding: 9px 10px; border-radius: 12px; border: 1.5px solid var(--line2); background: var(--card); color: var(--muted); text-align: left; min-height: 50px; }
.pmKinds button span { display: flex; flex-direction: column; line-height: 1.2; min-width: 0; }
.pmKinds button b { color: var(--ink); font-size: 13.5px; }
.pmKinds button small { font-size: 11px; }
.pmKinds button.on { border-color: var(--brand); background: var(--soft); color: var(--price); box-shadow: inset 0 -3px 0 var(--brand); }
@media (max-width: 560px) { .pmKinds { grid-template-columns: 1fr; } }
.pmHist { margin-top: 12px; border-top: 1px solid var(--line2); padding-top: 8px; }
.pmHistH { font-size: 12px; font-weight: 700; color: var(--muted); text-transform: uppercase; letter-spacing: .4px; margin-bottom: 4px; }
.pmHistRow { display: grid; grid-template-columns: auto 1fr auto; gap: 8px; align-items: center; font-size: 12.5px; padding: 4px 0; }
.pmHistRow small { color: var(--muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
