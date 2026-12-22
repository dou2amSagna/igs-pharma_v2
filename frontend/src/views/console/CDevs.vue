<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Développeurs</h1><button v-if="me.admin" class="cxBtn primary" @click="add = { Name: '', Email: '', Password: genPw() + genPw().slice(0, 4) }"><AppIcon name="plus" :size="14" />Ajouter un développeur</button></div>
    <div v-if="me.admin" class="cxCard">
      <p class="cxSub">Les personnes qui ont accès à la console. Chacune peut en ajouter ou en retirer d'autres ; on ne peut pas se retirer soi-même, et il reste toujours au moins un développeur.</p>
      <div v-if="add" class="cxForm" style="margin-bottom:12px;padding:12px;background:#f7fafa;border-radius:10px">
        <div class="field"><label>Nom</label><input v-model="add.Name"></div><div class="field"><label>Adresse e-mail</label><input v-model="add.Email" type="email"></div>
        <div class="field"><label>Mot de passe provisoire (à changer à la première connexion)</label><input v-model="add.Password"></div>
        <div style="align-self:end"><button class="cxBtn primary" @click="save">Ajouter</button> <button class="cxBtn" @click="add = null">Annuler</button></div>
      </div>
      <table class="cxTable"><thead><tr><th>Nom</th><th>Accès depuis</th><th>Dernière connexion</th><th></th></tr></thead>
        <tbody><tr v-for="d in rows" :key="d.DevID"><td><b>{{ d.Name }}{{ d.DevID === me.id ? ' (vous)' : '' }}</b><small>{{ d.Email || d.Username }}</small></td><td>{{ fdate(d.CreatedAt) }}</td>
          <td>{{ d.LastLogin ? fd(d.LastLogin) : 'jamais' }}<small>{{ d.Totp === 'YES' ? 'Authenticator enrôlé' : 'Authenticator à enrôler (QR code à la prochaine connexion)' }}</small><small v-if="d.Status !== 'Active'">accès retiré</small><small v-if="d.MustChange === 'YES'">mot de passe provisoire</small></td>
          <td class="r"><template v-if="d.DevID !== me.id"><button v-if="d.Totp === 'YES'" class="cxLink" title="Téléphone perdu ou changé : le QR code sera proposé à la prochaine connexion" @click="resetTotp(d)">Réinitialiser l'Authenticator</button> <button v-if="d.Status === 'Active'" class="cxLink bad" @click="remove(d)">Retirer</button></template></td></tr></tbody></table>
    </div>
    <div class="cxCard"><h2>Mon mot de passe</h2>
      <div class="cxForm"><div class="field"><label>Mot de passe actuel</label><input v-model="pw.old" type="password"></div><div class="field"><label>Nouveau mot de passe</label><input v-model="pw.n1" type="password" placeholder="10 caractères minimum"></div></div>
      <button class="cxBtn primary" style="margin-top:10px" @click="changePw">Changer mon mot de passe</button>
    </div>
    <div class="cxCard"><div class="cxCardHead"><h2>Double authentification</h2><span class="cxPill" :class="me.totp ? 'ok' : ''">{{ me.totp ? 'Activée' : 'Désactivée' }}</span></div>
      <p class="cxSub">Après le mot de passe, un code à 6 chiffres affiché par une application sur votre téléphone (Google Authenticator, Microsoft Authenticator, Authy…). Quelqu'un qui aurait votre mot de passe ne peut pas entrer sans votre téléphone.</p>
      <template v-if="!enroll">
        <button class="cxBtn primary" @click="enroll = true"><AppIcon name="shield" :size="14" />{{ me.totp ? "Changer d'appareil (réenrôler)" : 'Enrôler mon téléphone' }}</button>
        <p v-if="me.totp" class="cxSub" style="margin:8px 0 0">Nouveau téléphone : scannez un nouveau QR code. L'ancien appareil fonctionne jusqu'à la confirmation du nouveau, puis il est refusé.</p>
      </template>
      <template v-else><CTotpEnroll :need-password="!!me.totp" @done="enrolled" /><button class="cxLink" style="margin-top:8px" @click="enroll = false">Annuler</button></template>
    </div>
    <div v-if="me.admin" class="cxCard"><div class="cxCardHead"><h2>Codes par défaut (toute l'équipe)</h2></div>
      <p class="cxSub">Ces 4 codes remplacent le code de l'application pour <b>tous</b> les comptes de la console : première connexion, téléphone perdu ou oublié. Le mot de passe reste demandé. Ne les donnez qu'à l'équipe, et renouvelez-les quand quelqu'un la quitte.</p>
      <template v-if="codes"><div class="codes"><b v-for="k in codes.codes" :key="k" class="cxMono">{{ k }}</b></div>
        <p class="cxSub" style="margin:8px 0">En vigueur depuis le {{ fd(codes.updatedAt) }}{{ codes.updatedBy ? ' (' + codes.updatedBy + ')' : '' }}.</p>
        <button class="cxBtn" @click="renewCodes">Générer 4 nouveaux codes</button> <button class="cxLink" @click="codes = null">Masquer</button></template>
      <button v-else class="cxBtn primary" @click="showCodes"><AppIcon name="eye" :size="14" />Afficher les 4 codes</button>
    </div>
  </div>
</template>
<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import CTotpEnroll from './CTotpEnroll.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { fd, fdate, genPw } from './fmt.js';
const props = defineProps({ me: { type: Object, required: true } });
const emit = defineEmits(['me']);
const ui = useUi();
const rows = ref([]), add = ref(null), pw = ref({ old: '', n1: '' }), enroll = ref(false), codes = ref(null);
async function load() { if (!props.me.admin) return; try { rows.value = (await capi.get('/developers')).rows; } catch (e) { ui.error(e); } }
async function save() { if (await ui.run('…', () => capi.post('/developers', add.value))) { ui.toast(`Accès créé : ${add.value.Email} / ${add.value.Password}`); add.value = null; load(); } }
async function remove(d) { if (await ui.confirm('Retirer', `Retirer l'accès de ${d.Name} à la console ?`, 'Retirer', true)) { if (await ui.run('…', async () => { await capi.del('/developers/' + d.DevID); return true; })) load(); } }
async function changePw() { if (await ui.run('…', () => capi.post('/password', { oldPassword: pw.value.old, newPassword: pw.value.n1 }))) { pw.value = { old: '', n1: '' }; ui.toast('Mot de passe changé.'); } }
async function enrolled() { enroll.value = false; emit('me', { totp: true }); ui.toast('Téléphone enrôlé.'); load(); }
async function resetTotp(d) {
  if (!(await ui.confirm('Réinitialiser l\'Authenticator', `Le téléphone enrôlé de ${d.Name} ne sera plus accepté et ses sessions seront fermées. Le QR code lui sera proposé à sa prochaine connexion.`, 'Réinitialiser', true))) return;
  if (await ui.run('…', () => capi.post('/developers/' + d.DevID + '/totp-reset'))) { ui.toast('Authenticator réinitialisé : ' + d.Name + ' verra le QR code à sa prochaine connexion.'); load(); }
}
async function showCodes() { const r = await ui.run('…', () => capi.post('/default-codes/view')); if (r) codes.value = r; }
async function renewCodes() {
  if (!(await ui.confirm('Nouveaux codes', 'Les 4 codes actuels cesseront aussitôt de fonctionner pour toute l\'équipe.', 'Générer', true))) return;
  const r = await ui.run('…', () => capi.post('/default-codes/renew')); if (r) { codes.value = r; ui.toast('4 nouveaux codes en vigueur.'); }
}
onMounted(load);
</script>
<style scoped>.codes { display: flex; gap: 10px; flex-wrap: wrap; } .codes b { font-size: 20px; letter-spacing: 3px; background: #f0f5f6; border-radius: 9px; padding: 8px 14px; }</style>
