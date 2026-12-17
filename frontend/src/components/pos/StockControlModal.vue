<template>
  <StockControlLive v-if="liveId" :id="liveId" @close="$emit('close')" />
  <AppModal v-else title="Contrôle de stock après vente" icon="box" size="lg" sticky @close="$emit('close')">
    <template v-if="!done">
      <p class="fHint" style="margin-top:0">Cherchez le produit par son libellé, son code ou son code-barres, comptez les boîtes et saisissez la quantité (0 si aucun).
        Le stock du logiciel n'est pas affiché : vous comptez « à l'aveugle ». Chaque écart est signalé au titulaire, qui le régularise dans <b>Gestion des stocks › Écarts de stock</b>.
        <b>Inventaire rapide</b> : reprenez les produits vendus pendant la caisse en cours ou la dernière caisse fermée (l'équipe du matin vérifie, avant d'ouvrir, ce qu'a vendu l'équipe du soir, et inversement).
        <b>À plusieurs</b> : « Compter à plusieurs » ouvre un contrôle commun ; on ajoute des compteurs par QR code (téléphone) ou depuis un autre poste.</p>
      <div v-for="o in openCtls" :key="o.id" class="joinBar">
        <AppIcon name="users" :size="16" />
        <span><b>Contrôle à plusieurs en cours : {{ o.number }}</b> · ouvert par {{ o.openedBy || '?' }} à {{ time(o.createdAt) }} · {{ o.countedCount }}/{{ o.itemsCount }} compté(s) · {{ o.counters }} compteur(s)<template v-if="o.referenceSession"> · {{ o.referenceSession }}</template></span>
        <button class="btn primary sm" type="button" @click="liveId = o.id">Rejoindre</button>
      </div>
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:8px">
        <div class="seg">
          <button type="button" :class="{ on: scope === 'SHELF' }" @click="scope = 'SHELF'">Au rayon</button>
          <button type="button" :class="{ on: scope === 'ALL' }" @click="scope = 'ALL'">Stock total (rayon + réserve)</button>
        </div>
        <div style="flex:1;min-width:220px;position:relative">
          <input ref="qEl" v-model="q" type="text" placeholder="Ajouter un produit : nom, DCI, code-barres puis Entrée" @keydown.enter.prevent="addFirst">
          <div v-if="hits.length" class="hits">
            <button v-for="p in hits" :key="p.ProductID" type="button" @click="add(p)">{{ p.ProductName }} <small>{{ p.RackLocation || '' }}</small></button>
          </div>
        </div>
      </div>
      <div class="sessBar">
        <button v-if="current" class="btn secondary sm" type="button" :disabled="!current.products || loading" :title="current.label" @click="addSession(current)">
          <AppIcon name="cart" :size="13" />+ Produits vendus dans cette caisse ({{ current.products }})</button>
        <button v-if="lastClosed" class="btn secondary sm" type="button" :disabled="!lastClosed.products || loading" :title="lastClosed.label" @click="addSession(lastClosed)">
          <AppIcon name="clock" :size="13" />+ Produits vendus pendant la dernière caisse fermée ({{ lastClosed.products }})</button>
        <select v-if="others.length" class="sessSel" :disabled="loading" @change="pickOther">
          <option value="">Autre caisse…</option>
          <option v-for="s in others" :key="s.id" :value="s.id" :disabled="!s.products">{{ cap(s.label) }} ({{ s.products }} produit{{ s.products > 1 ? 's' : '' }})</option>
        </select>
        <small v-if="lastClosed && !current" class="muted">{{ cap(lastClosed.label) }}</small>
        <small v-if="!sessions.length && sessionsLoaded" class="muted">Aucune caisse récente avec des ventes.</small>
      </div>
      <div v-if="refSession" class="refChip"><AppIcon name="info" :size="13" />Contrôle des produits vendus pendant la {{ refSession.label }}
        <button class="rowBtn" type="button" title="Ne plus rattacher le contrôle à cette caisse" @click="refSession = null"><AppIcon name="x" :size="12" /></button></div>
      <div v-if="!lines.length" class="empty" style="padding:18px"><div class="eIc"><AppIcon name="box" :size="28" /></div>Aucun produit à contrôler.</div>
      <table v-else class="dt">
        <thead><tr><th>Produit</th><th>Rayon</th><th class="num">Compté ({{ scope === 'SHELF' ? 'au rayon' : 'total' }})</th><th></th></tr></thead>
        <tbody>
          <tr v-for="(l, i) in lines" :key="l.id">
            <td><b>{{ l.name }}</b><div v-if="l.upb > 1" class="fHint" style="margin:0">Boîtes entières, puis les {{ l.unitName }} de la boîte entamée (sur {{ l.upb }})</div></td>
            <td>{{ l.rack || '-' }}</td>
            <td class="num"><span class="qIn"><input :ref="(el) => (inputs[i] = el)" v-model="l.cnt" type="number" min="0" step="1" inputmode="numeric" style="width:80px;text-align:right" placeholder="boîtes" :aria-label="'Boîtes de ' + l.name" @keydown.enter.prevent="l.upb > 1 ? focusUnits(i) : next(i)">
              <input v-if="l.upb > 1" :ref="(el) => (unitInputs[i] = el)" v-model="l.units" type="number" min="0" :max="l.upb - 1" step="1" inputmode="numeric" style="width:80px;text-align:right" :placeholder="'+ ' + l.unitName" :aria-label="l.unitName + ' de la boîte entamée'" @keydown.enter.prevent="next(i)"></span></td>
            <td><button class="rowBtn del" title="Retirer" type="button" @click="lines.splice(i, 1)"><AppIcon name="x" :size="14" /></button></td>
          </tr>
        </tbody>
      </table>
    </template>
    <template v-else>
      <div class="ctlRes" :class="done.status === 'OK' ? 'ok' : 'gap'">
        <AppIcon :name="done.status === 'OK' ? 'check' : 'alert'" :size="22" />
        <div><b>{{ done.number }} · {{ done.status === 'OK' ? 'Stock conforme' : done.gapsCount + ' écart(s) signalé(s) au titulaire' }}</b>
          <div class="fHint" style="margin:0">{{ done.linesCount }} produit(s) contrôlé(s) {{ done.scope === 'SHELF' ? 'au rayon' : 'sur le stock total' }}<template v-if="done.referenceSession">, vendus pendant la {{ done.referenceSession }}</template>.</div></div>
      </div>
      <table v-if="done.gapsCount" class="dt" style="margin-top:10px">
        <thead><tr><th>Produit</th><th class="num">Logiciel</th><th class="num">Compté</th><th class="num">Écart</th></tr></thead>
        <tbody><tr v-for="l in done.lines.filter((x) => Number(x.diff))" :key="l.id"><td>{{ l.productName }}</td><td class="num">{{ qtyOf(l.productId, l.systemQty) }}</td><td class="num">{{ qtyOf(l.productId, l.countedQty) }}</td>
          <td class="num"><b :style="{ color: Number(l.diff) < 0 ? 'var(--danger)' : 'var(--price)' }">{{ Number(l.diff) > 0 ? '+' : '' }}{{ qtyOf(l.productId, l.diff, true) }}</b></td></tr></tbody>
      </table>
    </template>
    <template #footer>
      <template v-if="!done">
        <button class="btn ghost" type="button" @click="$emit('close')">Annuler</button>
        <button class="btn secondary" type="button" :disabled="busy || !!openCtls.length" :title="openCtls.length ? 'Un contrôle à plusieurs est déjà en cours : rejoignez-le' : 'Ouvrir un contrôle commun : ajoutez des compteurs par QR code (téléphone) ou depuis un autre poste'" @click="openLive"><AppIcon name="users" :size="15" />Compter à plusieurs</button>
        <button class="btn primary" type="button" :disabled="!lines.length || busy" @click="save"><AppIcon name="check" :size="15" />Valider le comptage</button>
      </template>
      <template v-else>
        <button class="btn secondary" type="button" @click="restart">Nouveau contrôle</button>
        <button class="btn primary" type="button" @click="$emit('close')">Fermer</button>
      </template>
    </template>
  </AppModal>
</template>

<script setup>
import { ref as vref, computed, nextTick, onMounted } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import StockControlLive from './StockControlLive.vue';
import { java } from '../../api.js';
import { usePos } from '../../stores/pos.js';
import { useUi } from '../../stores/ui.js';
import { fold, searchWords, matchesAll } from '../../utils/search.js';
import { yes } from '../../utils/format.js';
import { stockLabel } from '../../utils/packaging.js';

defineEmits(['close']);
const pos = usePos();
const ui = useUi();
const scope = vref('SHELF');
const q = vref('');
const qEl = vref(null);
const lines = vref([]);
const inputs = vref([]);
const unitInputs = vref([]);
/** Contrôles à plusieurs en cours (à rejoindre) et contrôle à plusieurs affiché. */
const openCtls = vref([]);
const liveId = vref(null);
const time = (v) => (v ? new Date(v).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) : '');
function qtyOf(productId, v, move) {
  const p = pos.product(productId) || { UnitsPerBox: 1 };
  return stockLabel(p, Number(v), move ? { move: true } : {});
}
/** Unités par boîte d'un produit vendu au détail (1 sinon) et nom de l'unité (plaquettes, sachets…). */
function retail(p) {
  const upb = p && p.UnitName ? Math.round(Number(p.UnitsPerBox) || 1) : 1;
  if (upb <= 1) return { upb: 1, unitName: '' };
  const name = String(p.UnitName || 'unité').trim() || 'unité';
  return { upb, unitName: /[sxz]$/i.test(name) ? name : name + 's' };
}
const busy = vref(false);
const done = vref(null);
/** Caisses récentes (ouvertes puis fermées, la plus récente d'abord) et caisse dont on recompte les ventes. */
const sessions = vref([]);
const sessionsLoaded = vref(false);
const loading = vref(false);
const refSession = vref(null);
const tracked = computed(() => pos.products.filter((p) => yes(p.StockTracking) && p.Status !== 'Inactive'));
const hits = computed(() => {
  const w = searchWords(q.value);
  if (!w.length) return [];
  const code = q.value.trim().toLowerCase();
  return tracked.value.filter((p) => String(p.Barcode || '').toLowerCase() === code || matchesAll(fold([p.ProductName, p.DCI, p.Barcode, p.ProductCode].join(' ')), w)).slice(0, 8);
});
const myShift = computed(() => (pos.openShift && pos.openShift.ShiftUUID) || null);
const current = computed(() => sessions.value.find((s) => s.id === myShift.value) || null);
const lastClosed = computed(() => sessions.value.find((s) => s.closedAt) || null);
const others = computed(() => sessions.value.filter((s) => s !== current.value && s !== lastClosed.value));
const cap = (t) => (t ? t.charAt(0).toUpperCase() + t.slice(1) : '');

function addLine(id, name, rack, p) {
  if (lines.value.some((l) => l.id === id)) return false;
  lines.value.push({ id, name, rack, ...retail(p), cnt: '', units: '' });
  return true;
}
function add(p) {
  q.value = '';
  if (!addLine(p.ProductID, p.ProductName, p.RackLocation, p)) return;
  const i = lines.value.length - 1;
  nextTick(() => inputs.value[i] && inputs.value[i].focus());
}
function addFirst() { if (hits.value.length) add(hits.value[0]); }
/** Produits vendus pendant une caisse : ajoutés à la liste (par rayon), le contrôle est rattaché à cette caisse. */
async function addSession(s) {
  loading.value = true;
  try {
    const list = await java.get('/stock/controls/sessions/' + s.id + '/products');
    let n = 0;
    (list || []).forEach((x) => {
      const p = pos.product(x.productId);
      if (addLine(x.productId, p ? p.ProductName : x.productName, p ? p.RackLocation : x.rack, p)) n++;
    });
    refSession.value = s;
    ui.toast(n ? n + ' produit(s) vendu(s) ajouté(s) : comptez-les.' : 'Ces produits sont déjà dans la liste.');
    nextTick(() => { const i = lines.value.findIndex((l) => l.cnt === ''); if (i >= 0 && inputs.value[i]) inputs.value[i].focus(); });
  } catch (e) { ui.error(e); } finally { loading.value = false; }
}
function pickOther(ev) {
  const s = sessions.value.find((x) => x.id === ev.target.value);
  ev.target.value = '';
  if (s) addSession(s);
}
function next(i) { if (inputs.value[i + 1]) inputs.value[i + 1].focus(); else if (qEl.value) qEl.value.focus(); }
function focusUnits(i) { if (unitInputs.value[i]) unitInputs.value[i].focus(); else next(i); }
const intOf = (v) => (String(v ?? '').trim() === '' ? null : Number(v));
/** Ligne saisie : boîtes entières (obligatoire, 0 si aucune) et unités de la boîte entamée (facultatif). */
function filled(l) {
  const b = intOf(l.cnt);
  const u = intOf(l.units) ?? 0;
  return Number.isInteger(b) && b >= 0 && Number.isInteger(u) && u >= 0 ? { b, u: l.upb > 1 ? u : 0 } : null;
}
async function save() {
  const bad = lines.value.find((l) => !filled(l));
  if (bad) { ui.toast('Saisissez le nombre de boîtes comptées pour « ' + bad.name + ' » (0 si aucune).', true); return; }
  busy.value = true;
  try {
    const r = await ui.run('Enregistrement du contrôle...', () => java.post('/stock/controls', { scope: scope.value, sessionId: myShift.value,
      referenceSessionId: refSession.value ? refSession.value.id : null,
      lines: lines.value.map((l) => { const f = filled(l); return { productId: l.id, counted: Math.round((f.b + f.u / l.upb) * 100) / 100 }; }) }));
    if (r) { done.value = r; ui.toast(r.status === 'OK' ? 'Stock conforme.' : 'Écart signalé au titulaire.', r.status !== 'OK'); }
  } finally { busy.value = false; }
}
/** Contrôle à plusieurs : la liste en cours (et ce qui est déjà compté ici) devient commune ; on y ajoute des compteurs. */
async function openLive() {
  busy.value = true;
  try {
    const counts = lines.value.map((l) => ({ l, f: filled(l) })).filter((x) => x.f).map((x) => ({ productId: x.l.id, boxes: x.f.b, units: x.f.u }));
    const r = await java.post('/stock/controls/open', { scope: scope.value, sessionId: myShift.value, referenceSessionId: refSession.value ? refSession.value.id : null,
      productIds: lines.value.map((l) => l.id), counts });
    liveId.value = r.id;
  } catch (e) {
    ui.error(e);
    loadOpen();
  } finally { busy.value = false; }
}
async function loadOpen() {
  try { openCtls.value = (await java.get('/stock/controls/open')) || []; } catch (e) { openCtls.value = []; }
}
function restart() { done.value = null; lines.value = []; refSession.value = null; loadSessions(); nextTick(() => qEl.value && qEl.value.focus()); }
async function loadSessions() {
  try { sessions.value = (await java.get('/stock/controls/sessions')) || []; } catch (e) { sessions.value = []; } finally { sessionsLoaded.value = true; }
}
onMounted(() => { loadSessions(); loadOpen(); nextTick(() => qEl.value && qEl.value.focus()); });
</script>

<style scoped>
.seg { display: inline-flex; border: 1px solid var(--line2); border-radius: 10px; overflow: hidden; }
.seg button { border: none; background: var(--card); padding: 7px 11px; font: inherit; font-size: 12.5px; font-weight: 700; color: var(--muted); cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; }
.hits { position: absolute; z-index: 5; left: 0; right: 0; top: 100%; background: var(--card); border: 1px solid var(--line2); border-radius: 10px; box-shadow: 0 8px 22px rgba(0,0,0,.12); display: grid; max-height: 260px; overflow: auto; }
.hits button { text-align: left; border: none; background: none; padding: 8px 10px; font: inherit; font-size: 13px; cursor: pointer; }
.hits button:hover { background: var(--softer); }
.hits small { color: var(--muted); margin-left: 6px; }
.joinBar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; padding: 9px 12px; margin-bottom: 10px; border-radius: 12px; background: var(--softer); border: 1px solid var(--brand); font-size: 13px; }
.joinBar span { flex: 1; min-width: 220px; }
.qIn { display: inline-flex; gap: 4px; justify-content: flex-end; }
.sessBar { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 8px; }
.sessSel { max-width: 340px; font-size: 12.5px; }
.refChip { display: inline-flex; gap: 6px; align-items: center; background: var(--softer); border: 1px solid var(--line2); border-radius: 999px; padding: 4px 6px 4px 10px; font-size: 12.5px; margin-bottom: 8px; }
.ctlRes { display: flex; gap: 10px; align-items: center; padding: 12px; border-radius: 12px; }
.ctlRes.ok { background: #e9f8ee; color: #136c35; }
.ctlRes.gap { background: var(--warn-bg); color: var(--warn-ink); }
</style>
