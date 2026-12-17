<template>
  <AppModal :title="'Contrôle à plusieurs' + (lv ? ' ' + lv.number : '')" icon="users" size="xl" sticky @close="$emit('close')">
    <div v-if="!lv && !done" class="empty" style="padding:18px">Chargement du contrôle…</div>
    <template v-else-if="!done">
      <p class="fHint" style="margin-top:0">Chaque compteur voit ce qui est déjà compté. Si un produit l'est déjà, on choisit : <b>remplacer</b> le comptage de l'autre,
        ou <b>ajouter</b> des boîtes rangées ailleurs ; rien ne s'additionne sans ce choix. On compte à l'aveugle : le stock du logiciel n'est pas affiché.
        Le contrôle reste ouvert jusqu'à sa validation, même si vous fermez cette fenêtre.</p>
      <div class="liveHead">
        <span class="pill">{{ lv.scope === 'SHELF' ? 'Au rayon' : 'Stock total (rayon + réserve)' }}</span>
        <span v-if="lv.referenceSession" class="pill">Produits vendus pendant la {{ lv.referenceSession }}</span>
        <span class="pill" :class="lv.countedCount === lv.itemsCount && lv.itemsCount ? 'ok' : 'warn'">{{ lv.countedCount }} / {{ lv.itemsCount }} compté(s)</span>
        <span class="muted">Ouvert par {{ lv.openedBy || '?' }} à {{ time(lv.createdAt) }}</span>
      </div>

      <div class="counters" aria-label="Compteurs">
        <span v-for="c in lv.counters" :key="c.id" class="cChip" :class="{ me: c.me, off: c.disconnected }"
          :title="(c.via === 'phone' ? 'Téléphone' : 'Poste') + (c.lastSeen ? ' · vu à ' + time(c.lastSeen) : '') + (c.finished ? ' · a terminé' : '')">
          <AppIcon :name="c.via === 'phone' ? 'phone' : 'monitor'" :size="12" />{{ c.me ? 'Moi' : c.name }}<small> · {{ c.entries }}</small><b v-if="c.finished" class="fin">✓ terminé</b><small v-if="c.disconnected"> · déconnecté</small>
          <button v-if="c.via === 'phone' && !c.disconnected" class="rowBtn" type="button" :title="'Déconnecter le téléphone de ' + c.name" @click="disconnect(c)"><AppIcon name="x" :size="11" /></button>
        </span>
        <button class="btn secondary sm" type="button" :disabled="busy" @click="showQr"><AppIcon name="qr" :size="13" />{{ qr ? 'Nouveau QR code' : 'Ajouter des compteurs (téléphone)' }}</button>
      </div>
      <div v-if="qr" class="qrBox">
        <img :src="qr.img" alt="QR code à scanner pour compter avec son téléphone" width="190" height="190">
        <div>
          <b>Scannez ce QR code avec le téléphone.</b> Chaque compteur tape son nom puis compte ; un même nom retrouve ses comptages.
          <div class="fHint" style="margin:4px 0">Valable jusqu'à {{ time(qr.expiresAt) }}. Depuis un autre poste : « Contrôle stock » à la caisse, puis « Rejoindre ».</div>
          <div class="qrUrl">{{ qr.url }}</div>
          <button class="btn ghost sm" type="button" @click="copyUrl"><AppIcon name="copy" :size="13" />Copier le lien</button>
          <button class="btn ghost sm" type="button" @click="qr = null">Masquer</button>
        </div>
      </div>

      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin:10px 0 8px">
        <div style="flex:1;min-width:220px;position:relative">
          <input v-model="q" type="text" placeholder="Ajouter un produit à compter : nom, DCI, code-barres puis Entrée" @keydown.enter.prevent="addFirst">
          <div v-if="hits.length" class="hits">
            <button v-for="p in hits" :key="p.ProductID" type="button" @click="addProducts([p.ProductID]); q = ''">{{ p.ProductName }} <small>{{ p.RackLocation || '' }}</small></button>
          </div>
        </div>
        <button v-if="lv.referenceSessionId" class="btn secondary sm" type="button" :disabled="busy" @click="addSold"><AppIcon name="cart" :size="13" />Reprendre les produits vendus</button>
      </div>

      <div class="seg filt">
        <button type="button" :class="{ on: view === 'all' }" @click="view = 'all'">Tous ({{ lv.itemsCount }})</button>
        <button type="button" :class="{ on: view === 'todo' }" @click="view = 'todo'">À compter ({{ lv.itemsCount - lv.countedCount }})</button>
        <button type="button" :class="{ on: view === 'multi' }" @click="view = 'multi'">Comptés par plusieurs ({{ multi }})</button>
      </div>
      <div v-if="!rows.length" class="empty" style="padding:14px">{{ lv.itemsCount ? 'Rien dans ce filtre.' : 'Aucun produit à compter : ajoutez-en ci-dessus.' }}</div>
      <table v-else class="dt">
        <thead><tr><th>Produit</th><th>Rayon</th><th>Comptages</th><th class="num">Mon comptage</th><th></th></tr></thead>
        <tbody>
          <tr v-for="it in rows" :key="it.productId" :class="{ todo: !it.counts.length }">
            <td><b>{{ it.productName }}</b></td>
            <td>{{ it.rack || '-' }}</td>
            <td>
              <span v-if="!it.counts.length" class="muted">À compter</span>
              <span v-for="k in it.counts" :key="k.id" class="kChip" :class="{ mine: k.mine }">
                {{ k.mine ? 'Moi' : k.counterName }} : {{ qtyTxt(it, k.boxes, k.units) }}<em v-if="k.elsewhere"> · rangées ailleurs</em>
                <button class="rowBtn" type="button" :title="'Retirer le comptage de ' + k.counterName" @click="removeCount(it, k)"><AppIcon name="x" :size="11" /></button>
              </span>
            </td>
            <td class="num">
              <div class="qIn">
                <input v-model="draftOf(it).b" type="number" min="0" step="1" inputmode="numeric" :aria-label="'Boîtes de ' + it.productName" placeholder="boîtes" @keydown.enter.prevent="save(it)">
                <input v-if="it.unitsPerBox > 1" v-model="draftOf(it).u" type="number" min="0" :max="it.unitsPerBox - 1" step="1" inputmode="numeric"
                  :aria-label="unitWord(it) + ' de la boîte entamée'" :placeholder="'+ ' + unitWord(it)" :title="'Boîte entamée : ' + unitWord(it) + ' restant(e)s (sur ' + it.unitsPerBox + ')'" @keydown.enter.prevent="save(it)">
                <button class="btn primary sm" type="button" :disabled="saving === it.productId" @click="save(it)">{{ mineOf(it) ? 'Corriger' : 'OK' }}</button>
              </div>
            </td>
            <td><button class="rowBtn del" type="button" :title="'Retirer ' + it.productName + ' de la liste'" @click="removeItem(it)"><AppIcon name="trash" :size="13" /></button></td>
          </tr>
        </tbody>
      </table>
    </template>
    <template v-else>
      <div class="ctlRes" :class="done.status === 'OK' ? 'ok' : 'gap'">
        <AppIcon :name="done.status === 'OK' ? 'check' : 'alert'" :size="22" />
        <div><b>{{ done.number }} · {{ done.status === 'OK' ? 'Stock conforme' : done.gapsCount + ' écart(s) signalé(s) au titulaire' }}</b>
          <div class="fHint" style="margin:0">{{ done.linesCount }} produit(s) contrôlé(s) {{ done.scope === 'SHELF' ? 'au rayon' : 'sur le stock total' }}<template v-if="done.referenceSession">, vendus pendant la {{ done.referenceSession }}</template>. Les téléphones sont déconnectés.</div></div>
      </div>
      <table v-if="done.gapsCount" class="dt" style="margin-top:10px">
        <thead><tr><th>Produit</th><th class="num">Logiciel</th><th class="num">Compté</th><th class="num">Écart</th></tr></thead>
        <tbody><tr v-for="l in done.lines.filter((x) => Number(x.diff))" :key="l.id"><td>{{ l.productName }}</td><td class="num">{{ qtyOf(l.productId, l.systemQty) }}</td><td class="num">{{ qtyOf(l.productId, l.countedQty) }}</td>
          <td class="num"><b :style="{ color: Number(l.diff) < 0 ? 'var(--danger)' : 'var(--price)' }">{{ Number(l.diff) > 0 ? '+' : '' }}{{ qtyOf(l.productId, l.diff, true) }}</b></td></tr></tbody>
      </table>
    </template>
    <template #footer>
      <template v-if="!done">
        <button class="btn ghost" type="button" :disabled="busy || !lv" @click="cancelCtl">Annuler le contrôle</button>
        <button class="btn secondary" type="button" @click="$emit('close')">Fermer (le contrôle reste ouvert)</button>
        <button class="btn primary" type="button" :disabled="busy || !lv || !lv.countedCount" @click="closeCtl"><AppIcon name="check" :size="15" />Valider le contrôle</button>
      </template>
      <button v-else class="btn primary" type="button" @click="$emit('close')">Fermer</button>
    </template>
  </AppModal>
</template>

<script setup>
// Contrôle de stock après caisse à plusieurs (poste) : liste commune, compteurs ajoutés par QR code (téléphones) ou
// depuis un autre poste, comptage à l'aveugle, choix explicite quand un produit est déjà compté, validation unique.
import { ref as vref, reactive, computed, onMounted, onBeforeUnmount } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { java } from '../../api.js';
import { usePos } from '../../stores/pos.js';
import { useUi } from '../../stores/ui.js';
import { useScanner } from '../../stores/scanner.js';
import { fold, searchWords, matchesAll } from '../../utils/search.js';
import { yes } from '../../utils/format.js';
import { boxesLabel, stockLabel } from '../../utils/packaging.js';

const props = defineProps({ id: { type: String, required: true } });
const emit = defineEmits(['close']);
const pos = usePos();
const ui = useUi();
const scanner = useScanner();
const lv = vref(null);
const done = vref(null);
const busy = vref(false);
const saving = vref(null);
const qr = vref(null);
const q = vref('');
const view = vref('all');
/** Saisie en cours par produit (boîtes, unités de la boîte entamée) : jamais écrasée par le rafraîchissement. */
const drafts = reactive({});

const time = (v) => (v ? new Date(v).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) : '');
const unitWord = (it) => String(it.unitName || 'unités').trim() || 'unités';
const qtyTxt = (it, b, u) => (b === null || b === undefined ? 'compté' : boxesLabel({ UnitsPerBox: it.unitsPerBox, UnitName: it.unitName }, b, u || 0));
function qtyOf(productId, v, move) {
  const p = pos.product(productId) || { UnitsPerBox: 1 };
  return stockLabel(p, Number(v), move ? { move: true } : {});
}
const mineOf = (it) => it.counts.find((k) => k.mine) || null;
function draftOf(it) {
  if (!drafts[it.productId]) {
    const m = mineOf(it);
    drafts[it.productId] = { b: m ? m.boxes : '', u: m && m.units ? m.units : '' };
  }
  return drafts[it.productId];
}
const multi = computed(() => (lv.value ? lv.value.items.filter((it) => it.counts.length > 1).length : 0));
const rows = computed(() => {
  if (!lv.value) return [];
  const all = lv.value.items;
  if (view.value === 'todo') return all.filter((it) => !it.counts.length);
  if (view.value === 'multi') return all.filter((it) => it.counts.length > 1);
  return all;
});
const tracked = computed(() => pos.products.filter((p) => yes(p.StockTracking) && p.Status !== 'Inactive'));
const hits = computed(() => {
  const w = searchWords(q.value);
  if (!w.length) return [];
  const code = q.value.trim().toLowerCase();
  return tracked.value.filter((p) => String(p.Barcode || '').toLowerCase() === code || matchesAll(fold([p.ProductName, p.DCI, p.Barcode, p.ProductCode].join(' ')), w)).slice(0, 8);
});

async function load() {
  try { lv.value = await java.get('/stock/controls/' + props.id + '/live'); } catch (e) {
    if (e.status === 404) { ui.toast('Ce contrôle n\'existe plus.', true); emit('close'); }
  }
  if (lv.value && lv.value.status !== 'OPEN' && !done.value) {
    ui.toast(lv.value.status === 'CANCELLED' ? 'Contrôle annulé depuis un autre poste.' : 'Contrôle validé depuis un autre poste.');
    try { done.value = lv.value.status === 'CANCELLED' ? null : await java.get('/stock/controls/' + props.id); } catch (e) { done.value = null; }
    if (!done.value) emit('close');
  }
}
let timer = null;
onMounted(() => { load(); timer = setInterval(() => { if (!done.value) load(); }, 3000); if (!pos.products.length) pos.ensureCatalog().catch(() => {}); });
onBeforeUnmount(() => clearInterval(timer));

async function addProducts(ids) {
  if (!ids.length) return;
  try { lv.value = await java.post('/stock/controls/' + props.id + '/items', { productIds: ids }); } catch (e) { ui.error(e); }
}
function addFirst() { if (hits.value.length) { addProducts([hits.value[0].ProductID]); q.value = ''; } }
async function addSold() {
  busy.value = true;
  try {
    const list = await java.get('/stock/controls/sessions/' + lv.value.referenceSessionId + '/products');
    await addProducts((list || []).map((x) => x.productId));
    ui.toast('Produits vendus repris dans la liste.');
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}

/** Envoie mon comptage ; déjà compté par un autre : remplacer, ajouter (rangées ailleurs) ou ne rien faire. */
async function save(it, mode) {
  const d = draftOf(it);
  const b = String(d.b).trim() === '' ? NaN : Number(d.b);
  const u = String(d.u).trim() === '' ? 0 : Number(d.u);
  if (!Number.isInteger(b) || b < 0) { ui.toast('Saisissez le nombre de boîtes de « ' + it.productName + ' » (0 si aucune).', true); return; }
  if (!Number.isInteger(u) || u < 0) { ui.toast('Nombre de ' + unitWord(it) + ' invalide.', true); return; }
  saving.value = it.productId;
  try {
    await java.post('/stock/controls/' + props.id + '/counts', { productId: it.productId, boxes: b, units: it.unitsPerBox > 1 ? u : 0, mode: mode || null });
    await load();
  } catch (e) {
    if (e.code === 'ALREADY_COUNTED' && !mode) {
      const others = (e.details && e.details.others) || [];
      const list = others.map((o) => '<b>' + esc(o.name) + '</b> : ' + qtyTxt(it, o.boxes, o.units) + ' à ' + time(o.at)).join('<br>');
      const ch = await ui.ask({ title: 'Déjà compté', icon: 'alert',
        message: '« ' + esc(it.productName) + ' » a déjà été compté :<br>' + list + '<br><br>Vous avez compté ' + qtyTxt(it, b, u) + '. Ce sont les mêmes boîtes ?',
        buttons: [{ label: 'Mêmes boîtes : ne rien ajouter', value: null, cls: 'secondary' }, { label: 'Remplacer son comptage', value: 'REPLACE', cls: 'secondary' },
          { label: 'Ajouter : boîtes rangées ailleurs', value: 'ADD', cls: 'primary' }] });
      if (ch) { saving.value = null; return save(it, ch); }
      delete drafts[it.productId];
    } else ui.error(e);
  } finally { saving.value = null; }
}
const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);
async function removeCount(it, k) {
  if (!(await ui.confirm('Retirer un comptage', 'Retirer le comptage de ' + esc(k.counterName) + ' pour « ' + esc(it.productName) + ' » (' + qtyTxt(it, k.boxes, k.units) + ') ?', 'Retirer', true))) return;
  try { lv.value = await java.del('/stock/controls/' + props.id + '/counts/' + k.id); if (k.mine) delete drafts[it.productId]; } catch (e) { ui.error(e); }
}
async function removeItem(it) {
  if (it.counts.length && !(await ui.confirm('Retirer de la liste', '« ' + esc(it.productName) + ' » a déjà ' + it.counts.length + ' comptage(s) : ils seront retirés aussi.', 'Retirer', true))) return;
  try { lv.value = await java.del('/stock/controls/' + props.id + '/items/' + it.productId); delete drafts[it.productId]; } catch (e) { ui.error(e); }
}
async function showQr() {
  busy.value = true;
  try {
    const r = await java.post('/stock/controls/' + props.id + '/qr', {});
    const url = scanner.phoneUrl(r.lanUrls) + '/controle?t=' + r.token;
    const QR = await import('qrcode');
    qr.value = { url, expiresAt: r.expiresAt, img: await QR.toDataURL(url, { margin: 1, width: 260, color: { dark: '#1B475D', light: '#FFFFFF' } }) };
    load();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function copyUrl() {
  try { await navigator.clipboard.writeText(qr.value.url); ui.toast('Lien copié.'); } catch (e) { ui.toast('Copie impossible : sélectionnez le lien.', true); }
}
async function disconnect(c) {
  if (!(await ui.confirm('Déconnecter', 'Déconnecter le téléphone de ' + esc(c.name) + ' ? Ses comptages déjà reçus sont gardés.', 'Déconnecter', true))) return;
  try { lv.value = await java.post('/stock/controls/' + props.id + '/counters/' + c.id + '/disconnect', {}); } catch (e) { ui.error(e); }
}
async function closeCtl() {
  const todo = lv.value.itemsCount - lv.value.countedCount;
  const phones = lv.value.counters.filter((c) => c.via === 'phone' && !c.disconnected && !c.finished).map((c) => esc(c.name));
  let msg = lv.value.countedCount + ' produit(s) compté(s) : les écarts avec le stock du logiciel sont signalés au titulaire, puis les téléphones sont déconnectés.';
  if (todo) msg += '<br><b>' + todo + ' produit(s) pas encore compté(s)</b> : ils seront retirés du contrôle.';
  if (phones.length) msg += '<br><b>' + phones.join(', ') + '</b> n\'a pas encore indiqué avoir terminé.';
  if (!(await ui.confirm('Valider le contrôle ' + lv.value.number, msg, 'Valider'))) return;
  busy.value = true;
  try {
    const r = await java.post('/stock/controls/' + props.id + '/close', { dropUncounted: todo > 0 });
    done.value = r;
    ui.toast(r.status === 'OK' ? 'Stock conforme.' : 'Écart signalé au titulaire.', r.status !== 'OK');
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function cancelCtl() {
  if (!(await ui.confirm('Annuler le contrôle', 'Annuler le contrôle ' + lv.value.number + ' ? Les comptages sont abandonnés et les téléphones déconnectés.', 'Annuler le contrôle', true))) return;
  busy.value = true;
  try { await java.post('/stock/controls/' + props.id + '/cancel', {}); ui.toast('Contrôle annulé.'); emit('close'); } catch (e) { ui.error(e); } finally { busy.value = false; }
}
</script>

<style scoped>
.liveHead { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 8px; }
.counters { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; margin-bottom: 8px; }
.cChip { display: inline-flex; gap: 5px; align-items: center; border: 1px solid var(--line2); border-radius: 999px; padding: 3px 6px 3px 9px; font-size: 12.5px; background: var(--card); }
.cChip.me { border-color: var(--brand); }
.cChip.off { opacity: .55; }
.cChip .fin { color: var(--price); font-size: 11.5px; }
.qrBox { display: flex; gap: 14px; align-items: center; flex-wrap: wrap; padding: 10px; border: 1px dashed var(--line2); border-radius: 12px; margin-bottom: 8px; }
.qrUrl { font-family: monospace; font-size: 11.5px; word-break: break-all; color: var(--muted); margin: 4px 0; }
.hits { position: absolute; z-index: 5; left: 0; right: 0; top: 100%; background: var(--card); border: 1px solid var(--line2); border-radius: 10px; box-shadow: 0 8px 22px rgba(0,0,0,.12); display: grid; max-height: 260px; overflow: auto; }
.hits button { text-align: left; border: none; background: none; padding: 8px 10px; font: inherit; font-size: 13px; cursor: pointer; }
.hits button:hover { background: var(--softer); }
.hits small { color: var(--muted); margin-left: 6px; }
.seg { display: inline-flex; border: 1px solid var(--line2); border-radius: 10px; overflow: hidden; margin-bottom: 8px; }
.seg button { border: none; background: var(--card); padding: 6px 10px; font: inherit; font-size: 12.5px; font-weight: 700; color: var(--muted); cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; }
tr.todo td:first-child b { color: var(--warn-ink); }
.kChip { display: inline-flex; gap: 4px; align-items: center; background: var(--softer); border-radius: 999px; padding: 2px 4px 2px 8px; font-size: 12px; margin: 1px 4px 1px 0; }
.kChip.mine { background: #e9f8ee; color: #136c35; }
.kChip em { font-style: normal; color: var(--warn-ink); }
.qIn { display: inline-flex; gap: 4px; align-items: center; justify-content: flex-end; }
.qIn input { width: 72px; text-align: right; }
.ctlRes { display: flex; gap: 10px; align-items: center; padding: 12px; border-radius: 12px; }
.ctlRes.ok { background: #e9f8ee; color: #136c35; }
.ctlRes.gap { background: var(--warn-bg); color: var(--warn-ink); }
</style>
