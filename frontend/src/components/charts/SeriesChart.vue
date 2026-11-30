<template>
  <figure class="sc">
    <figcaption v-if="title" class="scHead"><b>{{ title }}</b><small v-if="subtitle">{{ subtitle }}</small>
      <button class="scTbl" type="button" @click="table = !table">{{ table ? 'Graphique' : 'Chiffres' }}</button></figcaption>
    <div v-if="series.length > 1 && !table" class="scLegend">
      <span v-for="(s, i) in series" :key="s.name"><i :style="{ background: color(i) }" :class="{ line: type === 'line' }"></i>{{ s.name }}</span>
    </div>
    <table v-if="table" class="scTable"><thead><tr><th></th><th v-for="s in series" :key="s.name">{{ s.name }}</th></tr></thead>
      <tbody><tr v-for="(l, j) in labels" :key="l"><td>{{ l }}</td><td v-for="s in series" :key="s.name" class="num">{{ fmt(s.values[j]) }}</td></tr></tbody></table>
    <div v-else class="scWrap" @mouseleave="hover = -1">
      <svg :viewBox="`0 0 ${W} ${H}`" role="img" :aria-label="title" @mousemove="move">
        <g class="grid"><line v-for="t in ticks" :key="t" :x1="L" :x2="W - R" :y1="y(t)" :y2="y(t)" /></g>
        <g class="axis"><text v-for="t in ticks" :key="'t' + t" :x="L - 6" :y="y(t) + 3" text-anchor="end">{{ short(t) }}</text>
          <text v-for="(l, j) in labels" v-show="labels.length <= 12 || j % 2 === 0" :key="'x' + j" :x="xc(j)" :y="H - 6" text-anchor="middle">{{ l }}</text></g>
        <template v-if="type === 'bars'">
          <g v-for="(s, i) in series" :key="s.name">
            <path v-for="(v, j) in s.values" :key="j" :d="bar(i, j, v)" :fill="color(i)" :opacity="hover === -1 || hover === j ? 1 : .45" />
          </g>
        </template>
        <template v-else>
          <line v-if="hover >= 0" class="cross" :x1="xc(hover)" :x2="xc(hover)" :y1="T" :y2="H - B" />
          <g v-for="(s, i) in series" :key="s.name">
            <path :d="linePath(s.values)" fill="none" :stroke="color(i)" stroke-width="2" stroke-linejoin="round" stroke-linecap="round" />
            <circle v-for="(v, j) in s.values" v-show="hover === j || s.values.length <= 8" :key="j" :cx="xc(j)" :cy="y(v)" :r="hover === j ? 5 : 3.5" :fill="color(i)" class="dot" />
          </g>
        </template>
      </svg>
      <div v-if="hover >= 0" class="scTip" :style="{ left: tipLeft }">
        <b>{{ labels[hover] }}</b>
        <span v-for="(s, i) in series" :key="s.name"><i :style="{ background: color(i) }"></i>{{ s.name }} <b>{{ fmt(s.values[hover]) }}</b></span>
      </div>
    </div>
  </figure>
</template>

<script setup>
import { ref, computed } from 'vue';
// Courbes et barres groupées : une seule échelle, survol (repère + infobulle), légende dès 2 séries, vue en chiffres.
const props = defineProps({
  type: { type: String, default: 'line' }, title: String, subtitle: String,
  labels: { type: Array, default: () => [] }, series: { type: Array, default: () => [] },
  format: { type: Function, default: (v) => (Math.round((Number(v) || 0) * 10) / 10).toLocaleString('fr-FR') }
});
const PALETTE = ['var(--c1)', 'var(--c2)', 'var(--c3)', 'var(--c4)', 'var(--c5)'];
const color = (i) => PALETTE[i % PALETTE.length];
const W = 640, H = 230, L = 52, R = 10, T = 12, B = 26;
const table = ref(false);
const hover = ref(-1);
const fmt = (v) => props.format(v);
const max = computed(() => { const m = Math.max(0, ...props.series.flatMap((s) => s.values.map((v) => Number(v) || 0))); return m ? niceMax(m) : 1; });
function niceMax(m) { const p = 10 ** Math.floor(Math.log10(m)); const n = m / p; return (n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10) * p; }
const ticks = computed(() => [0, 0.25, 0.5, 0.75, 1].map((k) => max.value * k));
const n = computed(() => Math.max(1, props.labels.length));
const band = computed(() => (W - L - R) / n.value);
const xc = (j) => L + band.value * (j + 0.5);
const y = (v) => H - B - ((Number(v) || 0) / max.value) * (H - B - T);
const short = (v) => (v >= 1e6 ? (Math.round(v / 1e5) / 10) + ' M' : v >= 1e3 ? Math.round(v / 1e3) + ' k' : Math.round(v * 10) / 10).toString().replace('.', ',');
function linePath(vals) { return vals.map((v, j) => (j ? 'L' : 'M') + xc(j).toFixed(1) + ' ' + y(v).toFixed(1)).join(' '); }
/** barre arrondie (4 px) côté valeur, ancrée à la ligne de base, 2 px d'écart entre barres voisines */
function bar(i, j, v) {
  const k = props.series.length, gap = 2, inner = Math.min(band.value * 0.7, 26 * k);
  const w = Math.max(2, (inner - gap * (k - 1)) / k);
  const x0 = xc(j) - inner / 2 + i * (w + gap), y0 = H - B, y1 = y(v), h = y0 - y1;
  if (h <= 0.5) return '';
  const r = Math.min(4, w / 2, h);
  return `M${x0} ${y0} V${y1 + r} Q${x0} ${y1} ${x0 + r} ${y1} H${x0 + w - r} Q${x0 + w} ${y1} ${x0 + w} ${y1 + r} V${y0} Z`;
}
function move(e) {
  const box = e.currentTarget.getBoundingClientRect();
  const x = ((e.clientX - box.left) / box.width) * W;
  const j = Math.floor((x - L) / band.value);
  hover.value = j >= 0 && j < n.value ? j : -1;
}
const tipLeft = computed(() => `${Math.min(78, Math.max(4, (xc(hover.value) / W) * 100 - 10))}%`);
</script>

<style scoped>
.sc { margin: 0; --c1: #257de0; --c2: #f47230; --c3: #00b894; --c4: #f2a600; --c5: #ee7fac; }
:global([data-theme='dark']) .sc { --c1: #338ced; --c2: #e76624; --c3: #00a888; --c4: #d28e05; --c5: #e24d8b; }
.scHead { display: flex; align-items: baseline; gap: 8px; flex-wrap: wrap; margin-bottom: 6px; }
.scHead small { color: var(--muted); }
.scTbl { margin-left: auto; border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 8px; padding: 3px 9px; font-size: 11.5px; cursor: pointer; }
.scLegend { display: flex; gap: 14px; flex-wrap: wrap; font-size: 12px; color: var(--ink); margin-bottom: 4px; }
.scLegend span { display: flex; align-items: center; gap: 6px; }
.scLegend i { width: 10px; height: 10px; border-radius: 3px; display: inline-block; }
.scLegend i.line { height: 3px; width: 14px; border-radius: 2px; }
.scWrap { position: relative; }
svg { width: 100%; height: auto; display: block; overflow: visible; }
.grid line { stroke: var(--line); stroke-width: 1; vector-effect: non-scaling-stroke; }
.axis text { fill: var(--muted); font-size: 10.5px; }
.cross { stroke: var(--muted); stroke-dasharray: 3 3; vector-effect: non-scaling-stroke; }
.dot { stroke: var(--card); stroke-width: 2; }
.scTip { position: absolute; top: 6px; background: var(--card); border: 1px solid var(--line); box-shadow: var(--shadow); border-radius: 10px; padding: 7px 10px; font-size: 12px; display: grid; gap: 3px; pointer-events: none; min-width: 150px; color: var(--ink); }
.scTip span { display: flex; align-items: center; gap: 6px; }
.scTip span b { margin-left: auto; }
.scTip i { width: 8px; height: 8px; border-radius: 2px; display: inline-block; }
.scTable { width: 100%; border-collapse: collapse; font-size: 12.5px; }
.scTable th, .scTable td { padding: 5px 8px; border-bottom: 1px solid var(--line); text-align: left; }
.scTable .num { text-align: right; }
</style>
