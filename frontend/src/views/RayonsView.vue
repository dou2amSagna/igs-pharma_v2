<template>
  <PageHead title="Classement par rayon" sub="Rangez chaque produit dans son rayon : glissez-le d'une colonne à l'autre, ou cochez plusieurs produits et déplacez-les d'un coup. L'emplacement s'affiche à la caisse, sur le téléphone du préparateur et dans les inventaires par zone.">
    <button class="btn secondary" @click="printList"><AppIcon name="print" :size="15" />Liste par rayon</button>
    <button class="btn secondary" @click="printLabels"><AppIcon name="print" :size="15" />Étiquettes de rayon</button>
    <button v-if="canWrite" class="btn primary" @click="edit(null)"><AppIcon name="plus" :size="15" />Nouveau rayon</button>
  </PageHead>
  <div class="slSum"><span class="sumChip">Rayons<b>{{ racks.length }}</b></span><span class="sumChip">Produits classés<b>{{ placed }}</b></span><span class="sumChip">Sans rayon<b :style="{ color: loose.length ? 'var(--danger)' : '' }">{{ loose.length }}</b></span><span class="sumChip">Classement<b>{{ prods.length ? Math.round((placed / prods.length) * 100) : 0 }} %</b></span></div>
  <div class="rgTool">
    <div class="slSearch"><AppIcon name="search" :size="16" /><input v-model="q" type="search" placeholder="Trouver un produit : nom, catégorie"></div>
    <select v-model="cat" style="width:auto"><option value="">Toutes les catégories</option><option v-for="c in cats" :key="c" :value="c">{{ c }}</option></select>
    <button v-if="canWrite" class="btn secondary" @click="openAuto"><AppIcon name="sparkle" :size="15" />Classement automatique</button>
  </div>
  <div v-if="selN && canWrite" class="rgSelBar"><b>{{ selN }} produit(s) choisi(s)</b><span>Déplacer vers</span><select v-model="to" style="width:auto"><option value="">— choisir —</option><option v-for="r in racks" :key="r.id" :value="r.id">{{ r.code }}{{ r.name && r.name !== r.code ? ' · ' + r.name : '' }}</option><option value="__none">Sans rayon</option></select>
    <button class="btn primary sm" :disabled="!to" @click="moveSel">Déplacer</button><button class="btn ghost sm" @click="sel = {}">Annuler la sélection</button></div>
  <div v-if="!prods.length && !loaded" class="skel" style="height:300px"></div>
  <div v-else class="rgBoard">
    <section class="rgCol loose" :class="{ over: over === '__none' }" @dragover.prevent="over = '__none'" @dragleave="over = ''" @drop.prevent="drop($event, '__none')">
      <header><div><b>Sans rayon</b><small>{{ loose.length }} produit(s)</small></div></header>
      <div class="rgList"><div v-for="p in show(loose)" :key="p.id" class="rgItem" :class="{ sel: sel[p.id], hit: hit(p) }" :draggable="canWrite" @dragstart="drag($event, p)"><input v-if="canWrite" v-model="sel[p.id]" type="checkbox"><span><b>{{ p.name }}</b><small>{{ p.category || 'Sans catégorie' }} · {{ fmtNum(p.stock) }} en stock</small></span></div>
        <p v-if="!loose.length" class="fHint" style="text-align:center">Tous les produits sont rangés 👍</p>
        <p v-else-if="show(loose).length >= LIMIT" class="fHint" style="text-align:center">{{ LIMIT }} premiers affichés : cherchez un produit ou choisissez une catégorie.</p></div>
    </section>
    <section v-for="(r, ri) in racks" :key="r.id" class="rgCol" :class="{ over: over === r.id }" :style="{ '--rc': r.color || RG_COLORS[ri % RG_COLORS.length] }" @dragover.prevent="over = r.id" @dragleave="over = ''" @drop.prevent="drop($event, r.id)">
      <header><span class="rgDot"></span><div><b>{{ r.code }}</b><small>{{ r.name && r.name !== r.code ? r.name : RG_KINDS[r.kind || 'RAYON'] }} · {{ inRack(r.id).length }} produit(s)</small></div><button v-if="canWrite" class="rowBtn" title="Modifier le rayon" @click="edit(r)"><AppIcon name="edit" :size="13" /></button></header>
      <div class="rgMeta"><span>{{ RG_KINDS[r.kind || 'RAYON'] }}</span><button v-if="canWrite" class="rgAll" @click="inRack(r.id).forEach((p) => { sel[p.id] = true; })">tout cocher</button></div>
      <div class="rgList"><div v-for="p in show(inRack(r.id))" :key="p.id" class="rgItem" :class="{ sel: sel[p.id], hit: hit(p) }" :draggable="canWrite" @dragstart="drag($event, p)"><input v-if="canWrite" v-model="sel[p.id]" type="checkbox"><span><b>{{ p.name }}</b><small>{{ p.category || 'Sans catégorie' }} · {{ fmtNum(p.stock) }} en stock</small></span></div>
        <p v-if="!inRack(r.id).length" class="fHint" style="text-align:center">Glissez des produits ici</p></div>
    </section>
  </div>
  <p class="fHint">Astuce : sur téléphone ou tablette, cochez les produits puis « Déplacer vers ». Supprimer un rayon remet ses produits « sans rayon » (un rayon déjà cité dans un inventaire est seulement désactivé).</p>

  <AppModal v-if="d" :title="d.id ? 'Rayon ' + d.old : 'Nouveau rayon'" icon="layers" @close="d = null">
    <div class="fGrid"><div class="field"><label>Code du rayon</label><input v-model="d.code" type="text" maxlength="30" placeholder="ex. A1, B2, Frigo"></div>
      <div class="field"><label>Type</label><select v-model="d.kind"><option v-for="(l, k) in RG_KINDS" :key="k" :value="k">{{ l }}</option></select></div>
      <div class="field" style="grid-column:1/-1"><label>Description (ce qu'on y range)</label><input v-model="d.name" type="text" maxlength="100" placeholder="ex. Antalgiques et anti-inflammatoires"></div>
      <div class="field"><label>Ordre d'affichage</label><input v-model.number="d.sortOrder" type="number" min="0" placeholder="(par code)"></div></div>
    <label class="poLbl">Couleur</label><div class="rgColors"><button v-for="c in RG_COLORS" :key="c" :style="{ background: c }" :class="{ on: d.color === c }" :aria-label="'Couleur ' + c" @click="d.color = c"></button></div>
    <p v-if="d.id" class="fHint">{{ inRack(d.id).length }} produit(s) dans ce rayon. Changer le code les suit automatiquement.</p>
    <template #footer><button v-if="d.id" class="btn danger" style="margin-right:auto" @click="del">Supprimer</button><button class="btn secondary" @click="d = null">Annuler</button><button class="btn primary" :disabled="busy" @click="save">Enregistrer</button></template>
  </AppModal>

  <AppModal v-if="au" title="Classement automatique" icon="sparkle" size="lg" @close="au = null">
    <div class="shChips"><button :class="{ on: au.mode === 'cat' }" @click="au.mode = 'cat'">Par catégorie</button><button :class="{ on: au.mode === 'az' }" @click="au.mode = 'az'">Par ordre alphabétique</button></div>
    <label style="display:flex;gap:8px;align-items:center;margin-top:8px"><input v-model="au.only" type="checkbox"> Seulement les produits sans rayon</label>
    <template v-if="au.mode === 'cat'"><p class="fHint">Choisissez le rayon de chaque catégorie (un rayon est créé s'il n'existe pas). Laissez vide pour ne pas toucher à la catégorie.</p>
      <div class="rgMap"><div v-for="c in autoCats" :key="c"><span>{{ c }} <small>({{ prods.filter((p) => (p.category || 'Sans catégorie') === c && (!au.only || !p.shelfId)).length }})</small></span><input v-model="au.map[c]" type="text" list="rgCodes" maxlength="30" placeholder="code du rayon"></div></div>
      <datalist id="rgCodes"><option v-for="r in racks" :key="r.id" :value="r.code"></option></datalist></template>
    <template v-else><div class="fGrid"><div class="field"><label>Nombre de rayons</label><input v-model.number="au.n" type="number" min="2" max="26"></div><div class="field"><label>Préfixe</label><input v-model="au.pre" type="text" maxlength="4"></div></div>
      <p class="fHint">Les produits sont répartis de A à Z dans {{ au.n }} rayons ({{ au.pre }}1 à {{ au.pre }}{{ au.n }}), par nombre de produits à peu près égal.</p></template>
    <template #footer><button class="btn secondary" @click="au = null">Annuler</button><button class="btn primary" :disabled="busy" @click="runAuto">Ranger</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { java } from '../api.js';
import { fmtNum } from '../utils/format.js';
import { printA4 } from '../utils/print.js';

const RG_KINDS = { RAYON: 'Rayon', VITRINE: 'Vitrine', COMPTOIR: 'Derrière le comptoir', FRIGO: 'Réfrigérateur', RESERVE: 'Réserve', COFFRE: 'Armoire fermée (stupéfiants)' };
const RG_COLORS = ['#0F8B7A', '#2563EB', '#7C3AED', '#DB2777', '#EA580C', '#CA8A04', '#16A34A', '#0891B2', '#475569', '#B91C1C'];
const LIMIT = 400;
const session = useSession();
const pos = usePos();
const ui = useUi();
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const canWrite = computed(() => session.canWrite('rayons'));
const shelves = ref([]);
const prods = ref([]);
const loaded = ref(false);
const q = ref('');
const cat = ref('');
const sel = ref({});
const to = ref('');
const over = ref('');
const d = ref(null);
const au = ref(null);
const busy = ref(false);

const racks = computed(() => shelves.value.filter((s) => s.active));
const byShelf = computed(() => { const m = {}; prods.value.forEach((p) => { const k = p.shelfId && racks.value.some((r) => r.id === p.shelfId) ? p.shelfId : ''; (m[k] = m[k] || []).push(p); }); return m; });
const loose = computed(() => byShelf.value[''] || []);
const inRack = (id) => byShelf.value[id] || [];
const placed = computed(() => prods.value.length - loose.value.length);
const cats = computed(() => [...new Set(prods.value.map((p) => p.category).filter(Boolean))].sort((a, b) => a.localeCompare(b, 'fr')));
const autoCats = computed(() => [...new Set(prods.value.map((p) => p.category || 'Sans catégorie'))].sort((a, b) => a.localeCompare(b, 'fr')));
const selIds = () => Object.keys(sel.value).filter((k) => sel.value[k]);
const selN = computed(() => selIds().length);
function show(L) {
  const t = q.value.trim().toLowerCase();
  return L.filter((p) => (!cat.value || p.category === cat.value) && (!t || (p.name + ' ' + (p.category || '')).toLowerCase().includes(t)))
    .sort((a, b) => a.name.localeCompare(b.name, 'fr')).slice(0, LIMIT);
}
const hit = (p) => { const t = q.value.trim().toLowerCase(); return t.length > 1 && p.name.toLowerCase().includes(t); };

async function load() {
  const r = await ui.run('Chargement...', () => Promise.all([java.get('/catalog/shelves'), java.get('/catalog/shelves/board')]));
  loaded.value = true;
  if (!r) return;
  shelves.value = r[0];
  prods.value = r[1];
}

/* ---------------------------------------------------------------- déplacer */
function drag(e, p) {
  const ids = sel.value[p.id] ? selIds() : [p.id];
  e.dataTransfer.setData('text/plain', ids.join(','));
  e.dataTransfer.effectAllowed = 'move';
}
function drop(e, id) {
  over.value = '';
  move(String(e.dataTransfer.getData('text/plain') || '').split(',').filter(Boolean), id);
}
async function move(ids, id) {
  if (!canWrite.value) return;
  const shelfId = id === '__none' ? null : id;
  const todo = ids.filter((x) => { const p = prods.value.find((y) => y.id === x); return p && (p.shelfId || null) !== shelfId; });
  if (!todo.length) return;
  const r = await ui.run('Rangement...', () => java.post('/catalog/shelves/assign', { shelfId, productIds: todo }));
  if (!r) return;
  const set = new Set(todo);
  prods.value = prods.value.map((p) => (set.has(p.id) ? { ...p, shelfId } : p));
  todo.forEach((x) => { delete sel.value[x]; });
  pos.invalidate();
  const rk = racks.value.find((x) => x.id === shelfId);
  ui.toast(r.moved + ' produit(s) ' + (rk ? '→ ' + rk.code : 'sans rayon') + '.');
}
function moveSel() { move(selIds(), to.value); to.value = ''; }

/* ---------------------------------------------------------------- rayons */
function edit(r) {
  d.value = r ? { id: r.id, old: r.code, code: r.code, name: r.name || '', kind: r.kind || 'RAYON', color: r.color || RG_COLORS[0], sortOrder: r.sortOrder ?? null, location: r.location }
    : { id: null, old: '', code: '', name: '', kind: 'RAYON', color: RG_COLORS[racks.value.length % RG_COLORS.length], sortOrder: null, location: null };
}
const body = (x) => ({ code: x.code, name: x.name || RG_KINDS[x.kind] + ' ' + x.code, kind: x.kind, color: x.color, sortOrder: x.sortOrder === '' || x.sortOrder === null ? null : Number(x.sortOrder),
  location: x.kind === 'RESERVE' ? 'STOREROOM' : x.location || 'SALES_FLOOR', active: true });
async function save() {
  const x = d.value;
  x.code = String(x.code || '').trim().slice(0, 30);
  x.name = String(x.name || '').trim();
  if (!x.code) { ui.toast('Donnez un code au rayon.', true); return; }
  if (shelves.value.some((s) => s.id !== x.id && s.code.toLowerCase() === x.code.toLowerCase())) { ui.toast('Ce rayon existe déjà.', true); return; }
  busy.value = true;
  try {
    const s = await ui.run('Enregistrement...', () => (x.id ? java.put('/catalog/shelves/' + x.id, body(x)) : java.post('/catalog/shelves', body(x))));
    if (!s) return;
    const i = shelves.value.findIndex((y) => y.id === s.id);
    if (i >= 0) shelves.value.splice(i, 1, s); else shelves.value.push(s);
    shelves.value = [...shelves.value].sort((a, b) => (a.sortOrder ?? 1e9) - (b.sortOrder ?? 1e9) || a.code.localeCompare(b.code, 'fr', { numeric: true }));
    d.value = null;
    pos.invalidate();
  } finally { busy.value = false; }
}
async function del() {
  const x = d.value;
  const n = inRack(x.id).length;
  if (!(await ui.confirm('Supprimer le rayon ' + esc(x.old), n ? n + ' produit(s) passeront « sans rayon ».' : 'Ce rayon est vide.', 'Supprimer', true))) return;
  const r = await ui.run('Suppression...', () => java.del('/catalog/shelves/' + x.id));
  if (!r) return;
  d.value = null;
  ui.toast(r.deactivated ? 'Rayon ' + x.old + ' désactivé (il est cité dans un inventaire).' : 'Rayon ' + x.old + ' supprimé.');
  load();
}

/* ---------------------------------------------------------------- classement automatique */
function openAuto() {
  const map = {};
  autoCats.value.forEach((c, i) => {
    const ex = prods.value.find((p) => (p.category || 'Sans catégorie') === c && p.shelfId && racks.value.some((r) => r.id === p.shelfId));
    map[c] = ex ? racks.value.find((r) => r.id === ex.shelfId).code : String.fromCharCode(65 + (i % 26)) + (Math.floor(i / 26) + 1);
  });
  au.value = { mode: 'cat', only: true, map, n: 6, pre: 'R' };
}
/** Rayon du code (créé s'il n'existe pas, avec sa description et la couleur suivante). */
async function ensure(code, label) {
  const ex = shelves.value.find((s) => s.code.toLowerCase() === code.toLowerCase());
  if (ex) {
    if (!ex.active) { const s = await java.put('/catalog/shelves/' + ex.id, { ...body({ ...ex, name: ex.name }), active: true }); Object.assign(ex, s); }
    return ex.id;
  }
  const s = await java.post('/catalog/shelves', body({ code, name: label || '', kind: 'RAYON', color: RG_COLORS[shelves.value.length % RG_COLORS.length], sortOrder: null }));
  shelves.value.push(s);
  return s.id;
}
async function runAuto() {
  const a = au.value;
  const P = prods.value.filter((p) => !a.only || !p.shelfId || !racks.value.some((r) => r.id === p.shelfId));
  const plan = {};
  const labels = {};
  if (a.mode === 'cat') {
    P.forEach((p) => {
      const c = String(a.map[p.category || 'Sans catégorie'] || '').trim().slice(0, 30);
      if (!c) return;
      (plan[c] = plan[c] || []).push(p.id);
      labels[c] = labels[c] || p.category || '';
    });
  } else {
    const k = Math.max(2, Math.min(26, Number(a.n) || 6));
    const S = P.slice().sort((x, y) => x.name.localeCompare(y.name, 'fr'));
    const per = Math.ceil(S.length / k) || 1;
    S.forEach((p, i) => { const c = (a.pre || 'R') + (Math.floor(i / per) + 1); (plan[c] = plan[c] || []).push(p); });
    Object.keys(plan).forEach((c) => { const L = plan[c]; labels[c] = L[0].name.charAt(0).toUpperCase() + ' à ' + L[L.length - 1].name.charAt(0).toUpperCase(); plan[c] = L.map((p) => p.id); });
  }
  const codes = Object.keys(plan);
  if (!codes.length) { ui.toast('Aucun produit à ranger.', true); return; }
  busy.value = true;
  try {
    const n = await ui.run('Classement...', async () => {
      let moved = 0;
      for (const c of codes) {
        const id = await ensure(c, labels[c]);
        for (let i = 0; i < plan[c].length; i += 4000) moved += (await java.post('/catalog/shelves/assign', { shelfId: id, productIds: plan[c].slice(i, i + 4000) })).moved;
      }
      return moved;
    });
    if (n === undefined) return;
    au.value = null;
    pos.invalidate();
    ui.toast(n + ' produit(s) rangé(s).');
    load();
  } finally { busy.value = false; }
}

/* ---------------------------------------------------------------- impressions */
function printLabels() {
  const s = session.settings;
  const cells = racks.value.map((r, ri) => { const c = r.color || RG_COLORS[ri % RG_COLORS.length];
    return `<div style="border:3px solid ${c};border-radius:14px;padding:18px;text-align:center;break-inside:avoid"><div style="font-size:54px;font-weight:900;color:${c};line-height:1">${esc(r.code)}</div><div style="font-size:18px;font-weight:700;margin-top:6px">${esc(r.name && r.name !== r.code ? r.name : RG_KINDS[r.kind || 'RAYON'])}</div><div style="font-size:12px;color:#666;margin-top:4px">${esc(s.BusinessName || '')}</div></div>`; });
  printA4(s, 'Étiquettes de rayon', '', `<div style="display:grid;grid-template-columns:repeat(2,1fr);gap:12px">${cells.join('')}</div>`, '', { noHead: true });
}
/** Liste par rayon avec une colonne « Compté » à remplir (comptage du rayon). */
function printList() {
  const s = session.settings;
  const groups = [...racks.value.map((r) => ({ t: r.code + (r.name && r.name !== r.code ? ' · ' + r.name : ''), L: inRack(r.id), c: r.color })), { t: 'Sans rayon', L: loose.value, c: '#b91c1c' }];
  let h = `<h2 style="margin:0">${esc(s.BusinessName || '')} · produits par rayon</h2><div style="font-size:12px;color:#666;margin-bottom:10px">Imprimé le ${esc(new Date().toLocaleString('fr-FR'))}</div>`;
  groups.forEach((g) => {
    if (!g.L.length) return;
    h += `<h3 style="margin:16px 0 6px;border-left:6px solid ${g.c || '#334155'};padding-left:8px;break-after:avoid">${esc(g.t)} <small style="color:#666;font-weight:400">(${g.L.length})</small></h3>` +
      '<table style="width:100%;border-collapse:collapse;font-size:11.5px"><tr style="background:#eef3f1"><th align="left" style="padding:4px">Produit</th><th align="left">Catégorie</th><th align="right">Stock</th><th align="right" style="padding:4px">Compté</th></tr>' +
      g.L.slice().sort((a, b) => a.name.localeCompare(b.name, 'fr')).map((p) => `<tr style="border-top:1px solid #ddd"><td style="padding:4px">${esc(p.name)}</td><td>${esc(p.category || '')}</td><td align="right">${fmtNum(p.stock)}</td><td align="right" style="padding:4px">______</td></tr>`).join('') + '</table>';
  });
  printA4(s, 'Produits par rayon', '', h, '', { noHead: true });
}

onMounted(load);
</script>
