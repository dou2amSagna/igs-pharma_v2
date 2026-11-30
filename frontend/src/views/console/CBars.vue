<template>
  <div class="cb">
    <div v-if="series.length > 1" class="cbLegend"><span v-for="(s, i) in series" :key="s.name"><i :style="{ background: COLORS[i] }"></i>{{ s.name }}</span>
      <button class="cbBtn" @click="table = !table">{{ table ? 'Graphique' : 'Chiffres' }}</button></div>
    <button v-else class="cbBtn solo" @click="table = !table">{{ table ? 'Graphique' : 'Chiffres' }}</button>
    <table v-if="table" class="cbTable"><thead><tr><th></th><th v-for="s in series" :key="s.name" class="r">{{ s.name }}</th></tr></thead>
      <tbody><tr v-for="(l, i) in labels" :key="i"><td>{{ l }}</td><td v-for="s in series" :key="s.name" class="r">{{ fmt(s.values[i]) }}</td></tr></tbody></table>
    <svg v-else :viewBox="`0 0 ${W} ${H}`" class="cbSvg" role="img" :aria-label="title">
      <g v-for="t in ticks" :key="t"><line :x1="L" :x2="W - 6" :y1="y(t)" :y2="y(t)" class="grid" /><text :x="L - 6" :y="y(t) + 4" class="ax" text-anchor="end">{{ short(t) }}</text></g>
      <line :x1="L" :x2="W - 6" :y1="y(0)" :y2="y(0)" class="base" />
      <g v-for="(l, i) in labels" :key="i">
        <template v-for="(s, k) in series" :key="k">
          <path v-if="val(k, i) > 0" :d="bar(i, k)" :fill="series.length > 1 ? COLORS[k] : COLORS[0]" class="mark"><title>{{ l }} · {{ s.name }} : {{ fmt(s.values[i]) }}</title></path>
        </template>
        <text v-if="showLabel(i)" :x="cx(i)" :y="H - 6" class="ax" text-anchor="middle">{{ l }}</text>
      </g>
    </svg>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue';
// palette validée (identité des séries, ordre fixe) ; une seule série : première couleur
const COLORS = ['#257de0', '#f47230', '#00b894', '#f2a600'];
const props = defineProps({ labels: { type: Array, required: true }, series: { type: Array, required: true }, title: { type: String, default: '' }, stacked: { type: Boolean, default: false }, format: { type: Function, default: (v) => Math.round(Number(v) || 0).toLocaleString('fr-FR') } });
const W = 560, H = 200, L = 46, T = 10, Bm = 26;
const table = ref(false);
const fmt = (v) => props.format(v);
const val = (k, i) => Number(props.series[k].values[i]) || 0;
const max = computed(() => { const per = props.labels.map((_, i) => props.stacked ? props.series.reduce((a, s, k) => a + val(k, i), 0) : Math.max(...props.series.map((s, k) => val(k, i)))); return Math.max(1, ...per); });
const nice = computed(() => { const m = max.value; const p = Math.pow(10, Math.floor(Math.log10(m))); const f = m / p; const step = (f <= 1 ? 0.25 : f <= 2 ? 0.5 : f <= 5 ? 1 : 2) * p; return { step, top: Math.ceil(m / step) * step }; });
const ticks = computed(() => { const out = []; for (let v = 0; v <= nice.value.top + 1e-9; v += nice.value.step) out.push(Math.round(v * 1000) / 1000); return out; });
const y = (v) => T + (H - T - Bm) * (1 - v / nice.value.top);
const slot = computed(() => (W - L - 10) / Math.max(1, props.labels.length));
const cx = (i) => L + 4 + slot.value * (i + 0.5);
const short = (v) => (v >= 1e6 ? (v / 1e6).toFixed(v % 1e6 ? 1 : 0) + ' M' : v >= 1e3 ? (v / 1e3).toFixed(v % 1e3 ? 1 : 0) + ' k' : String(v));
const showLabel = (i) => { const n = props.labels.length; const every = n > 20 ? Math.ceil(n / 8) : n > 12 ? 2 : 1; return i % every === 0; };
function bar(i, k) {
  const n = props.series.length;
  const gw = Math.min(28, slot.value * 0.7);
  let x, w, y0, y1;
  if (props.stacked || n === 1) {
    const below = props.stacked ? props.series.slice(0, k).reduce((a, s, j) => a + val(j, i), 0) : 0;
    x = cx(i) - gw / 2; w = gw; y0 = y(below) - (below ? 1 : 0); y1 = y(below + val(k, i));
  } else { w = gw / n - 1; x = cx(i) - gw / 2 + k * (w + 2); y0 = y(0); y1 = y(val(k, i)); }
  const r = Math.min(4, w / 2, (y0 - y1) / 2);
  const top = props.stacked && k < n - 1 && props.series.slice(k + 1).some((s, j) => val(k + 1 + j, i) > 0) ? 0 : r;
  return `M${x},${y0} V${y1 + top} Q${x},${y1} ${x + top},${y1} H${x + w - top} Q${x + w},${y1} ${x + w},${y1 + top} V${y0} Z`;
}
</script>

<style scoped>
.cb { position: relative; }
.cbSvg { width: 100%; height: auto; display: block; }
.grid { stroke: var(--line, #e6ecee); stroke-width: 1; } .base { stroke: #b9c6ca; stroke-width: 1; }
.ax { font-size: 10px; fill: var(--muted, #6b7c82); }
.mark { stroke: var(--card, #fff); stroke-width: 1; } .mark:hover { opacity: .85; }
.cbLegend { display: flex; gap: 14px; align-items: center; font-size: 12px; margin-bottom: 6px; flex-wrap: wrap; }
.cbLegend i { display: inline-block; width: 10px; height: 10px; border-radius: 3px; margin-right: 5px; vertical-align: -1px; }
.cbBtn { margin-left: auto; border: 1px solid var(--line, #e6ecee); background: none; border-radius: 8px; font-size: 11.5px; padding: 3px 9px; cursor: pointer; color: inherit; }
.cbBtn.solo { position: absolute; right: 0; top: -34px; }
.cbTable { width: 100%; font-size: 12.5px; border-collapse: collapse; } .cbTable td, .cbTable th { padding: 5px 8px; border-bottom: 1px solid var(--line, #e6ecee); } .r { text-align: right; }
</style>
