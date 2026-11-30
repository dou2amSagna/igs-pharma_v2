<template>
  <!-- Demandes du personnel sur le planning : réponse notifiée par mail, bouton WhatsApp pour prévenir -->
  <div v-if="rows.length" class="card" style="margin-top:10px">
    <div class="cardHead"><h3><AppIcon name="users" :size="16" /> Demandes du personnel</h3><span v-if="pending" class="pill warn">{{ pending }} en attente</span></div>
    <div class="cardBody">
      <div v-for="r in rows.slice(0, showAll ? 100 : 6)" :key="r.RequestID" class="req">
        <div style="flex:1;min-width:200px">
          <b>{{ r.Name }}</b> · {{ r.Kind }}<template v-if="r.Date"> · {{ fmtDate(r.Date) }}</template>
          <div style="font-size:13px">{{ r.Message }}</div>
          <small v-if="r.Status !== 'Pending'" :style="{ color: r.Status === 'Approved' ? 'var(--price)' : 'var(--danger)' }">{{ r.Status === 'Approved' ? 'Acceptée' : 'Refusée' }}<template v-if="r.Answer"> : {{ r.Answer }}</template><template v-if="r.DecidedBy"> ({{ r.DecidedBy }})</template></small>
        </div>
        <template v-if="r.Status === 'Pending' && canWrite">
          <button class="btn secondary sm" @click="decide(r, true)">Accepter</button>
          <button class="btn ghost sm" @click="decide(r, false)">Refuser</button>
        </template>
        <a v-if="links[r.RequestID]" :href="links[r.RequestID]" target="_blank" rel="noopener" class="btn sm wa"><AppIcon name="whatsapp" :size="14" />Informer via WhatsApp</a>
      </div>
      <a v-if="rows.length > 6" href="#" class="fHint" @click.prevent="showAll = !showAll">{{ showAll ? 'Réduire' : 'Tout voir' }}</a>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import AppIcon from '../AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { fmtDate } from '../../utils/format.js';

defineProps({ canWrite: Boolean });
const emit = defineEmits(['changed']);
const ui = useUi();
const rows = ref([]), showAll = ref(false);
const links = reactive({});
const pending = computed(() => rows.value.filter((r) => r.Status === 'Pending').length);

async function load() { try { rows.value = (await api.get('/hr/planning/requests')).rows; } catch (e) { rows.value = []; } }
async function decide(r, accept) {
  const answer = await ui.prompt(accept ? 'Accepter la demande' : 'Refuser la demande', 'Réponse au salarié (facultatif, envoyée par mail)', '');
  if (answer === null) return;
  const res = await ui.run('Envoi de la réponse...', () => api.post('/hr/planning/requests/' + r.RequestID + '/decide', { accept, answer }));
  if (!res) return;
  if (res.request.delivery && res.request.delivery.WhatsAppURL) links[r.RequestID] = res.request.delivery.WhatsAppURL;
  ui.toast('Réponse envoyée' + (res.request.delivery && res.request.delivery.EmailQueued ? ' par mail' : '') + '.');
  await load();
  emit('changed');
}
onMounted(load);
defineExpose({ load });
</script>

<style scoped>
.req { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; padding: 8px 0; border-bottom: 1px solid var(--line); }
.wa { background: #25D366; color: #fff; border: 0; text-decoration: none; display: inline-flex; align-items: center; gap: 6px; }
</style>
