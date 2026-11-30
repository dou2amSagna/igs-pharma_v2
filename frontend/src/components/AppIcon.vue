<template>
  <svg class="ic" :width="size" :height="size" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"
    stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" v-html="path" />
</template>

<script setup>
import { computed } from 'vue';
import { ICONS } from '../utils/icons.js';

const props = defineProps({ name: { type: String, default: 'info' }, size: { type: [Number, String], default: 18 } });
const path = computed(() => ICONS[props.name] || ICONS.info);
</script>
