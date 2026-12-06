<template>
  <div class="denoms">
    <label v-for="k in DENOMS" :key="k" class="denom">
      <span>{{ m(k) }}</span>
      <input type="number" min="0" step="1" inputmode="numeric" :value="modelValue[k] || ''" placeholder="0" @input="set(k, $event.target.value)">
      <small>{{ m(k * num(modelValue[k])) }}</small>
    </label>
  </div>
</template>

<script setup>
// Grille de comptage : billets et pièces FCFA, quantité par coupure.
import { DENOMS } from '../../utils/cash.js';
import { num } from '../../utils/format.js';

const props = defineProps({ modelValue: { type: Object, required: true }, m: { type: Function, required: true } });
const emit = defineEmits(['update:modelValue']);
const set = (k, v) => emit('update:modelValue', { ...props.modelValue, [k]: v === '' ? '' : Math.max(0, Math.floor(Number(v))) });
</script>

<style scoped>
.denoms { display: grid; grid-template-columns: repeat(auto-fill, minmax(118px, 1fr)); gap: 8px; }
.denom { display: grid; gap: 3px; background: var(--softer); border: 1px solid var(--line); border-radius: 10px; padding: 7px 8px; font-size: 12px; font-weight: 700; }
.denom input { padding: 6px 8px; font-size: 14px; font-weight: 800; }
.denom small { color: var(--muted); font-weight: 600; }
</style>
