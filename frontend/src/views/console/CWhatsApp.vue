<template>
  <!-- WhatsApp Business d'IGS : compte général utilisé par toutes les pharmacies qui n'ont pas le leur -->
  <div class="cxPage">
    <div class="cxTop"><h1>WhatsApp Business</h1><button class="cxBtn sm" @click="load">Actualiser</button></div>
    <p class="cxSub">Compte WhatsApp Business général d'IGS Pharma : les messages automatiques partent par ce numéro vers le titulaire, l'équipe
      et les clients enregistrés (dont le numéro WhatsApp est renseigné) de chaque pharmacie. Une pharmacie peut le remplacer par son propre compte Meta
      dans Administration › WhatsApp, et choisir les types de messages envoyés.</p>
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
          <div class="field"><label>Version de l'API</label><input v-model="f.apiVersion" type="text" placeholder="v21.0"></div>
          <div class="field full"><label>Jeton d'accès permanent {{ s.tokenSet ? '(enregistré ' + s.tokenHint + ')' : '' }}</label>
            <input v-model="token" type="password" autocomplete="new-password" :placeholder="s.tokenSet ? 'laisser vide pour garder le jeton actuel' : 'jeton d\'un utilisateur système Meta (Business Manager)'">
            <label v-if="s.tokenSet" class="cxCheck"><input v-model="clearToken" type="checkbox"> Retirer le jeton enregistré</label></div>
          <div class="field"><label>Modèle approuvé pour les alertes</label><input v-model="f.alertTemplate" type="text" placeholder="ex. alerte_igs"></div>
          <div class="field"><label>Modèle approuvé pour les documents</label><input v-model="f.documentTemplate" type="text" placeholder="ex. document_igs"></div>
          <div class="field"><label>Langue des modèles</label><input v-model="f.templateLang" type="text" placeholder="fr"></div>
        </div>
        <p class="cxHint">Meta n'accepte un message libre que si le destinataire a écrit au numéro dans les 24 dernières heures ; au-delà, il faut un modèle approuvé
          (catégorie « Utilitaire », un seul paramètre {{ '{' + '{1}' + '}' }}). Le jeton est chiffré sur le serveur et n'est jamais réaffiché.
          <template v-if="s.envAvailable"> Des variables WHATSAPP_* existent aussi sur le serveur : elles ne servent que si aucun compte n'est réglé ici.</template></p>
        <div class="cxRowBtns">
          <button class="cxBtn primary" :disabled="busy" @click="save">Enregistrer</button>
          <input v-model="testTo" type="tel" placeholder="numéro pour l'essai (facultatif)" style="max-width:240px">
          <button class="cxBtn" :disabled="busy || !s.configured" @click="test">Tester le compte</button>
        </div>
        <div v-if="result" class="cxAlert" :class="result.ok ? 'ok' : 'bad'" style="margin-top:10px"><span>{{ result.message }}</span></div>
        <p v-else-if="s.lastTest" class="cxHint">Dernier essai : {{ s.lastTest.ok ? 'réussi' : 'échec' }} · {{ s.lastTest.detail }} · {{ fd(s.lastTest.at) }}</p>
        <p v-if="s.updatedAt" class="cxHint">Modifié le {{ fd(s.updatedAt) }}{{ s.updatedBy ? ' par ' + s.updatedBy : '' }}</p>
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
const ov = ref(null), f = ref({}), token = ref(''), clearToken = ref(false), testTo = ref(''), busy = ref(false), result = ref(null);
const s = computed(() => (ov.value ? ov.value.settings : {}));

async function load() {
  try {
    ov.value = await cj.get('/whatsapp');
    const x = ov.value.settings;
    f.value = { enabled: x.enabled, phoneNumberId: x.phoneNumberId || '', apiVersion: x.apiVersion || 'v21.0', alertTemplate: x.alertTemplate || '', documentTemplate: x.documentTemplate || '', templateLang: x.templateLang || 'fr' };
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
async function retry(m) { const r = await ui.run('…', () => cj.post('/whatsapp/' + m.id + '/retry', {})); if (r) { ui.toast(r.ok ? 'Message remis en file.' : 'Seul un message en échec peut être relancé.', !r.ok); load(); } }
onMounted(load);
</script>

<style scoped>
.err { display: block; color: #b42318; max-width: 360px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.cxCheck { display: flex; gap: 8px; align-items: center; font-size: 13.5px; margin-top: 6px; }
.cxHint { color: #5b6b70; font-size: 12.5px; margin: 10px 0 0; }
</style>
