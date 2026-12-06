<template>
  <!-- Logo officiel posé par la pharmacie dans public/payments/ (wave.png, orange-money.png, carte.png...) ; sinon une icône simple -->
  <span class="pmi" :style="{ width: size + 'px', height: size + 'px', background: img ? '#fff' : d.bg }" :title="mode">
    <img v-if="img" :src="img" :alt="mode" @error="img = ''">
    <svg v-else :width="size * 0.62" :height="size * 0.62" viewBox="0 0 24 24" fill="none" :stroke="d.fg" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" v-html="d.svg"></svg>
  </span>
</template>

<script setup>
import { ref, computed, watch } from 'vue';

const props = defineProps({ mode: { type: String, default: '' }, size: { type: Number, default: 28 } });
// icônes génériques (pas les logos des marques) aux couleurs reconnaissables
const ICONS = {
  'Espèces': { bg: '#2E7D4F', fg: '#fff', svg: '<rect x="2" y="6" width="20" height="12" rx="2"/><circle cx="12" cy="12" r="2.6"/><path d="M6 9.5v5M18 9.5v5"/>' },
  Wave: { bg: '#1DC8F0', fg: '#fff', svg: '<path d="M2 14c2.2 0 2.2-3 4.4-3s2.2 3 4.4 3 2.2-3 4.4-3 2.2 3 4.4 3"/><path d="M2 18.5c2.2 0 2.2-3 4.4-3s2.2 3 4.4 3 2.2-3 4.4-3 2.2 3 4.4 3" opacity=".6"/><path d="M12 3v6M9.5 6.5 12 9l2.5-2.5"/>' },
  'Orange Money': { bg: '#FF7900', fg: '#fff', svg: '<rect x="6" y="2" width="12" height="20" rx="2.5"/><path d="M10 18.5h4"/><path d="M9.5 9.5a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0" /><path d="M12 7v-1M12 13v-1"/>' },
  'Free Money': { bg: '#C8102E', fg: '#fff', svg: '<rect x="6" y="2" width="12" height="20" rx="2.5"/><path d="M10 18.5h4M12 7v6M9.5 10h5"/>' },
  'Carte bancaire': { bg: '#1B3A6B', fg: '#fff', svg: '<rect x="2" y="5" width="20" height="14" rx="2"/><path d="M2 10h20"/><path d="M6 15h4"/>' },
  'Avoir client': { bg: '#7A5BC7', fg: '#fff', svg: '<path d="M20 12v9H4v-9"/><path d="M2 7h20v5H2z"/><path d="M12 21V7"/><path d="M12 7H8a2 2 0 1 1 0-4c3 0 4 4 4 4zM12 7h4a2 2 0 1 0 0-4c-3 0-4 4-4 4z"/>' },
  'Crédit client': { bg: '#B0573C', fg: '#fff', svg: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>' },
  'Tiers payant': { bg: '#3F7C85', fg: '#fff', svg: '<path d="M12 2 4 5v6c0 5 3.5 9 8 11 4.5-2 8-6 8-11V5z"/>' },
  Virement: { bg: '#455A64', fg: '#fff', svg: '<path d="M3 10 12 4l9 6"/><path d="M5 10v8M19 10v8M9 10v8M15 10v8M3 20h18"/>' },
  'Chèque': { bg: '#5D6D7E', fg: '#fff', svg: '<rect x="2" y="6" width="20" height="12" rx="2"/><path d="M6 14h7M6 10h12"/>' }
};
const OTHER = { bg: '#8A9BA0', fg: '#fff', svg: '<circle cx="6" cy="12" r="1.5"/><circle cx="12" cy="12" r="1.5"/><circle cx="18" cy="12" r="1.5"/>' };
const d = computed(() => ICONS[props.mode] || OTHER);
const slug = (m) => m.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
const img = ref('');
watch(() => props.mode, (m) => { img.value = m ? '/payments/' + slug(m) + '.png' : ''; }, { immediate: true });
</script>

<style scoped>
.pmi { display: inline-flex; align-items: center; justify-content: center; border-radius: 8px; flex: none; overflow: hidden; box-shadow: 0 1px 2px rgba(0, 0, 0, .12); }
.pmi img { width: 100%; height: 100%; object-fit: contain; }
</style>
