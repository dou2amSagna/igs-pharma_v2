<template>
  <div class="field"><label>Période</label>
    <select :value="preset" @change="pick($event.target.value)">
      <option v-for="p in PRESETS" :key="p.k" :value="p.k">{{ p.l }}</option><option value="">Période choisie</option>
    </select></div>
  <div class="field"><label>Du</label><input :value="from" type="date" :max="to || undefined" @change="set($event.target.value, to)"></div>
  <div class="field"><label>Au</label><input :value="to" type="date" :min="from || undefined" @change="set(from, $event.target.value)"></div>
</template>

<script setup>
// Période d'un registre (factures, proformas) : aujourd'hui par défaut ; tout changement recharge aussitôt la liste.
import { computed } from 'vue';
import { todayStr, addDays } from '../utils/format.js';

const props = defineProps({ from: { type: String, required: true }, to: { type: String, required: true } });
const emit = defineEmits(['change']);
const PRESETS = [
  { k: 'today', l: 'Aujourd\'hui', r: () => [todayStr(), todayStr()] }, { k: 'yesterday', l: 'Hier', r: () => [addDays(todayStr(), -1), addDays(todayStr(), -1)] },
  { k: '7d', l: '7 derniers jours', r: () => [addDays(todayStr(), -6), todayStr()] }, { k: 'month', l: 'Ce mois-ci', r: () => [todayStr().slice(0, 8) + '01', todayStr()] },
  { k: 'lastMonth', l: 'Mois dernier', r: () => { const e = addDays(todayStr().slice(0, 8) + '01', -1); return [e.slice(0, 8) + '01', e]; } },
  { k: 'year', l: 'Cette année', r: () => [todayStr().slice(0, 5) + '01-01', todayStr()] }
];
const preset = computed(() => (PRESETS.find((p) => { const [a, b] = p.r(); return a === props.from && b === props.to; }) || { k: '' }).k);
/** Bornes complètes et dans l'ordre : une date effacée ou inversée suit l'autre. */
function set(a, b) {
  let f = a || b || todayStr(), t = b || a || todayStr();
  if (f > t) { if (a !== props.from) t = f; else f = t; }
  if (f !== props.from || t !== props.to) emit('change', { from: f, to: t });
}
function pick(k) { const p = PRESETS.find((x) => x.k === k); if (p) set(...p.r()); }
</script>
