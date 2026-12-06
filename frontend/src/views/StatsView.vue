<template>
  <PageHead title="Statistiques" :sub="d ? 'Du ' + fmtDay(d.from) + ' au ' + fmtDay(d.to) + ', comparé au ' + fmtDay(d.previousFrom) + ' – ' + fmtDay(d.previousTo) : 'Activité d\'une période comparée à la période précédente.'">
    <form class="statFilters" @submit.prevent="load">
      <div class="field" style="margin:0"><label for="stQuick">Période</label>
        <select id="stQuick" v-model="quick" @change="applyQuick"><option v-for="q in QUICK" :key="q.k" :value="q.k">{{ q.l }}</option><option value="">Personnalisée</option></select></div>
      <div class="field" style="margin:0"><label for="stFrom">Du</label><input id="stFrom" v-model="from" type="date" @change="quick = ''"></div>
      <div class="field" style="margin:0"><label for="stTo">Au</label><input id="stTo" v-model="to" type="date" @change="quick = ''"></div>
      <button class="btn primary" type="submit"><AppIcon name="filter" :size="14" />Afficher</button>
    </form>
  </PageHead>

  <div v-if="!d" class="kpiGrid" aria-busy="true"><div v-for="i in 8" :key="i" class="skel" style="height:96px"></div></div>
  <template v-else>
    <!-- indicateurs : valeur, écart avec la période précédente (flèche + signe + texte, jamais la couleur seule) -->
    <ul class="statTiles" aria-label="Indicateurs de la période">
      <li v-for="k in tiles" :key="k.key" class="statTile">
        <span class="stLabel">{{ k.label }}</span>
        <b class="stValue">{{ k.fmt(k.cur) }}</b>
        <span class="stDelta" :class="k.cls">
          <span aria-hidden="true">{{ k.arrow }}</span>
          <span>{{ k.deltaText }}</span>
        </span>
        <small class="stPrev">avant : {{ k.fmt(k.prev) }}</small>
      </li>
    </ul>

    <div class="grid2 mb14">
      <section class="card" aria-labelledby="hTrend">
        <div class="cardHead"><h3 id="hTrend">Chiffre d'affaires {{ GRAN[d.granularity] }}</h3>
          <button class="btn ghost sm" type="button" :aria-pressed="tableTrend" @click="tableTrend = !tableTrend">{{ tableTrend ? 'Graphique' : 'Tableau' }}</button></div>
        <div class="cardBody">
          <div v-show="!tableTrend" class="chartBox" style="height:260px"><canvas ref="cTrend" role="img" :aria-label="trendSummary"></canvas></div>
          <table v-if="tableTrend" class="miniTable"><caption class="srOnly">Chiffre d'affaires par période, comparé à la période précédente</caption>
            <thead><tr><th scope="col">Période</th><th scope="col" class="num">CA</th><th scope="col" class="num">Ventes</th><th scope="col" class="num">Période précédente</th></tr></thead>
            <tbody><tr v-for="(p, i) in d.series" :key="p.period"><td>{{ periodLabel(p.period) }}</td><td class="num">{{ m(p.revenue) }}</td><td class="num">{{ fmtNum(p.sales) }}</td><td class="num">{{ d.previousSeries[i] ? m(d.previousSeries[i].revenue) : '–' }}</td></tr></tbody>
          </table>
          <p class="fHint" style="margin:8px 0 0">{{ trendSummary }}</p>
        </div>
      </section>

      <section class="card" aria-labelledby="hHeat">
        <div class="cardHead"><h3 id="hHeat">Fréquentation : jour × heure</h3></div>
        <div class="cardBody">
          <div class="heatWrap" tabindex="0" role="region" aria-label="Carte de fréquentation, défilable">
            <table class="heat">
              <caption class="srOnly">Nombre de ventes par jour de la semaine et par heure</caption>
              <thead><tr><th scope="col"><span class="srOnly">Jour</span></th><th v-for="h in hours" :key="h" scope="col">{{ h }}h</th></tr></thead>
              <tbody>
                <tr v-for="(row, di) in d.heatmap.cells" :key="di">
                  <th scope="row">{{ DAYS[di] }}</th>
                  <td v-for="h in hours" :key="h" :style="{ background: heatColor(row[h]) }" :title="`${DAYS_LONG[di]} ${h} h : ${row[h]} vente(s), ${m(d.heatmap.revenue[di][h])}`">
                    <span class="srOnly">{{ row[h] }} vente(s)</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="heatLegend" aria-hidden="true"><span>Moins</span><i v-for="(c, i) in HEAT" :key="i" :style="{ background: c }"></i><span>Plus ({{ d.heatmap.max }} ventes)</span></div>
          <p class="fHint" style="margin:6px 0 0">{{ busiest }}</p>
        </div>
      </section>
    </div>

    <!-- répartitions : barres horizontales classées, une seule teinte, nom + barre + montant + part -->
    <div class="grid2 mb14">
      <section v-for="b in breakdowns" :key="b.id" class="card" :aria-labelledby="'h' + b.id">
        <div class="cardHead"><h3 :id="'h' + b.id">{{ b.title }}</h3></div>
        <div class="cardBody">
          <ul v-if="b.rows.length" class="meters">
            <li v-for="x in b.rows" :key="x.label">
              <span class="mName">{{ x.label }}</span>
              <span class="mBar" aria-hidden="true"><i :style="{ width: x.width + '%', background: barColor }"></i></span>
              <span class="mVal">{{ m(x.value) }} <small>{{ fmtNum(x.share) }} % · {{ fmtNum(x.count) }} {{ b.unit }}</small></span>
            </li>
          </ul>
          <div v-else class="empty">Aucune vente sur la période.</div>
        </div>
      </section>
    </div>

    <div class="grid2 mb14">
      <section class="card" aria-labelledby="hTop">
        <div class="cardHead"><h3 id="hTop">Palmarès des articles</h3>
          <div class="tabs" role="tablist" style="margin:0">
            <button v-for="(l, k) in TOPS" :key="k" type="button" role="tab" :aria-selected="topBy === k" :class="{ on: topBy === k }" @click="topBy = k">{{ l }}</button>
          </div></div>
        <div class="tScroll"><table class="dt">
          <caption class="srOnly">Dix premiers articles par {{ TOPS[topBy] }}</caption>
          <thead><tr><th scope="col">#</th><th scope="col">Article</th><th scope="col" class="num">Boîtes</th><th scope="col" class="num">CA</th><th scope="col" class="num">Marge</th><th scope="col" class="num">Ventes</th></tr></thead>
          <tbody>
            <tr v-if="!tops.length"><td colspan="6"><div class="empty">Aucune vente.</div></td></tr>
            <tr v-for="(p, i) in tops" :key="p.productId"><td>{{ i + 1 }}</td><td><b>{{ p.name }}</b></td><td class="num">{{ fmtNum(p.quantityBoxes) }}</td><td class="num">{{ m(p.revenue) }}</td><td class="num">{{ m(p.margin) }}</td><td class="num">{{ fmtNum(p.sales) }}</td></tr>
          </tbody>
        </table></div>
      </section>
      <section class="card" aria-labelledby="hSellers">
        <div class="cardHead"><h3 id="hSellers">Vendeurs</h3></div>
        <div class="tScroll"><table class="dt">
          <caption class="srOnly">Ventes par vendeur</caption>
          <thead><tr><th scope="col">Vendeur</th><th scope="col" class="num">Ventes</th><th scope="col" class="num">CA</th><th scope="col" class="num">Panier moyen</th><th scope="col" class="num">Remises</th><th scope="col" class="num">Annulations</th></tr></thead>
          <tbody>
            <tr v-if="!d.sellers.length"><td colspan="6"><div class="empty">Aucune vente.</div></td></tr>
            <tr v-for="s in d.sellers" :key="s.cashierId"><td><b>{{ s.cashierName }}</b></td><td class="num">{{ fmtNum(s.sales) }}</td><td class="num">{{ m(s.revenue) }}</td><td class="num">{{ m(s.averageBasket) }}</td><td class="num">{{ m(s.discounts) }}</td><td class="num">{{ s.voided }}<small v-if="s.voided"> ({{ m(s.voidedAmount) }})</small></td></tr>
          </tbody>
        </table></div>
        <div class="cardBody statFoot">
          <span>Avoirs : <b>{{ fmtNum(d.creditNotesCount) }}</b> pour <b>{{ m(d.creditNotes) }}</b></span>
          <span>Jours avec ventes : <b>{{ d.activeDays }}</b></span>
          <span>CA moyen par jour ouvert : <b>{{ m(d.activeDays ? Math.round(d.current.revenue / d.activeDays) : 0) }}</b></span>
          <router-link class="btn ghost sm" to="/reports">Rapports détaillés</router-link>
        </div>
      </section>
    </div>
  </template>
</template>

<script setup>
import { ref, computed, nextTick, onMounted, onBeforeUnmount } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { java } from '../api.js';
import { money, fmtNum, fmtDate, todayStr, addDays } from '../utils/format.js';
import { PAY_FROM_JAVA } from '../backend/mappers.js';

const session = useSession();
const ui = useUi();
const m = (v) => money(v || 0, session.settings);
const fmtDay = (s) => (s ? fmtDate(String(s).slice(0, 10)) : '');
const QUICK = [{ k: '7', l: '7 derniers jours' }, { k: '30', l: '30 derniers jours' }, { k: 'month', l: 'Ce mois-ci' }, { k: 'lastmonth', l: 'Le mois dernier' },
  { k: '90', l: '3 derniers mois' }, { k: 'year', l: 'Cette année' }];
const GRAN = { DAY: 'par jour', WEEK: 'par semaine', MONTH: 'par mois' };
const DAYS = ['Lun', 'Mar', 'Mer', 'Jeu', 'Ven', 'Sam', 'Dim'];
const DAYS_LONG = ['Lundi', 'Mardi', 'Mercredi', 'Jeudi', 'Vendredi', 'Samedi', 'Dimanche'];
const TOPS = { revenue: 'Chiffre d\'affaires', margin: 'Marge', quantity: 'Quantité' };
const quick = ref('30');
const from = ref(addDays(todayStr(), -29));
const to = ref(todayStr());
const d = ref(null);
const tableTrend = ref(false);
const topBy = ref('revenue');
const cTrend = ref(null);
let chart = null;

function applyQuick() {
  const t = todayStr();
  const n = new Date();
  const first = (y, mo) => todayStr(new Date(y, mo, 1));
  const map = { 7: [addDays(t, -6), t], 30: [addDays(t, -29), t], 90: [addDays(t, -89), t], month: [first(n.getFullYear(), n.getMonth()), t],
    lastmonth: [first(n.getFullYear(), n.getMonth() - 1), addDays(first(n.getFullYear(), n.getMonth()), -1)], year: [first(n.getFullYear(), 0), t] };
  if (map[quick.value]) { [from.value, to.value] = map[quick.value]; load(); }
}

// ------------------------------------------------------------------ indicateurs
const TILE_DEF = [
  { key: 'revenue', label: 'Chiffre d\'affaires', money: true }, { key: 'sales', label: 'Ventes' },
  { key: 'averageBasket', label: 'Panier moyen', money: true }, { key: 'grossMargin', label: 'Marge brute', money: true },
  { key: 'itemsSold', label: 'Articles vendus' }, { key: 'variety', label: 'Articles différents' },
  { key: 'prescriptions', label: 'Ventes sur ordonnance' }, { key: 'payerAmount', label: 'Part tiers payant', money: true },
  { key: 'discounts', label: 'Remises accordées', money: true, lowerIsBetter: true }, { key: 'expenses', label: 'Dépenses', money: true, lowerIsBetter: true }
];
const tiles = computed(() => TILE_DEF.map((t) => {
  const x = d.value.deltas.find((y) => y.key === t.key) || { current: 0, previous: 0, changePct: null };
  const pct = x.changePct === null ? null : Number(x.changePct);
  const up = x.current > x.previous;
  const same = x.current === x.previous;
  const good = same ? null : (up !== !!t.lowerIsBetter);
  return {
    ...t, cur: x.current, prev: x.previous, fmt: t.money ? m : fmtNum,
    arrow: same ? '=' : up ? '▲' : '▼',
    deltaText: same ? 'stable' : pct === null ? 'nouveau (rien avant)' : (pct > 0 ? '+' : '') + fmtNum(pct) + ' %',
    cls: good === null ? '' : good ? 'good' : 'bad'
  };
}));

// ------------------------------------------------------------------ évolution
const periodLabel = (p) => (d.value && d.value.granularity === 'MONTH'
  ? new Date(p + '-15').toLocaleDateString('fr-FR', { month: 'short', year: 'numeric' })
  : d.value && d.value.granularity === 'WEEK' ? 'sem. du ' + fmtDay(p) : fmtDay(p));
const trendSummary = computed(() => {
  if (!d.value || !d.value.series.length) return 'Aucune vente sur la période.';
  const best = d.value.series.reduce((a, b) => (b.revenue > a.revenue ? b : a));
  const cur = d.value.current.revenue;
  const prev = d.value.previous.revenue;
  return `CA ${m(cur)} contre ${m(prev)} sur la période précédente. Meilleure période : ${periodLabel(best.period)} (${m(best.revenue)}).`;
});
const css = (n) => getComputedStyle(document.documentElement).getPropertyValue(n).trim();
const dark = () => document.documentElement.getAttribute('data-theme') === 'dark';
async function draw() {
  if (!d.value || !cTrend.value) return;
  const { default: Chart } = await import('chart.js/auto');
  await nextTick();
  if (chart) { chart.destroy(); chart = null; }
  // couleurs validées (contrôle daltonisme) : bleu de la palette de référence pour la période, gris en retrait pour la précédente
  const accent = dark() ? '#338ced' : '#257de0';
  const muted = dark() ? '#7A8B8F' : '#8E9A9E';
  const tick = css('--c-tick');
  const grid = css('--c-grid');
  const labels = d.value.series.map((p) => periodLabel(p.period));
  const prev = d.value.series.map((_, i) => (d.value.previousSeries[i] ? d.value.previousSeries[i].revenue : null));
  chart = new Chart(cTrend.value, {
    type: 'line',
    data: {
      labels,
      datasets: [
        { label: 'Période', data: d.value.series.map((p) => p.revenue), borderColor: accent, backgroundColor: accent, borderWidth: 2, pointRadius: labels.length > 31 ? 0 : 4, pointHoverRadius: 6, tension: 0.25 },
        { label: 'Période précédente', data: prev, borderColor: muted, backgroundColor: muted, borderWidth: 2, pointRadius: 0, pointHoverRadius: 5, tension: 0.25 }
      ]
    },
    options: {
      responsive: true, maintainAspectRatio: false, interaction: { mode: 'index', intersect: false },
      plugins: {
        legend: { display: true, position: 'top', align: 'start', labels: { color: tick, boxWidth: 14, boxHeight: 2, usePointStyle: false } },
        tooltip: { callbacks: { label: (c) => `${c.dataset.label} : ${c.parsed.y === null ? '–' : m(c.parsed.y)}` } }
      },
      scales: {
        x: { grid: { display: false }, ticks: { color: tick, maxRotation: 0, autoSkip: true, maxTicksLimit: 10 } },
        y: { beginAtZero: true, grid: { color: grid }, border: { display: false }, ticks: { color: tick, callback: (v) => fmtNum(v) } }
      }
    }
  });
}

// ------------------------------------------------------------------ fréquentation
const HEAT_LIGHT = ['#EEF3F6', '#cce3fd', '#9dc8f7', '#6aabf1', '#338ced', '#2370cd', '#1757ac', '#0e3d7e'];
const HEAT_DARK = ['#16303A', '#0e3d7e', '#1757ac', '#2370cd', '#257de0', '#519ced', '#84b9f3', '#b6d5f8'];
const themeTick = ref(0); // incrémenté au changement de thème : recalcule les couleurs
const HEAT = computed(() => (themeTick.value >= 0 && dark() ? HEAT_DARK : HEAT_LIGHT));
const barColor = computed(() => (themeTick.value >= 0 && dark() ? '#338ced' : '#257de0'));
function heatColor(v) {
  themeTick.value; // dépendance réactive
  const ramp = dark() ? HEAT_DARK : HEAT_LIGHT;
  if (!v) return ramp[0];
  const max = d.value.heatmap.max || 1;
  return ramp[Math.min(ramp.length - 1, 1 + Math.floor((v / max) * (ramp.length - 1.0001)))];
}
const hours = computed(() => {
  const used = [];
  for (let h = 0; h < 24; h++) if (d.value.heatmap.cells.some((r) => r[h] > 0)) used.push(h);
  const lo = used.length ? Math.min(used[0], 8) : 8;
  const hi = used.length ? Math.max(used[used.length - 1], 20) : 20;
  return Array.from({ length: hi - lo + 1 }, (_, i) => lo + i);
});
const busiest = computed(() => {
  let best = null;
  d.value.heatmap.cells.forEach((r, di) => r.forEach((v, h) => { if (v && (!best || v > best.v)) best = { v, di, h }; }));
  return best ? `Moment le plus fréquenté : ${DAYS_LONG[best.di].toLowerCase()} entre ${best.h} h et ${best.h + 1} h (${best.v} ventes sur la période).` : 'Aucune vente sur la période.';
});

// ------------------------------------------------------------------ répartitions
function meter(slices, labelOf = (s) => s, keepOrder = false, max = 7) {
  let rows = slices.map((s) => ({ label: labelOf(s.label), value: s.value, count: s.count }));
  if (!keepOrder) rows.sort((a, b) => b.value - a.value);
  if (rows.length > max + 1) {
    const rest = rows.slice(max);
    rows = [...rows.slice(0, max), { label: 'Autres (' + rest.length + ')', value: rest.reduce((a, x) => a + x.value, 0), count: rest.reduce((a, x) => a + x.count, 0) }];
  }
  const total = rows.reduce((a, x) => a + x.value, 0) || 1;
  const top = Math.max(...rows.map((x) => x.value), 1);
  return rows.map((x) => ({ ...x, share: Math.round((x.value / total) * 1000) / 10, width: Math.max(1, (x.value / top) * 100) }));
}
const breakdowns = computed(() => [
  { id: 'Pay', title: 'Encaissements par moyen de paiement', unit: 'paiement(s)', rows: meter(d.value.paymentMethods, (l) => PAY_FROM_JAVA[l] || l) },
  { id: 'Cat', title: 'Chiffre d\'affaires par catégorie', unit: 'vente(s)', rows: meter(d.value.categories) },
  { id: 'Cust', title: 'Chiffre d\'affaires par type de client', unit: 'vente(s)', rows: meter(d.value.customerTypes) },
  { id: 'Basket', title: 'Ventes par montant du panier (FCFA)', unit: 'vente(s)', rows: meter(d.value.baskets, (l) => l, true, 10) }
]);
const tops = computed(() => (topBy.value === 'margin' ? d.value.topMargin : topBy.value === 'quantity' ? d.value.topQuantity : d.value.topRevenue));

// ------------------------------------------------------------------ chargement
async function load() {
  if (from.value > to.value) { ui.toast('La date de début est après la date de fin.', true); return; }
  try {
    d.value = await java.get('/dashboard/stats', { from: from.value, to: to.value });
    await nextTick();
    draw();
  } catch (e) { ui.error(e); }
}
const onTheme = () => { themeTick.value++; draw(); };
onMounted(() => { load(); window.addEventListener('themechange', onTheme); });
onBeforeUnmount(() => { if (chart) chart.destroy(); window.removeEventListener('themechange', onTheme); });
</script>

<style scoped>
.statFilters { display: flex; gap: 8px; align-items: flex-end; flex-wrap: wrap; }
.statTiles { list-style: none; display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 11px; margin-bottom: 14px; }
.statTile { background: var(--card); border: 1px solid var(--line); border-radius: var(--r); padding: 13px 14px; display: flex; flex-direction: column; gap: 3px; box-shadow: var(--shadow-sm); }
.stLabel { font-size: 12px; color: var(--muted); font-weight: 600; }
.stValue { font-size: 21px; font-weight: 800; color: var(--ink); letter-spacing: -.3px; }
.stDelta { display: inline-flex; gap: 5px; align-items: center; font-size: 12.5px; font-weight: 700; color: var(--muted); }
.stDelta.good { color: var(--ok-ink); }
.stDelta.bad { color: var(--bad-ink); }
.stPrev { color: var(--muted); font-size: 11.5px; }
.chartBox { position: relative; }
.heatWrap { overflow-x: auto; }
.heat { border-collapse: separate; border-spacing: 2px; width: 100%; font-size: 11px; }
.heat th { color: var(--muted); font-weight: 600; padding: 2px 3px; text-align: center; font-variant-numeric: tabular-nums; }
.heat tbody th { text-align: left; padding-right: 6px; }
.heat td { height: 24px; min-width: 20px; border-radius: 4px; }
.heatLegend { display: flex; align-items: center; gap: 3px; margin-top: 8px; font-size: 11.5px; color: var(--muted); }
.heatLegend i { width: 18px; height: 10px; border-radius: 2px; display: inline-block; }
.heatLegend span { margin: 0 4px; }
.meters { list-style: none; display: grid; gap: 9px; }
.meters li { display: grid; grid-template-columns: minmax(110px, 1.1fr) 2fr minmax(120px, auto); gap: 10px; align-items: center; font-size: 13px; }
.mName { font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mBar { height: 10px; background: var(--softer); border-radius: 4px; overflow: hidden; }
.mBar i { display: block; height: 100%; border-radius: 0 4px 4px 0; }
@media (forced-colors: active) { .mBar i { background: CanvasText !important; } .heat td { forced-color-adjust: none; } }
.mVal { text-align: right; font-weight: 700; white-space: nowrap; }
.mVal small { display: block; font-weight: 500; color: var(--muted); }
.statFoot { display: flex; gap: 16px; flex-wrap: wrap; align-items: center; font-size: 13px; border-top: 1px solid var(--line); }
@media (max-width: 640px) { .meters li { grid-template-columns: 1fr auto; } .mBar { grid-column: 1 / -1; grid-row: 2; } }
</style>
