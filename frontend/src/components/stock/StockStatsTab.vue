<template>
  <!-- Gestion des stocks › Statistiques : état du stock du jour (valeurs, péremptions, rayons) et chiffres de la période choisie -->
  <div class="filters stBar">
    <PeriodFilter :from="from" :to="to" @change="setPeriod" />
    <span class="rowFlex stActs">
      <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
      <button class="btn primary" :disabled="!r" @click="viewPdf"><AppIcon name="doc" :size="15" />Rapport PDF</button>
      <button class="btn secondary" :disabled="!r" @click="dlPdf"><AppIcon name="download" :size="15" />Télécharger</button>
      <button class="btn secondary" :disabled="!r" @click="mailPdf"><AppIcon name="mail" :size="15" />E-mail</button>
      <button class="btn wa" :disabled="!r" @click="waPdf"><AppIcon name="whatsapp" :size="15" />WhatsApp</button>
    </span>
  </div>
  <p class="fHint">L'état du stock, ses valeurs et ses péremptions sont ceux d'aujourd'hui ; les mouvements, les ventes et les pertes portent sur la période choisie. Le rapport PDF reprend tout, au format des rapports de la pharmacie.</p>

  <div v-if="failed" class="annBar danger"><AppIcon name="alert" :size="15" /><span>Les statistiques n'ont pas pu être calculées.</span><button class="btn primary sm" @click="load">Réessayer</button></div>
  <div v-else-if="!r" class="skel" style="height:420px"></div>
  <template v-else>
    <!-- état du stock -->
    <h3 class="stH">État du stock au {{ fmtDate(r.referenceDate) }}</h3>
    <div class="kpiGrid">
      <div class="kpi"><span>Articles en stock</span><b>{{ fmtNum(st.products) }}</b><small>{{ fmtNum(st.lots) }} lot(s) · {{ fmtNum(st.boxes) }} boîte(s){{ st.looseUnits ? ' + ' + fmtNum(st.looseUnits) + ' unité(s)' : '' }}</small></div>
      <div class="kpi"><span>Prix public total</span><b>{{ m(st.publicValue) }}</b><small>{{ st.publicHt !== st.publicValue ? 'HT ' + m(st.publicHt) : 'prix de vente (PPU)' }}</small></div>
      <div class="kpi"><span>Prix de cession total</span><b>{{ m(st.costValue) }}</b><small>prix d'achat (PCU)</small></div>
      <div class="kpi"><span>Marge estimée</span><b :style="{ color: st.margin < 0 ? 'var(--danger)' : '' }">{{ m(st.margin) }}</b><small>{{ st.marginRate === null ? 'si tout le stock est vendu' : pctTxt(st.marginRate) + ' du prix public HT · coef. ' + decTxt(st.coefficient, 2) }}</small></div>
      <div class="kpi"><span>Péremption sous 6 mois</span><b :style="{ color: exp.within6Pct >= 20 ? 'var(--danger)' : '' }">{{ exp.within6Pct === null ? '-' : pctTxt(exp.within6Pct) }}</b><small>{{ fmtNum(exp.within6Lots) }} lot(s) · {{ m(exp.within6Cost) }}</small></div>
      <div class="kpi"><span>Déjà périmés en stock</span><b :style="{ color: exp.expiredLots ? 'var(--danger)' : '' }">{{ fmtNum(exp.expiredLots) }}</b><small>{{ exp.expiredLots ? m(exp.expiredCost) + ' à retirer de la vente' : 'aucun lot périmé' }}</small></div>
      <div class="kpi"><span>Ruptures</span><b :style="{ color: st.outOfStock ? 'var(--danger)' : '' }">{{ fmtNum(st.outOfStock) }}</b><small>{{ fmtNum(st.lowStock) }} en stock bas · {{ fmtNum(st.overStock) }} en surstock</small></div>
      <div class="kpi"><span>Durée de vie restante</span><b>{{ exp.averageMonths === null ? '-' : decTxt(exp.averageMonths, 1) + ' mois' }}</b><small>{{ exp.nextExpiry ? 'prochaine péremption le ' + fmtDate(exp.nextExpiry) : 'moyenne pondérée par la valeur' }}</small></div>
    </div>

    <div class="stCols">
      <div class="card"><div class="cardHead"><h3><AppIcon name="clock" :size="16" /> Dates de péremption</h3></div><div class="cardBody">
        <table class="dt compact barTbl">
          <thead><tr><th>Échéance</th><th class="num">Lots</th><th class="num">Boîtes</th><th class="num">Valeur PCU</th><th class="barCol">{{ byValue ? 'Part de la valeur' : 'Part des boîtes' }}</th></tr></thead>
          <tbody><tr v-for="b in exp.buckets" :key="b.key">
            <td>{{ b.label }}</td><td class="num">{{ fmtNum(b.lots) }}</td><td class="num">{{ qtyTxt(b.quantity) }}</td><td class="num">{{ m(b.cost) }}</td>
            <td class="barCol"><div class="bar" role="img" :aria-label="b.label + ' : ' + pctTxt(share(b)) + ', ' + m(b.cost)" :title="b.label + ' : ' + fmtNum(b.lots) + ' lot(s), ' + qtyTxt(b.quantity) + ' boîte(s), ' + m(b.cost) + ' (' + pctTxt(share(b)) + ')'">
              <i :style="{ width: barW(share(b), maxShare) + '%', background: BAR[b.key] || 'var(--brand)' }"></i><em>{{ pctTxt(share(b)) }}</em></div></td>
          </tr></tbody>
        </table>
        <ul class="stats"><li v-for="s in expiryStats" :key="s">{{ s }}</li></ul>
      </div></div>

      <div class="card"><div class="cardHead"><h3><AppIcon name="calendar" :size="16" /> Péremptions des 12 prochains mois</h3></div><div class="cardBody">
        <table class="dt compact barTbl">
          <thead><tr><th>Mois</th><th class="num">Lots</th><th class="num">Boîtes</th><th class="num">Valeur PCU</th><th class="barCol"></th></tr></thead>
          <tbody><tr v-for="c in r.calendar" :key="c.month">
            <td>{{ c.label }}</td><td class="num">{{ fmtNum(c.lots) }}</td><td class="num">{{ qtyTxt(c.quantity) }}</td><td class="num">{{ m(c.cost) }}</td>
            <td class="barCol"><div class="bar" role="img" :aria-label="c.label + ' : ' + m(c.cost)" :title="c.label + ' : ' + fmtNum(c.lots) + ' lot(s), ' + qtyTxt(c.quantity) + ' boîte(s), ' + m(c.cost)">
              <i :style="{ width: barW(c.cost, maxMonth) + '%', background: 'var(--brand)' }"></i></div></td>
          </tr></tbody>
        </table>
        <p class="fHint" style="margin:6px 0 0">Valeur au prix de cession des lots en stock qui se périment chaque mois : de quoi prévoir les retours fournisseurs et les promotions.</p>
      </div></div>
    </div>

    <div class="card mb14"><div class="cardHead"><h3><AppIcon name="alert" :size="16" /> À écouler en priorité (périmés ou péremption dans les 6 mois)</h3></div><div class="cardBody">
      <p v-if="!exp.soon.length" class="fHint" style="margin:0">Aucun lot périmé ni de péremption dans les 6 mois.</p>
      <div v-else class="tScroll"><table class="dt compact">
        <thead><tr><th>Article</th><th>Lot</th><th>Péremption</th><th class="num">Boîtes</th><th class="num">Valeur PCU</th><th class="num">Valeur PPU</th></tr></thead>
        <tbody><tr v-for="s in exp.soon" :key="s.name + s.lot + s.expiry">
          <td><b>{{ s.name }}</b></td><td>{{ s.lot || '-' }}</td><td :style="{ color: s.expiry < r.referenceDate ? 'var(--danger)' : 'var(--warn-ink)' }">{{ fmtDate(s.expiry) }}{{ s.expiry < r.referenceDate ? ' (périmé)' : '' }}</td>
          <td class="num">{{ qtyTxt(s.quantity) }}</td><td class="num">{{ m(s.cost) }}</td><td class="num">{{ m(s.public) }}</td></tr></tbody>
      </table></div>
      <p v-if="exp.soonCount > exp.soon.length" class="fHint" style="margin:6px 0 0">… et {{ exp.soonCount - exp.soon.length }} autre(s) lot(s) : liste complète dans Rapports › État du stock lot par lot.</p>
    </div></div>

    <div class="card mb14"><div class="cardHead"><h3><AppIcon name="layers" :size="16" /> Stock par rayon</h3></div><div class="cardBody">
      <div class="tScroll"><table class="dt compact">
        <thead><tr><th>Rayon</th><th class="num">Articles</th><th class="num">Lots</th><th class="num">Boîtes</th><th class="num">Valeur PCU</th><th class="num">Part</th><th class="num">Sous 6 mois</th><th class="num">Part du rayon</th><th class="num">Périmés</th></tr></thead>
        <tbody><tr v-for="s in r.shelves" :key="s.name">
          <td><b>{{ s.name }}</b></td><td class="num">{{ fmtNum(s.products) }}</td><td class="num">{{ fmtNum(s.lots) }}</td><td class="num">{{ qtyTxt(s.quantity) }}</td>
          <td class="num">{{ m(s.cost) }}</td><td class="num">{{ s.share === null ? '-' : pctTxt(s.share) }}</td><td class="num">{{ m(s.within6Cost) }}</td>
          <td class="num"><b :style="{ color: s.within6Pct >= 20 ? 'var(--danger)' : '' }">{{ s.within6Pct === null ? '-' : pctTxt(s.within6Pct) }}</b></td>
          <td class="num" :style="{ color: s.expiredCost ? 'var(--danger)' : '' }">{{ s.expiredCost ? m(s.expiredCost) : '-' }}</td></tr></tbody>
      </table></div>
    </div></div>

    <!-- période -->
    <h3 class="stH">{{ periodTxt }}</h3>
    <div class="kpiGrid">
      <div class="kpi"><span>Chiffre d'affaires</span><b>{{ m(sa.revenue) }}</b><small>{{ fmtNum(sa.tickets) }} vente(s) · {{ fmtNum(sa.products) }} article(s)</small></div>
      <div class="kpi"><span>Coût des ventes</span><b>{{ m(sa.cost) }}</b><small>{{ m(sa.costPerDay) }} par jour en moyenne</small></div>
      <div class="kpi"><span>Marge brute</span><b>{{ m(sa.margin) }}</b><small>{{ sa.marginRate === null ? '-' : pctTxt(sa.marginRate) + ' du CA' }}</small></div>
      <div class="kpi"><span>Couverture du stock</span><b>{{ sa.coverageDays === null ? '-' : fmtNum(sa.coverageDays) + ' jours' }}</b><small>au rythme des ventes de la période</small></div>
      <div class="kpi"><span>Variation du stock</span><b :style="{ color: mv.netCost < 0 ? 'var(--danger)' : '' }">{{ signed(mv.netCost) }}</b><small>entrées − sorties − pertes, au prix de cession</small></div>
      <div class="kpi"><span>Pertes par péremption</span><b :style="{ color: lost.cost ? 'var(--danger)' : '' }">{{ m(lost.cost) }}</b><small>{{ lost.cost && sa.cost ? pctTxt(100 * lost.cost / sa.cost) + ' du coût des ventes' : fmtNum(lost.lots) + ' lot(s)' }}</small></div>
      <div class="kpi"><span>Péremptions dans la période</span><b>{{ fmtNum(pe.inPeriodLots) }}</b><small>lot(s) encore en stock · {{ m(pe.inPeriodCost) }}</small></div>
      <div class="kpi"><span>Stock sans vente</span><b>{{ fmtNum(dor.products) }}</b><small>article(s) · {{ m(dor.cost) }}{{ dor.share === null ? '' : ' (' + pctTxt(dor.share) + ' du stock)' }}</small></div>
    </div>

    <div class="stCols">
      <div class="card"><div class="cardHead"><h3><AppIcon name="updown" :size="16" /> Mouvements de stock</h3></div><div class="cardBody">
        <p v-if="!moves.length" class="fHint" style="margin:0">Aucun mouvement de stock sur la période.</p>
        <table v-else class="dt compact">
          <thead><tr><th>Mouvement</th><th class="num">Lignes</th><th class="num">Boîtes</th><th class="num">Valeur PCU</th></tr></thead>
          <tbody><tr v-for="x in moves" :key="x.key"><td><span class="pill" :class="GROUP[x.group].cls" style="margin-right:6px">{{ GROUP[x.group].l }}</span>{{ x.label }}</td>
            <td class="num">{{ fmtNum(x.lines) }}</td><td class="num">{{ qtyTxt(x.quantity) }}</td><td class="num">{{ m(x.cost) }}</td></tr></tbody>
        </table>
        <div class="tRow"><span class="tl">Entrées</span><b>{{ m(mv.inCost) }}</b></div>
        <div class="tRow"><span class="tl">Sorties (ventes, retours, envois)</span><b>{{ m(mv.outCost) }}</b></div>
        <div class="tRow"><span class="tl">Pertes (péremption, casse, autres sorties)</span><b>{{ m(mv.lossCost) }}</b></div>
        <div class="tRow"><span class="tl">Corrections et inventaires (solde)</span><b>{{ signed(mv.adjustCost) }}</b></div>
      </div></div>

      <div class="card"><div class="cardHead"><h3><AppIcon name="alert" :size="16" /> Pertes par péremption</h3></div><div class="cardBody">
        <p v-if="!lost.top.length" class="fHint" style="margin:0">Aucun retrait pour péremption ni périmé retourné au fournisseur sur la période.</p>
        <table v-else class="dt compact">
          <thead><tr><th>Article</th><th>Lot</th><th class="num">Boîtes</th><th class="num">Valeur PCU</th><th>Sortie</th></tr></thead>
          <tbody><tr v-for="x in lost.top" :key="x.name + x.lot"><td><b>{{ x.name }}</b><br><small class="sub">{{ x.expiry ? 'pér. ' + fmtDate(x.expiry) : '' }}</small></td><td>{{ x.lot || '-' }}</td>
            <td class="num">{{ qtyTxt(x.quantity) }}</td><td class="num">{{ m(x.cost) }}</td><td>{{ x.returned ? 'Retour fournisseur' : 'Retrait' }}</td></tr></tbody>
        </table>
      </div></div>
    </div>

    <div class="stCols">
      <div class="card"><div class="cardHead"><h3><AppIcon name="chart" :size="16" /> Articles les plus vendus</h3></div><div class="cardBody">
        <p v-if="!r.topSold.length" class="fHint" style="margin:0">Aucune vente sur la période.</p>
        <table v-else class="dt compact">
          <thead><tr><th>Article</th><th class="num">Boîtes vendues</th><th class="num">CA</th><th class="num">Stock</th><th class="num">Couverture</th></tr></thead>
          <tbody><tr v-for="x in r.topSold" :key="x.name"><td><b>{{ x.name }}</b></td><td class="num">{{ qtyTxt(x.boxes) }}</td><td class="num">{{ m(x.revenue) }}</td>
            <td class="num">{{ qtyTxt(x.stock) }}</td><td class="num"><b :style="{ color: x.coverageDays !== null && x.coverageDays < 7 ? 'var(--danger)' : '' }">{{ x.coverageDays === null ? '-' : fmtNum(x.coverageDays) + ' j' }}</b></td></tr></tbody>
        </table>
        <p class="fHint" style="margin:6px 0 0">Couverture : jours de vente que le stock actuel permet au rythme de la période (en rouge sous 7 jours).</p>
      </div></div>

      <div class="card"><div class="cardHead"><h3><AppIcon name="box" :size="16" /> Stock sans vente sur la période</h3></div><div class="cardBody">
        <p v-if="!dor.top.length" class="fHint" style="margin:0">Tous les articles en stock se sont vendus sur la période.</p>
        <table v-else class="dt compact">
          <thead><tr><th>Article</th><th class="num">Lots</th><th class="num">Boîtes</th><th class="num">Valeur PCU</th></tr></thead>
          <tbody><tr v-for="x in dor.top" :key="x.name"><td><b>{{ x.name }}</b></td><td class="num">{{ fmtNum(x.lots) }}</td><td class="num">{{ qtyTxt(x.quantity) }}</td><td class="num">{{ m(x.cost) }}</td></tr></tbody>
        </table>
        <p v-if="dor.products > dor.top.length" class="fHint" style="margin:6px 0 0">Les {{ dor.top.length }} plus coûteux sur {{ fmtNum(dor.products) }}.</p>
      </div></div>
    </div>
  </template>

  <div v-if="pdfUrl" class="pdfBack" @mousedown.self="closePdf"><div class="pdfModal">
    <div class="pdfHead"><b>Rapport de stock</b><span class="rowFlex" style="gap:6px"><button class="btn sm secondary" @click="printPdf"><AppIcon name="print" :size="14" />Imprimer</button><button class="btn sm secondary" @click="closePdf">Fermer</button></span></div>
    <iframe :src="pdfUrl" title="Rapport de stock"></iframe>
  </div></div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../AppIcon.vue';
import PeriodFilter from '../PeriodFilter.vue';
import { java, fetchBlob } from '../../api.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { fmtNum, fmtDate, money, todayStr } from '../../utils/format.js';
import { downloadBlob } from '../../utils/share.js';

const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
// tranches de péremption : périmés en rouge, moins de 6 mois en ambre, sans date en gris (le libellé est toujours écrit)
const BAR = { EXPIRED: 'var(--danger)', M3: 'var(--warnc)', M6: 'var(--warnc)', NONE: 'var(--c-tick)' };
const GROUP = { IN: { l: 'Entrée', cls: 'ok' }, OUT: { l: 'Sortie', cls: '' }, LOSS: { l: 'Perte', cls: 'bad' }, ADJ: { l: 'Correction', cls: 'warn' } };

const from = ref(todayStr().slice(0, 8) + '01');
const to = ref(todayStr());
const r = ref(null);
const st = computed(() => r.value.stock);
const exp = computed(() => r.value.expiry);
const mv = computed(() => r.value.movements);
const sa = computed(() => r.value.sales);
const pe = computed(() => r.value.periodExpiry);
const lost = computed(() => r.value.periodExpiry.lost);
const dor = computed(() => r.value.dormant);
const moves = computed(() => mv.value.rows.filter((x) => x.lines > 0));
const byValue = computed(() => st.value.costValue > 0);
const share = (b) => (byValue.value ? b.pctValue : b.pctQty) || 0;
const maxShare = computed(() => Math.max(0, ...exp.value.buckets.map(share)));
const maxMonth = computed(() => Math.max(0, ...r.value.calendar.map((c) => c.cost)));
const barW = (v, max) => (max > 0 ? Math.max(v > 0 ? 1 : 0, Math.round((100 * v) / max)) : 0);
const periodTxt = computed(() => (from.value === to.value ? 'Journée du ' + fmtDate(from.value) : 'Période du ' + fmtDate(from.value) + ' au ' + fmtDate(to.value)));

const decTxt = (v, d) => (v === null || v === undefined ? '-' : Number(v).toLocaleString('fr-FR', { minimumFractionDigits: d, maximumFractionDigits: d }));
const pctTxt = (v) => decTxt(v, 1) + ' %';
const qtyTxt = (v) => (Math.abs(v - Math.round(v)) < 0.05 ? fmtNum(Math.round(v)) : decTxt(v, 1));
const signed = (v) => (v > 0 ? '+' : v < 0 ? '−' : '') + m(Math.abs(v));
const expiryStats = computed(() => {
  const e = exp.value;
  const out = [];
  if (e.within6Pct !== null) out.push(`${pctTxt(e.within6Pct)} du stock (${m(e.within6Cost)} au prix de cession, ${m(e.within6Public)} au prix public) est périmé ou se périme dans les 6 mois.`);
  if (e.expiredLots) out.push(`${fmtNum(e.expiredLots)} lot(s) en stock déjà périmé(s) : ${m(e.expiredCost)} au prix de cession, à retirer de la vente.`);
  if (e.nextExpiry) out.push(`Prochaine péremption : ${fmtDate(e.nextExpiry)}.`);
  if (e.averageMonths !== null) out.push(`Durée de vie restante moyenne (pondérée par la valeur) : ${decTxt(e.averageMonths, 1)} mois.`);
  if (e.undatedLots) out.push(`${fmtNum(e.undatedLots)} lot(s) sans date de péremption.`);
  return out;
});

const query = () => '?from=' + from.value + '&to=' + to.value;
const failed = ref(false);
async function load() {
  r.value = null;
  failed.value = false;
  const res = await ui.run('Calcul des statistiques...', () => java.get('/stock/report', { from: from.value, to: to.value }));
  r.value = res || null;
  failed.value = !res;
}
function setPeriod(p) { from.value = p.from; to.value = p.to; load(); }

const pdfPath = () => '/stock/report/pdf' + query();
const pdfName = () => 'Rapport_stock_' + from.value + '_' + to.value + '.pdf';
const pdfUrl = ref('');
function closePdf() { if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value); pdfUrl.value = ''; }
async function viewPdf() {
  const blob = await ui.run('Préparation du PDF...', () => fetchBlob(pdfPath()));
  if (blob) { closePdf(); pdfUrl.value = URL.createObjectURL(blob); }
}
function printPdf() {
  const w = window.open(pdfUrl.value, '_blank');
  if (w) w.addEventListener('load', () => { try { w.print(); } catch (e) { /* le lecteur PDF imprime lui-même */ } });
}
async function dlPdf() {
  const blob = await ui.run('Préparation du PDF...', () => fetchBlob(pdfPath()));
  if (blob) downloadBlob(blob, pdfName());
}
const MAIL_KEY = 'igs-stock-report-mail';
async function mailPdf() {
  let last = '';
  try { last = localStorage.getItem(MAIL_KEY) || ''; } catch (e) { /* stockage indisponible */ }
  const f = await ui.form({ title: 'Envoyer le rapport de stock par e-mail', icon: 'mail', okLabel: 'Envoyer',
    message: periodTxt.value + '. Le PDF part en pièce jointe, au nom de la pharmacie (le destinataire peut répondre directement).',
    fields: [{ key: 'to', label: 'Adresse e-mail (le comptable, par exemple)', value: last, type: 'email', required: true },
      { key: 'message', label: 'Message (facultatif)', value: '', type: 'textarea' }] });
  if (!f) return;
  const ok = await ui.run('Envoi...', () => java.post('/stock/report/email' + query(), { to: f.to, message: f.message || null }));
  if (ok) { try { localStorage.setItem(MAIL_KEY, f.to); } catch (e) { /* stockage indisponible */ } ui.toast('Rapport envoyé à ' + f.to + '.'); }
}
function waPdf() {
  const path = pdfPath();
  const name = pdfName();
  ui.sendPdf({ title: 'Rapport de stock par WhatsApp', make: async () => ({ blob: await fetchBlob(path), name }), phone: '',
    caption: 'Rapport de stock · ' + periodTxt.value + ' · ' + (session.settings.BusinessName || ''), ref: 'stock-report-' + from.value + '-' + to.value });
}
onMounted(load);
onBeforeUnmount(closePdf);
</script>

<style scoped>
.stBar { display: flex; flex-wrap: wrap; gap: 10px; align-items: flex-end; margin-bottom: 8px; }
.stBar :deep(.field) { margin: 0; }
.stActs { gap: 6px; flex-wrap: wrap; margin-left: auto; }
.stH { margin: 16px 0 8px; font-size: 15px; }
.kpiGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: 10px; margin-bottom: 14px; }
.kpi { background: var(--card); border: 1px solid var(--line); border-radius: 12px; padding: 10px 12px; display: flex; flex-direction: column; gap: 2px; }
.kpi span { color: var(--muted); font-size: 12.5px; }
.kpi b { font-size: 19px; color: var(--ink); }
.kpi small { color: var(--muted); font-size: 11.5px; }
.stCols { display: grid; grid-template-columns: repeat(auto-fit, minmax(420px, 1fr)); gap: 14px; margin-bottom: 14px; }
.barTbl .barCol { width: 34%; }
/* barre horizontale fine : extrémité arrondie côté valeur, carrée côté base */
.bar { display: flex; align-items: center; gap: 6px; min-height: 18px; }
.bar i { display: block; height: 10px; border-radius: 0 4px 4px 0; flex: 0 0 auto; max-width: calc(100% - 52px); }
.bar em { font-style: normal; font-size: 12px; color: var(--muted); white-space: nowrap; }
.stats { margin: 10px 0 0; padding-left: 18px; line-height: 1.6; color: var(--ink); }
.pdfBack { position: fixed; inset: 0; background: rgba(15, 23, 42, .45); z-index: 80; display: grid; place-items: center; padding: 16px; }
.pdfModal { width: min(980px, 100%); height: 92vh; background: var(--card, #fff); border-radius: 12px; padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.pdfHead { display: flex; justify-content: space-between; align-items: center; }
.pdfModal iframe { flex: 1; width: 100%; border: 1px solid var(--line); border-radius: 8px; }
@media (max-width: 720px) { .stCols { grid-template-columns: 1fr; } .stActs { margin-left: 0; } }
</style>
