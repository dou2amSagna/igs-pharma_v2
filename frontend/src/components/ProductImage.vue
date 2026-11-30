<template>
  <img v-if="url && !broken" :src="assetUrl(url)" loading="lazy" alt="" @error="broken = true">
  <div v-else class="ph" :style="{ background: `linear-gradient(135deg,${c1},${c2})` }"><AppIcon :name="icon" :size="iconSize" /></div>
</template>

<script setup>
import { ref, computed, watch } from 'vue';
import AppIcon from './AppIcon.vue';
import { ICONS } from '../utils/icons.js';
import { assetUrl } from '../utils/format.js';
import { usePos } from '../stores/pos.js';

const props = defineProps({ url: String, category: String, iconSize: { type: Number, default: 38 } });
const broken = ref(false);
watch(() => props.url, () => { broken.value = false; });
const COLORS = ['#1B475D', '#8EBD9D', '#B4BD62', '#FAD564', '#4F6B8A', '#2E7A8A'];
const pos = usePos();
const icon = computed(() => { const c = pos.categories.find((x) => x.CategoryName === props.category); return c && ICONS[c.Icon] ? c.Icon : 'pill'; });
const idx = computed(() => String(props.category || '').split('').reduce((a, ch) => a + ch.charCodeAt(0), 0) % COLORS.length);
const c1 = computed(() => COLORS[idx.value]);
const c2 = computed(() => COLORS[(idx.value + 2) % COLORS.length]);
</script>
