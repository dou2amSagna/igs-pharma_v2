<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Développeurs</h1><button class="cxBtn primary" @click="add = { Name: '', Email: '', Password: genPw() + genPw().slice(0, 4) }"><AppIcon name="plus" :size="14" />Ajouter un développeur</button></div>
    <div class="cxCard">
      <p class="cxSub">Les personnes qui ont accès à la console. Chacune peut en ajouter ou en retirer d'autres ; on ne peut pas se retirer soi-même, et il reste toujours au moins un développeur.</p>
      <div v-if="add" class="cxForm" style="margin-bottom:12px;padding:12px;background:#f7fafa;border-radius:10px">
        <div class="field"><label>Nom</label><input v-model="add.Name"></div><div class="field"><label>Adresse e-mail</label><input v-model="add.Email" type="email"></div>
        <div class="field"><label>Mot de passe provisoire (à changer à la première connexion)</label><input v-model="add.Password"></div>
        <div style="align-self:end"><button class="cxBtn primary" @click="save">Ajouter</button> <button class="cxBtn" @click="add = null">Annuler</button></div>
      </div>
      <table class="cxTable"><thead><tr><th>Nom</th><th>Accès depuis</th><th>Dernière connexion</th><th></th></tr></thead>
        <tbody><tr v-for="d in rows" :key="d.DevID"><td><b>{{ d.Name }}{{ d.DevID === me.id ? ' (vous)' : '' }}</b><small>{{ d.Email || d.Username }}</small></td><td>{{ fdate(d.CreatedAt) }}</td>
          <td>{{ d.LastLogin ? fd(d.LastLogin) : 'jamais' }}<small v-if="d.TotpOn === 'YES'">double authentification</small><small v-if="d.MustChange === 'YES'">mot de passe provisoire</small></td>
          <td><button v-if="d.DevID !== me.id" class="cxLink bad" @click="remove(d)">Retirer</button></td></tr></tbody></table>
    </div>
    <div class="cxCard"><h2>Mon mot de passe</h2>
      <div class="cxForm"><div class="field"><label>Mot de passe actuel</label><input v-model="pw.old" type="password"></div><div class="field"><label>Nouveau mot de passe</label><input v-model="pw.n1" type="password" placeholder="10 caractères minimum"></div></div>
      <button class="cxBtn primary" style="margin-top:10px" @click="changePw">Changer mon mot de passe</button>
    </div>
    <div class="cxCard"><div class="cxCardHead"><h2>Double authentification</h2><span class="cxPill" :class="me.totp ? 'ok' : ''">{{ me.totp ? 'Activée' : 'Désactivée' }}</span></div>
      <p class="cxSub">Après le mot de passe, un code à 6 chiffres affiché par une application sur votre téléphone (Google Authenticator, Microsoft Authenticator, Authy…). Quelqu'un qui aurait votre mot de passe ne peut pas entrer sans votre téléphone.</p>
      <template v-if="!me.totp">
        <button v-if="!setup" class="cxBtn primary" @click="startTotp"><AppIcon name="shield" :size="14" />Activer la double authentification</button>
        <div v-else class="totp">
          <canvas ref="qrEl"></canvas>
          <div><p>1. Scannez le QR code avec l'application (ou saisissez la clé : <span class="cxMono">{{ setup.secret }}</span>).</p><p>2. Tapez le code à 6 chiffres affiché :</p>
            <div style="display:flex;gap:8px"><input v-model="code" inputmode="numeric" maxlength="6" style="width:120px"><button class="cxBtn primary" @click="enableTotp">Activer</button><button class="cxBtn" @click="setup = null">Annuler</button></div></div>
        </div>
      </template>
      <div v-else style="display:flex;gap:8px;align-items:center"><input v-model="dpw" type="password" placeholder="Votre mot de passe" style="width:220px"><button class="cxBtn danger" @click="disableTotp">Désactiver</button></div>
    </div>
  </div>
</template>
<script setup>
import { ref, nextTick, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { fd, fdate, genPw } from './fmt.js';
const props = defineProps({ me: { type: Object, required: true } });
const emit = defineEmits(['me']);
const ui = useUi();
const rows = ref([]), add = ref(null), pw = ref({ old: '', n1: '' }), setup = ref(null), code = ref(''), qrEl = ref(null), dpw = ref('');
async function load() { try { rows.value = (await capi.get('/developers')).rows; } catch (e) { ui.error(e); } }
async function save() { if (await ui.run('…', () => capi.post('/developers', add.value))) { ui.toast(`Accès créé : ${add.value.Email} / ${add.value.Password}`); add.value = null; load(); } }
async function remove(d) { if (await ui.confirm('Retirer', `Retirer l'accès de ${d.Name} à la console ?`, 'Retirer', true)) { if (await ui.run('…', async () => { await capi.del('/developers/' + d.DevID); return true; })) load(); } }
async function changePw() { if (await ui.run('…', () => capi.post('/password', { oldPassword: pw.value.old, newPassword: pw.value.n1 }))) { pw.value = { old: '', n1: '' }; ui.toast('Mot de passe changé.'); } }
async function startTotp() {
  const r = await ui.run('…', () => capi.post('/totp/setup')); if (!r) return;
  setup.value = r; await nextTick();
  try { const QR = await import('qrcode'); await QR.toCanvas(qrEl.value, r.url, { width: 180, margin: 1 }); } catch (e) { /* la clé reste affichée */ }
}
async function enableTotp() { if (await ui.run('…', () => capi.post('/totp/enable', { code: code.value }))) { setup.value = null; code.value = ''; emit('me', { totp: true }); ui.toast('Double authentification activée.'); load(); } }
async function disableTotp() { if (await ui.run('…', () => capi.post('/totp/disable', { password: dpw.value }))) { dpw.value = ''; emit('me', { totp: false }); ui.toast('Double authentification désactivée.'); load(); } }
onMounted(load);
</script>
<style scoped>.totp { display: flex; gap: 16px; align-items: flex-start; flex-wrap: wrap; } .totp p { margin: 0 0 8px; }</style>
