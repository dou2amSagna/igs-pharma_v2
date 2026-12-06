<template>
  <AppModal title="Ouvrir ma caisse" icon="clock" @close="$emit('close')">
    <p class="fHint" style="margin-top:0">Comptez le fond de caisse billet par billet, pièce par pièce.<template v-if="drawer"> Il est resté <b>{{ m(drawer.amount) }}</b> dans votre tiroir à la dernière clôture : le fond compté y sera comparé.</template></p>
    <DenomGrid v-model="d" :m="m" />
    <div class="tRow grand" style="margin-top:10px"><span class="tl">Fond compté</span><span>{{ m(total) }}</span></div>
    <p class="fHint words">{{ cashWords(total) }}</p>
    <div class="field"><label>Notes</label><input v-model="notes" type="text"></div>
    <template #footer><button class="btn primary" :disabled="busy" @click="doOpen"><AppIcon name="check" :size="15" />Ouvrir</button></template>
  </AppModal>
</template>

<script setup>
// Ouverture de caisse : fond compté coupure par coupure, avec confirmation (page Caisse & sessions et page de vente).
import { ref, computed, onMounted } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import DenomGrid from './DenomGrid.vue';
import { useSession } from '../../stores/session.js';
import { usePos } from '../../stores/pos.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { money } from '../../utils/format.js';
import { denomTotal, cashWords } from '../../utils/cash.js';

const emit = defineEmits(['close', 'opened']);
const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const d = ref({});
const notes = ref('');
const drawer = ref(null);
const busy = ref(false);
const total = computed(() => denomTotal(d.value));

onMounted(async () => {
  // option « espèces gardées dans le tiroir » : rappel de ce qui y est resté
  if (String(session.settings.KeepCashInDrawer || '').toUpperCase() === 'YES') {
    const x = await api.get('/shifts/my-drawer').catch(() => null);
    drawer.value = x && x.drawer;
  }
});

async function doOpen() {
  if (!(await ui.confirm('Ouvrir la caisse', `Fond de caisse compté : <b>${m(total.value)}</b><br><i>${cashWords(total.value)}</i>. Confirmer ?`, 'Ouvrir'))) return;
  busy.value = true;
  const r = await ui.run('Ouverture...', () => api.post('/shifts/open', { denominations: d.value, notes: notes.value }));
  busy.value = false;
  if (!r) return;
  pos.openShift = r.shift;
  ui.toast('Caisse ' + r.shift.ShiftID + ' ouverte.' + (r.openingGap ? ` Écart avec la dernière clôture : ${m(r.openingGap)}.` : ''));
  emit('opened', r.shift);
}
</script>

<style scoped>
.words { margin: 2px 0 6px; font-style: italic; text-align: right; }
</style>
