<template>
  <div class="card"><div class="cardHead"><h3><AppIcon name="alert" :size="16" /> Relevés à la clôture de caisse</h3></div><div class="cardBody">
    <p class="fHint" style="margin-top:0">Relevés saisis par le caissier à chaque clôture. Une valeur hors plage vous est signalée. Décochez « Obligatoire » pour un relevé que la pharmacie ne peut pas faire.</p>
    <div v-if="!rows" class="skel" style="height:160px"></div>
    <p v-else-if="!rows.length" class="fHint">Aucun type de relevé.</p>
    <template v-else>
      <div v-for="t in rows" :key="t.id" class="rtRow" :class="{ off: !t.active }">
        <div class="rtHead"><b>{{ t.label }}</b><span class="unit">{{ t.unit }}</span></div>
        <div class="rtCtl">
          <label class="mini">Min<input v-model="t.minValue" type="number" step="any" :aria-label="'Minimum ' + t.label"></label>
          <label class="mini">Max<input v-model="t.maxValue" type="number" step="any" :aria-label="'Maximum ' + t.label"></label>
          <label class="chk"><input v-model="t.active" type="checkbox">Actif</label>
          <label class="chk"><input v-model="t.requiredAtClose" type="checkbox" :disabled="!t.active">Obligatoire</label>
        </div>
      </div>
      <button class="btn secondary sm" style="margin-top:8px" :disabled="!dirty.length" @click="save"><AppIcon name="check" :size="13" />Enregistrer les relevés{{ dirty.length ? ' (' + dirty.length + ')' : '' }}</button>
    </template>
  </div></div>
</template>

<script setup>
// Paramètres → types de relevés de conservation (plage, actif, obligatoire à la clôture de caisse).
import { ref, computed, onMounted } from 'vue';
import AppIcon from './AppIcon.vue';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';

const ui = useUi();
const rows = ref(null);
let saved = {};
const norm = (v) => (v === '' || v === null || v === undefined ? '' : String(Number(v)));
const key = (t) => [norm(t.minValue), norm(t.maxValue), !!t.active, !!t.active && !!t.requiredAtClose].join('|');
const dirty = computed(() => (rows.value || []).filter((t) => key(t) !== saved[t.id]));

async function load() {
  const r = await api.get('/settings/reading-types').catch(() => null);
  rows.value = r ? r.rows.map((t) => ({ ...t, minValue: t.minValue ?? '', maxValue: t.maxValue ?? '' })) : [];
  saved = Object.fromEntries(rows.value.map((t) => [t.id, key(t)]));
}
async function save() {
  const list = dirty.value;
  const ok = await ui.run('Enregistrement des relevés...', async () => {
    for (const t of list) await api.put('/settings/reading-types/' + t.id, { ...t, requiredAtClose: t.active && t.requiredAtClose });
    return true;
  });
  if (ok) { ui.toast('Relevés enregistrés.'); await load(); }
}
onMounted(load);
</script>

<style scoped>
.rtRow { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; padding: 7px 0; border-bottom: 1px solid var(--line); }
.rtRow.off .rtHead { opacity: .55; }
.rtHead { display: flex; align-items: baseline; gap: 6px; font-size: 13px; }
.unit { color: var(--muted); font-size: 11.5px; }
.rtCtl { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.mini { display: flex; align-items: center; gap: 4px; font-size: 11.5px; color: var(--muted); font-weight: 600; }
.mini input { width: 64px; padding: 4px 6px; font-size: 12.5px; }
.chk { display: flex; align-items: center; gap: 4px; font-size: 12px; font-weight: 600; }
</style>
