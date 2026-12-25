<template>
  <PageHead title="Caisse hors ligne" sub="Continuer à vendre quand internet est coupé : chaque caisse se prépare toute seule à la connexion ; vendre, ouvrir et clôturer la caisse pendant la coupure ; vérifier au retour du réseau.">
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div v-if="!st" class="skel" style="height:300px"></div>
  <template v-else>
    <div v-if="!st.featureEnabled && !session.isAdmin" class="card mb14"><div class="cardBody">La caisse hors ligne n'est pas activée pour la pharmacie. Le propriétaire peut l'activer sur cette page.</div></div>

    <div class="settGrid">
      <!-- 1. Option de la pharmacie + qui vend (propriétaire) -->
      <div v-if="session.isAdmin" class="card"><div class="cardHead"><h3><AppIcon name="gear" :size="16" /> 1. Option de la pharmacie</h3></div><div class="cardBody">
        <label class="switch" style="margin:4px 0 12px"><input type="checkbox" :checked="st.featureEnabled" @change="saveSettings({ enabled: $event.target.checked })"><span class="tr"></span>Caisse hors ligne activée</label>
        <div class="field"><label>Qui vend pendant une coupure</label>
          <select :value="st.sellers" @change="saveSettings({ sellers: $event.target.value })">
            <option value="all">Tout le personnel de caisse, caissiers compris (par défaut)</option>
            <option value="pharmacists">Propriétaire, responsables et pharmaciens</option>
          </select>
          <div class="fHint">Réglage de ce poste. Avec « pharmaciens », le caissier encaisse seulement les paniers reçus avant la coupure. Le plafond de vente hors ligne de chaque profil est vérifié au retour du réseau.</div>
        </div>
      </div></div>

      <!-- 3. Mon code PIN -->
      <div class="card"><div class="cardHead"><h3><AppIcon name="lock" :size="16" /> {{ session.isAdmin ? '3.' : '1.' }} Mon code PIN hors ligne (facultatif)</h3>
        <span class="pill" :class="st.hasPin ? 'ok' : ''">{{ st.hasPin ? 'Choisi' : 'Non choisi' }}</span></div><div class="cardBody">
        <p class="fHint" style="margin:0 0 10px">Pendant une coupure, vous vous connectez avec votre identifiant et votre mot de passe habituels. Le code PIN (6 chiffres, confirmé par votre mot de passe) est une autre façon de vous connecter sur une caisse préparée avec lui.</p>
        <div v-if="!st.canSell" class="fHint" style="color:var(--warn-ink)">Votre rôle ne vend pas pendant les coupures.</div>
        <form v-else class="fGrid" @submit.prevent="savePin">
          <div class="field"><label>Code PIN</label><input v-model="pin.a" type="password" inputmode="numeric" maxlength="6" autocomplete="new-password"></div>
          <div class="field"><label>Confirmer le code</label><input v-model="pin.b" type="password" inputmode="numeric" maxlength="6" autocomplete="new-password"></div>
          <div class="field full"><label>Mot de passe de votre compte</label><input v-model="pin.pw" type="password" autocomplete="current-password"></div>
          <div class="full"><button class="btn primary" type="submit"><AppIcon name="check" :size="15" />{{ st.hasPin ? 'Changer mon code PIN' : 'Enregistrer mon code PIN' }}</button></div>
        </form>
      </div></div>

      <!-- 4. Ce poste -->
      <div class="card"><div class="cardHead"><h3><AppIcon name="pos" :size="16" /> {{ session.isAdmin ? '4.' : '2.' }} Ce poste</h3>
        <span class="pill" :class="readyForMe ? 'ok' : 'warn'">{{ readyForMe ? 'Prêt pour les coupures' : 'Non préparé' }}</span></div><div class="cardBody">
        <template v-if="st">
          <div class="tRow"><span class="tl">Poste</span><b>{{ st.device ? st.device.name : 'Non déclaré (facultatif)' }}</b></div>
          <div class="tRow"><span class="tl">Caisse hors ligne</span><b>{{ readyForMe ? 'Prête : copie mise à jour à chaque connexion' : 'Pas encore de copie des données' }}</b></div>
          <div class="tRow"><span class="tl">Copie des données</span><b>{{ off.snapshotAt ? fmtDate(off.snapshotAt) : '-' }}</b></div>
          <div class="tRow"><span class="tl">Connexion hors ligne</span><b>{{ [...off.logins.map((u) => u.name || u.username), ...off.users.map((u) => (u.name || u.username) + ' (PIN)')].join(', ') || 'aucune' }}</b></div>
          <div class="tRow"><span class="tl">Opérations en attente</span><b>{{ off.pending }}</b></div>
          <div v-if="canPrepare && st.device" style="margin-top:10px">
            <form class="rowFlex" @submit.prevent="prepare">
              <input v-model="prepPin" type="password" inputmode="numeric" maxlength="6" placeholder="Votre code PIN" style="max-width:170px">
              <button class="btn primary" type="submit"><AppIcon name="download" :size="15" />{{ readyForMe ? 'Mettre à jour' : 'Préparer ce poste' }}</button>
            </form>
            <p class="fHint">Le poste télécharge sa copie des données (sans les prix d'achat), chiffrée. Ensuite il la met à jour toutes les 5 minutes tant qu'il est en ligne.</p>
          </div>
          <p v-else class="fHint">La copie des données (sans les prix d'achat), chiffrée, se met à jour à chaque connexion puis toutes les 5 minutes tant que le poste est en ligne.</p>
        </template>
      </div></div>
    </div>

    <!-- 2. Postes (accès du personnel) -->
    <div v-if="session.isAdmin" class="card" style="margin-top:14px"><div class="cardHead"><h3><AppIcon name="shield" :size="16" /> 2. Postes de caisse</h3></div><div class="cardBody">
      <p class="fHint" style="margin:0 0 10px">Facultatif : nommez chaque caisse en l'autorisant <b>depuis cet ordinateur</b> (son nom apparaît dans le journal) ; la caisse hors ligne marche aussi sans. Le code PIN se prépare sur un poste autorisé.</p>
      <form v-if="!st.device" class="rowFlex mb14" @submit.prevent="authorize">
        <input v-model="newName" placeholder="Nom de ce poste (ex. Caisse 1)" style="max-width:260px">
        <button class="btn primary" type="submit"><AppIcon name="plus" :size="15" />Autoriser ce poste</button>
      </form>
      <div class="tScroll"><table class="dt">
        <thead><tr><th>Poste</th><th>Caisse hors ligne</th><th>Autorisé par</th><th>Dernier contact</th><th></th></tr></thead>
        <tbody>
          <tr v-if="!devices.length"><td colspan="5"><div class="empty">Aucun poste autorisé.</div></td></tr>
          <tr v-for="d in devices" :key="d.DeviceID">
            <td><b>{{ d.Name }}</b><span v-if="d.DeviceID === off.deviceId" class="pill lime" style="margin-left:6px">ce poste</span></td>
            <td><label class="switch"><input type="checkbox" :checked="d.OfflineEnabled === 'YES'" @change="toggleDevice(d, $event.target.checked)"><span class="tr"></span></label></td>
            <td>{{ d.AuthorizedBy }}</td><td>{{ fmtDate(d.LastSeen) }}</td>
            <td><div class="rowBtns">
              <button v-if="d.DeviceID !== off.deviceId" class="btn ghost sm" title="Ce navigateur devient ce poste" @click="useAsThis(d)">C'est ce poste</button>
              <button class="rowBtn del" title="Retirer le poste" @click="removeDevice(d)"><AppIcon name="trash" :size="14" /></button>
            </div></td>
          </tr>
        </tbody>
      </table></div>
      <p class="fHint">Retirer un poste, ou décocher « Caisse hors ligne », efface sa copie au contact suivant, une fois son journal envoyé.</p>
    </div></div>

    <!-- Ventes hors ligne à vérifier -->
    <div v-if="session.isAdmin || session.user.role === 'Manager'" class="card" style="margin-top:14px">
      <div class="cardHead"><h3><AppIcon name="alert" :size="16" /> Ventes hors ligne à vérifier</h3>
        <select v-model="filter" style="width:auto" @change="loadOps"><option value="todo">À vérifier</option><option value="">Toutes les opérations</option></select></div>
      <div class="tScroll"><table class="dt">
        <thead><tr><th>Opération</th><th>Poste / personne</th><th>Heure réelle</th><th class="num">Total</th><th>N° définitif</th><th>À vérifier</th><th></th></tr></thead>
        <tbody>
          <tr v-if="!ops.length"><td colspan="7"><div class="empty">{{ filter === 'todo' ? 'Rien à vérifier.' : 'Aucune opération hors ligne reçue.' }}</div></td></tr>
          <tr v-for="o in ops" :key="o.OpID">
            <td><b>{{ o.OpID }}</b><br><small style="color:var(--muted)">{{ o.summary }}</small></td>
            <td>{{ o.DeviceName }}<br><small style="color:var(--muted)">{{ o.Username }}</small></td>
            <td>{{ fmtDate(o.ClientTime) }}<br><small style="color:var(--muted)">reçue {{ fmtDate(o.ReceivedAt) }}</small></td>
            <td class="num">{{ o.Total ? money(o.Total, session.settings) : '' }}</td>
            <td>{{ o.ResultRef || '-' }}</td>
            <td style="white-space:normal;min-width:220px">
              <span class="pill" :class="o.Status === 'failed' ? 'bad' : o.Status === 'review' ? 'warn' : 'ok'">{{ { ok: 'Enregistrée', review: 'À vérifier', failed: 'Non enregistrée : à refaire' }[o.Status] }}</span>
              <div v-for="(i, k) in o.Issues" :key="k" class="fHint" style="margin:4px 0 0">{{ i }}</div>
            </td>
            <td><button v-if="o.Status !== 'ok' && !o.ReviewedAt" class="btn primary sm" @click="reviewed(o)"><AppIcon name="check" :size="13" />Vu</button>
              <small v-else-if="o.ReviewedAt" style="color:var(--muted)">vu par {{ o.ReviewedBy }}</small></td>
          </tr>
        </tbody>
      </table></div>
      <p class="fHint" style="padding:0 16px 12px">Une vente faite pendant la coupure n'est jamais refusée : ce que les règles habituelles auraient bloqué (prix changé, stock dépassé, panier encaissé deux fois...) est noté ici. Corrigez si besoin (ajustement de stock, remboursement), puis cliquez sur « Vu ».</p>
    </div>

    <div class="card" style="margin-top:14px"><div class="cardBody fHint" style="margin:0;line-height:1.7">
      <b style="color:var(--ink)">Bon à savoir.</b> Pendant une coupure, le poste bascule tout seul (indicateur jaune en haut du menu) et peut vendre, ouvrir et clôturer la caisse jusqu'à 72 h.
      Le ticket et la caisse portent un numéro provisoire HL-… ; le numéro définitif est donné au retour du réseau (vérifié toutes les 15 s), dans l'ordre : ouverture, ventes, clôture.
      Une caisse clôturée pendant la coupure est comptée à l'aveugle : l'écart est calculé par le serveur au retour du réseau et le titulaire le vérifie comme d'habitude.
      Connexion pendant une coupure : identifiant et mot de passe habituels, si la personne s'est connectée en ligne sur ce poste depuis moins de 30 jours (ou code PIN). Refusée après 5 essais faux, au-delà de 72 h sans le serveur, ou si l'horloge de l'ordinateur a été reculée.
      <b>Ne videz pas les données du navigateur d'une caisse hors ligne.</b> Testez une fois par mois : coupez le Wi-Fi d'une caisse, faites une vente, rebranchez, vérifiez qu'elle arrive dans Factures.
    </div></div>
  </template>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useOffline } from '../stores/offline.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtDate } from '../utils/format.js';

const session = useSession();
const off = useOffline();
const ui = useUi();
const st = ref(null);
const devices = ref([]);
const ops = ref([]);
const filter = ref('todo');
const pin = reactive({ a: '', b: '', pw: '' });
const prepPin = ref('');
const newName = ref('');

// prêt tout seul : copie des données et clés du poste lues pour la personne connectée (ou préparation par code PIN)
const readyForMe = computed(() => !!off.snapshotAt && (off.available || off.isPrepared(session.user.id)));
const canPrepare = computed(() => st.value && st.value.featureEnabled && st.value.device && st.value.device.offlineEnabled && st.value.hasPin && st.value.canSell);

async function load() {
  const r = await ui.run('Chargement...', async () => {
    st.value = await api.get('/offline/status', { deviceId: off.deviceId });
    off.status = st.value;
    off.reviewCount = st.value.reviewCount || 0;
    if (session.isAdmin) devices.value = (await api.get('/offline/devices')).rows;
    if (session.isAdmin || session.user.role === 'Manager') await loadOps();
    return true;
  });
  return r;
}
async function loadOps() { ops.value = (await api.get('/offline/operations', { status: filter.value })).rows; }

async function saveSettings(v) {
  if (await ui.run('Enregistrement...', () => api.put('/offline/settings', v))) { ui.toast('Réglage enregistré.'); load(); }
}
async function savePin() {
  if (!/^\d{6}$/.test(pin.a)) { ui.toast('Le code PIN doit contenir 6 chiffres.', true); return; }
  if (pin.a !== pin.b) { ui.toast('Les deux codes ne correspondent pas.', true); return; }
  if (await ui.run('Enregistrement...', () => api.post('/offline/pin', { pin: pin.a, password: pin.pw }))) {
    Object.assign(pin, { a: '', b: '', pw: '' });
    ui.toast('Code PIN enregistré. Préparez maintenant chaque caisse que vous utiliserez.');
    load();
  }
}
async function prepare() {
  if (!/^\d{6}$/.test(prepPin.value)) { ui.toast('Tapez votre code PIN (6 chiffres).', true); return; }
  const ok = await ui.run('Préparation du poste (copie des données)...', async () => { await off.prepare(prepPin.value); return true; });
  prepPin.value = '';
  if (ok) { ui.toast('Ce poste est prêt : vous pourrez vous y connecter avec votre code PIN pendant une coupure.'); load(); }
}
async function authorize() {
  const r = await ui.run('Autorisation...', () => api.post('/offline/devices', { name: newName.value }));
  if (r) { await off.registerDevice(r.deviceId, r.name); newName.value = ''; ui.toast('Poste « ' + r.name + ' » autorisé. Cochez « Caisse hors ligne » sur sa ligne.'); load(); }
}
async function toggleDevice(d, enabled) {
  if (await ui.run('Mise à jour...', () => api.post('/offline/devices/' + d.DeviceID + '/offline', { enabled }))) {
    load();
    if (d.DeviceID === off.deviceId) off.afterLogin();
  }
}
async function useAsThis(d) {
  if (!(await ui.confirm('Associer ce navigateur', `Ce navigateur devient le poste « ${d.Name} ». À faire seulement sur l'ordinateur concerné.`, 'Associer'))) return;
  await off.registerDevice(d.DeviceID, d.Name);
  ui.toast('Ce navigateur est maintenant le poste « ' + d.Name + ' ».');
  load();
}
async function removeDevice(d) {
  if (!(await ui.confirm('Retirer le poste', `Retirer « ${d.Name} » ? Sa copie sera effacée au contact suivant, une fois son journal envoyé.`, 'Retirer', true))) return;
  if (await ui.run('Suppression...', () => api.del('/offline/devices/' + d.DeviceID))) load();
}
async function reviewed(o) {
  if (await ui.run('Enregistrement...', () => api.post('/offline/operations/' + encodeURIComponent(o.OpID) + '/reviewed'))) { off.reviewCount = Math.max(0, off.reviewCount - 1); loadOps(); }
}
onMounted(load);
</script>
