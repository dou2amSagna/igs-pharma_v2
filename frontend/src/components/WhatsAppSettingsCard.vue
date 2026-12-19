<template>
  <div class="card waCard"><div class="cardHead"><h3><AppIcon name="whatsapp" :size="16" /> WhatsApp Business : envois automatiques</h3>
    <span v-if="w" class="pill" :class="w.configured ? 'ok' : 'warn'">{{ w.configured ? (w.source === 'platform' ? 'Actif (compte IGS Pharma)' : 'Actif (compte de la pharmacie)') : 'Non configuré' }}</span></div>
    <div class="cardBody">
      <div v-if="!w" class="skel" style="height:120px"></div>
      <template v-else>
        <p class="fHint" style="margin-top:0">Le serveur envoie lui-même les messages, sans ouvrir WhatsApp sur le poste : alertes au titulaire, messages RH à l'équipe,
          reçus et commandes aux clients enregistrés dont le numéro WhatsApp (sinon le mobile) est renseigné, PDF des factures.
          Par défaut, le compte WhatsApp Business général d'IGS Pharma est utilisé ; vous pouvez le remplacer par le compte Meta de la pharmacie (plus bas).
          Sans aucun compte, les écrans gardent le bouton « WhatsApp » qui prépare le message dans l'application.</p>
        <p v-if="w.source === 'platform' && w.platformLabel" class="fHint">Compte utilisé : <b>{{ w.platformLabel }}</b>.</p>

        <Toggle :model-value="w.enabled ? 'YES' : 'NO'" label="Envois automatiques activés" @update:model-value="(v) => (w.enabled = v === 'YES')" />

        <b class="secT">Destinataires des alertes</b>
        <div class="fHint">Tous les titulaires actifs (numéro WhatsApp, sinon téléphone de leur fiche utilisateur), plus les numéros ci-dessous.
          <b v-if="recipients !== null" :style="{ color: recipients ? '' : 'var(--danger)' }">{{ recipients ? recipients + ' numéro(s) prévenu(s) actuellement.' : 'Aucun numéro à prévenir : renseignez le WhatsApp du titulaire (Utilisateurs) ou ajoutez un numéro.' }}</b></div>
        <div class="field"><label>Numéros supplémentaires (séparés par des virgules)</label><input v-model="w.extraNumbers" type="text" placeholder="221770000000, 221780000000">
          <div v-if="suggest" class="fHint">Le numéro « propriétaire » des réglages de caisse ({{ suggest }}) n'y figure pas. <a href="#" @click.prevent="addSuggest">L'ajouter</a></div></div>

        <template v-for="g in GROUPS" :key="g.k">
          <b class="secT">{{ g.title }}</b>
          <div class="fHint">{{ g.help }}</div>
          <div class="tScroll"><table class="dt alTable">
            <thead><tr><th>Message</th><th style="width:170px;text-align:center">Envoyer sur WhatsApp</th></tr></thead>
            <tbody><tr v-for="k in keysOf(g.k)" :key="k">
              <td><b>{{ w.alertLabels[k] }}</b><small v-if="ALERT_HELP[k]">{{ ALERT_HELP[k] }}</small></td>
              <td style="text-align:center"><label class="switch" style="margin:0;justify-content:center"><input v-model="w.alerts[k]" type="checkbox" :aria-label="'Envoyer : ' + w.alertLabels[k]"><span class="tr"></span></label></td>
            </tr></tbody>
          </table></div>
        </template>

        <details :open="!w.configured || w.source !== 'platform'">
          <summary><b>Compte Meta WhatsApp Business de la pharmacie</b> <small style="color:var(--muted)">(facultatif : sans lui, le compte général d'IGS Pharma est utilisé)</small></summary>
          <div class="fGrid" style="margin-top:8px">
            <div class="field"><label>Identifiant du numéro (Phone number ID)</label><input v-model="w.phoneNumberId" type="text" inputmode="numeric" placeholder="ex. 1234567890123"></div>
            <div class="field"><label>Version de l'API</label><input v-model="w.apiVersion" type="text" placeholder="v21.0"></div>
            <div class="field" style="grid-column:1/-1"><label>Jeton d'accès permanent {{ w.tokenSet ? '(enregistré ' + w.tokenHint + ')' : '' }}</label>
              <input v-model="token" type="password" autocomplete="new-password" :placeholder="w.tokenSet ? 'laisser vide pour garder le jeton actuel' : 'jeton d\'un utilisateur système Meta'">
              <label v-if="w.tokenSet" class="chk"><input v-model="clearToken" type="checkbox"> Retirer le jeton enregistré</label></div>
            <div class="field"><label>Modèle approuvé pour les alertes</label><input v-model="w.alertTemplate" type="text" placeholder="ex. alerte_pharmacie"></div>
            <div class="field"><label>Modèle approuvé pour les documents</label><input v-model="w.documentTemplate" type="text" placeholder="ex. document_pharmacie"></div>
            <div class="field"><label>Langue des modèles</label><input v-model="w.templateLang" type="text" placeholder="fr"></div>
          </div>
          <div class="fHint">Meta n'accepte un message libre que si le destinataire a écrit au numéro dans les 24 dernières heures ; au-delà, il faut un modèle approuvé (un seul paramètre de texte {{ '{' + '{1}' + '}' }}). Le jeton est chiffré sur le serveur et n'est jamais réaffiché.</div>
        </details>

        <div class="waBtns">
          <button class="btn primary" type="button" :disabled="busy" @click="save"><AppIcon name="check" :size="15" />Enregistrer WhatsApp</button>
          <input v-model="testTo" type="tel" placeholder="Numéro pour l'essai" style="width:170px">
          <button class="btn secondary" type="button" :disabled="busy" @click="test"><AppIcon name="whatsapp" :size="15" />Tester</button>
          <button class="btn ghost" type="button" @click="loadOutbox"><AppIcon name="list" :size="15" />Journal des envois</button>
        </div>
        <div v-if="w.lastTest" class="fHint">Dernier essai : {{ w.lastTest.ok ? 'réussi' : 'échec' }}{{ w.lastTest.detail ? ' · ' + w.lastTest.detail : '' }}{{ w.lastTest.at ? ' · ' + at(w.lastTest.at) : '' }}</div>

        <div v-if="outbox" style="margin-top:12px">
          <DataTable :rows="outbox" :columns="oCols" row-key="id" :per="10" empty-icon="whatsapp" empty-text="Aucun message envoyé pour l'instant.">
            <template #cell-statusLabel="{ row }"><span class="pill" :class="{ ok: row.status === 'SENT', bad: row.status === 'FAILED', warn: row.status === 'PENDING' }" :title="row.lastError || ''">{{ row.statusLabel }}</span></template>
            <template #actions="{ row }"><button v-if="row.status === 'FAILED'" class="rowBtn" title="Renvoyer" @click="retry(row)"><AppIcon name="refresh" :size="14" /></button></template>
          </DataTable>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, h } from 'vue';
import AppIcon from './AppIcon.vue';
import DataTable from './DataTable.vue';
import { java } from '../api.js';
import { useUi } from '../stores/ui.js';
import { useSession } from '../stores/session.js';

const ui = useUi();
const session = useSession();
const w = ref(null);
const token = ref('');
const clearToken = ref(false);
const testTo = ref('');
const busy = ref(false);
const outbox = ref(null);
const recipients = ref(null);
const at = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: '2-digit', hour: '2-digit', minute: '2-digit' }) : '');
const ST = { PENDING: 'En attente', SENT: 'Envoyé', FAILED: 'Échec', SKIPPED: 'Ignoré' };
const oCols = [
  { key: 'createdAt', label: 'Date', format: (v) => at(v) }, { key: 'alertLabel', label: 'Alerte' }, { key: 'dest', label: 'Destinataire' },
  { key: 'body', label: 'Message', format: (v) => String(v || '').slice(0, 90) }, { key: 'via', label: 'Envoi' }, { key: 'statusLabel', label: 'État' }
];
// précisions affichées sous chaque type d'alerte (libellés fournis par le serveur)
const ALERT_HELP = {
  CASH_SESSION_OPENED: 'Une caisse est ouverte, avec le fond de caisse.',
  CASH_SESSION_CLOSED: 'Rapport de clôture : ventes, encaissements par mode, écart.',
  CASH_GAP: "Écart entre le compté et l'attendu au-delà du seuil (Caisse et stock).",
  STOCK_CONTROL_GAP: 'Contrôle de stock à la caisse qui ne correspond pas au logiciel.',
  PRICE_OVERRIDE: 'Prix changé à la caisse, avec le motif.',
  DISCOUNT_GRANTED: 'Remise accordée à la caisse : montant, pourcentage, vendeur et motif.',
  SALE_CANCELLED: 'Vente entière ou ligne annulée, avoir.',
  SALE_CORRECTED: 'Vente corrigée après la clôture de sa caisse (ligne ajoutée, retirée, quantité) : écart recalculé.',
  SHOP_ORDER: 'Nouvelle commande d\'un client sur la boutique en ligne : produits, retrait ou livraison, paiement choisi.',
  RX_NO_PRESCRIBER: "Médicament de la liste I ou II délivré sans prescripteur (la vente n'est pas bloquée).",
  RX_SELF_CHECKED: "Médicament sur ordonnance : l'ordonnance a été cochée « vérifiée » par un vendeur sans le droit « Valider une ordonnance » (plus de PIN demandé).",
  OUT_OF_STOCK_SALE: 'Article vendu alors que le stock du logiciel est à 0 (« Vendre quand même ») : le stock passe en négatif, à régulariser.',
  DRAWER_OPENED: 'Tiroir ouvert sans dispensation, avec le motif.',
  DELIVERY_CORRECTED: "Quantité, article ou code d'un BL corrigé après son enregistrement.",
  WATCHED_SALE: 'Produits de la liste « Produits surveillés à la vente » ci-dessous.',
  MONTHLY_STATEMENT: 'Le 1er du mois : CA, marge, dispensations et trésorerie du mois écoulé (PDF dans Finances › Résumé financier).',
  HR_MESSAGE: 'Congés et avances accordés ou refusés, planning publié, épargne… au salarié qui a accepté WhatsApp sur sa fiche RH.',
  ORDER_READY: 'Quand tous les produits d\'une commande client sont en stock, ou au clic sur « Prévenu ».',
  SALE_RECEIPT: 'Après chaque vente à un client enregistré : n° du reçu, date, nombre d\'articles et montants (sans le nom des médicaments).',
  AVOIR_READY: 'Avoir client : dès que tous les produits payés d\'avance sont en stock, le client est prévenu (retrait ou livraison). Coupé : la pharmacie le prévient elle-même depuis Avoirs clients.',
  CUSTOMER_REMINDER: 'Relances des clients débiteurs lancées en mode automatique depuis Relances et vœux (sinon envoi guidé, un par un).',
  CUSTOMER_CAMPAIGN: 'Vœux et annonces lancés en mode automatique depuis Relances et vœux. Les clients qui ont répondu STOP ne reçoivent rien.'
};
const GROUPS = [
  { k: 'OWNER', title: 'Au titulaire', help: 'Le titulaire reçoit une notification dans l\'application et un message WhatsApp quand un membre de l\'équipe fait une de ces opérations. Rien n\'est envoyé quand c\'est le titulaire lui-même qui agit.' },
  { k: 'STAFF', title: 'À l\'équipe', help: 'Utilisateurs et salariés : WhatsApp de leur compte utilisateur, sinon téléphone de la fiche RH (Espace RH › Réglages : notifications WhatsApp).' },
  { k: 'CUSTOMER', title: 'Aux clients enregistrés', help: 'Clients dont le numéro WhatsApp (sinon le mobile) est renseigné dans Clients.' }
];
const keysOf = (g) => Object.keys((w.value && w.value.alertLabels) || {}).filter((k) => ((w.value.alertAudience || {})[k] || 'OWNER') === g);
const digits = (v) => { const x = String(v || '').replace(/\D/g, ''); return x.length === 9 ? '221' + x : x; };
const suggest = computed(() => {
  const p = digits(session.settings && session.settings.CloseNotifyPhone);
  if (!p || !w.value) return '';
  return String(w.value.extraNumbers || '').split(/[,;\s]+/).map(digits).includes(p) ? '' : p;
});
function addSuggest() { w.value.extraNumbers = [w.value.extraNumbers, suggest.value].filter(Boolean).join(', '); }

// Interrupteur Oui/Non, comme dans le reste des paramètres
const Toggle = (props, { emit }) => h('label', { class: 'switch', style: 'margin:9px 0' }, [
  h('input', { type: 'checkbox', checked: props.modelValue === 'YES', onChange: (e) => emit('update:modelValue', e.target.checked ? 'YES' : 'NO') }),
  h('span', { class: 'tr' }), props.label
]);
Toggle.props = ['modelValue', 'label'];
Toggle.emits = ['update:modelValue'];

async function load() {
  try {
    const r = await java.get('/whatsapp/settings');
    w.value = { ...r, alerts: { ...(r.alerts || {}) }, alertLabels: r.alertLabels || {}, templateLang: r.templateLang || 'fr', apiVersion: r.apiVersion || 'v21.0', extraNumbers: r.extraNumbers || '' };
    token.value = ''; clearToken.value = false;
    java.get('/whatsapp/status').then((st) => { recipients.value = st.recipients ?? null; }).catch(() => {});
  } catch (e) { ui.error(e); }
}
async function save() {
  busy.value = true;
  try {
    const x = w.value;
    await java.put('/whatsapp/settings', {
      enabled: !!x.enabled, phoneNumberId: x.phoneNumberId || '', apiVersion: x.apiVersion || 'v21.0', token: token.value || null, clearToken: clearToken.value,
      alertTemplate: x.alertTemplate || '', documentTemplate: x.documentTemplate || '', templateLang: x.templateLang || 'fr', extraNumbers: x.extraNumbers || '', alerts: x.alerts
    });
    ui.toast('Réglages WhatsApp enregistrés.');
    await load();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function test() {
  busy.value = true;
  try {
    const r = await java.post('/whatsapp/test', { to: testTo.value ? digits(testTo.value) : null });
    ui.toast(r.message || (r.ok ? 'Essai réussi.' : 'Essai en échec.'), !r.ok);
    await load();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function loadOutbox() {
  const r = await ui.run('Chargement du journal...', () => java.get('/whatsapp/outbox'));
  if (r) outbox.value = r.map((x) => ({ ...x, statusLabel: ST[x.status] || x.status, alertLabel: (w.value.alertLabels || {})[x.alertType] || x.alertType || 'Document', dest: (x.toName ? x.toName + ' · ' : '') + (x.to || '') }));
}
async function retry(row) {
  const r = await ui.run('Nouvel essai...', () => java.post('/whatsapp/outbox/' + row.id + '/retry'));
  if (r) { ui.toast(r.ok ? 'Message remis en file.' : 'Impossible de renvoyer ce message.', !r.ok); loadOutbox(); }
}
onMounted(load);
</script>

<style scoped>
.cardHead { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.secT { display: block; margin: 12px 0 4px; font-size: 13.5px; }
.alTable td small { display: block; color: var(--muted); font-size: 12px; margin-top: 2px; }
details { margin-top: 12px; border: 1px solid var(--line); border-radius: 10px; padding: 8px 12px; }
summary { cursor: pointer; }
.waBtns { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-top: 12px; }
</style>
