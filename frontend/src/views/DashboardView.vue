<template>
  <PageHead title="Tableau de bord" sub="Activité de la période sélectionnée.">
    <div style="display:flex;gap:8px;align-items:flex-end">
      <div class="field" style="margin:0"><label>Du</label><input v-model="from" type="date"></div>
      <div class="field" style="margin:0"><label>Au</label><input v-model="to" type="date"></div>
      <button class="btn primary" @click="load"><AppIcon name="filter" :size="14" />Appliquer</button>
    </div>
  </PageHead>

  <template v-if="!d">
    <div class="kpiGrid"><div v-for="i in 6" :key="i" class="skel" style="height:88px"></div></div>
    <div class="grid2"><div class="skel" style="height:250px"></div><div class="skel" style="height:250px"></div></div>
  </template>
  <template v-else>
    <div class="kpiGrid">
      <div v-for="k in kpis" :key="k.label" class="kpi" :style="{ '--kc': k.color }">
        <div class="kLabel">{{ k.label }}</div><div class="kVal">{{ k.value }}</div><div v-if="k.sub" class="kSub">{{ k.sub }}</div>
      </div>
    </div>
    <div class="grid2 mb14">
      <div class="card"><div class="cardHead"><h3>Ventes des 7 derniers jours</h3></div><div class="cardBody chartBox"><canvas ref="cTrend"></canvas></div></div>
      <div class="card"><div class="cardHead"><h3>Ventes par heure</h3></div><div class="cardBody chartBox"><canvas ref="cHourly"></canvas></div></div>
    </div>
    <div class="grid3 mb14">
      <div class="card"><div class="cardHead"><h3>Modes de paiement</h3></div><div class="cardBody chartBox"><canvas ref="cPay"></canvas></div></div>
      <div class="card"><div class="cardHead"><h3>Meilleures ventes (qté)</h3></div><div class="cardBody chartBox"><canvas ref="cTop"></canvas></div></div>
      <div class="card"><div class="cardHead"><h3>Ventes par catégorie</h3></div><div class="cardBody chartBox"><canvas ref="cCat"></canvas></div></div>
    </div>
    <div class="grid3">
      <div class="card"><div class="cardHead"><h3>Dernières factures</h3></div><div class="tScroll"><table class="dt">
        <thead><tr><th>Facture</th><th>Heure</th><th class="num">Total</th><th>Statut</th></tr></thead>
        <tbody><tr v-for="b in d.recentBills" :key="b.BillID"><td><b>{{ b.BillNo }}</b></td><td>{{ fmtDate(b.DateTime) }}</td><td class="num">{{ m(b.GrandTotal) }}</td><td><StatusPill :status="b.Status" /></td></tr></tbody>
      </table></div></div>
      <div class="card"><div class="cardHead"><h3>Stock bas</h3></div><div class="tScroll"><table class="dt">
        <thead><tr><th>Produit</th><th class="num">Stock</th><th class="num">Seuil</th></tr></thead>
        <tbody>
          <tr v-if="!d.lowStock.length"><td colspan="3"><div class="empty">Stock suffisant partout.</div></td></tr>
          <tr v-for="p in d.lowStock" :key="p.ProductID"><td><b>{{ p.ProductName }}</b><br><small style="color:var(--muted)">{{ p.Category }}</small></td><td class="num"><span class="pill bad">{{ fmtNum(p.CurrentStock) }} {{ p.Unit }}</span></td><td class="num">{{ fmtNum(p.ReorderLevel) }}</td></tr>
        </tbody>
      </table></div></div>
      <div class="card"><div class="cardHead"><h3>Péremption proche / dépassée</h3></div><div class="tScroll"><table class="dt">
        <thead><tr><th>Produit</th><th>Péremption</th><th class="num">Jours</th></tr></thead>
        <tbody>
          <tr v-if="!d.nearExpiry.length"><td colspan="3"><div class="empty">Aucun produit proche de la péremption.</div></td></tr>
          <tr v-for="p in d.nearExpiry" :key="p.ProductID"><td><b>{{ p.ProductName }}</b></td><td>{{ fmtDate(p.ExpiryDate) }}</td><td class="num"><span class="pill" :class="p.DaysLeft <= 30 ? 'bad' : 'warn'">{{ p.DaysLeft }} j</span></td></tr>
        </tbody>
      </table></div></div>
    </div>
  </template>
</template>

<script setup>
import { ref, computed, nextTick, onMounted, onBeforeUnmount } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtNum, fmtDate, todayStr } from '../utils/format.js';

const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const from = ref(todayStr());
const to = ref(todayStr());
const d = ref(null);
const cTrend = ref(null), cHourly = ref(null), cPay = ref(null), cTop = ref(null), cCat = ref(null);
let charts = [];

const kpis = computed(() => {
  const k = d.value.kpis;
  const near = session.settings.NearExpiryDays || 90;
  return [
    { label: 'Ventes nettes', value: m(k.sales), color: 'var(--brand)', sub: k.orders + ' facture(s)' + (k.refundAmount ? ' · brut ' + m(k.grossSales) : '') },
    { label: 'Panier moyen', value: m(k.avgBill), color: 'var(--accent2)' },
    { label: 'Remises', value: m(k.discounts), color: 'var(--warnc)' },
    { label: 'Taxes', value: m(k.tax), color: 'var(--accent)' },
    { label: 'Part tiers payant', value: m(k.insurerPart || 0), color: 'var(--infoc)', sub: 'reste dû par les assureurs ' + m(k.insurerBalance || 0) },
    { label: 'Annulations', value: fmtNum(k.voids), color: 'var(--danger)', sub: m(k.voidedAmount) + ' exclus des ventes' },
    { label: 'Remboursements', value: m(k.refundAmount), color: 'var(--danger)', sub: fmtNum(k.refunds) + ' avoir(s) déduit(s) des ventes' },
    { label: 'En attente', value: k.heldOrders, color: 'var(--warnc)' },
    { label: 'Comptoirs occupés', value: k.openTables, color: 'var(--accent2)' },
    { label: 'Stock bas', value: k.lowStockCount, color: k.lowStockCount ? 'var(--danger)' : 'var(--brand)' },
    { label: 'Péremption proche', value: k.nearExpiryCount, color: k.nearExpiryCount ? 'var(--warnc)' : 'var(--brand)', sub: 'sous ' + near + ' jours' },
    { label: 'Périmés', value: k.expiredCount, color: k.expiredCount ? 'var(--danger)' : 'var(--brand)' }
  ];
});

const css = (n) => getComputedStyle(document.documentElement).getPropertyValue(n).trim();
function destroy() { charts.forEach((c) => c.destroy()); charts = []; }
async function draw() {
  if (!d.value) return;
  const { default: Chart } = await import('chart.js/auto');
  await nextTick();
  destroy();
  const tick = css('--c-tick'), grid = css('--c-grid');
  Chart.defaults.color = tick;
  Chart.defaults.font.family = 'Inter, sans-serif';
  const ax = { grid: { color: grid }, ticks: { color: tick } };
  const c = d.value.charts;
  const opt = { responsive: true, maintainAspectRatio: false, plugins: { legend: { display: false } }, scales: { x: ax, y: ax } };
  const mk = (el, cfg) => { if (el) charts.push(new Chart(el, cfg)); };
  mk(cTrend.value, { type: 'line', data: { labels: c.trend.map((x) => x.label), datasets: [{ data: c.trend.map((x) => x.value), borderColor: css('--c1'), backgroundColor: css('--c-fill'), fill: true, tension: 0.35, pointRadius: 3 }] }, options: opt });
  const hr = c.hourly.some((x) => x.value > 0) ? c.hourly.filter((x, i) => i >= 6 && i <= 23) : c.hourly.slice(8, 22);
  mk(cHourly.value, { type: 'bar', data: { labels: hr.map((x) => x.label), datasets: [{ data: hr.map((x) => x.value), backgroundColor: css('--c1'), borderRadius: 5 }] }, options: opt });
  const palette = [css('--c1'), css('--c2'), css('--c3'), css('--c4'), css('--c5'), '#8a6db1'];
  mk(cPay.value, { type: 'doughnut', data: { labels: c.paymentModes.map((x) => x.label), datasets: [{ data: c.paymentModes.map((x) => x.value), backgroundColor: palette, borderWidth: 0 }] }, options: { responsive: true, maintainAspectRatio: false, cutout: '62%', plugins: { legend: { position: 'bottom', labels: { boxWidth: 10, padding: 12 } } } } });
  mk(cTop.value, { type: 'bar', data: { labels: c.topProducts.map((x) => x.label), datasets: [{ data: c.topProducts.map((x) => x.value), backgroundColor: css('--c3'), borderRadius: 5 }] }, options: { ...opt, indexAxis: 'y', scales: { x: ax, y: { grid: { display: false }, ticks: { color: tick } } } } });
  mk(cCat.value, { type: 'bar', data: { labels: c.categorySales.map((x) => x.label), datasets: [{ data: c.categorySales.map((x) => x.value), backgroundColor: css('--c2'), borderRadius: 5 }] }, options: opt });
}
async function load() {
  const r = await ui.run('Chargement du tableau de bord...', () => api.get('/dashboard', { fromDate: from.value, toDate: to.value }));
  if (r) { d.value = r; draw(); }
}
const onTheme = () => draw();
onMounted(() => { load(); window.addEventListener('themechange', onTheme); });
onBeforeUnmount(() => { destroy(); window.removeEventListener('themechange', onTheme); });
</script>
