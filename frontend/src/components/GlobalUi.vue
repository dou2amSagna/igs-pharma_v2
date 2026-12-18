<template>
  <div id="toast" :class="{ show: ui.toastOn, err: ui.toastErr }">
    <AppIcon :name="ui.toastErr ? 'alert' : 'check'" :size="16" /><span>{{ ui.toastMsg }}</span>
  </div>

  <div id="loader" :class="{ show: ui.loadingOn }"><div class="spinner"></div><span>{{ ui.loadingTxt }}</span></div>

  <AppModal v-if="d && d.kind === 'ask'" :title="d.title" :icon="d.icon" sticky :z-index="90" @close="ui.closeDialog(null)">
    <p class="dlgText" v-html="d.message"></p>
    <template #footer>
      <button v-for="(b, i) in d.buttons" :key="i" class="btn" :class="b.cls || 'secondary'" @click="ui.closeDialog(b.value)">{{ b.label }}</button>
    </template>
  </AppModal>

  <AppModal v-if="d && d.kind === 'form'" :title="d.title" :icon="d.icon" sticky :z-index="90" @close="ui.closeDialog(null)">
    <form @submit.prevent="submitForm">
      <p v-if="d.message" class="dlgText" style="margin-bottom:12px" v-html="d.message"></p>
      <div v-for="(f, i) in d.fields" v-show="shown(f)" :key="f.key" class="field">
        <label v-if="f.label">{{ f.label }}</label>
        <select v-if="f.type === 'select'" v-model="f.value">
          <option v-for="o in f.options" :key="o && typeof o === 'object' ? o.value : o" :value="o && typeof o === 'object' ? o.value : o">{{ o && typeof o === 'object' ? o.label : o }}</option>
        </select>
        <textarea v-else-if="f.type === 'textarea'" :ref="(el) => { if (i === 0) firstInput = el; }" v-model="f.value" rows="4" :placeholder="f.placeholder || ''"></textarea>
        <template v-else>
          <input :ref="(el) => { if (i === 0) firstInput = el; }" v-model="f.value" :type="f.type" :placeholder="f.placeholder || ''" :step="f.type === 'number' ? 'any' : undefined" :list="f.options ? 'dl-' + f.key : undefined">
          <datalist v-if="f.options" :id="'dl-' + f.key"><option v-for="o in f.options" :key="o" :value="o" /></datalist>
        </template>
        <div v-if="f.hint" class="fHint">{{ f.hint }}</div>
      </div>
      <button type="submit" style="display:none"></button>
    </form>
    <template #footer>
      <button class="btn secondary" @click="ui.closeDialog(null)">Annuler</button>
      <button class="btn primary" @click="submitForm"><AppIcon name="check" :size="15" />{{ d.okLabel }}</button>
    </template>
  </AppModal>

  <!-- envoi d'un document par WhatsApp, PDF joint (ui.sendPdf) -->
  <WaPdfModal />
</template>

<script setup>
import { computed, ref, watch, nextTick } from 'vue';
import { useUi } from '../stores/ui.js';
import AppIcon from './AppIcon.vue';
import AppModal from './AppModal.vue';
import WaPdfModal from './WaPdfModal.vue';

const ui = useUi();
const d = computed(() => ui.dialog);
const firstInput = ref(null);

watch(d, async (v) => { if (v && v.kind === 'form') { await nextTick(); firstInput.value && firstInput.value.focus(); } });

// champ affiché selon les autres (when: (valeurs) => booléen) : caché, il n'est ni obligatoire ni renvoyé
const values = () => Object.fromEntries(d.value.fields.map((f) => [f.key, f.value]));
const shown = (f) => !f.when || !!f.when(values());
function submitForm() {
  const missing = d.value.fields.find((f) => f.required && shown(f) && String(f.value).trim() === '');
  if (missing) { ui.toast(`« ${missing.label} » est obligatoire.`, true); return; }
  const out = {};
  d.value.fields.filter(shown).forEach((f) => { out[f.key] = typeof f.value === 'string' ? f.value.trim() : f.value; });
  ui.closeDialog(out);
}
</script>
