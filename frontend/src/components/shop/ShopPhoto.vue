<template>
  <label class="shPh" :class="{ busy }" :title="product.imageMediaId ? 'Changer la photo' : 'Ajouter une photo'">
    <span class="shPhImg"><ProductImage :url="product.imageMediaId ? '/api/v1/media/' + product.imageMediaId + '/content' : ''" :category="product.category" :icon-size="18" /></span>
    <span class="shPhTxt"><AppIcon name="camera" :size="12" />{{ busy ? 'Envoi…' : product.imageMediaId ? 'Changer' : 'Ajouter' }}</span>
    <input type="file" accept="image/*" class="srOnly" :disabled="busy" :aria-label="'Photo de ' + product.name" @change="pick">
  </label>
</template>

<script setup>
/** Photo d'un produit, à voir ou à remplacer (fichier ou appareil photo) ; réduite avant l'envoi : les clients la chargent sur mobile. */
import { ref } from 'vue';
import AppIcon from '../AppIcon.vue';
import ProductImage from '../ProductImage.vue';
import { useUi } from '../../stores/ui.js';
import { usePos } from '../../stores/pos.js';
import { java } from '../../api.js';
import { readImage } from '../../utils/officeDoc.js';

const props = defineProps({ product: { type: Object, required: true }, shopId: { type: String, required: true } });
const emit = defineEmits(['done']);
const ui = useUi();
const pos = usePos();
const busy = ref(false);
async function pick(e) {
  const f = e.target.files && e.target.files[0]; e.target.value = '';
  if (!f) return;
  busy.value = true;
  try {
    const blob = await (await fetch(await readImage(f, 900, 'image/jpeg', 0.82))).blob();
    const form = new FormData();
    form.append('file', blob, 'photo.jpg');
    emit('done', await java.post('/shop/products/' + props.product.id + '/image?shopId=' + props.shopId, undefined, { form }));
    pos.invalidate();
    ui.toast('Photo enregistrée.');
  } catch (x) { ui.error(x); }
  busy.value = false;
}
</script>

<style scoped>
.shPh { display: inline-flex; flex-direction: column; align-items: center; gap: 2px; cursor: pointer; width: 62px; }
.shPh.busy { opacity: .6; }
.shPhImg { width: 46px; height: 46px; border-radius: 10px; overflow: hidden; background: var(--softer); display: flex; }
.shPhImg :deep(img) { width: 100%; height: 100%; object-fit: cover; }
.shPhImg :deep(.ph) { display: flex; align-items: center; justify-content: center; width: 100%; height: 100%; color: #fff; }
.shPhTxt { display: inline-flex; gap: 3px; align-items: center; font-size: 11px; color: var(--muted); }
.shPh:hover .shPhTxt, .shPh:focus-within .shPhTxt { color: var(--ink); text-decoration: underline; }
</style>
