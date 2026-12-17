<template>
  <PageHead title="Promotions" sub="Remises sur la parapharmacie et les produits sans ordonnance : prix barrés à la caisse et dans la boutique en ligne, étiquettes de rayon, affiche et annonce WhatsApp aux clients.">
    <button v-if="canWrite" class="btn primary" @click="edit(null)"><AppIcon name="plus" :size="15" />Nouvelle promotion</button>
  </PageHead>
  <div class="slSum"><span class="sumChip">En cours<b>{{ by('LIVE').length }}</b></span><span class="sumChip">Programmées<b>{{ by('NEXT').length }}</b></span><span class="sumChip">Produits en promo<b>{{ liveCount }}</b></span>
    <span class="sumChip">Ventes en promo<b>{{ m(totals.amount) }}</b><small>{{ fmtNum(totals.quantity) }} article(s)</small></span><span class="sumChip">Remise accordée<b>{{ m(totals.discount) }}</b></span></div>
  <div class="shChips" style="margin-bottom:12px"><button v-for="x in FILTERS" :key="x[0]" :class="{ on: f === x[0] }" @click="f = x[0]">{{ x[1] }}</button></div>
  <div v-if="!rows" class="skel" style="height:300px"></div>
  <div v-else-if="!shown.length" class="card"><div class="cardBody empty">Aucune promotion. Créez-en une : par exemple -15 % sur les compléments alimentaires jusqu'à la fin du mois.</div></div>
  <div class="prGrid">
    <div v-for="x in shown" :key="x.id" class="card prCard" :class="'s-' + x.state.toLowerCase()">
      <div class="prHead"><div><b>{{ x.name }}</b><small>{{ x.number }} · {{ x.startsOn ? 'du ' + fd(x.startsOn) : 'dès maintenant' }} {{ x.endsOn ? 'au ' + fd(x.endsOn) : '· sans date de fin' }}</small></div><span class="prBadge">{{ x.kind === 'PCT' ? '-' + num(x.pct) + ' %' : 'Prix promo' }}</span></div>
      <div class="prMeta"><span class="pill" :class="STATE_CLS[x.state]">{{ STATE[x.state] }}</span><span v-if="x.shop" class="pill info">aussi en boutique en ligne</span><span class="pill">{{ x.items.length }} produit(s)</span></div>
      <div class="tScroll" style="max-height:260px"><table class="dt prT"><thead><tr><th>Produit</th><th class="num">Prix</th><th class="num">Promo</th><th class="num">Marge</th><th class="num">Stock</th></tr></thead>
        <tbody><tr v-for="r in x.items" :key="r.productId"><td>{{ r.name }}</td><td class="num"><s style="color:var(--muted)">{{ fmtNum(r.basePrice) }}</s></td><td class="num"><b style="color:#c2410c">{{ fmtNum(r.price) }}</b><small> -{{ r.pct }} %</small></td>
          <td class="num"><span v-if="margin(r) !== null" :style="{ color: margin(r) < 0 ? 'var(--danger)' : margin(r) < 10 ? 'var(--warnc)' : 'var(--price)', fontWeight: 700 }">{{ margin(r) }} %</span><span v-else>—</span></td><td class="num">{{ fmtNum(r.stock) }}</td></tr></tbody></table></div>
      <p v-if="x.items.some((r) => r.loss)" class="prWarn">⚠ Vendu à perte sur au moins un produit (prix promo sous le prix d'achat).</p>
      <div class="prStat"><span>Vendu avec cette promo : <b>{{ fmtNum(x.stats.quantity) }}</b> article(s) · {{ x.stats.sales }} vente(s)</span><span>Chiffre d'affaires : <b>{{ m(x.stats.amount) }}</b></span><span>Remise accordée : <b>{{ m(x.stats.discount) }}</b></span></div>
      <div class="avActs">
        <button v-if="canWrite" class="btn secondary sm" @click="edit(x)"><AppIcon name="edit" :size="13" />Modifier</button>
        <button class="btn secondary sm" @click="labels(x)"><AppIcon name="print" :size="13" />Étiquettes</button>
        <button v-if="session.has('relances')" class="btn waBtn sm" @click="announce(x)"><AppIcon name="whatsapp" :size="13" />Affiche et annonce</button>
        <button v-else class="btn waBtn sm" @click="copyAnnounce(x)"><AppIcon name="copy" :size="13" />Copier l'annonce</button>
        <span style="flex:1"></span>
        <button v-if="canWrite && x.state !== 'DONE'" class="btn ghost sm" @click="toggle(x)">{{ x.active ? 'Suspendre' : 'Reprendre' }}</button>
        <button v-if="canWrite" class="rowBtn" title="Dupliquer" @click="dup(x)"><AppIcon name="layers" :size="14" /></button>
        <button v-if="canWrite" class="rowBtn del" title="Supprimer" @click="del(x)"><AppIcon name="trash" :size="14" /></button>
      </div>
    </div>
  </div>
  <p class="fHint">Le prix promo s'applique tout seul à la caisse (sans accord du propriétaire, puisque c'est la promotion qui le fixe) et dans la boutique en ligne. Les médicaments sur ordonnance ne peuvent pas être mis en promotion. Les ventes déjà faites gardent leur prix.</p>

  <AppModal v-if="d" :title="d.id ? 'Modifier la promotion ' + d.number : 'Nouvelle promotion'" icon="tag" size="lg" @close="d = null">
    <div class="fGrid"><div class="field" style="grid-column:1/-1"><label>Nom de la promotion</label><input v-model="d.name" type="text" maxlength="120" placeholder="ex. Spécial vitamines, Semaine bébé"></div>
      <div class="field"><label>Du</label><input v-model="d.startsOn" type="date"></div><div class="field"><label>Au</label><input v-model="d.endsOn" type="date"></div></div>
    <div class="shChips" style="margin:10px 0 6px"><button :class="{ on: d.kind === 'PCT' }" @click="d.kind = 'PCT'">Remise en %</button><button :class="{ on: d.kind === 'PRICE' }" @click="d.kind = 'PRICE'">Prix promo par produit</button></div>
    <div v-if="d.kind === 'PCT'" class="field" style="max-width:340px"><label>Remise (%)</label><div style="display:flex;gap:6px;align-items:center"><input v-model.number="d.pct" type="number" min="1" max="90" style="width:80px"><span class="shChips"><button v-for="v in [10, 15, 20, 25, 30]" :key="v" :class="{ on: d.pct === v }" @click="d.pct = v">{{ v }}</button></span></div></div>
    <label style="display:flex;gap:8px;align-items:center;margin-top:8px"><input v-model="d.shop" type="checkbox"> Appliquer aussi dans la boutique en ligne</label>
    <label style="display:flex;gap:8px;align-items:center;margin-top:4px"><input v-model="d.active" type="checkbox"> Active (décochée : préparée mais suspendue)</label>
    <div class="field" style="margin-top:10px"><label>Produits (sans ordonnance)</label>
      <div style="display:flex;gap:6px;flex-wrap:wrap"><input v-model="d.q" type="search" placeholder="Chercher un produit, une marque, un code" style="flex:1;min-width:200px"><select v-model="d.cat" style="width:auto"><option value="">Toutes les catégories</option><option v-for="c in cats" :key="c" :value="c">{{ c }}</option></select></div>
      <div v-if="d.q.trim().length > 1 || d.cat" class="avPick"><button v-if="d.cat && !d.q.trim()" style="font-weight:700;color:var(--brand)" @click="addAll">+ Ajouter toute la catégorie « {{ d.cat }} » ({{ pick.length }})</button>
        <button v-for="p in pick.slice(0, 10)" :key="p.ProductID" @click="add(p)"><b>{{ p.ProductName }}</b><small>{{ p.Category }} · {{ m(base(p)) }} · stock {{ stockLabel(p, p.CurrentStock) }}</small></button>
        <p v-if="!pick.length" class="fHint" style="margin:4px 8px">Aucun produit sans ordonnance ne correspond.</p></div></div>
    <div class="prSel"><div v-for="(it, i) in d.items" :key="it.productId"><span>{{ it.name }}<small>{{ m(it.base) }}{{ it.cost ? ' · achat ' + fmtNum(it.cost) : '' }}</small></span>
        <input v-if="d.kind === 'PRICE'" v-model.number="it.promoPrice" type="number" min="0" style="width:100px;text-align:right"><b v-else :style="{ color: it.cost && pctPrice(it) < it.cost ? 'var(--danger)' : '#c2410c' }">{{ m(pctPrice(it)) }}</b>
        <button class="rowBtn del" @click="d.items.splice(i, 1)"><AppIcon name="x" :size="13" /></button></div>
      <p v-if="!d.items.length" class="fHint" style="margin:4px 0">Ajoutez des produits, ou toute une catégorie.</p></div>
    <template #footer><button class="btn secondary" @click="d = null">Annuler</button><button class="btn primary" :disabled="busy" @click="save">{{ d.id ? 'Enregistrer' : 'Créer la promotion' }}</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { java } from '../api.js';
import { money as fmtMoney, num, fmtNum, todayStr } from '../utils/format.js';
import { stockLabel } from '../utils/packaging.js';
import { printA4 } from '../utils/print.js';
import { shopUrl } from '../utils/shop.js';

const FILTERS = [['all', 'Toutes'], ['LIVE', 'En cours'], ['NEXT', 'Programmées'], ['DONE', 'Terminées'], ['OFF', 'Suspendues']];
const STATE = { LIVE: 'En cours', NEXT: 'Programmée', DONE: 'Terminée', OFF: 'Suspendue' };
const STATE_CLS = { LIVE: 'ok', NEXT: 'info', DONE: '', OFF: 'warn' };
const session = useSession();
const pos = usePos();
const ui = useUi();
const router = useRouter();
const m = (v) => fmtMoney(v, session.settings);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const fd = (iso) => (iso ? String(iso).slice(0, 10).split('-').reverse().join('/') : '');
const promoRound = (v) => Math.max(5, Math.round(v / 5) * 5);
const canWrite = computed(() => session.canWrite('promos'));
const rows = ref(null);
const f = ref('all');
const d = ref(null);
const busy = ref(false);
/** Lien de la boutique en ligne ouverte (annonce WhatsApp). */
const shopLink = ref('');

const by = (s) => (rows.value || []).filter((x) => x.state === s);
const shown = computed(() => (rows.value || []).filter((x) => f.value === 'all' || x.state === f.value));
const liveCount = computed(() => new Set(by('LIVE').flatMap((x) => x.items.map((i) => i.productId))).size);
const totals = computed(() => (rows.value || []).reduce((t, x) => ({ quantity: t.quantity + num(x.stats.quantity), amount: t.amount + num(x.stats.amount), discount: t.discount + num(x.stats.discount) }), { quantity: 0, amount: 0, discount: 0 }));
const margin = (r) => (r.cost > 0 && r.price > 0 ? Math.round(((r.price - r.cost) / r.price) * 100) : null);

async function load() {
  const r = await ui.run('Chargement...', () => java.get('/promotions'));
  if (r) rows.value = r;
}
const replace = (o) => { const i = rows.value.findIndex((x) => x.id === o.id); if (i >= 0) rows.value.splice(i, 1, o); else rows.value.unshift(o); };

/* ---------------------------------------------------------------- saisie */
/** Prix normal : la caisse affiche le prix promo en cours, le prix de la fiche reste dans Promo.base. */
const base = (p) => (p.Promo ? num(p.Promo.base) : num(p.SellingPrice));
// même règle que le serveur : ordonnance obligatoire ou tableau A, B ou C (ST = sans liste)
const isRx = (p) => p.PrescriptionRequired === 'YES' || ['A', 'B', 'C'].includes(p.DrugSchedule || '');
const cats = computed(() => [...new Set(pos.products.filter((p) => !isRx(p)).map((p) => p.Category).filter(Boolean))].sort((a, b) => a.localeCompare(b, 'fr')));
const pick = computed(() => {
  if (!d.value) return [];
  const t = d.value.q.trim().toLowerCase();
  const has = new Set(d.value.items.map((x) => x.productId));
  return pos.products.filter((p) => !isRx(p) && base(p) > 0 && !has.has(p.ProductID) && (!d.value.cat || p.Category === d.value.cat)
    && (!t || [p.ProductName, p.DCI, p.Brand, p.ProductCode, p.Barcode].some((v) => v && String(v).toLowerCase().includes(t))));
});
const pctPrice = (it) => promoRound(it.base * (1 - (num(d.value.pct) || 0) / 100));
const itemOf = (p) => ({ productId: p.ProductID, name: p.ProductName, base: base(p), cost: num(p.PurchasePrice), promoPrice: promoRound(base(p) * 0.85) });
function add(p) { d.value.items.push(itemOf(p)); d.value.q = ''; }
function addAll() { pick.value.forEach((p) => d.value.items.push(itemOf(p))); d.value.q = ''; }

async function edit(x, copy = false) {
  await ui.run('Chargement...', () => pos.ensureCatalog());
  const t = new Date();
  const end = new Date(t.getFullYear(), t.getMonth() + 1, 0);
  const iso = (dt) => dt.getFullYear() + '-' + String(dt.getMonth() + 1).padStart(2, '0') + '-' + String(dt.getDate()).padStart(2, '0');
  d.value = x
    ? { id: copy ? null : x.id, number: x.number, name: copy ? x.name + ' (copie)' : x.name, kind: x.kind, pct: num(x.pct) || 15, startsOn: copy ? todayStr() : x.startsOn || '', endsOn: x.endsOn || '',
      active: copy ? true : x.active, shop: x.shop, q: '', cat: '',
      items: x.items.map((i) => ({ productId: i.productId, name: i.name, base: i.basePrice, cost: i.cost, promoPrice: i.promoPrice || i.price })) }
    : { id: null, number: '', name: '', kind: 'PCT', pct: 15, startsOn: iso(t), endsOn: iso(end), active: true, shop: true, q: '', cat: '', items: [] };
}
const dup = (x) => edit(x, true);
async function save() {
  const x = d.value;
  const name = String(x.name || '').trim();
  if (name.length < 2) { ui.toast('Donnez un nom à la promotion.', true); return; }
  if (!x.items.length) { ui.toast('Ajoutez au moins un produit.', true); return; }
  if (x.kind === 'PCT' && !(num(x.pct) >= 1 && num(x.pct) <= 90)) { ui.toast('Remise entre 1 et 90 %.', true); return; }
  if (x.startsOn && x.endsOn && x.endsOn < x.startsOn) { ui.toast('La date de fin est avant la date de début.', true); return; }
  if (x.kind === 'PRICE' && x.items.some((it) => !(num(it.promoPrice) > 0) || num(it.promoPrice) >= it.base)) { ui.toast('Chaque prix promo doit être inférieur au prix normal.', true); return; }
  const price = (it) => (x.kind === 'PRICE' ? num(it.promoPrice) : pctPrice(it));
  const loss = x.items.filter((it) => it.cost > 0 && price(it) < it.cost);
  if (loss.length && !(await ui.confirm('Vente à perte', loss.length + ' produit(s) seraient vendus sous leur prix d\'achat : <b>' + loss.map((r) => esc(r.name)).slice(0, 4).join(', ') + '</b>. Confirmer quand même ?', 'Confirmer', true))) return;
  const body = { name, kind: x.kind, pct: x.kind === 'PCT' ? num(x.pct) : null, startsOn: x.startsOn || null, endsOn: x.endsOn || null, active: x.active, shop: x.shop,
    items: x.items.map((it) => ({ productId: it.productId, promoPrice: x.kind === 'PRICE' ? Math.round(num(it.promoPrice)) : null })) };
  busy.value = true;
  try {
    const o = await ui.run('Enregistrement...', () => (x.id ? java.put('/promotions/' + x.id, body) : java.post('/promotions', body)));
    if (!o) return;
    replace(o);
    d.value = null;
    pos.invalidate();
    ui.toast('Promotion « ' + o.name + ' » enregistrée.');
  } finally { busy.value = false; }
}
async function toggle(x) {
  const o = await ui.run('Enregistrement...', () => java.post('/promotions/' + x.id + '/active', { active: !x.active }));
  if (o) { replace(o); pos.invalidate(); ui.toast('Promotion ' + o.name + (o.active ? ' reprise.' : ' suspendue.')); }
}
async function del(x) {
  if (!(await ui.confirm('Supprimer la promotion ' + esc(x.name), 'Les ventes déjà faites gardent leur prix. Les prix redeviennent normaux.', 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => java.del('/promotions/' + x.id).then(() => true));
  if (ok) { rows.value = rows.value.filter((y) => y.id !== x.id); pos.invalidate(); }
}

/* ---------------------------------------------------------------- étiquettes et annonce */
/** Étiquettes de rayon A4 : prix barré, prix promo, remise et date de fin. */
function labels(x) {
  const cell = (r) => '<div style="border:2px dashed #c2410c;border-radius:10px;padding:10px;text-align:center;position:relative;break-inside:avoid;height:150px;display:flex;flex-direction:column;justify-content:center">' +
    `<div style="position:absolute;top:6px;right:6px;background:#dc2626;color:#fff;font-weight:900;border-radius:8px;padding:2px 8px;font-size:14px">-${r.pct} %</div>` +
    `<div style="font-weight:800;font-size:14px;line-height:1.2;margin:0 40px 6px 0;text-align:left">${esc(r.name)}</div><div style="text-decoration:line-through;color:#777;font-size:14px">${m(r.basePrice)}</div>` +
    `<div style="font-size:30px;font-weight:900;color:#c2410c">${m(r.price)}</div><div style="font-size:11px;color:#555">${esc(x.name)}${x.endsOn ? ' · jusqu\'au ' + fd(x.endsOn) : ''}</div></div>`;
  printA4(session.settings, 'Étiquettes promo', '', `<h2 style="margin:0 0 10px">${esc(session.settings.BusinessName || '')} · ${esc(x.name)}</h2><div style="display:grid;grid-template-columns:repeat(3,1fr);gap:10px">${x.items.map(cell).join('')}</div>`, '', { noHead: true });
}
function announceText(x) {
  const until = x.endsOn ? ' jusqu\'au ' + fd(x.endsOn) : '';
  const list = x.items.slice(0, 6).map((r) => '• ' + r.name + ' : ' + m(r.price) + ' au lieu de ' + m(r.basePrice)).join('\n');
  const shop = shopLink.value;
  return '🏷️ Bonjour {prenom}, ' + (session.settings.BusinessName || 'la pharmacie') + ' vous propose « ' + x.name + ' »' + until + ' :\n' + list +
    (x.items.length > 6 ? '\n… et ' + (x.items.length - 6) + ' autre(s) produit(s)' : '') + '\nÀ bientôt à la pharmacie' + (shop ? ' ou sur notre boutique en ligne : ' + shop : '') + ' !';
}
/** Prépare l'affiche « Promotion » et le message WhatsApp aux clients (onglet Vœux et annonces de Relances et vœux). */
function announce(x) {
  const maxPct = Math.max(0, ...x.items.map((r) => r.pct));
  const until = x.endsOn ? ' jusqu\'au ' + fd(x.endsOn) : '';
  sessionStorage.setItem('igs.announce', JSON.stringify({
    text: announceText(x),
    poster: { kind: 'poster', occ: 'annonce', style: 'festif', title: x.name, sub: (x.kind === 'PCT' ? 'Jusqu\'à -' + maxPct + ' %' : 'Prix promo') + until, msg: x.items.slice(0, 3).map((r) => r.name.split(' (')[0]).join(' · '), badge: '-' + maxPct + '%' }
  }));
  router.push('/relances-voeux');
  ui.toast('Affiche et message prêts : choisissez les clients puis envoyez.');
}
async function copyAnnounce(x) {
  try { await navigator.clipboard.writeText(announceText(x).replace('{prenom}', '')); ui.toast('Annonce copiée.'); } catch (e) { ui.toast('Copie impossible dans ce navigateur.', true); }
}

onMounted(() => {
  load();
  java.get('/shop/settings').then((x) => { shopLink.value = x && x.open && x.slug ? shopUrl(x.slug) : ''; }).catch(() => {});
});
</script>
