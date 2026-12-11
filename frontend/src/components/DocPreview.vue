<template>
  <div class="dpScroll" :style="{ maxHeight }">
    <div ref="box" class="dpBox" :style="{ height: Math.ceil(h * scale) + 'px' }">
      <iframe ref="fr" :srcdoc="html" :title="title" tabindex="-1" :style="{ width: width + 'px', height: h + 'px', transform: 'translateX(-50%) scale(' + scale + ')' }" @load="measure"></iframe>
    </div>
  </div>
</template>

<script setup>
// Aperçu fidèle d'un document imprimable (reçu, facture, proforma, planche d'étiquettes) : le HTML d'impression est
// affiché dans un cadre réduit à la largeur disponible.
import { ref, onMounted, onBeforeUnmount, watch } from 'vue';

const props = defineProps({
  html: { type: String, required: true },
  width: { type: Number, default: 820 }, // largeur réelle du document en pixels (A4 ≈ 794)
  maxHeight: { type: String, default: '62vh' },
  title: { type: String, default: 'Aperçu du document' }
});
const box = ref(null);
const fr = ref(null);
const scale = ref(1);
const h = ref(300);
let ro = null;

function fitWidth() { if (box.value) scale.value = Math.min(1, (box.value.clientWidth || props.width) / props.width); }
function measure() {
  try {
    const d = fr.value && fr.value.contentDocument;
    if (d && d.documentElement) h.value = Math.max(200, d.documentElement.scrollHeight);
  } catch (e) { /* cadre inaccessible : hauteur par défaut */ }
  fitWidth();
}
watch(() => props.html, () => { h.value = 300; });
onMounted(() => { fitWidth(); if (window.ResizeObserver) { ro = new ResizeObserver(fitWidth); ro.observe(box.value); } });
onBeforeUnmount(() => { if (ro) ro.disconnect(); });
</script>

<style scoped>
.dpScroll { overflow: auto; border: 1px solid var(--line); border-radius: 12px; background: #e9edf0; }
.dpBox { position: relative; overflow: hidden; width: 100%; }
.dpBox iframe { position: absolute; left: 50%; top: 0; border: 0; background: transparent; transform-origin: top center; }
</style>
