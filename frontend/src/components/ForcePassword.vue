<template>
  <!-- Mot de passe provisoire : changement obligatoire avant d'utiliser l'application (le serveur ne donne aucun droit avant) -->
  <AppModal v-if="session.user && session.user.mustChangePassword" title="Choisissez votre mot de passe" icon="lock" @close="() => {}">
    <p class="fHint" style="margin-top:0">Vous êtes connecté avec un mot de passe provisoire. Choisissez votre mot de passe personnel pour accéder à vos menus.</p>
    <div class="field"><label>Mot de passe provisoire</label><input v-model="old" type="password" autocomplete="current-password"></div>
    <div class="field"><label>Nouveau mot de passe</label><input v-model="n1" type="password" autocomplete="new-password"><small class="fHint">8 caractères minimum, avec au moins une lettre et un chiffre.</small></div>
    <div class="field"><label>Confirmez</label><input v-model="n2" type="password" autocomplete="new-password" @keyup.enter="save"></div>
    <p v-if="err" style="color:var(--danger,#b42318);margin:0">{{ err }}</p>
    <template #footer>
      <button class="btn secondary" @click="logout">Se déconnecter</button>
      <button class="btn primary" :disabled="busy" @click="save">Enregistrer</button>
    </template>
  </AppModal>
</template>

<script setup>
import { ref } from 'vue';
import { useRouter } from 'vue-router';
import AppModal from './AppModal.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';

const session = useSession(), ui = useUi(), router = useRouter();
const old = ref(''), n1 = ref(''), n2 = ref(''), err = ref(''), busy = ref(false);
async function save() {
  err.value = '';
  if (!old.value) { err.value = 'Saisissez le mot de passe provisoire.'; return; }
  if (n1.value.length < 8 || !/[A-Za-z]/.test(n1.value) || !/\d/.test(n1.value)) { err.value = 'Le mot de passe doit contenir au moins 8 caractères, dont une lettre et un chiffre.'; return; }
  if (n1.value !== n2.value) { err.value = 'Les deux saisies ne correspondent pas.'; return; }
  busy.value = true;
  try {
    await session.changePassword(old.value, n1.value);
    old.value = n1.value = n2.value = '';
    ui.toast('Mot de passe enregistré.');
    router.replace('/');
  } catch (e) { err.value = e.message; } finally { busy.value = false; }
}
async function logout() { await session.logout(); router.replace('/login'); }
</script>
