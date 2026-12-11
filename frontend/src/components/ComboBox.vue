<template>
  <div ref="root" class="combo">
    <input class="comboInput" :value="modelValue" :placeholder="placeholder" autocomplete="off" @focus="open = true; hl = -1"
      @input="onInput" @keydown.down.prevent="move(1)" @keydown.up.prevent="move(-1)" @keydown.enter.prevent="pickHl" @keydown.esc.stop="open = false">
    <span class="comboCaret"><AppIcon name="chevd" :size="15" /></span>
    <div class="comboMenu" :class="{ open }">
      <div class="comboList">
        <div v-for="(o, i) in filtered" :key="i" class="comboOpt" :class="{ sel: o.label === modelValue, hl: i === hl }" @mousedown.prevent="pick(o)">
          <AppIcon v-if="o.label === modelValue" name="check" :size="14" /><span>{{ o.label }}</span>
        </div>
        <div v-if="!filtered.length" class="comboEmpty">{{ free ? 'Aucune suggestion : la valeur saisie sera utilisée' : 'Aucun résultat' }}</div>
        <div v-if="create && query.trim()" class="comboOpt comboCreate" @mousedown.prevent="doCreate"><AppIcon name="plus" :size="14" /><span>{{ create }} « {{ query.trim() }} »</span></div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from './AppIcon.vue';
import { fold, searchWords, matchesAll } from '../utils/search.js';

// options : tableau de chaînes ou d'objets { label, ... }. Saisie libre autorisée si free = true.
// create : libellé d'une dernière option « <create> « texte saisi » » (événement create avec le texte), ex. créer une fiche absente.
const props = defineProps({
  modelValue: { type: [String, Number], default: '' },
  options: { type: Array, default: () => [] },
  placeholder: { type: String, default: 'Choisir ou rechercher...' },
  free: { type: Boolean, default: true },
  create: { type: String, default: '' }
});
const emit = defineEmits(['update:modelValue', 'pick', 'create']);
const root = ref(null);
const open = ref(false);
const query = ref('');
const hl = ref(-1);

// texte de recherche de chaque option calculé une fois (sans accents) ; chaque mot saisi doit s'y trouver
const opts = computed(() => props.options.map((o) => (typeof o === 'object' ? o : { label: String(o) })));
const keys = computed(() => opts.value.map((o) => fold(o.label)));
const filtered = computed(() => {
  const words = searchWords(query.value);
  if (!words.length) return opts.value.slice(0, 250);
  const out = [];
  const k = keys.value;
  for (let i = 0; i < k.length && out.length < 250; i++) if (matchesAll(k[i], words)) out.push(opts.value[i]);
  return out;
});

function onInput(e) { query.value = e.target.value; open.value = true; hl.value = 0; emit('update:modelValue', e.target.value); }
function pick(o) { emit('update:modelValue', o.label); emit('pick', o); query.value = ''; open.value = false; }
function doCreate() { const t = query.value.trim(); query.value = ''; open.value = false; emit('create', t); }
function move(d) { open.value = true; hl.value = Math.max(0, Math.min(filtered.value.length - 1, hl.value + d)); }
function pickHl() { if (filtered.value[hl.value]) pick(filtered.value[hl.value]); else open.value = false; }
const outside = (e) => { if (root.value && !root.value.contains(e.target)) { open.value = false; query.value = ''; } };
onMounted(() => document.addEventListener('mousedown', outside));
onBeforeUnmount(() => document.removeEventListener('mousedown', outside));
</script>
