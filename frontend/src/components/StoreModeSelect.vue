<template>
  <div class="field">
    <label>Rangement des boîtes reçues <small style="color:var(--muted)" title="Le stock total est le même ; seule la répartition rayon / réserve change (voir Gestion des stocks).">ⓘ</small></label>
    <select :value="modelValue" @change="pick($event.target.value)">
      <option value="shelf">Tout au rayon</option>
      <option value="fill">Compléter le rayon, le reste en réserve</option>
      <option value="reserve">Tout en réserve</option>
    </select>
  </div>
</template>

<script setup>
// Choix mémorisé sur le poste : la pharmacie garde en général la même habitude de rangement.
const KEY = 'igs-store-mode';
defineProps({ modelValue: { type: String, default: 'shelf' } });
const emit = defineEmits(['update:modelValue']);
function pick(v) {
  try { localStorage.setItem(KEY, v); } catch (e) { /* stockage indisponible */ }
  emit('update:modelValue', v);
}
</script>
