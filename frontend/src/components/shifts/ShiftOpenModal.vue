<template>
  <AppModal title="Ouvrir la caisse" icon="clock" @close="$emit('close')">
    <div class="field"><label>Équipe</label>
      <div class="teams">
        <button v-for="t in TEAMS" :key="t.code" type="button" class="teamBtn" :class="{ on: team === t.code }" @click="team = t.code">
          <AppIcon :name="t.icon" :size="15" />{{ t.label }}<small>{{ t.hours }}</small>
        </button>
      </div>
    </div>
    <p class="fHint" style="margin-top:0">Une seule caisse est ouverte à la fois pour la pharmacie : toute l'équipe y vend, chaque vente au nom de son vendeur. Comptez le fond de caisse billet par billet, pièce par pièce.<template v-if="drawer"> Il est resté <b>{{ m(drawer.amount) }}</b> dans votre tiroir à la dernière clôture : le fond compté y sera comparé.</template></p>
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
// équipe de la caisse (matin, soir, garde) : proposée selon l'heure, modifiable ; les ventes de la session la portent
const TEAMS = [
  { code: 'MATIN', label: 'Matin', hours: '8 h – 15 h', icon: 'sun' },
  { code: 'SOIR', label: 'Soir', hours: '15 h – 22 h', icon: 'clock' },
  { code: 'GARDE', label: 'Garde', hours: 'nuit, dimanche, férié', icon: 'moon' }
];
const h = new Date().getHours();
const team = ref(h >= 6 && h < 14 ? 'MATIN' : h >= 14 && h < 22 ? 'SOIR' : 'GARDE');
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
  if (!(await ui.confirm('Ouvrir la caisse', `Équipe : <b>${TEAMS.find((t) => t.code === team.value).label}</b><br>Fond de caisse compté : <b>${m(total.value)}</b><br><i>${cashWords(total.value)}</i>. Confirmer ?`, 'Ouvrir'))) return;
  busy.value = true;
  const r = await ui.run('Ouverture...', () => api.post('/shifts/open', { team: team.value, denominations: d.value, notes: notes.value }));
  busy.value = false;
  if (!r) {
    // un collègue vient peut-être d'ouvrir la caisse : on l'affiche, et on y vend
    const cur = await api.get('/shifts/current').catch(() => null);
    if (cur && cur.shift) { pos.openShift = cur.shift; emit('close'); }
    return;
  }
  pos.openShift = r.shift;
  ui.toast('Caisse ' + r.shift.ShiftID + ' ouverte.' + (r.openingGap ? ` Écart avec la dernière clôture : ${m(r.openingGap)}.` : ''));
  emit('opened', r.shift);
}
</script>

<style scoped>
.words { margin: 2px 0 6px; font-style: italic; text-align: right; }
.teams { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; }
.teamBtn { display: flex; flex-direction: column; align-items: center; gap: 2px; padding: 8px 6px; border: 1px solid var(--line); border-radius: 10px; background: var(--card); color: var(--ink); font-weight: 600; cursor: pointer; }
.teamBtn small { font-weight: 400; color: var(--muted); font-size: 11px; }
.teamBtn.on { border-color: var(--brand); background: var(--soft); color: var(--brand); box-shadow: 0 0 0 1px var(--brand) inset; }
</style>
