<template>
  <!-- « Personnel prévenu » : après un congé accordé, une avance versée, une paie validée, un salaire payé…
       le mail part automatiquement ; un bouton par personne pour l'informer aussi via WhatsApp. -->
  <AppModal v-if="cur" :title="cur.title" icon="mail" @close="next">
    <p class="fHint" style="margin-top:0">
      {{ mails }} mail(s) envoyé(s) automatiquement<template v-if="inApp"> · {{ inApp }} notification(s) dans l'application</template>.
      <template v-if="wa">Vous pouvez aussi prévenir par WhatsApp (message déjà rédigé).</template>
    </p>
    <div v-for="d in cur.rows" :key="d.EmployeeID" class="delivery">
      <div style="flex:1"><b>{{ d.Name }}</b><br>
        <small :style="{ color: d.EmailQueued ? 'var(--price)' : 'var(--muted)' }">{{ d.EmailQueued ? '✓ mail envoyé' : 'pas de mail (adresse absente ou refusée)' }}</small>
        <small v-if="d.InApp" style="color:var(--price)"> · ✓ notification</small>
        <small v-if="d.WhatsAppSent" style="color:var(--price)"> · ✓ WhatsApp envoyé automatiquement</small></div>
      <a v-if="d.WhatsAppURL" :href="d.WhatsAppURL" target="_blank" rel="noopener" class="btn sm wa" @click="sent[d.EmployeeID] = true"><AppIcon name="whatsapp" :size="14" />{{ sent[d.EmployeeID] || d.WhatsAppSent ? 'Renvoyer' : 'Informer via WhatsApp' }}</a>
      <small v-else class="fHint" style="margin:0">pas de numéro WhatsApp</small>
    </div>
    <template #footer><button class="btn primary" @click="next">{{ queue.length ? 'Suivant' : 'Terminé' }}</button></template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../AppIcon.vue';
import AppModal from '../AppModal.vue';

const cur = ref(null);
const queue = [];
const sent = reactive({});
const mails = computed(() => (cur.value ? cur.value.rows.filter((d) => d.EmailQueued).length : 0));
const inApp = computed(() => (cur.value ? cur.value.rows.filter((d) => d.InApp).length : 0));
const wa = computed(() => (cur.value ? cur.value.rows.some((d) => d.WhatsAppURL) : false));

function onNotified(e) { if (cur.value) queue.push(e.detail); else cur.value = e.detail; }
function next() { cur.value = queue.shift() || null; }
onMounted(() => window.addEventListener('igs-hr-notified', onNotified));
onBeforeUnmount(() => window.removeEventListener('igs-hr-notified', onNotified));
</script>

<style scoped>
.delivery { display: flex; align-items: center; gap: 10px; padding: 8px 0; border-bottom: 1px solid var(--line); }
.wa { background: #25D366; color: #fff; border: 0; text-decoration: none; display: inline-flex; align-items: center; gap: 6px; }
</style>
