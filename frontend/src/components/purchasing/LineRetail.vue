<template>
  <div class="lrRow">
    <b>Ch (détail)</b>
    <template v-if="ch.locked"><span>vendu par {{ ch.label || 'unité' }}, {{ ch.per }} dans la boîte</span></template>
    <template v-else>
      <label>Vendu par <input v-model="ch.label" type="text" list="lrUnits" maxlength="40" placeholder="plaquette" style="width:110px"></label>
      <label>dans la boîte <input v-model.number="ch.per" type="number" min="2" step="1" placeholder="ex. 3" style="width:66px"></label>
    </template>
    <label>Prix du détail <input v-model.number="ch.price" type="number" min="0" step="any" :readonly="ch.locked && !canPrice" :title="ch.locked && !canPrice ? 'Droit « Modifier les prix » nécessaire' : ''" :placeholder="hint ? 'proposé ' + hint : 'prix'" style="width:104px"></label>
    <span v-if="err" class="lrErr">{{ err }}</span>
    <small v-else-if="!ch.locked">La fiche passe en « vendu au détail » à l'entrée en stock.</small>
    <datalist id="lrUnits"><option v-for="u in ['plaquette', 'sachet', 'ampoule', 'flacon', 'tube', 'sachet-dose']" :key="u" :value="u" /></datalist>
  </div>
</template>

<script setup>
/** Réglage du détail (CH) d'une ligne de BL ; article déjà vendu au détail : seul le prix se change ici. */
import { computed } from 'vue';
import { chError, chSuggest } from '../../utils/blLine.js';

const props = defineProps({ ch: { type: Object, required: true }, sale: { type: [Number, String], default: 0 }, canPrice: Boolean });
const err = computed(() => (props.ch.per === '' || props.ch.per === undefined ? '' : chError(props.ch)));
const hint = computed(() => chSuggest(props.ch, props.sale));
</script>

<style scoped>
.lrRow { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; font-size: 12.5px; padding: 6px 10px; border-radius: 9px; background: var(--softer); margin: 0 0 6px; }
.lrRow label { display: inline-flex; gap: 6px; align-items: center; white-space: nowrap; }
.lrRow input { padding: 5px 7px; font-size: 13px; }
.lrRow small { color: var(--muted); }
.lrErr { color: var(--danger); }
</style>
