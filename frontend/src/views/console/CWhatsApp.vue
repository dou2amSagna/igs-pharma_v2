<template>
  <!-- WhatsApp Business d'IGS : compte général utilisé par toutes les pharmacies qui n'ont pas le leur -->
  <div class="cxPage">
    <div class="cxTop"><h1>WhatsApp Business</h1><button class="cxBtn sm" @click="load">Actualiser</button></div>
    <p class="cxSub">Compte WhatsApp Business général d'IGS Pharma : les messages automatiques partent par ce numéro (ouverture et clôture de caisse
      et rapport de fin de journée au titulaire ; accès, planning et RH à l'équipe ; reçu ou facture aux clients enregistrés), chacun par son modèle
      « Utilitaire » approuvé par Meta. Une pharmacie peut le remplacer par son propre compte Meta dans Paramètres › WhatsApp.</p>
    <div v-if="!ov" class="skel" style="height:200px"></div>
    <template v-else>
      <div v-if="!s.configured" class="cxAlert bad"><AppIcon name="alert" :size="15" />
        <span>{{ s.enabled ? 'Aucun compte IGS : renseignez l\'identifiant du numéro et le jeton ci-dessous.' : 'Compte IGS coupé : seules les pharmacies qui ont leur propre compte Meta envoient des messages.' }}</span></div>
      <div v-else class="cxAlert ok"><span>Compte IGS actif ({{ s.source === 'console' ? 'réglé ici' : 'variables d\'environnement WHATSAPP_* du serveur' }}).</span></div>
      <div class="cxKpis">
        <div class="cxKpi"><small>Pharmacies sur le compte IGS</small><b>{{ ov.tenantsOnPlatform }}</b></div>
        <div class="cxKpi"><small>Avec leur propre compte</small><b>{{ ov.tenantsOwnAccount }}</b></div>
        <div class="cxKpi"><small>Envois coupés ou non configurés</small><b>{{ ov.tenantsDisabled }}</b></div>
        <div class="cxKpi"><small>Envoyés (30 jours)</small><b>{{ ov.counts.SENT || 0 }}</b><span>{{ ov.counts.PENDING || 0 }} en attente · {{ ov.counts.FAILED || 0 }} en échec</span></div>
      </div>

      <div class="cxCard">
        <h2>Compte Meta WhatsApp Business d'IGS</h2>
        <label class="cxCheck"><input v-model="f.enabled" type="checkbox"> Proposer ce compte aux pharmacies (envois automatiques par le numéro d'IGS)</label>
        <div class="cxForm" style="margin-top:10px">
          <div class="field"><label>Identifiant du numéro (Phone number ID)</label><input v-model="f.phoneNumberId" type="text" inputmode="numeric" placeholder="ex. 1234567890123"></div>
          <div class="field"><label>Version de l'API</label><input v-model="f.apiVersion" type="text" placeholder="v25.0"></div>
          <div class="field"><label>Compte WhatsApp Business (WABA ID)</label><input v-model="f.wabaId" type="text" inputmode="numeric" placeholder="pour relire le statut des modèles"></div>
          <div class="field full"><label>Jeton d'accès permanent {{ s.tokenSet ? '(enregistré ' + s.tokenHint + ')' : '' }}</label>
            <input v-model="token" type="password" autocomplete="new-password" :placeholder="s.tokenSet ? 'laisser vide pour garder le jeton actuel' : 'jeton d\'un utilisateur système Meta (Business Manager)'">
            <label v-if="s.tokenSet" class="cxCheck"><input v-model="clearToken" type="checkbox"> Retirer le jeton enregistré</label></div>
          <div class="field"><label>Modèle des envois manuels de PDF</label><input v-model="f.documentTemplate" type="text" placeholder="ex. igs_document"></div>
          <div class="field"><label>Langue des modèles</label><input v-model="f.templateLang" type="text" placeholder="fr"></div>
          <label class="cxCheck full"><input v-model="f.templatesEnabled" type="checkbox"> Les modèles IGS (liste ci-dessous) sont créés dans ce compte Meta</label>
        </div>
        <p class="cxHint">Meta n'accepte un message libre que si le destinataire a écrit au numéro dans les 24 dernières heures ; au-delà, il faut le modèle
          approuvé du message. Avec le WABA ID, « Relire chez Meta » note le statut de chaque modèle : un modèle en attente ou refusé part en message libre.
          Le jeton est chiffré sur le serveur et n'est jamais réaffiché.
          <template v-if="s.envAvailable"> Des variables WHATSAPP_* existent aussi sur le serveur : elles ne servent que si aucun compte n'est réglé ici.</template></p>
        <div class="cxRowBtns">
          <button class="cxBtn primary" :disabled="busy" @click="save">Enregistrer</button>
          <input v-model="testTo" type="tel" placeholder="numéro pour l'essai (facultatif)" style="max-width:240px">
          <button class="cxBtn" :disabled="busy || !s.configured" @click="test">Tester le compte</button>
        </div>
        <div v-if="result" class="cxAlert" :class="result.ok ? 'ok' : 'bad'" style="margin-top:10px"><span>{{ result.message }}</span></div>
        <p v-else-if="s.lastTest" class="cxHint">Dernier essai : {{ s.lastTest.ok ? 'réussi' : 'échec' }} · {{ s.lastTest.detail }} · {{ fd(s.lastTest.at) }}</p>
        <p v-if="s.updatedAt" class="cxHint">Modifié le {{ fd(s.updatedAt) }}{{ s.updatedBy ? ' par ' + s.updatedBy : '' }}</p>
        <details class="cxDetails">
          <summary>Enregistrer le numéro sur l'API (code PIN)</summary>
          <p class="cxHint">Pour un numéro ajouté dans WhatsApp Manager hors coexistence : Meta demande un code PIN à 6 chiffres (validation en deux étapes)
            pour activer l'envoi par l'API. Un numéro ajouté en coexistence avec l'application WhatsApp Business est enregistré par l'inscription de Meta.</p>
          <div class="cxRowBtns"><input v-model="pin" type="password" inputmode="numeric" maxlength="6" autocomplete="off" placeholder="PIN à 6 chiffres" style="max-width:160px">
            <button class="cxBtn" :disabled="busy || !s.configured || !/^\d{6}$/.test(pin)" @click="register">Enregistrer le numéro</button></div>
        </details>
      </div>

      <div class="cxCard">
        <h2>Modèles de message IGS</h2>
        <p class="cxHint" style="margin-top:0">À créer à l'identique dans WhatsApp Manager › Modèles de message : catégorie <b>Utilitaire</b>, langue <b>Français (fr)</b>,
          le nom et le texte ci-dessous, et l'exemple de chaque variable. Les modèles à en-tête « document » reçoivent le PDF (rapport de clôture, reçu ou facture).
          <template v-if="s.templateCheckedAt"> Statut relu chez Meta le {{ fd(s.templateCheckedAt) }}.</template></p>
        <div class="cxRowBtns"><button class="cxBtn" :disabled="busy || !s.configured || !s.wabaId" @click="sync">Relire chez Meta</button></div>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Modèle</th><th>Texte et exemples</th><th>Statut Meta</th><th></th></tr></thead>
          <tbody><tr v-for="t in (s.templates || [])" :key="t.name">
            <td><b class="cxMono">{{ t.name }}</b><small class="sub">{{ t.title }} · {{ t.category === 'AUTHENTICATION' ? 'Authentification (copier le code)' : 'Utilitaire' }}{{ t.header === 'DOCUMENT' ? ' · en-tête : document' : '' }}</small></td>
            <td><span class="tpl">{{ t.body }}</span><small class="sub">Exemples : {{ t.examples.map((x, i) => '{' + '{' + (i + 1) + '}' + '} ' + x).join(' · ') }}</small></td>
            <td><span class="cxPill" :class="{ APPROVED: 'ok', REJECTED: 'bad', PENDING: 'warn', PAUSED: 'warn' }[t.metaStatus]">{{ TPL[t.metaStatus] || (t.metaStatus ? t.metaStatus : (s.templateCheckedAt ? 'absent' : '—')) }}</span>
              <small v-if="t.metaCategory && t.metaCategory !== (t.category || 'UTILITY')" class="err">catégorie {{ t.metaCategory }}</small></td>
            <td><button class="cxLink" @click="copy(t.body)">Copier</button></td></tr></tbody></table></div>
      </div>

      <div class="cxCard">
        <h2>Derniers messages (toutes les pharmacies)</h2>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Pharmacie</th><th>Type</th><th>Destinataire</th><th>Compte</th><th>État</th><th></th></tr></thead>
          <tbody><tr v-for="m in ov.messages" :key="m.id"><td>{{ fd(m.createdAt) }}</td><td>{{ m.tenantCode || '—' }}</td><td>{{ ov.alertLabels[m.alertType] || m.alertType || 'Document' }}</td>
            <td>{{ m.toName ? m.toName + ' · ' : '' }}<span class="cxMono">{{ m.to }}</span></td><td>{{ m.account === 'pharmacy' ? 'Pharmacie' : m.account === 'platform' ? 'IGS' : '—' }}</td>
            <td><span class="cxPill" :class="{ SENT: 'ok', FAILED: 'bad', PENDING: 'warn' }[m.status]">{{ STATUS[m.status] || m.status }}</span>
              <small v-if="m.lastError" class="err" :title="m.lastError">{{ m.attempts }} essai(s) : {{ m.lastError }}</small></td>
            <td><button v-if="m.status === 'FAILED'" class="cxLink" @click="retry(m)">Relancer</button></td></tr>
            <tr v-if="!ov.messages.length"><td colspan="7" class="cxEmpty">Aucun message.</td></tr></tbody></table></div>
      </div>
    </template>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { cj } from '../../utils/consoleApi.js';
import { fd } from './fmt.js';

const ui = useUi();
const STATUS = { SENT: 'envoyé', PENDING: 'en attente', FAILED: 'en échec', SKIPPED: 'ignoré' };
const TPL = { APPROVED: 'approuvé', PENDING: 'en examen', REJECTED: 'refusé', PAUSED: 'en pause', DISABLED: 'désactivé' };
const ov = ref(null), f = ref({}), token = ref(''), clearToken = ref(false), testTo = ref(''), busy = ref(false), result = ref(null), pin = ref('');
const s = computed(() => (ov.value ? ov.value.settings : {}));

async function load() {
  try {
    ov.value = await cj.get('/whatsapp');
    const x = ov.value.settings;
    f.value = { enabled: x.enabled, phoneNumberId: x.phoneNumberId || '', apiVersion: x.apiVersion || 'v25.0', templatesEnabled: !!x.templatesEnabled,
      documentTemplate: x.documentTemplate || '', templateLang: x.templateLang || 'fr', wabaId: x.wabaId || '' };
    token.value = ''; clearToken.value = false;
  } catch (e) { ui.error(e); }
}
async function save() {
  busy.value = true; result.value = null;
  try {
    await cj.put('/whatsapp', { ...f.value, token: token.value || null, clearToken: clearToken.value });
    ui.toast('Compte WhatsApp d\'IGS enregistré.');
    await load();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function test() {
  busy.value = true; result.value = null;
  try { result.value = await cj.post('/whatsapp/test', { to: testTo.value.trim() || null }); } catch (e) { result.value = { ok: false, message: e.message }; } finally { busy.value = false; load(); }
}
async function sync() {
  busy.value = true;
  try { await cj.post('/whatsapp/templates/sync', {}); ui.toast('Statut des modèles relu chez Meta.'); await load(); } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function register() {
  busy.value = true; result.value = null;
  try { result.value = await cj.post('/whatsapp/register', { pin: pin.value }); pin.value = ''; } catch (e) { result.value = { ok: false, message: e.message }; } finally { busy.value = false; }
}
async function copy(text) {
  try { await navigator.clipboard.writeText(text); ui.toast('Texte du modèle copié.'); } catch (e) { ui.toast('Copie impossible dans ce navigateur.', true); }
}
async function retry(m) { const r = await ui.run('…', () => cj.post('/whatsapp/' + m.id + '/retry', {})); if (r) { ui.toast(r.ok ? 'Message remis en file.' : 'Seul un message en échec peut être relancé.', !r.ok); load(); } }
onMounted(load);
</script>

<style scoped>
.err { display: block; color: #b42318; max-width: 360px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.cxCheck { display: flex; gap: 8px; align-items: center; font-size: 13.5px; margin-top: 6px; }
.cxHint { color: #5b6b70; font-size: 12.5px; margin: 10px 0 0; }
.cxCheck.full { grid-column: 1 / -1; }
.cxDetails { margin-top: 12px; }
.cxDetails summary { cursor: pointer; font-size: 13px; }
.tpl { white-space: pre-line; font-size: 12.5px; display: block; max-width: 640px; }
.sub { display: block; color: #5b6b70; font-size: 11.5px; margin-top: 3px; max-width: 640px; }
</style>
