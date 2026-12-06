<template>
  <AppModal title="Transférer vers un autre comptoir" icon="transfer" :z-index="65" @close="$emit('close')">
    <div class="field">
      <label>Déplacer la commande {{ orderId }} vers</label>
      <select v-model="target">
        <option value="">Choisir un comptoir...</option>
        <option v-for="t in free" :key="t.TableID" :value="t.TableNumber">{{ t.TableNumber }} - {{ t.Area }} ({{ statusLabel(t.Status) }})</option>
      </select>
    </div>
    <template #footer><button class="btn primary" @click="go"><AppIcon name="transfer" :size="15" />Transférer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { statusLabel } from '../utils/format.js';

const props = defineProps({ orderId: { type: String, required: true } });
const emit = defineEmits(['close', 'done']);
const pos = usePos();
const ui = useUi();
const target = ref('');
const tables = ref([]);
const free = computed(() => tables.value.filter((t) => t.Status !== 'Occupied'));
onMounted(async () => { const r = await ui.run('Chargement...', () => api.get('/tables/board')); if (r) tables.value = r.rows; });

async function go() {
  if (!target.value) { ui.toast('Choisissez un comptoir.', true); return; }
  const ok = await ui.run('Transfert...', () => api.post('/orders/' + encodeURIComponent(props.orderId) + '/transfer', { tableNumber: target.value }));
  if (ok) { ui.toast('Commande transférée.'); pos.invalidate(); emit('done'); }
}
</script>
