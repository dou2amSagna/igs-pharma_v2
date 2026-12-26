<template>
  <div class="tableWrap">
    <div class="tableTools">
      <div class="tSearch">
        <span class="lead" aria-hidden="true"><AppIcon name="search" :size="15" /></span>
        <input v-model="q" type="search" :placeholder="searchPlaceholder" :aria-label="searchPlaceholder.replace(/\.+$/, '') + ' dans le tableau'" @input="page = 1">
      </div>
      <!-- bouton de filtres propre à la page (panneau de droite géré par la page) -->
      <slot name="lead" />
      <button v-if="filterable" type="button" class="btn sm" :class="activeFilters.length ? 'primary' : 'secondary'" :aria-expanded="fOpen" title="Filtrer sur plusieurs colonnes à la fois" @click="fOpen = !fOpen"><AppIcon name="filter" :size="14" />Filtres<span v-if="activeFilters.length" class="fBadge">{{ activeFilters.length }}</span></button>
      <span class="tCount" role="status" aria-live="polite">{{ filtered.length }} enregistrement{{ filtered.length > 1 ? 's' : '' }}<template v-if="filtered.length !== rows.length"> sur {{ rows.length }}</template></span>
      <span class="spacer"></span>
      <slot name="tools" />
      <button v-if="exportName" class="btn secondary sm" title="Exporter les lignes affichées en Excel" @click="exportXlsx"><AppIcon name="download" :size="14" />Excel</button>
      <button v-if="exportName" class="btn secondary sm" title="Exporter les lignes affichées en CSV (séparateur ;)" @click="exportCsvFile"><AppIcon name="download" :size="14" />CSV</button>
      <button v-if="exportName" class="btn secondary sm" title="Lignes affichées en PDF : imprimer, ou « Enregistrer au format PDF » dans la fenêtre d'impression" @click="exportPdf"><AppIcon name="print" :size="14" />PDF</button>
    </div>
    <!-- filtres multicritères, dans le panneau de droite : chaque critère rempli s'ajoute aux autres (et à la recherche) -->
    <FilterDrawer v-if="filterable" :open="fOpen" :title="'Filtres' + (exportTitle ? ' · ' + exportTitle : '')" :count="filtered.length" noun="ligne(s)"
                  :active="activeFilters.length" @close="fOpen = false" @reset="resetFilters">
      <div v-for="d in filterDefs" :key="d.key" class="pfField">
        <label :for="uid + d.key">{{ d.label }}</label>
        <div v-if="d.kind === 'num'" class="fRange">
          <input :id="uid + d.key" v-model="fv[d.key + ':min']" type="number" step="any" placeholder="min" @input="page = 1">
          <input v-model="fv[d.key + ':max']" type="number" step="any" placeholder="max" :aria-label="d.label + ' maximum'" @input="page = 1">
        </div>
        <div v-else-if="d.kind === 'date'" class="fRange">
          <input :id="uid + d.key" v-model="fv[d.key + ':from']" type="date" :aria-label="d.label + ' du'" @change="page = 1">
          <input v-model="fv[d.key + ':to']" type="date" :aria-label="d.label + ' au'" @change="page = 1">
        </div>
        <select v-else-if="d.kind === 'list'" :id="uid + d.key" v-model="fv[d.key]" @change="page = 1">
          <option value="">Tous</option>
          <option v-for="o in d.options" :key="o.v" :value="o.v">{{ o.l }}</option>
        </select>
        <input v-else :id="uid + d.key" v-model="fv[d.key]" type="text" placeholder="contient..." @input="page = 1">
        <!-- raccourcis de période (factures par quinzaine) : sur le mois de la date « du », sinon le mois en cours -->
        <div v-if="d.kind === 'date' && datePresets" class="fPresets" role="group" :aria-label="'Période rapide · ' + d.label">
          <button type="button" title="Même période, mois précédent" aria-label="Mois précédent" @click="shiftPeriod(d.key, -1)">‹</button>
          <button type="button" :class="{ on: periodKind(d.key) === 'q1' }" @click="setPeriod(d.key, 'q1')">1re quinzaine</button>
          <button type="button" :class="{ on: periodKind(d.key) === 'q2' }" @click="setPeriod(d.key, 'q2')">2e quinzaine</button>
          <button type="button" :class="{ on: periodKind(d.key) === 'm' }" @click="setPeriod(d.key, 'm')">Mois</button>
          <button type="button" title="Même période, mois suivant" aria-label="Mois suivant" @click="shiftPeriod(d.key, 1)">›</button>
          <span v-if="periodKind(d.key)" class="fpMonth">{{ monthLabel(d.key) }}</span>
        </div>
      </div>
    </FilterDrawer>
    <div v-if="activeFilters.length" class="fChips">
      <span v-for="a in activeFilters" :key="a.id" class="fChip">{{ a.text }}<button type="button" :aria-label="'Retirer le filtre ' + a.text" @click="clearFilter(a)">×</button></span>
      <button type="button" class="fClear" @click="resetFilters">Tout effacer</button>
    </div>
    <!-- bilan de la sélection, propre à la page : lignes retenues par la recherche et les filtres (toutes les pages) -->
    <slot name="summary" :rows="filtered" :narrowed="activeFilters.length > 0 || !!String(query || '').trim()" :filters="activeFilters" />

    <div ref="scroller" class="tScroll" tabindex="0" :aria-label="caption || 'Tableau'" role="region">
      <table class="dt fit" :class="{ compact, stacked: stack }">
        <caption v-if="caption" class="srOnly">{{ caption }}</caption>
        <thead>
          <tr>
            <th v-for="c in visibleColumns" :key="c.key" :class="{ num: c.num }" :style="c.width ? { width: c.width } : null" scope="col"
                :aria-sort="sortKey === c.key ? (dir > 0 ? 'ascending' : 'descending') : 'none'">
              <button type="button" class="thSort" :title="'Trier par ' + c.label" @click="toggleSort(c.key)">{{ c.label }}<span v-if="sortKey === c.key" class="sArr" aria-hidden="true">{{ dir > 0 ? '▲' : '▼' }}</span></button>
            </th>
            <th v-if="$slots.actions">Actions</th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="!pageRows.length">
            <td :colspan="visibleColumns.length + ($slots.actions ? 1 : 0)">
              <div class="empty"><div class="eIc"><AppIcon :name="emptyIcon" :size="34" /></div>{{ emptyText }}</div>
            </td>
          </tr>
          <tr v-for="(r, i) in pageRows" :key="rowKey ? r[rowKey] : i">
            <td v-for="c in visibleColumns" :key="c.key" :class="{ num: c.num, wrap: c.wrap || (c.key === mainKey && foldedColumns.length), clip: c.clip, dtMain: c.key === mainKey }"
                :style="c.clip ? { maxWidth: c.clip } : null" :title="c.clip ? tipOf(c, r) : undefined" :data-label="c.label">
              <slot :name="'cell-' + c.key" :row="r" :value="r[c.key]">{{ c.format ? c.format(r[c.key], r) : display(r[c.key]) }}</slot>
              <!-- colonnes qui ne tiennent pas à cette largeur : en sous-ligne de la colonne principale -->
              <div v-if="c.key === mainKey && foldedColumns.length" class="dtFold">
                <span v-for="fc in foldedColumns" :key="fc.key" class="dtFi"><i>{{ fc.label }}</i>
                  <slot :name="'cell-' + fc.key" :row="r" :value="r[fc.key]">{{ fc.format ? fc.format(r[fc.key], r) : display(r[fc.key]) }}</slot></span>
              </div>
            </td>
            <td v-if="$slots.actions" data-label="Actions"><div class="rowBtns"><slot name="actions" :row="r" /></div></td>
          </tr>
        </tbody>
      </table>
    </div>
    <nav class="pager" aria-label="Pagination du tableau">
      <label class="perSel">Afficher
        <select v-model.number="perPage" aria-label="Lignes par page"><option v-for="n in PER_OPTIONS" :key="n" :value="n">{{ n }}</option></select>
        par page</label>
      <span class="spacer"></span>
      <span aria-live="polite">{{ rangeText }}</span>
      <button type="button" :disabled="page <= 1" aria-label="Première page" title="Première page" @click="page = 1">«</button>
      <button type="button" :disabled="page <= 1" aria-label="Page précédente" @click="page--">Préc.</button>
      <span class="pNo">Page {{ page }} / {{ pages }}</span>
      <button type="button" :disabled="page >= pages" aria-label="Page suivante" @click="page++">Suiv.</button>
      <button type="button" :disabled="page >= pages" aria-label="Dernière page" title="Dernière page" @click="page = pages">»</button>
    </nav>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, toRaw, nextTick, onMounted, onBeforeUnmount } from 'vue';
import { fold, searchWords, matchesAll, collator } from '../utils/search.js';
import AppIcon from './AppIcon.vue';
import FilterDrawer from './FilterDrawer.vue';
import { exportRows, exportCsv } from '../utils/excel.js';
import { printList } from '../utils/print.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';

// columns : [{ key, label, num?, format?(valeur, ligne), hidden?, wrap?, clip?, width? }] ; cellules personnalisables via
// le slot #cell-<clé>. hidden : colonne non affichée mais cherchable et exportée ; wrap : texte sur plusieurs lignes ;
// clip : largeur maximale (ex. '220px'), texte coupé avec infobulle ; width : largeur de la colonne.
// Pas de barre de défilement horizontale : quand le tableau ne tient pas, les colonnes passent une à une en sous-ligne de
// la colonne principale (main: true, sinon la première colonne à plusieurs lignes, sinon la première colonne de texte),
// en commençant par la plus à droite ; fold: n replie une colonne plus tôt, keep: true ne la replie jamais.
// Si le tableau ne tient toujours pas (téléphone), chaque ligne s'affiche en fiche « libellé : valeur ».
const props = defineProps({
  rows: { type: Array, default: () => [] },
  columns: { type: Array, required: true },
  searchPlaceholder: { type: String, default: 'Rechercher...' },
  exportName: { type: String, default: '' },
  // colonnes des exports (Excel, CSV, PDF) quand elles diffèrent de l'écran : { key, label, num?, format?, value?(ligne) }
  exportColumns: { type: Array, default: null },
  exportTitle: { type: String, default: '' },
  per: { type: Number, default: 12 },
  sort: { type: String, default: '' },
  initialDir: { type: Number, default: -1 },
  emptyText: { type: String, default: 'Aucun enregistrement.' },
  emptyIcon: { type: String, default: 'box' },
  rowKey: { type: String, default: '' },
  caption: { type: String, default: '' },
  // panneau de filtres multicritères (colonne : filter: false pour l'exclure, 'num' | 'date' | 'list' | 'text' pour forcer)
  filters: { type: Boolean, default: true },
  // lignes resserrées (moins de marge, police plus petite) pour les tableaux larges
  compact: { type: Boolean, default: false },
  // clé de mémorisation du nombre de lignes par page (sinon exportName ou caption)
  storageKey: { type: String, default: '' },
  // filtres de date : raccourcis 1re quinzaine (1–15), 2e quinzaine (16–fin), mois, mois précédent / suivant
  datePresets: { type: Boolean, default: false }
});

const shownColumns = computed(() => props.columns.filter((c) => !c.hidden));

/* ---------- ajustement à la largeur : colonnes repliées en sous-ligne, puis fiches ---------- */
const scroller = ref(null);
const folded = ref([]);
const stack = ref(false);
const mainKey = computed(() => {
  const cols = shownColumns.value;
  const c = cols.find((x) => x.main) || cols.find((x) => x.wrap) || cols.find((x) => !x.num && x.key !== 'ImageURL' && !(x.width && parseInt(x.width, 10) < 60)) || cols[0];
  return c ? c.key : '';
});
const visibleColumns = computed(() => shownColumns.value.filter((c) => !folded.value.includes(c.key)));
const foldedColumns = computed(() => shownColumns.value.filter((c) => folded.value.includes(c.key)));
/** Prochaine colonne à replier : fold le plus élevé d'abord, puis la plus à droite. */
function nextFold() {
  const cand = shownColumns.value.map((c, i) => ({ c, i })).filter(({ c }) => c.key !== mainKey.value && !c.keep && !folded.value.includes(c.key));
  cand.sort((a, b) => (b.c.fold || 0) - (a.c.fold || 0) || b.i - a.i);
  return cand.length ? cand[0].c.key : null;
}
const overflows = () => { const el = scroller.value; return !!el && el.clientWidth > 0 && el.scrollWidth > el.clientWidth + 1; };
let fitting = false;
let lastWidth = 0;
async function fit(reset) {
  if (fitting) return;
  fitting = true;
  try {
    if (reset) { folded.value = []; stack.value = false; }
    await nextTick();
    for (let i = 0; i < 40 && overflows() && !stack.value; i++) {
      const k = nextFold();
      if (k) folded.value = [...folded.value, k];
      else stack.value = true;
      await nextTick();
    }
  } finally { fitting = false; }
}
let ro = null;
let raf = 0;
onMounted(() => {
  fit(true);
  if (typeof ResizeObserver === 'undefined' || !scroller.value) return;
  ro = new ResizeObserver(() => {
    cancelAnimationFrame(raf);
    raf = requestAnimationFrame(() => {
      const w = scroller.value ? scroller.value.clientWidth : 0;
      if (!w) return;
      // plus large : on redéplie tout et on recalcule ; plus étroit : on replie ce qui dépasse
      const grew = w > lastWidth + 24;
      lastWidth = w;
      fit(grew && (folded.value.length > 0 || stack.value));
    });
  });
  ro.observe(scroller.value);
});
onBeforeUnmount(() => { if (ro) ro.disconnect(); cancelAnimationFrame(raf); });
watch(() => props.columns, () => fit(true));
const tipOf = (c, r) => { const v = shown(c, r); return v === null || v === undefined || typeof v === 'object' ? undefined : String(v); };

/* ---------- lignes par page : 10, 20, 50 ou 100, mémorisé par tableau sur ce poste ---------- */
const PER_OPTIONS = [10, 20, 50, 100];
const perKey = 'igs.dt.per.' + (props.storageKey || props.exportName || props.caption || 'table');
const perDefault = () => (PER_OPTIONS.includes(props.per) ? props.per : props.per <= 15 ? 10 : props.per <= 30 ? 20 : props.per <= 70 ? 50 : 100);
const perPage = ref((() => { try { const v = Number(localStorage.getItem(perKey)); return PER_OPTIONS.includes(v) ? v : perDefault(); } catch (e) { return perDefault(); } })());
watch(perPage, (v) => { try { localStorage.setItem(perKey, String(v)); } catch (e) { /* stockage indisponible */ } page.value = 1; });

/* ---------- filtres multicritères ---------- */
const uid = 'dtf' + Math.random().toString(36).slice(2, 8) + '-';
const fOpen = ref(false);
const fv = reactive({});
const DATE_KEY = /(date|Date|DateTime|At|Time|Jour|Day)$/;
const ISO_DAY = /^\d{4}-\d{2}-\d{2}/;
const dayOf = (v) => {
  if (v === null || v === undefined || v === '') return '';
  const t = String(v);
  if (ISO_DAY.test(t)) return t.slice(0, 10);
  const m = t.match(/^(\d{2})\/(\d{2})\/(\d{4})/);
  if (m) return m[3] + '-' + m[2] + '-' + m[1];
  return '';
};
const shown = (c, r) => { const v = r[c.key]; if (c.format) { try { return c.format(v, r); } catch (e) { return v; } } return v; };
const filterable = computed(() => props.filters && props.columns.some((c) => c.filter !== false));
/** Type de filtre de chaque colonne : imposé par la colonne, sinon déduit des valeurs (échantillon). */
const filterDefs = computed(() => {
  if (!fOpen.value && !Object.keys(fv).length) return [];
  const sample = props.rows.length > 3000 ? props.rows.slice(0, 3000) : props.rows;
  const defs = [];
  for (const c of props.columns) {
    if (c.filter === false) continue;
    let kind = typeof c.filter === 'string' ? c.filter : '';
    const vals = sample.map((r) => toRaw(r)[c.key]).filter((v) => v !== undefined && v !== null && v !== '');
    const complex = vals.some((v) => typeof v === 'object');
    if (!kind) {
      if (c.num) kind = 'num';
      else if (!complex && vals.length && (c.date || DATE_KEY.test(c.key)) && vals.every((v) => dayOf(v))) kind = 'date';
      else if (complex && !c.format) continue;
      else kind = 'list';
    }
    if (kind === 'list') {
      const seen = new Map();
      for (const r of sample) {
        const raw = toRaw(r)[c.key];
        if (raw === undefined || raw === null || raw === '' || typeof raw === 'object') continue;
        const k = String(raw);
        if (!seen.has(k)) seen.set(k, String(shown(c, r) ?? k));
        if (seen.size > 40) break;
      }
      if (seen.size > 40 || seen.size < 2) kind = 'text';
      else { defs.push({ key: c.key, label: c.label, kind, options: [...seen].map(([v, l]) => ({ v, l })).sort((a, b) => collator.compare(a.l, b.l)) }); continue; }
    }
    defs.push({ key: c.key, label: c.label, kind });
  }
  return defs;
});
const colOf = (k) => props.columns.find((c) => c.key === k) || { key: k, label: k };
const activeFilters = computed(() => {
  const out = [];
  for (const [id, v] of Object.entries(fv)) {
    if (v === '' || v === null || v === undefined) continue;
    const [key, part] = id.split(':');
    const c = colOf(key);
    let text = c.label + ' ';
    if (part === 'min') text += '≥ ' + v;
    else if (part === 'max') text += '≤ ' + v;
    else if (part === 'from') text += 'du ' + v.split('-').reverse().join('/');
    else if (part === 'to') text += 'au ' + v.split('-').reverse().join('/');
    else {
      const d = filterDefs.value.find((x) => x.key === key);
      const o = d && d.options ? d.options.find((x) => x.v === v) : null;
      text += (d && d.kind === 'list' ? '= ' : '∋ ') + (o ? o.l : v);
    }
    out.push({ id, key, part, value: v, text });
  }
  return out;
});
/* ---------- raccourcis de période (quinzaines, mois) ---------- */
const pad2 = (n) => String(n).padStart(2, '0');
const lastDay = (y, m) => new Date(Date.UTC(y, m, 0)).getUTCDate(); // m : 1 à 12
/** Mois de référence : celui de la date « du » choisie, sinon le mois en cours. */
function baseMonth(key) {
  const f = fv[key + ':from'];
  if (f && ISO_DAY.test(f)) return { y: Number(f.slice(0, 4)), m: Number(f.slice(5, 7)) };
  const t = new Date();
  return { y: t.getFullYear(), m: t.getMonth() + 1 };
}
/** Période saisie reconnue : 1re quinzaine, 2e quinzaine ou mois entier d'un même mois ('' sinon). */
function periodKind(key) {
  const f = fv[key + ':from'], t = fv[key + ':to'];
  if (!f || !t || f.slice(0, 7) !== t.slice(0, 7)) return '';
  const last = lastDay(Number(f.slice(0, 4)), Number(f.slice(5, 7)));
  const a = Number(f.slice(8, 10)), b = Number(t.slice(8, 10));
  if (a === 1 && b === 15) return 'q1';
  if (a === 16 && b === last) return 'q2';
  if (a === 1 && b === last) return 'm';
  return '';
}
function applyPeriod(key, y, m, kind) {
  const ym = y + '-' + pad2(m) + '-';
  const last = lastDay(y, m);
  fv[key + ':from'] = ym + (kind === 'q2' ? '16' : '01');
  fv[key + ':to'] = ym + (kind === 'q1' ? '15' : pad2(last));
  page.value = 1;
}
function setPeriod(key, kind) { const { y, m } = baseMonth(key); applyPeriod(key, y, m, kind); }
/** Même période (quinzaine ou mois) le mois précédent (-1) ou suivant (+1). */
function shiftPeriod(key, step) {
  const kind = periodKind(key) || 'm';
  const { y, m } = baseMonth(key);
  const n = y * 12 + (m - 1) + step;
  applyPeriod(key, Math.floor(n / 12), (n % 12) + 1, kind);
}
const MONTHS = ['janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre', 'novembre', 'décembre'];
function monthLabel(key) { const { y, m } = baseMonth(key); return MONTHS[m - 1] + ' ' + y; }

function clearFilter(a) { delete fv[a.id]; page.value = 1; }
function resetFilters() { Object.keys(fv).forEach((k) => delete fv[k]); page.value = 1; }
function passes(r) {
  for (const a of activeFilters.value) {
    const c = colOf(a.key);
    const raw = toRaw(r)[a.key];
    if (a.part === 'min' || a.part === 'max') {
      const n = Number(raw);
      if (raw === '' || raw === null || raw === undefined || !Number.isFinite(n)) return false;
      if (a.part === 'min' && n < Number(a.value)) return false;
      if (a.part === 'max' && n > Number(a.value)) return false;
    } else if (a.part === 'from' || a.part === 'to') {
      const d = dayOf(raw);
      if (!d) return false;
      if (a.part === 'from' && d < a.value) return false;
      if (a.part === 'to' && d > a.value) return false;
    } else {
      const d = filterDefs.value.find((x) => x.key === a.key);
      if (d && d.kind === 'list') { if (String(raw ?? '') !== a.value) return false; }
      else {
        const words = searchWords(a.value);
        if (!matchesAll(fold(String(shown(c, r) ?? '') + ' ' + String(raw ?? '')), words)) return false;
      }
    }
  }
  return true;
}

const q = ref('');
const page = ref(1);
const sortKey = ref(props.sort);
const dir = ref(props.initialDir);
watch(() => props.rows, () => { if (page.value > pages.value) page.value = 1; });

const display = (v) => (v === undefined || v === null ? '' : v);

/*
 * Recherche rapide, même sur le catalogue complet (7 000 articles) : le texte de chaque ligne (toutes les colonnes, en
 * minuscules et sans accents) est calculé une fois par jeu de lignes ; le tri ne se refait pas à chaque frappe ; sur
 * une grande liste, la saisie est prise en compte après une courte pause. Chaque mot saisi doit se trouver dans la ligne.
 */
const query = ref('');
let queryTimer = null;
watch(q, (v) => {
  clearTimeout(queryTimer);
  if (!String(v).trim() || props.rows.length < 1500) { query.value = v; return; }
  queryTimer = setTimeout(() => { query.value = v; }, 150);
});
onBeforeUnmount(() => clearTimeout(queryTimer));
let hayCache = new WeakMap();
watch([() => props.rows, () => props.columns], () => { hayCache = new WeakMap(); });
function hayOf(r) {
  const raw = toRaw(r);
  let h = hayCache.get(raw);
  if (h === undefined) {
    h = props.columns.map((c) => fold(raw[c.key])).join('\u0001');
    hayCache.set(raw, h);
  }
  return h;
}
const sorted = computed(() => {
  const rows = props.rows.slice();
  if (sortKey.value) {
    const k = sortKey.value;
    const d = dir.value;
    rows.sort((a, b) => {
      const x = a[k], y = b[k];
      if (typeof x === 'number' && typeof y === 'number') return (x - y) * d;
      return collator.compare(String(x ?? ''), String(y ?? '')) * d;
    });
  }
  return rows;
});
const filtered = computed(() => {
  const words = searchWords(query.value);
  const base = activeFilters.value.length ? sorted.value.filter(passes) : sorted.value;
  if (!words.length) return base;
  return base.filter((r) => matchesAll(hayOf(r), words));
});
const pages = computed(() => Math.max(1, Math.ceil(filtered.value.length / perPage.value)));
const pageRows = computed(() => filtered.value.slice((page.value - 1) * perPage.value, page.value * perPage.value));
// nouvelles lignes affichées (page, recherche, données) : des valeurs plus longues peuvent ne plus tenir
watch(pageRows, () => fit(false));
const rangeText = computed(() => {
  const n = filtered.value.length;
  if (!n) return '0 ligne';
  const a = (page.value - 1) * perPage.value + 1;
  return a + '–' + Math.min(n, page.value * perPage.value) + ' sur ' + n;
});

function toggleSort(k) {
  if (sortKey.value === k) dir.value = -dir.value;
  else { sortKey.value = k; dir.value = 1; }
}

/* ---------- exports : colonnes d'export (sinon celles de l'écran, sans les photos) ---------- */
const expCols = computed(() => (props.exportColumns || props.columns).filter((c) => !c.noExport && c.key !== 'ImageURL'));
const rawOf = (c, r) => (c.value ? c.value(r) : r[c.key]);
/** Valeur exportée : nombre brut (Excel, CSV) ou texte formaté comme à l'écran ; listes et objets en texte. */
function cellOut(c, r, text) {
  const v = rawOf(c, r);
  if (typeof v === 'number' && !text) return v;
  if (c.format) return c.format(v, r);
  if (v === null || v === undefined) return '';
  if (Array.isArray(v)) return v.map((x) => (x && typeof x === 'object' ? Object.values(x).join(' ') : x)).join(' | ');
  if (typeof v === 'object') return '';
  return typeof v === 'number' ? fmtExportNum(v) : v;
}
const fmtExportNum = (v) => (Number.isInteger(v) ? v.toLocaleString('fr-FR') : (Math.round(v * 100) / 100).toLocaleString('fr-FR')).replace(/\u202f|\u00a0/g, ' ');
function exportPdf() {
  const cols = expCols.value;
  const name = props.exportTitle || props.exportName.replace(/_/g, ' ');
  printList(name, filtered.value.length + ' ligne(s)' + (q.value ? ' · recherche « ' + q.value + ' »' : '') + (activeFilters.value.length ? ' · ' + activeFilters.value.length + ' filtre(s)' : ''),
    cols.map((c) => c.label), filtered.value.map((r) => cols.map((c) => cellOut(c, r, true))), useSession().settings || {},
    { landscape: cols.length > 7, num: cols.map((c, i) => (c.num ? i : -1)).filter((i) => i >= 0) });
}

async function exportXlsx() {
  try {
    await exportRows(props.exportName, expCols.value.map((c) => c.label), filtered.value.map((r) => expCols.value.map((c) => cellOut(c, r, false))));
    useUi().toast('Fichier Excel téléchargé.');
  } catch (e) { useUi().error(e); }
}

/** CSV des lignes affichées (recherche et tri appliqués), valeurs formatées comme à l'écran sauf les nombres. */
function exportCsvFile() {
  try {
    exportCsv(props.exportName, expCols.value.map((c) => c.label), filtered.value.map((r) => expCols.value.map((c) => cellOut(c, r, false))));
    useUi().toast('Fichier CSV téléchargé.');
  } catch (e) { useUi().error(e); }
}
</script>

<style scoped>
.dtFold { display: flex; flex-wrap: wrap; gap: 2px 12px; margin-top: 3px; font-size: 11.5px; color: var(--muted); font-weight: 500; white-space: normal; }
.dtFi { display: inline-flex; flex-wrap: wrap; align-items: baseline; gap: 0 4px; min-width: 0; max-width: 100%; overflow-wrap: anywhere; }
.dtFold :deep(*) { white-space: normal; max-width: 100%; }
.dtFi > i { font-style: normal; font-weight: 700; font-size: 10.5px; text-transform: uppercase; letter-spacing: .2px; }
.dtFi > i::after { content: ' :'; }
.dtFi :deep(.pill) { font-size: 10.5px; padding: 1px 6px; }
.fBadge { margin-left: 5px; background: #fff; color: var(--brand); border-radius: 999px; padding: 0 6px; font-size: 11px; font-weight: 800; }
.fChips { display: flex; flex-wrap: wrap; gap: 5px; align-items: center; margin: 0 0 8px; }
.fChip { display: inline-flex; align-items: center; gap: 4px; background: var(--softer); border: 1px solid var(--line2); color: var(--ink); border-radius: 999px; padding: 2px 4px 2px 10px; font-size: 12px; font-weight: 600; }
.fChip button { border: none; background: none; color: var(--muted); font-size: 15px; line-height: 1; cursor: pointer; padding: 0 4px; border-radius: 50%; }
.fChip button:hover { color: var(--danger); }
.perSel { display: inline-flex; align-items: center; gap: 6px; font-size: 12.5px; color: var(--muted); }
.perSel select { width: auto; padding: 3px 6px; font-size: 12.5px; border-radius: 8px; }
.pager .spacer { flex: 1; }
.pNo { color: var(--ink); font-weight: 600; }
.fClear { border: none; background: none; color: var(--brand); font: inherit; font-size: 12px; font-weight: 700; text-decoration: underline; cursor: pointer; }
.fPresets { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; margin-top: 6px; }
.fPresets button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 8px; padding: 3px 8px; font: inherit; font-size: 12px; font-weight: 600; cursor: pointer; }
.fPresets button.on { background: var(--brand); border-color: var(--brand); color: #fff; }
.fPresets button:hover:not(.on) { border-color: var(--brand); }
.fpMonth { font-size: 11.5px; color: var(--muted); margin-left: 2px; }
</style>
