<template>
  <!-- Messagerie : réglages SMTP en vigueur, tests d'envoi, file des e-mails (comptes créés, mots de passe, RH…) -->
  <div class="cxPage">
    <div class="cxTop"><h1>Messagerie</h1><button class="cxBtn sm" @click="load">Actualiser</button></div>
    <p class="cxSub">E-mails envoyés par la plateforme : mots de passe provisoires, réinitialisations, plannings et notifications RH. Les réglages SMTP se changent dans les variables d'environnement du serveur (Coolify) puis au redémarrage de l'API.</p>
    <div v-if="!st" class="skel" style="height:200px"></div>
    <template v-else>
      <div v-if="st.sandbox" class="cxAlert bad"><AppIcon name="alert" :size="15" />
        <span>Le serveur SMTP est <b>{{ st.host || 'non défini' }}</b> : c'est une boîte de test (Mailpit) ou un réglage local. Les e-mails ne sortent pas vers les vraies boîtes. Renseignez un SMTP réel (voir ci-dessous).</span></div>
      <div v-else-if="!st.enabled" class="cxAlert bad"><span>L'envoi d'e-mails est désactivé (MAIL_ENABLED=false) : les messages restent en file.</span></div>
      <div v-if="st.hint" class="cxAlert bad"><AppIcon name="alert" :size="15" /><span><b>Piste de correction :</b> {{ st.hint }}</span></div>
      <div class="cxKpis">
        <div class="cxKpi"><small>Envoyés</small><b>{{ st.counts.SENT || 0 }}</b></div>
        <div class="cxKpi"><small>En attente</small><b>{{ st.counts.PENDING || 0 }}</b><span>Envoi toutes les 20 secondes</span></div>
        <div class="cxKpi"><small>En échec</small><b>{{ st.counts.FAILED || 0 }}</b><span>Après 5 tentatives</span></div>
      </div>

      <div class="cxCard">
        <h2>Réglages en vigueur</h2>
        <table class="cxTable kv"><tbody>
          <tr><td>Moyen d'envoi (MAIL_TRANSPORT)</td><td class="cxMono">{{ st.transport || 'SMTP' }}</td></tr>
          <tr><td>Serveur (MAIL_HOST : MAIL_PORT)</td><td class="cxMono">{{ st.host || '—' }} : {{ st.port }}</td></tr>
          <tr><td>Compte (MAIL_USERNAME)</td><td class="cxMono">{{ st.username || '— (aucun)' }}</td></tr>
          <tr><td>Authentification (MAIL_SMTP_AUTH)</td><td>{{ st.auth ? 'oui' : 'non' }}</td></tr>
          <tr><td>Chiffrement STARTTLS (MAIL_STARTTLS)</td><td>{{ st.startTls ? 'oui' : 'non' }}</td></tr>
          <tr><td>Expéditeur (MAIL_FROM)</td><td class="cxMono">{{ st.from }}</td></tr>
        </tbody></table>
        <div class="cxRowBtns" style="margin-top:12px">
          <button class="cxBtn" :disabled="busy" @click="testConn">Tester la connexion SMTP</button>
          <input v-model="to" type="email" placeholder="adresse de test" style="max-width:260px">
          <button class="cxBtn primary" :disabled="busy || !to" @click="sendTest">Envoyer un e-mail de test</button>
        </div>
        <div v-if="result" class="cxAlert" :class="result.ok ? 'ok' : 'bad'" style="margin-top:10px"><span>{{ result.message }}</span></div>
        <details class="help"><summary>Exemples de réglages SMTP</summary>
          <ul>
            <li><b>Gmail / Google Workspace</b> : MAIL_HOST=smtp.gmail.com, MAIL_PORT=587, MAIL_SMTP_AUTH=true, MAIL_STARTTLS=true, MAIL_USERNAME=adresse Gmail, MAIL_PASSWORD=mot de passe d'application (compte avec validation en deux étapes), MAIL_FROM=« IGS Pharma &lt;même adresse&gt; ».</li>
            <li><b>Brevo</b> : MAIL_HOST=smtp-relay.brevo.com, MAIL_PORT=587 (ou 2525 si le 587 est filtré), MAIL_SMTP_AUTH=true, MAIL_STARTTLS=true, identifiants SMTP de Brevo, expéditeur d'un domaine vérifié.</li>
            <li><b>Brevo par API (recommandé sur un VPS)</b> : BREVO_API_KEY=clé API v3 (xkeysib-…), MAIL_FROM=adresse validée dans Brevo. L'envoi passe par HTTPS (port 443), jamais filtré par l'hébergeur ; MAIL_TRANSPORT=brevo-api pour le forcer.</li>
            <li>L'expéditeur (MAIL_FROM) doit être une adresse autorisée par le fournisseur, sinon les messages sont refusés ou classés en indésirables.</li>
          </ul></details>
      </div>

      <div class="cxCard">
        <h2>Derniers e-mails</h2>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Pharmacie</th><th>Type</th><th>Destinataire</th><th>Objet</th><th>État</th><th></th></tr></thead>
          <tbody><tr v-for="m in st.messages" :key="m.id"><td>{{ fd(m.createdAt) }}</td><td>{{ m.tenantCode || '—' }}</td><td>{{ TYPE[m.type] || m.type }}</td><td>{{ m.to }}</td><td>{{ m.subject }}</td>
            <td><span class="cxPill" :class="{ SENT: 'ok', FAILED: 'bad', PENDING: 'warn' }[m.status]">{{ STATUS[m.status] }}</span>
              <small v-if="m.lastError" class="err" :title="m.lastError">{{ m.attempts }} essai(s) : {{ m.lastError }}</small></td>
            <td><button v-if="m.status === 'FAILED'" class="cxLink" @click="retry(m)">Relancer</button></td></tr>
            <tr v-if="!st.messages.length"><td colspan="7" class="cxEmpty">Aucun e-mail.</td></tr></tbody></table></div>
      </div>
    </template>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { cj } from '../../utils/consoleApi.js';
import { fd } from './fmt.js';

const ui = useUi();
const TYPE = { USER_CREATED: 'Compte créé', PASSWORD_RESET: 'Mot de passe', TENANT_CREATED: 'Pharmacie créée' };
const STATUS = { SENT: 'envoyé', PENDING: 'en attente', FAILED: 'en échec' };
const st = ref(null), to = ref(''), busy = ref(false), result = ref(null);
async function load() { try { st.value = await cj.get('/mail'); } catch (e) { ui.error(e); } }
async function act(fn) { busy.value = true; result.value = null; try { result.value = await fn(); } catch (e) { result.value = { ok: false, message: e.message }; } finally { busy.value = false; load(); } }
const testConn = () => act(() => cj.post('/mail/test-connection', {}));
const sendTest = () => act(() => cj.post('/mail/test', { to: to.value.trim() }));
async function retry(m) { const r = await ui.run('…', () => cj.post('/mail/' + m.id + '/retry', {})); if (r) { ui.toast(r.message, !r.ok); load(); } }
onMounted(load);
</script>

<style scoped>
.kv td:first-child { color: #5b6b70; width: 300px; }
.err { display: block; color: #b42318; max-width: 360px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.help { margin-top: 12px; font-size: 13px; color: #3f5257; }
.help summary { cursor: pointer; font-weight: 600; }
.help ul { margin: 8px 0 0 18px; }
</style>
