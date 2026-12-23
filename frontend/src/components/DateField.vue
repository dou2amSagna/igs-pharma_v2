<template>
  <!-- Date en trois champs numériques jj / mm / aaaa (clavier chiffres du téléphone, passage automatique au champ suivant) -->
  <div class="dateField" :class="{ bad: invalid, big }">
    <input ref="dEl" v-model="d" type="text" inputmode="numeric" maxlength="2" placeholder="jj" aria-label="Jour"
           :disabled="disabled" @focus="sel" @input="typed('d', 2, mEl)" @blur="pad('d')">
    <span>/</span>
    <input ref="mEl" v-model="m" type="text" inputmode="numeric" maxlength="2" placeholder="mm" aria-label="Mois"
           :disabled="disabled" @focus="sel" @input="typed('m', 2, yEl)" @blur="pad('m')" @keydown.backspace="back($event, m, dEl)">
    <span>/</span>
    <input ref="yEl" v-model="y" type="text" inputmode="numeric" maxlength="4" placeholder="aaaa" aria-label="Année"
           :disabled="disabled" class="yy" @focus="sel" @input="typed('y', 4, null)" @blur="padYear" @keydown.backspace="back($event, y, mEl)">
  </div>
</template>

<script setup>
// v-model : date ISO « AAAA-MM-JJ », ou '' tant que la date n'est pas complète et valide.
import { computed, ref, watch } from 'vue';

const props = defineProps({
  modelValue: { type: String, default: '' },
  disabled: { type: Boolean, default: false },
  big: { type: Boolean, default: false }
});
// v-model:incomplete (facultatif) : quelque chose est saisi mais la date n'est pas complète ou n'existe pas
const emit = defineEmits(['update:modelValue', 'update:incomplete']);

const d = ref('');
const m = ref('');
const y = ref('');
const dEl = ref(null);
const mEl = ref(null);
const yEl = ref(null);
const fields = { d, m, y };

function fromIso(v) {
  const x = String(v || '').match(/^(\d{4})-(\d{2})-(\d{2})/);
  if (x) { y.value = x[1]; m.value = x[2]; d.value = x[3]; } else if (!v) { d.value = ''; m.value = ''; y.value = ''; }
}
fromIso(props.modelValue);

/** Date complète et réelle (pas de 31/02) -> ISO, sinon ''. */
const iso = computed(() => {
  if (!/^\d{1,2}$/.test(d.value) || !/^\d{1,2}$/.test(m.value) || !/^\d{4}$/.test(y.value)) return '';
  const dd = Number(d.value);
  const mm = Number(m.value);
  const yy = Number(y.value);
  const t = new Date(Date.UTC(yy, mm - 1, dd));
  if (t.getUTCFullYear() !== yy || t.getUTCMonth() !== mm - 1 || t.getUTCDate() !== dd) return '';
  return `${yy}-${String(mm).padStart(2, '0')}-${String(dd).padStart(2, '0')}`;
});
const invalid = computed(() => !!(d.value || m.value || y.value) && !iso.value);

watch(iso, (v) => { if (v !== props.modelValue) emit('update:modelValue', v); });
watch(invalid, (v) => emit('update:incomplete', v), { immediate: true });
watch(() => props.modelValue, (v) => { if (v !== iso.value) fromIso(v); });

/** Sélectionne le contenu : le chiffre tapé remplace la valeur préremplie. */
function sel(e) { const t = e.target; setTimeout(() => t.select(), 0); }
function typed(k, len, next) {
  const f = fields[k];
  f.value = String(f.value).replace(/\D/g, '').slice(0, len);
  // « 4 » dans le jour ou « 2 » dans le mois ne peuvent pas commencer un nombre à deux chiffres valide : on passe au suivant
  const early = (k === 'd' && f.value.length === 1 && Number(f.value) > 3) || (k === 'm' && f.value.length === 1 && Number(f.value) > 1);
  if (next && (f.value.length === len || early)) { next.focus(); }
}
function pad(k) { const f = fields[k]; if (/^\d$/.test(f.value) && f.value !== '0') f.value = '0' + f.value; }
/** « 27 » tapé dans l'année -> 2027. */
function padYear() { if (/^\d{2}$/.test(y.value)) y.value = '20' + y.value; }
/** Retour arrière dans un champ vide : revient au champ précédent. */
function back(e, v, prev) { if (!v && prev) { e.preventDefault(); prev.focus(); } }
</script>

<style scoped>
.dateField { display: inline-flex; align-items: center; gap: 4px; }
.dateField input { width: 3.2em; text-align: center; font-variant-numeric: tabular-nums; padding-left: 4px; padding-right: 4px; }
.dateField input.yy { width: 4.6em; }
.dateField span { color: var(--muted); font-weight: 700; }
.dateField.big input { font-size: 20px !important; font-weight: 700; padding: 10px 4px; }
.dateField.bad input { border-color: var(--danger); }
</style>
