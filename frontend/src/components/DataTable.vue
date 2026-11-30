<template>
  <div class="tableWrap">
    <div class="tableTools">
      <div class="tSearch">
        <span class="lead"><AppIcon name="search" :size="15" /></span>
        <input v-model="q" type="text" :placeholder="searchPlaceholder" @input="page = 1">
      </div>
      <span class="tCount">{{ filtered.length }} enregistrement{{ filtered.length > 1 ? 's' : '' }}</span>
      <span class="spacer"></span>
      <slot name="tools" />
      <button v-if="exportName" class="btn secondary sm" @click="exportXlsx"><AppIcon name="download" :size="14" />Excel</button>
    </div>
    <div class="tScroll">
      <table class="dt">
        <thead>
          <tr>
            <th v-for="c in columns" :key="c.key" :class="{ num: c.num }" @click="toggleSort(c.key)">
              {{ c.label }}<span v-if="sortKey === c.key" class="sArr">{{ dir > 0 ? '▲' : '▼' }}</span>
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
    <div class="pager">
      <span>Page {{ page }} sur {{ pages }}</span>
      <button :disabled="page <= 1" @click="page--">Préc.</button>
      <button :disabled="page >= pages" @click="page++">Suiv.</button>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, watch } from 'vue';
import AppIcon from './AppIcon.vue';
import { exportRows } from '../utils/excel.js';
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
  rowKey: { type: String, default: '' }
});

const q = ref('');
const page = ref(1);
const sortKey = ref(props.sort);
const dir = ref(props.initialDir);
watch(() => props.rows, () => { if (page.value > pages.value) page.value = 1; });

const display = (v) => (v === undefined || v === null ? '' : v);

const filtered = computed(() => {
  let rows = props.rows.slice();
  const s = q.value.trim().toLowerCase();
  if (s) rows = rows.filter((r) => props.columns.some((c) => String(r[c.key] ?? '').toLowerCase().includes(s)));
  if (sortKey.value) {
    const k = sortKey.value;
    rows.sort((a, b) => {
      const x = a[k], y = b[k];
      if (typeof x === 'number' && typeof y === 'number') return (x - y) * dir.value;
      return String(x ?? '').localeCompare(String(y ?? ''), 'fr', { numeric: true }) * dir.value;
    });
  }
  return rows;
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
</script>
