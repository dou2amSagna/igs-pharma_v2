<template>
  <AppModal title="Étiquettes produits" icon="tag" size="xl" sticky @close="$emit('close')">
    <div class="lblGrid">
      <div>
        <div class="fGrid">
          <div class="field"><label>Format</label><select v-model="fmt">
            <option value="a4-65">Planche A4 · 65 étiquettes (38,1 × 21,2 mm)</option>
            <option value="a4-24">Planche A4 · 24 étiquettes (70 × 37 mm)</option>
            <option value="roll-40x30">Rouleau 40 × 30 mm</option>
            <option value="roll-50x25">Rouleau 50 × 25 mm</option>
            <option value="roll-58x40">Rouleau 58 × 40 mm</option>
          </select></div>
          <div class="field"><label>Code imprimé</label><select v-model="codeMode">
            <option value="bar">Code-barres</option><option value="qr">QR code</option><option value="both">Les deux</option><option value="none">Aucun code</option>
          </select></div>
          <div class="field full"><label>Informations sur l'étiquette</label>
            <div class="rowFlex" style="flex-wrap:wrap;gap:12px">
              <label class="chk"><input v-model="show.name" type="checkbox"> Nom</label>
              <label class="chk"><input v-model="show.price" type="checkbox"> Prix</label>
              <label class="chk"><input v-model="show.unit" type="checkbox"> Prix au détail</label>
              <label class="chk"><input v-model="show.exp" type="checkbox"> Péremption</label>
              <label class="chk"><input v-model="show.recv" type="checkbox"> Date de réception</label>
              <label class="chk"><input v-model="show.shop" type="checkbox"> Nom de la pharmacie</label>
              <label class="chk"><input v-model="show.code" type="checkbox"> Code en clair</label>
            </div></div>
        </div>
        <input v-model="q" type="search" class="lblQ" placeholder="Chercher un produit (nom, code-barres), puis indiquez le nombre d'étiquettes">
        <div class="lblList">
          <div v-for="p in shown" :key="p.ProductID" class="lblRow" :class="{ on: qty[p.ProductID] > 0, cur: focusId === p.ProductID }" @click="focusId = p.ProductID">
            <span class="nm"><b>{{ p.ProductName }}</b><small>{{ p.Barcode || p.ProductCode || 'sans code-barres' }} · {{ m(p.SellingPrice) }}</small></span>
            <button class="rowBtn" @click.stop="bump(p, -1)">−</button>
            <input v-model.number="qty[p.ProductID]" type="number" min="0" class="q" @click.stop @focus="focusId = p.ProductID">
            <button class="rowBtn" @click.stop="bump(p, 1)">+</button>
            <button class="btn ghost sm" title="Une étiquette par boîte en stock" @click.stop="qty[p.ProductID] = Math.max(0, Math.floor(num(p.CurrentStock))); focusId = p.ProductID">stock</button>
          </div>
        </div>
      </div>

      <div class="lblSide">
        <div class="sideT">Aperçu de l'étiquette <small>({{ L.w }} × {{ L.h }} mm)</small></div>
        <div class="onePrev"><iframe v-if="sample" :srcdoc="oneHtml" title="Aperçu de l'étiquette" :style="{ width: Math.ceil(L.w * 3.78 * zoom) + 8 + 'px', height: Math.ceil(L.h * 3.78 * zoom) + 8 + 'px' }"></iframe>
          <span v-else class="fHint">Choisissez un produit pour voir l'étiquette.</span></div>
        <template v-if="L.page">
          <div class="sideT" style="margin-top:12px">Planche : cases déjà utilisées <small>(cliquez pour les sauter)</small></div>
          <div class="sheetMap" :style="{ gridTemplateColumns: 'repeat(' + L.cols + ', 1fr)' }">
            <button v-for="i in perPage" :key="i" type="button" :class="{ used: used.includes(i), land: lands.has(i) }" :title="used.includes(i) ? 'Case utilisée : sautée' : lands.has(i) ? 'Une étiquette sera imprimée ici' : 'Case libre'" @click="toggleUsed(i)">{{ i }}</button>
          </div>
          <div class="sumL"><b>{{ total }}</b> étiquette(s) · {{ sheets }} planche(s) · {{ used.length }} case(s) sautée(s)</div>
          <button class="btn ghost sm" :disabled="!used.length" @click="used.splice(0)">Planche neuve</button>
        </template>
        <div v-else class="sumL" style="margin-top:12px"><b>{{ total }}</b> étiquette(s) sur le rouleau.</div>
        <button class="btn secondary sm" style="margin-top:10px" :disabled="!total" @click="pagePrev = !pagePrev"><AppIcon :name="pagePrev ? 'eyeoff' : 'eye'" :size="14" />{{ pagePrev ? 'Masquer la page' : 'Voir la page à imprimer' }}</button>
      </div>
    </div>
    <div v-if="pagePrev && total" style="margin-top:12px"><DocPreview :html="docHtml" :width="L.page ? 830 : Math.ceil(L.w * 3.78) + 60" max-height="70vh" title="Aperçu de la page d'étiquettes" /></div>
    <p class="fHint">Imprimez à 100 % (sans « ajuster à la page »). Les pointillés de l'aperçu ne sont pas imprimés.</p>
    <template #footer>
      <button class="btn secondary" :disabled="!total" @click="clear">Tout remettre à 0</button>
      <button class="btn primary" :disabled="!total" @click="print"><AppIcon name="print" :size="15" />Imprimer {{ total ? total + ' étiquette(s)' : '' }}</button>
    </template>
  </AppModal>
</template>

<script setup>
// Étiquettes : planche A4 (65 ou 24) ou rouleau ; code-barres, QR code ou les deux, avec nom, prix et péremption.
// Aperçu de l'étiquette et de la page, cases déjà utilisées d'une planche entamée à sauter.
import { fold, searchWords, matchesAll } from '../utils/search.js';
import { ref, reactive, computed, watch, onMounted } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import DocPreview from './DocPreview.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { money, num, fmtDate } from '../utils/format.js';
import { code128Svg } from '../utils/barcode.js';
import { printHtml } from '../utils/print.js';
import { qrSvg } from '../utils/invoiceDoc.js';
import { packLevels, unitInfo } from '../utils/packaging.js';

const props = defineProps({ products: { type: Array, default: () => [] }, preselect: { type: Array, default: () => [] } });
defineEmits(['close']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const saved = (() => { try { return JSON.parse(localStorage.getItem('igs-labels') || '{}'); } catch (e) { return {}; } })();
const fmt = ref(saved.fmt || 'a4-65'), q = ref(''), codeMode = ref(saved.code || 'bar');
const show = reactive({ name: true, price: true, shop: false, exp: false, recv: false, unit: false, code: true, ...(saved.show || {}) });
const qty = reactive(Object.fromEntries(props.preselect.map((id) => [id, 1])));
const used = reactive([]);
const focusId = ref(props.preselect[0] || '');
const pagePrev = ref(false);
watch([fmt, codeMode, show], () => { try { localStorage.setItem('igs-labels', JSON.stringify({ fmt: fmt.value, code: codeMode.value, show })); } catch (e) { /* stockage indisponible */ } }, { deep: true });
watch(fmt, () => used.splice(0));

const LAYOUT = {
  'a4-65': { page: 'A4', cols: 5, rows: 13, w: 38.1, h: 21.2, top: 10.7, left: 4.65, gapX: 2.5, gapY: 0 },
  'a4-24': { page: 'A4', cols: 3, rows: 8, w: 70, h: 37, top: 0, left: 0, gapX: 0, gapY: 0 },
  'roll-40x30': { w: 40, h: 30 }, 'roll-50x25': { w: 50, h: 25 }, 'roll-58x40': { w: 58, h: 40 }
};
const L = computed(() => LAYOUT[fmt.value]);
// nom de la pharmacie : relu sur le serveur si ce poste n'a gardé que la valeur par défaut (session ouverte sans réponse du serveur)
const shopName = computed(() => session.settings.BusinessName || '');
onMounted(() => { if (!session.settings.TenantCode || session.settings.BusinessName === 'IGS Pharma') session.reloadSettings(); });
const perPage = computed(() => (L.value.cols ? L.value.cols * L.value.rows : 1));
const zoom = computed(() => Math.min(3, 250 / (L.value.w * 3.78)));
// texte de recherche des articles calculé une fois par liste (sans accents, nom + code-barres + code)
const index = computed(() => props.products.filter((p) => p.Status !== 'Inactive').map((p) => ({ p, k: fold([p.ProductName, p.Barcode, p.ProductCode].join(' ')) })));
const shown = computed(() => {
  const words = searchWords(q.value);
  const hit = words.length ? index.value.filter((x) => matchesAll(x.k, words)).map((x) => x.p) : index.value.map((x) => x.p);
  return hit.slice(0, 80); // ordre fixe : la ligne ne bouge pas quand on ajoute une étiquette
});
const items = computed(() => {
  const out = [];
  props.products.forEach((p) => { for (let i = 0; i < Math.floor(num(qty[p.ProductID])); i++) out.push(p); });
  return out;
});
const total = computed(() => items.value.length);
const sample = computed(() => props.products.find((p) => p.ProductID === focusId.value) || items.value[0] || shown.value[0] || null);
// cases de la première planche où tomberont les étiquettes
const lands = computed(() => {
  const s = new Set();
  let k = 0;
  for (let i = 1; i <= perPage.value && k < total.value; i++) if (!used.includes(i)) { s.add(i); k++; }
  return s;
});
const sheets = computed(() => (total.value ? 1 + Math.max(0, Math.ceil((total.value - (perPage.value - used.length)) / perPage.value)) : 0));
function toggleUsed(i) { const k = used.indexOf(i); if (k >= 0) used.splice(k, 1); else used.push(i); }
function bump(p, d) { qty[p.ProductID] = Math.max(0, (num(qty[p.ProductID]) || 0) + d); focusId.value = p.ProductID; }
function clear() { Object.keys(qty).forEach((k) => { qty[k] = 0; }); }
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

function label(p) {
  const Lv = L.value;
  const code = String(p.Barcode || p.ProductCode || p.ProductID || '');
  const small = Lv.h < 25;
  const qr = codeMode.value === 'qr' || codeMode.value === 'both';
  const bar = codeMode.value === 'bar' || codeMode.value === 'both';
  const lv = packLevels(p)[0];
  const unit = show.unit && lv ? unitInfo(p, 'L1') : null;
  const shop = show.shop ? `<div class="shop">${esc(shopName.value)}</div>` : '';
  // péremption et date de réception (dernier arrivage encore en stock) sur une ligne
  const dates = [show.exp && p.ExpiryDate ? 'Exp. ' + fmtDate(p.ExpiryDate) : '', show.recv && p.LastReceived ? 'Reçu le ' + fmtDate(p.LastReceived) : ''].filter(Boolean).join(' · ');
  const txt = (show.name ? `<div class="nm">${esc(p.ProductName)}</div>` : '') +
    (show.price ? `<div class="pr">${esc(m(p.SellingPrice))}${unit ? `<small> · ${esc(m(unit.price))}/${esc(unit.name)}</small>` : ''}</div>` : '') +
    (dates ? `<div class="ex">${esc(dates)}</div>` : '') +
    (bar ? `<div class="bc">${code128Svg(code, { height: small ? 34 : 40, showText: show.code && !qr })}</div>` : show.code && code ? `<div class="cd">${esc(code)}</div>` : '');
  // avec le QR code, le nom de la pharmacie prend toute la largeur en haut (il ne déborde plus à droite du texte)
  if (qr) return `<div class="lb q col">${shop}<div class="row"><div class="qr">${qrSvg(code, 200)}</div><div class="tx">${txt}</div></div></div>`;
  return `<div class="lb"><div class="tx">${shop}${txt}</div></div>`;
}
function css() {
  const Lv = L.value;
  const s = Lv.h < 25;
  return '*{box-sizing:border-box;-webkit-print-color-adjust:exact;print-color-adjust:exact}body{margin:0;font-family:Arial,Helvetica,sans-serif;color:#000;background:#fff}' +
    `.lb{width:${Lv.w}mm;height:${Lv.h}mm;padding:1.2mm 1.5mm;overflow:hidden;display:flex;gap:1.4mm;align-items:stretch;text-align:center;background:#fff}` +
    '.lb.q{text-align:left}.tx{flex:1;min-width:0;display:flex;flex-direction:column;justify-content:space-between}' +
    `.qr{flex:none;height:100%;aspect-ratio:1;max-width:${Math.round(Lv.w * 0.45)}mm;display:flex;align-items:center}.qr svg{width:100%;height:auto}` +
    '.lb.col{flex-direction:column;gap:.5mm}.lb.col .row{flex:1;min-height:0;display:flex;gap:1.4mm;align-items:stretch}.lb.col .shop{flex:none;text-align:center}' +
    `.shop{font-size:${s ? 5 : 6.5}pt;color:#333;line-height:1.1;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;overflow-wrap:anywhere}.nm{flex:none;font-size:${s ? 6.5 : 8}pt;font-weight:bold;line-height:1.1;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}` +
    `.pr{flex:none;font-size:${s ? 8 : 11}pt;font-weight:bold;line-height:1.1}.pr small{font-size:.7em;font-weight:normal}.ex{font-size:${s ? 5 : 6}pt;line-height:1.1}.cd{font-size:${s ? 5.5 : 6.5}pt;letter-spacing:.3px}` +
    `.bc{flex:1;min-height:4mm;max-height:${s ? 8 : 13}mm;display:flex;align-items:flex-end;justify-content:center}.bc svg{max-width:100%;height:100%}`;
}
/** Document à imprimer (le même sert à l'aperçu de la page : à l'écran les étiquettes sont entourées de pointillés). */
const docHtml = computed(() => {
  const Lv = L.value;
  let body;
  if (Lv.page) {
    const cells = [];
    let k = 0;
    for (let i = 1; i <= perPage.value && k < items.value.length; i++) cells.push(used.includes(i) ? null : items.value[k++]);
    while (k < items.value.length) cells.push(items.value[k++]);
    const pages = [];
    for (let i = 0; i < cells.length; i += perPage.value) pages.push(cells.slice(i, i + perPage.value));
    body = `<style>@page{size:A4;margin:0}${css()}.sheet{width:210mm;height:297mm;padding:${Lv.top}mm 0 0 ${Lv.left}mm;display:grid;grid-template-columns:repeat(${Lv.cols},${Lv.w}mm);grid-auto-rows:${Lv.h}mm;column-gap:${Lv.gapX}mm;row-gap:${Lv.gapY}mm;page-break-after:always;align-content:start;background:#fff}` +
      '@media screen{body{background:#e9edf0;padding:12px 0}.sheet{margin:0 auto 14px;box-shadow:0 2px 10px rgba(0,0,0,.15)}.lb{outline:1px dashed #c9d1d8;outline-offset:-1px}.lb.skip{background:repeating-linear-gradient(45deg,#f1f3f5 0 4px,#fff 4px 8px)}}</style>' +
      pages.map((pg) => `<div class="sheet">${pg.map((p) => (p ? label(p) : '<div class="lb skip"></div>')).join('')}</div>`).join('');
  } else {
    body = `<style>@page{size:${Lv.w}mm ${Lv.h}mm;margin:0}${css()}.lb{page-break-after:always}@media screen{body{background:#e9edf0;padding:12px}.lb{margin:0 auto 8px;outline:1px dashed #c9d1d8;box-shadow:0 1px 4px rgba(0,0,0,.12)}}</style>` +
      items.value.map((p) => label(p)).join('');
  }
  return `<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><title>Étiquettes</title></head><body>${body}</body></html>`;
});
const oneHtml = computed(() => (sample.value ? `<!DOCTYPE html><html><head><meta charset="utf-8"><style>${css()}html{zoom:${zoom.value}}body{padding:2px;background:transparent}.lb{outline:1px dashed #b8c1c9;box-shadow:0 1px 4px rgba(0,0,0,.15)}</style></head><body>${label(sample.value)}</body></html>` : ''));

function print() {
  printHtml(docHtml.value);
  ui.toast(total.value + ' étiquette(s) envoyée(s) à l\'impression' + (L.value.page && used.length ? ', ' + used.length + ' case(s) sautée(s)' : '') + '.');
}
</script>

<style scoped>
.lblGrid { display: grid; grid-template-columns: minmax(0, 1.45fr) minmax(250px, 1fr); gap: 16px; }
@media (max-width: 820px) { .lblGrid { grid-template-columns: 1fr; } }
.lblQ { width: 100%; margin: 10px 0; }
.lblList { max-height: 44vh; overflow-y: auto; border: 1px solid var(--line); border-radius: 10px; }
.lblRow { display: flex; align-items: center; gap: 6px; padding: 7px 10px; border-bottom: 1px solid var(--line); cursor: pointer; }
.lblRow.on { background: var(--softer); }
.lblRow.cur { box-shadow: inset 3px 0 0 var(--brand); }
.lblRow .nm { flex: 1; min-width: 0; }
.lblRow .nm b { display: block; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 13px; }
.lblRow .nm small { color: var(--muted); font-size: 11.5px; }
.lblRow .q { width: 58px; text-align: center; padding: 5px; }
.chk { display: inline-flex; align-items: center; gap: 6px; font-weight: 600; font-size: 13px; }
.sideT { font-size: 12px; font-weight: 800; color: var(--muted); margin-bottom: 6px; }
.sideT small { font-weight: 600; }
.onePrev { display: flex; justify-content: center; align-items: center; min-height: 110px; padding: 10px; border: 1px solid var(--line); border-radius: 10px; background: #e9edf0; }
.onePrev iframe { border: 0; background: transparent; }
.sheetMap { display: grid; gap: 2px; padding: 6px; background: #fff; border: 1px solid var(--line2); border-radius: 6px; max-width: 260px; }
.sheetMap button { font-size: 8.5px; min-height: 14px; padding: 0; border-radius: 2px; border: 1px solid #d5dbe0; background: #fff; color: #8a96a0; cursor: pointer; }
.sheetMap button.land { background: var(--brand); color: #fff; border-color: var(--brand); }
.sheetMap button.used { background: #e3e6e9; color: #9aa3ab; text-decoration: line-through; }
.sumL { margin: 8px 0 6px; font-size: 13px; }
</style>
