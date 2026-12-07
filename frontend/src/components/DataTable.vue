<template>
  <div class="tableWrap">
    <div class="tableTools">
      <div class="tSearch">
        <span class="lead" aria-hidden="true"><AppIcon name="search" :size="15" /></span>
        <input v-model="q" type="search" :placeholder="searchPlaceholder" :aria-label="searchPlaceholder.replace(/\.+$/, '') + ' dans le tableau'" @input="page = 1">
      </div>
      <span class="tCount" role="status" aria-live="polite">{{ filtered.length }} enregistrement{{ filtered.length > 1 ? 's' : '' }}</span>
      <span class="spacer"></span>
      <slot name="tools" />
      <button v-if="exportName" class="btn secondary sm" title="Exporter les lignes affichées en Excel" @click="exportXlsx"><AppIcon name="download" :size="14" />Excel</button>
      <button v-if="exportName" class="btn secondary sm" title="Exporter les lignes affichées en CSV (séparateur ;)" @click="exportCsvFile"><AppIcon name="download" :size="14" />CSV</button>
    </div>
    <div class="tScroll" tabindex="0" :aria-label="caption || 'Tableau'" role="region">
      <table class="dt">
        <caption v-if="caption" class="srOnly">{{ caption }}</caption>
        <thead>
          <tr>
            <th v-for="c in columns" :key="c.key" :class="{ num: c.num }" scope="col"
                :aria-sort="sortKey === c.key ? (dir > 0 ? 'ascending' : 'descending') : 'none'">
              <button type="button" class="thSort" :title="'Trier par ' + c.label" @click="toggleSort(c.key)">{{ c.label }}<span v-if="sortKey === c.key" class="sArr" aria-hidden="true">{{ dir > 0 ? '▲' : '▼' }}</span></button>
            </th>
            <th v-if="$slots.actions">Actions</th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="!pageRows.length">
            <td :colspan="columns.length + ($slots.actions ? 1 : 0)">
              <div class="empty"><div class="eIc"><AppIcon :name="emptyIcon" :size="34" /></div>{{ emptyText }}</div>
            </td>
          </tr>
          <tr v-for="(r, i) in pageRows" :key="rowKey ? r[rowKey] : i">
            <td v-for="c in columns" :key="c.key" :class="{ num: c.num }">
              <slot :name="'cell-' + c.key" :row="r" :value="r[c.key]">{{ c.format ? c.format(r[c.key], r) : display(r[c.key]) }}</slot>
            </td>
            <td v-if="$slots.actions"><div class="rowBtns"><slot name="actions" :row="r" /></div></td>
          </tr>
        </tbody>
      </table>
    </div>
    <nav class="pager" aria-label="Pagination du tableau">
      <span aria-live="polite">Page {{ page }} sur {{ pages }}</span>
      <button type="button" :disabled="page <= 1" aria-label="Page précédente" @click="page--">Préc.</button>
      <button type="button" :disabled="page >= pages" aria-label="Page suivante" @click="page++">Suiv.</button>
    </nav>
  </div>
</template>

<script setup>
import { ref, computed, watch, toRaw, onBeforeUnmount } from 'vue';
import { fold, searchWords, matchesAll, collator } from '../utils/search.js';
import AppIcon from './AppIcon.vue';
import { exportRows, exportCsv } from '../utils/excel.js';
import { useUi } from '../stores/ui.js';

// columns : [{ key, label, num?, format?(valeur, ligne) }] ; cellules personnalisables via le slot #cell-<clé>
const props = defineProps({
  rows: { type: Array, default: () => [] },
  columns: { type: Array, required: true },
  searchPlaceholder: { type: String, default: 'Rechercher...' },
  exportName: { type: String, default: '' },
  per: { type: Number, default: 12 },
  sort: { type: String, default: '' },
  initialDir: { type: Number, default: -1 },
  emptyText: { type: String, default: 'Aucun enregistrement.' },
  emptyIcon: { type: String, default: 'box' },
  rowKey: { type: String, default: '' },
  caption: { type: String, default: '' }
});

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
  if (!words.length) return sorted.value;
  return sorted.value.filter((r) => matchesAll(hayOf(r), words));
});
const pages = computed(() => Math.max(1, Math.ceil(filtered.value.length / props.per)));
const pageRows = computed(() => filtered.value.slice((page.value - 1) * props.per, page.value * props.per));

function toggleSort(k) {
  if (sortKey.value === k) dir.value = -dir.value;
  else { sortKey.value = k; dir.value = 1; }
}

async function exportXlsx() {
  try {
    await exportRows(props.exportName, props.columns.map((c) => c.label), filtered.value.map((r) => props.columns.map((c) => r[c.key] ?? '')));
    useUi().toast('Fichier Excel téléchargé.');
  } catch (e) { useUi().error(e); }
}

/** CSV des lignes affichées (recherche et tri appliqués), valeurs formatées comme à l'écran sauf les nombres. */
function exportCsvFile() {
  try {
    exportCsv(props.exportName, props.columns.map((c) => c.label),
      filtered.value.map((r) => props.columns.map((c) => (typeof r[c.key] === 'number' || !c.format ? r[c.key] ?? '' : c.format(r[c.key], r)))));
    useUi().toast('Fichier CSV téléchargé.');
  } catch (e) { useUi().error(e); }
}
</script>
