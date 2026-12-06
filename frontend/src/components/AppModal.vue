<template>
  <Teleport to="body">
    <div class="modalBack" :style="{ zIndex }" @mousedown.self="onBackdrop">
      <div ref="box" class="modal" :class="size" role="dialog" aria-modal="true" :aria-labelledby="headId" tabindex="-1">
        <div class="modalHead">
          <h3 :id="headId"><AppIcon :name="icon" :size="19" />{{ title }}</h3>
          <button class="x" type="button" aria-label="Fermer" title="Fermer" @click="$emit('close')"><AppIcon name="x" :size="16" /></button>
        </div>
        <div class="modalBody"><slot /></div>
        <div v-if="$slots.footer" class="modalFoot"><slot name="footer" /></div>
      </div>
    </div>
  </Teleport>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount, nextTick } from 'vue';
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
const headId = 'mh' + Math.random().toString(36).slice(2, 9);
const box = ref(null);
let opener = null; // élément qui avait le focus : il le retrouve à la fermeture
const stack = () => (window.__modalStack = window.__modalStack || []);
const onBackdrop = () => { if (!props.sticky) emit('close'); };
const onKey = (e) => {
  // seule la modale la plus haute réagit à Échap
  const st = stack();
  if (e.key === 'Escape' && st[st.length - 1] === myId) { e.stopPropagation(); emit('close'); }
};
onMounted(async () => {
  stack().push(myId);
  document.addEventListener('keydown', onKey);
  opener = document.activeElement;
  await nextTick();
  // focus dans la fenêtre : premier champ, sinon la fenêtre elle-même (lecteurs d'écran, clavier)
  const el = box.value && (box.value.querySelector('.modalBody input:not([type=hidden]):not([disabled]), .modalBody select, .modalBody textarea') || box.value);
  if (el && !box.value.contains(document.activeElement)) el.focus({ preventScroll: true });
});
onBeforeUnmount(() => {
  const st = stack();
  const i = st.indexOf(myId);
  if (i !== -1) st.splice(i, 1);
  document.removeEventListener('keydown', onKey);
  if (opener && typeof opener.focus === 'function' && document.contains(opener)) opener.focus({ preventScroll: true });
});
</script>
