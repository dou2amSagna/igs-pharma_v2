<template>
  <div v-if="compact" class="pageTools"><slot /></div>
  <div v-else class="pageHead">
    <div><h2>{{ title }}</h2><p>{{ sub }}</p></div>
    <div class="actions"><slot /></div>
  </div>
</template>

<script setup>
// compact : page affichée dans un onglet d'une autre page (ex. Achat / Approvisionnement) → seulement les boutons
defineProps({ title: String, sub: String, compact: Boolean });
</script>

<style scoped>
.pageTools { display: flex; gap: 8px; flex-wrap: wrap; justify-content: flex-end; margin: -4px 0 12px; }
.pageTools:empty { display: none; }
</style>
