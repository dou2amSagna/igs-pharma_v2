<template>
  <Teleport to="body">
    <template v-if="open">
      <div class="pfScrim" @click="$emit('close')"></div>
      <aside ref="panel" class="pfPanel" role="dialog" aria-modal="true" :aria-label="title" tabindex="-1">
        <div class="pfHead">
          <h3>{{ title }}<span v-if="active" class="pfBadge">{{ active }}</span></h3>
          <button type="button" class="pfX" title="Fermer" aria-label="Fermer les filtres" @click="$emit('close')">×</button>
        </div>
        <div class="pfBody">
          <button v-if="active" type="button" class="pfReset" @click="$emit('reset')">⊗ Réinitialiser les filtres</button>
          <slot />
        </div>
        <div class="pfFoot">
          <button type="button" class="btn secondary" :disabled="!active" @click="$emit('reset')">Réinitialiser</button>
          <button type="button" class="btn primary" @click="$emit('close')">Voir {{ count }} {{ noun }}</button>
        </div>
      </aside>
    </template>
  </Teleport>
</template>

<script setup>
// Panneau de filtres à droite (modèle IGS v2) : rubriques et interrupteurs fournis par la page (slot), compteur des
// lignes retenues en pied. Échap ou clic à côté ferme le panneau ; les filtres restent appliqués.
import { ref, watch, nextTick, onBeforeUnmount } from 'vue';

const props = defineProps({
  open: Boolean,
  title: { type: String, default: 'Filtres' },
  count: { type: Number, default: 0 },
  noun: { type: String, default: 'résultat(s)' },
  active: { type: Number, default: 0 }
});
const emit = defineEmits(['close', 'reset']);
const panel = ref(null);
const onKey = (e) => { if (e.key === 'Escape') emit('close'); };
watch(() => props.open, async (v) => {
  if (v) { document.addEventListener('keydown', onKey); await nextTick(); if (panel.value) panel.value.focus(); }
  else document.removeEventListener('keydown', onKey);
}, { immediate: true });
onBeforeUnmount(() => document.removeEventListener('keydown', onKey));
</script>
