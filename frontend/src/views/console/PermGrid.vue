<template>
  <!-- Grille des droits, regroupés par module ; v-model : liste des codes accordés -->
  <div class="pg">
    <div class="pgTools">
      <input v-model="q" type="search" placeholder="Filtrer les droits…">
      <span class="cxSub">{{ modelValue.length }} droit(s) sur {{ perms.length }}</span>
    </div>
    <div v-for="(list, mod) in groups" :key="mod" class="pgMod">
      <div class="pgHead">
        <b>{{ mod }}</b>
        <span v-if="!readonly" class="pgAll">
          <button type="button" class="cxLink" @click="setAll(list, true)">tout</button> ·
          <button type="button" class="cxLink" @click="setAll(list, false)">aucun</button>
        </span>
      </div>
      <label v-for="p in list" :key="p.code" class="cxChk pgItem" :class="{ off: readonly }">
        <input type="checkbox" :checked="modelValue.includes(p.code)" :disabled="readonly" @change="toggle(p.code, $event.target.checked)">
        <span>{{ p.description }} <small class="cxMono">{{ p.code }}</small><small v-if="p.mobileAllowed" class="pgMob">mobile</small></span>
      </label>
    </div>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue';

const props = defineProps({ perms: { type: Array, required: true }, modelValue: { type: Array, required: true }, readonly: Boolean });
const emit = defineEmits(['update:modelValue']);
const q = ref('');
const groups = computed(() => {
  const s = q.value.toLowerCase().trim();
  const out = {};
  props.perms.filter((p) => !s || (p.description + ' ' + p.code + ' ' + p.module).toLowerCase().includes(s))
    .forEach((p) => { (out[p.module] = out[p.module] || []).push(p); });
  return out;
});
function toggle(code, on) {
  const set = new Set(props.modelValue);
  if (on) set.add(code); else set.delete(code);
  emit('update:modelValue', [...set]);
}
function setAll(list, on) {
  const set = new Set(props.modelValue);
  list.forEach((p) => (on ? set.add(p.code) : set.delete(p.code)));
  emit('update:modelValue', [...set]);
}
</script>

<style scoped>
.pg { display: grid; gap: 10px; }
.pgTools { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.pgTools input { max-width: 280px; }
.pgMod { border: 1px solid #e4ecee; border-radius: 10px; padding: 8px 12px; }
.pgHead { display: flex; justify-content: space-between; align-items: center; margin-bottom: 4px; }
.pgAll { font-size: 12px; }
.pgItem { padding: 3px 0; }
.pgItem small { margin-left: 6px; color: #7b8a90; }
.pgMob { background: #e7f3ec; color: #2e7b52 !important; border-radius: 6px; padding: 0 5px; }
.off { cursor: default; opacity: .85; }
</style>
