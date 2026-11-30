<template>
  <figure class="hb">
    <figcaption v-if="title"><b>{{ title }}</b><small v-if="subtitle"> {{ subtitle }}</small></figcaption>
    <p v-if="!items.length" class="fHint">{{ empty }}</p>
    <div v-for="it in items" :key="it.label" class="hbRow" :title="it.label + ' : ' + fmt(it.value) + (it.note ? ' · ' + it.note : '')">
      <span class="hbL">{{ it.label }}</span>
      <span class="hbTrack"><span class="hbBar" :style="{ width: Math.max(2, (it.value / max) * 100) + '%' }"></span></span>
      <b class="hbV">{{ fmt(it.value) }}<small v-if="it.note"> {{ it.note }}</small></b>
    </div>
  </figure>
</template>

<script setup>
import { computed } from 'vue';
// Barres horizontales (une seule teinte) : répartition par catégorie, valeur écrite au bout de chaque barre.
const props = defineProps({ title: String, subtitle: String, items: { type: Array, default: () => [] }, empty: { type: String, default: 'Rien à afficher.' }, format: { type: Function, default: (v) => String(Math.round((Number(v) || 0) * 10) / 10).replace('.', ',') } });
const max = computed(() => Math.max(1, ...props.items.map((x) => Number(x.value) || 0)));
const fmt = (v) => props.format(v);
</script>

<style scoped>
.hb { margin: 0; display: grid; gap: 7px; --c1: #257de0; }
:global([data-theme='dark']) .hb { --c1: #338ced; }
figcaption small { color: var(--muted); }
.hbRow { display: grid; grid-template-columns: minmax(90px, 38%) 1fr auto; gap: 8px; align-items: center; font-size: 12.5px; }
.hbL { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--ink); }
.hbTrack { height: 10px; border-radius: 5px; background: var(--softer); overflow: hidden; }
.hbBar { display: block; height: 100%; border-radius: 0 4px 4px 0; background: var(--c1); }
.hbV { font-size: 12.5px; white-space: nowrap; }
.hbV small { color: var(--muted); font-weight: 500; }
</style>
