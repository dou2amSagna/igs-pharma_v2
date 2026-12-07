<template>
  <AppModal title="Étiquettes produits" icon="print" sticky @close="$emit('close')">
    <div class="fGrid">
      <div class="field"><label>Format</label><select v-model="fmt">
        <option value="a4-65">Planche A4 · 65 étiquettes (38,1 × 21,2 mm)</option>
        <option value="a4-24">Planche A4 · 24 étiquettes (70 × 37 mm)</option>
        <option value="roll-40x30">Rouleau 40 × 30 mm</option>
        <option value="roll-50x25">Rouleau 50 × 25 mm</option>
        <option value="roll-58x40">Rouleau 58 × 40 mm</option>
      </select></div>
      <div v-if="fmt.startsWith('a4')" class="field"><label>Commencer à l'étiquette n°</label><input v-model.number="start" type="number" min="1" :max="perPage"><div class="fHint">Pour réutiliser une planche entamée.</div></div>
      <div class="field full"><label>Contenu</label>
        <div class="rowFlex" style="flex-wrap:wrap;gap:12px">
          <label class="chk"><input v-model="show.name" type="checkbox"> Nom</label>
          <label class="chk"><input v-model="show.price" type="checkbox"> Prix</label>
          <label class="chk"><input v-model="show.barcode" type="checkbox"> Code-barres</label>
          <label class="chk"><input v-model="show.shop" type="checkbox"> Nom de la pharmacie</label>
          <label class="chk"><input v-model="show.exp" type="checkbox"> Péremption</label>
          <label class="chk"><input v-model="show.unit" type="checkbox"> Prix au détail</label>
        </div></div>
    </div>
    <div class="tSearch" style="margin:10px 0"><span class="lead"><AppIcon name="search" :size="15" /></span><input v-model="q" type="text" placeholder="Chercher un produit, puis indiquez le nombre d'étiquettes"></div>
    <div class="lblList">
      <div v-for="p in shown" :key="p.ProductID" class="lblRow" :class="{ on: qty[p.ProductID] > 0 }">
        <span class="nm"><b>{{ p.ProductName }}</b><small>{{ p.Barcode || p.ProductCode || 'sans code-barres' }} · {{ m(p.SellingPrice) }}</small></span>
        <button class="rowBtn" @click="qty[p.ProductID] = Math.max(0, (qty[p.ProductID] || 0) - 1)">−</button>
        <input v-model.number="qty[p.ProductID]" type="number" min="0" class="q">
        <button class="rowBtn" @click="qty[p.ProductID] = (qty[p.ProductID] || 0) + 1">+</button>
        <button class="btn ghost sm" title="Une étiquette par boîte en stock" @click="qty[p.ProductID] = Math.max(0, Math.floor(num(p.CurrentStock)))">stock</button>
      </div>
    </div>
    <p class="fHint">{{ total }} étiquette(s) · {{ fmt.startsWith('a4') ? Math.ceil((total + start - 1) / perPage) + ' planche(s)' : 'rouleau' }}. Imprimez à 100 % (sans « ajuster à la page »).</p>
    <template #footer>
      <button class="btn secondary" :disabled="!total" @click="clear">Tout remettre à 0</button>
      <button class="btn primary" :disabled="!total" @click="print"><AppIcon name="print" :size="15" />Imprimer</button>
    </template>
  </AppModal>
</template>

<script setup>
import { fold, searchWords, matchesAll } from '../utils/search.js';
import { ref, reactive, computed } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import { useSession } from '../stores/session.js';
import { money, num, fmtDate } from '../utils/format.js';
import { code128Svg } from '../utils/barcode.js';
import { printHtml } from '../utils/print.js';
import { packLevels, unitInfo } from '../utils/packaging.js';

const props = defineProps({ products: { type: Array, default: () => [] }, preselect: { type: Array, default: () => [] } });
defineEmits(['close']);
const session = useSession();
const m = (v) => money(v, session.settings);
const fmt = ref('a4-65'), start = ref(1), q = ref('');
const show = reactive({ name: true, price: true, barcode: true, shop: false, exp: false, unit: false });
const qty = reactive(Object.fromEntries(props.preselect.map((id) => [id, 1])));
const LAYOUT = {
  'a4-65': { page: 'A4', cols: 5, rows: 13, w: 38.1, h: 21.2, top: 10.7, left: 4.65, gapX: 2.5, gapY: 0 },
  'a4-24': { page: 'A4', cols: 3, rows: 8, w: 70, h: 37, top: 0, left: 0, gapX: 0, gapY: 0 },
  'roll-40x30': { w: 40, h: 30 }, 'roll-50x25': { w: 50, h: 25 }, 'roll-58x40': { w: 58, h: 40 }
};
const perPage = computed(() => { const L = LAYOUT[fmt.value]; return L.cols ? L.cols * L.rows : 1; });
// texte de recherche des articles calculé une fois par liste (sans accents, nom + code-barres + code)
const index = computed(() => props.products.filter((p) => p.Status !== 'Inactive').map((p) => ({ p, k: fold([p.ProductName, p.Barcode, p.ProductCode].join(' ')) })));
const shown = computed(() => {
  const words = searchWords(q.value);
  const hit = words.length ? index.value.filter((x) => matchesAll(x.k, words)).map((x) => x.p) : index.value.map((x) => x.p);
  return [...hit].sort((a, b) => (num(qty[b.ProductID]) > 0) - (num(qty[a.ProductID]) > 0)).slice(0, 80);
});
const total = computed(() => Object.values(qty).reduce((a, v) => a + Math.max(0, Math.floor(num(v))), 0));
function clear() { Object.keys(qty).forEach((k) => { qty[k] = 0; }); }
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

function label(p, L) {
  const code = p.Barcode || p.ProductCode || p.ProductID;
  const small = L.h < 25;
  const lv = packLevels(p)[0];
  const unit = show.unit && lv ? unitInfo(p, 'L1') : null;
  return `<div class="lb">` +
    (show.shop ? `<div class="shop">${esc(session.settings.BusinessName)}</div>` : '') +
    (show.name ? `<div class="nm">${esc(p.ProductName)}</div>` : '') +
    (show.price ? `<div class="pr">${esc(m(p.SellingPrice))}${unit ? `<small> · ${esc(m(unit.price))}/${esc(unit.name)}</small>` : ''}</div>` : '') +
    (show.exp && p.ExpiryDate ? `<div class="ex">Exp. ${esc(fmtDate(p.ExpiryDate))}</div>` : '') +
    (show.barcode ? `<div class="bc">${code128Svg(code, { height: 40, showText: !small })}</div>` : '') + '</div>';
}
function print() {
  const L = LAYOUT[fmt.value];
  const items = [];
  props.products.forEach((p) => { for (let i = 0; i < Math.floor(num(qty[p.ProductID])); i++) items.push(p); });
  const base = `*{box-sizing:border-box}body{margin:0;font-family:Arial,Helvetica,sans-serif;color:#000}.lb{width:${L.w}mm;height:${L.h}mm;padding:1.2mm 1.5mm;overflow:hidden;display:flex;flex-direction:column;justify-content:space-between;text-align:center}` +
    `.shop{font-size:${L.h < 25 ? 5 : 6.5}pt;color:#333;white-space:nowrap;overflow:hidden}.nm{font-size:${L.h < 25 ? 6.5 : 8}pt;font-weight:bold;line-height:1.1;max-height:2.3em;overflow:hidden}` +
    `.pr{font-size:${L.h < 25 ? 8 : 11}pt;font-weight:bold}.pr small{font-size:.7em;font-weight:normal}.ex{font-size:6pt}.bc{flex:1;min-height:5mm;max-height:${L.h < 25 ? 8 : 13}mm}`;
  let body;
  if (L.page) {
    const cells = [...Array(Math.max(0, start.value - 1)).fill(null), ...items];
    const pages = [];
    for (let i = 0; i < cells.length; i += perPage.value) pages.push(cells.slice(i, i + perPage.value));
    body = pages.map((pg) => `<div class="sheet">${pg.map((p) => (p ? label(p, L) : '<div class="lb"></div>')).join('')}</div>`).join('');
    body = `<style>@page{size:A4;margin:0}${base}.sheet{width:210mm;height:297mm;padding:${L.top}mm 0 0 ${L.left}mm;display:grid;grid-template-columns:repeat(${L.cols},${L.w}mm);grid-auto-rows:${L.h}mm;column-gap:${L.gapX}mm;row-gap:${L.gapY}mm;page-break-after:always;align-content:start}</style>${body}`;
  } else {
    body = `<style>@page{size:${L.w}mm ${L.h}mm;margin:0}${base}.lb{page-break-after:always}</style>${items.map((p) => label(p, L)).join('')}`;
  }
  printHtml(`<!DOCTYPE html><html><head><meta charset="utf-8"><title>Étiquettes</title></head><body>${body}</body></html>`);
}
</script>

<style scoped>
.lblList { max-height: 46vh; overflow-y: auto; border: 1px solid var(--line); border-radius: 10px; }
.lblRow { display: flex; align-items: center; gap: 6px; padding: 7px 10px; border-bottom: 1px solid var(--line); }
.lblRow.on { background: var(--softer); }
.lblRow .nm { flex: 1; min-width: 0; }
.lblRow .nm b { display: block; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 13px; }
.lblRow .nm small { color: var(--muted); font-size: 11.5px; }
.lblRow .q { width: 58px; text-align: center; padding: 5px; }
.chk { display: inline-flex; align-items: center; gap: 6px; font-weight: 600; font-size: 13px; }
</style>
