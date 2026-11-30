<template>
  <Teleport to="body">
    <div class="modalBack" :style="{ zIndex }" @mousedown.self="onBackdrop">
      <div class="modal" :class="size">
        <div class="modalHead">
          <h3><AppIcon :name="icon" :size="19" />{{ title }}</h3>
          <button class="x" type="button" @click="$emit('close')"><AppIcon name="x" :size="16" /></button>
        </div>
        <div class="modalBody"><slot /></div>
        <div v-if="$slots.footer" class="modalFoot"><slot name="footer" /></div>
      </div>
    </div>
  </Teleport>
</template>

<script setup>
import { onMounted, onBeforeUnmount } from 'vue';
import AppIcon from './AppIcon.vue';

const props = defineProps({
  title: { type: String, default: '' },
  icon: { type: String, default: 'edit' },
  size: { type: String, default: '' }, // '' | 'lg' | 'xl'
  sticky: { type: Boolean, default: false }, // ne se ferme pas en cliquant à côté
  zIndex: { type: Number, default: 60 }
});
const emit = defineEmits(['close']);

const myId = Symbol('modal');
const stack = () => (window.__modalStack = window.__modalStack || []);
const onBackdrop = () => { if (!props.sticky) emit('close'); };
const onKey = (e) => {
  // seule la modale la plus haute réagit à Échap
  const st = stack();
  if (e.key === 'Escape' && st[st.length - 1] === myId) { e.stopPropagation(); emit('close'); }
};
onMounted(() => { stack().push(myId); document.addEventListener('keydown', onKey); });
onBeforeUnmount(() => {
  const st = stack();
  const i = st.indexOf(myId);
  if (i !== -1) st.splice(i, 1);
  document.removeEventListener('keydown', onKey);
});
</script>
