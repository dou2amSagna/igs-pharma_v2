<template>
  <span class="pill" :class="pillClass(status)">{{ statusLabel(status) }}</span>
</template>

<script setup>
import { pillClass, statusLabel } from '../utils/format.js';
defineProps({ status: { type: String, default: '' } });
</script>
