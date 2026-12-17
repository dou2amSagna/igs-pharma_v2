<template>
  <div class="ph">
    <header class="phHead">
      <div><b>{{ st ? 'Contrôle de stock ' + st.number : 'Contrôle de stock' }}</b>
        <small v-if="st">{{ st.scope === 'SHELF' ? 'Au rayon' : 'Rayon + réserve' }} · {{ me && me.name }}<template v-if="st.referenceSession"> · après la {{ st.referenceSession }}</template></small></div>
      <span v-if="st" class="pend">{{ st.countedCount }}/{{ st.itemsCount }}</span>
    </header>

    <div v-if="ended" class="box">
      <h2>✓ Contrôle terminé</h2>
      <p>{{ ended }}</p>
    </div>

    <div v-else-if="error" class="box err">{{ error }}<button v-if="canRejoin" class="btn primary" style="margin-top:10px" @click="rejoin">Rejoindre à nouveau</button></div>

    <div v-else-if="!me" class="box">
      <h2>Compter avec ce téléphone</h2>
      <p>Tapez votre prénom et votre nom : il accompagne chaque comptage. Le même nom retrouve vos comptages si vous revenez.</p>
      <input v-model="joinName" type="text" placeholder="Prénom Nom" autocomplete="name" @keydown.enter="join">
      <button class="btn primary big" :disabled="busy" @click="join">Commencer à compter</button>
    </div>

    <template v-else-if="st">
      <!-- saisie d'un produit -->
      <div v-if="cur" class="box entryBox">
        <div class="rowB"><b>{{ cur.productName }}</b><button class="lnk" @click="cur = null">Fermer</button></div>
        <p v-if="cur.rack">Rayon {{ cur.rack }}</p>
        <p v-if="others(cur).length" class="warnTxt">Déjà compté par {{ others(cur).map((k) => k.counterName).join(', ') }}.</p>
        <label>Boîtes entières</label>
        <div class="qty"><button @click="step('b', -1)">−</button><input v-model="form.b" type="number" min="0" inputmode="numeric" @focus="$event.target.select()"><button @click="step('b', 1)">+</button></div>
        <template v-if="cur.unitsPerBox > 1">
          <label>{{ unitWord(cur) }} de la boîte entamée (sur {{ cur.unitsPerBox }})</label>
          <div class="qty"><button @click="step('u', -1)">−</button><input v-model="form.u" type="number" min="0" :max="cur.unitsPerBox - 1" inputmode="numeric" @focus="$event.target.select()"><button @click="step('u', 1)">+</button></div>
        </template>
        <p class="hint">Comptez à l'aveugle : le stock du logiciel n'est pas affiché. 0 si vous n'en trouvez aucune.</p>
        <!-- déjà compté par un autre compteur : choix explicite -->
        <div v-if="conflict" class="box warnBox">
          <b>Déjà compté</b>
          <p v-for="o in conflict.others" :key="o.name + o.at">{{ o.name }} : {{ qtyTxt(cur, o.boxes, o.units) }} à {{ time(o.at) }}</p>
          <p>Vous avez compté {{ qtyTxt(cur, num(form.b), num(form.u)) }}. Ce sont les mêmes boîtes ?</p>
          <button class="btn secondary big" @click="conflict = null; cur = null">Mêmes boîtes : ne rien ajouter</button>
          <button class="btn secondary big" @click="send('REPLACE')">Remplacer son comptage</button>
          <button class="btn primary big" @click="send('ADD')">Ajouter : boîtes rangées ailleurs</button>
        </div>
        <button v-else class="btn primary big" :disabled="busy" @click="send()">{{ mine(cur) ? 'Corriger mon comptage' : 'Envoyer' }}</button>
      </div>

      <template v-else>
        <div class="box slim">
          <input v-model="q" type="search" placeholder="Chercher un produit : nom ou code-barres" @input="search">
          <button v-for="h in hits" :key="h.productId" class="lotBtn" @click="pick(h)">{{ h.productName }}<small v-if="h.rack"> · {{ h.rack }}</small></button>
        </div>
        <div class="seg">
          <button :class="{ on: filter === 'todo' }" @click="filter = 'todo'">À compter ({{ st.itemsCount - st.countedCount }})</button>
          <button :class="{ on: filter === 'mine' }" @click="filter = 'mine'">Mes comptages ({{ mineCount }})</button>
          <button :class="{ on: filter === 'all' }" @click="filter = 'all'">Tous ({{ st.itemsCount }})</button>
        </div>
        <div v-if="!list.length" class="box slim"><p>{{ filter === 'todo' ? 'Tout est compté.' : 'Rien ici pour le moment.' }}</p></div>
        <template v-for="g in groups" :key="g.rack">
          <div class="rackT">{{ g.rack }}</div>
          <button v-for="it in g.items" :key="it.productId" class="itemRow" :class="{ done: it.counts.length, minec: mine(it) }" @click="pick(it)">
            <span class="iName">{{ it.productName }}</span>
            <small v-if="mine(it)">Vous : {{ qtyTxt(it, mine(it).boxes, mine(it).units) }}<template v-if="mine(it).elsewhere"> · rangées ailleurs</template></small>
            <small v-if="others(it).length">Compté par {{ others(it).map((k) => k.counterName).join(', ') }}</small>
            <small v-if="!it.counts.length" class="todoTxt">À compter</small>
          </button>
        </template>
        <button class="btn secondary big" style="margin-top:12px" @click="finish">{{ finished ? '✓ Terminé (reprendre en touchant un produit)' : 'J\'ai terminé' }}</button>
      </template>
    </template>
    <div v-if="toast" class="flash">{{ toast }}</div>
  </div>
</template>

<script setup>
// Téléphone compteur du contrôle de stock après caisse (sans compte) : QR code de la caisse, nom tapé, comptage à
// l'aveugle des produits de la liste commune ; un produit déjà compté par un autre demande un choix explicite.
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import { useRoute } from 'vue-router';
import { API_ORIGIN } from '../utils/format.js';

const route = useRoute();
const qrToken = String(route.query.t || '');
const KEY = 'igs-ctl-phone-' + qrToken.slice(0, 16);
const me = ref(null);
const st = ref(null);
const error = ref('');
const canRejoin = ref(false);
const ended = ref('');
const joinName = ref('');
const busy = ref(false);
const cur = ref(null);
const form = ref({ b: 0, u: 0 });
const conflict = ref(null);
const q = ref('');
const hits = ref([]);
const filter = ref('todo');
const finished = ref(false);
const toast = ref('');
let timer = null;

const num = (v) => (Number.isFinite(Number(v)) ? Math.max(0, Math.round(Number(v))) : 0);
const time = (v) => (v ? new Date(v).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) : '');
const plural = (w, k) => (k > 1 && !/[sxz]$/i.test(w) ? w + 's' : w);
const unitWord = (it) => { const w = String(it.unitName || 'unité').trim() || 'unité'; return plural(w.charAt(0).toUpperCase() + w.slice(1), 2); };
function qtyTxt(it, b, u) {
  if (b === null || b === undefined) return 'compté';
  const name = String(it.unitName || 'unité').trim() || 'unité';
  let t = b + ' ' + plural('boîte', b);
  if (u > 0) t += ' + ' + u + ' ' + plural(name, u);
  return t;
}
const say = (m) => { toast.value = m; setTimeout(() => { toast.value = ''; }, 2200); };
const mine = (it) => it.counts.find((k) => k.mine) || null;
const others = (it) => it.counts.filter((k) => !k.mine);
const mineCount = computed(() => (st.value ? st.value.items.filter((it) => mine(it)).length : 0));
const list = computed(() => {
  if (!st.value) return [];
  if (filter.value === 'todo') return st.value.items.filter((it) => !it.counts.length);
  if (filter.value === 'mine') return st.value.items.filter((it) => mine(it));
  return st.value.items;
});
const groups = computed(() => {
  const out = [];
  list.value.forEach((it) => {
    const r = it.rack || 'Sans rayon';
    let g = out.find((x) => x.rack === r);
    if (!g) { g = { rack: r, items: [] }; out.push(g); }
    g.items.push(it);
  });
  return out;
});

/** Serveur Java : /api/v1/public/stock-control-phone/… (jeton du compteur dans l'en-tête X-Counter-Token). */
async function call(method, path, body) {
  const res = await fetch(API_ORIGIN + '/api/v1/public/stock-control-phone' + path, {
    method, headers: { 'Content-Type': 'application/json', 'X-Counter-Token': me.value ? me.value.counterToken : '' }, body: body ? JSON.stringify(body) : undefined
  });
  const j = await res.json().catch(() => ({}));
  if (!res.ok) { const e = new Error(j.detail || j.title || 'Erreur ' + res.status); e.status = res.status; e.code = j.code || ''; e.body = j; throw e; }
  return j;
}
function endSession(message) {
  ended.value = message;
  clearInterval(timer);
  try { localStorage.removeItem(KEY); } catch (e) { /* stockage indisponible */ }
}
async function load() {
  try {
    st.value = await call('GET', '/state');
    error.value = '';
  } catch (e) {
    if (e.status === 401) {
      if (e.body && e.body.reason === 'CONTROL_CLOSED' && /validé|annulé/.test(e.message)) endSession(e.message);
      else { error.value = e.message; canRejoin.value = true; me.value = null; try { localStorage.removeItem(KEY); } catch (x) { /* */ } }
    }
  }
}
async function join() {
  const name = joinName.value.trim();
  if (name.length < 2) { say('Tapez votre prénom et votre nom.'); return; }
  busy.value = true;
  try {
    const r = await call('POST', '/join', { token: qrToken, name });
    me.value = { counterToken: r.counterToken, name: r.name };
    try { localStorage.setItem(KEY, JSON.stringify(me.value)); localStorage.setItem('igs-ctl-phone-name', r.name); } catch (e) { /* */ }
    if (r.alreadyCounted) say('Vos ' + r.alreadyCounted + ' comptage(s) sont retrouvés.');
    await load();
    start();
  } catch (e) { error.value = e.message; canRejoin.value = false; } finally { busy.value = false; }
}
function rejoin() { error.value = ''; canRejoin.value = false; me.value = null; }
function start() { clearInterval(timer); timer = setInterval(() => { if (!cur.value) load(); }, 5000); }
let searchTimer = null;
function search() {
  clearTimeout(searchTimer);
  const t = q.value.trim();
  if (t.length < 2) { hits.value = []; return; }
  searchTimer = setTimeout(async () => { try { hits.value = await call('GET', '/search?q=' + encodeURIComponent(t)); } catch (e) { hits.value = []; } }, 250);
}
function pick(it) {
  const m = it.counts ? mine(it) : null;
  cur.value = { productId: it.productId, productName: it.productName, rack: it.rack, unitsPerBox: it.unitsPerBox || 1, unitName: it.unitName, counts: it.counts || [] };
  form.value = { b: m ? m.boxes : 0, u: m && m.units ? m.units : 0 };
  conflict.value = null; q.value = ''; hits.value = [];
}
function step(k, d) {
  const max = k === 'u' ? cur.value.unitsPerBox - 1 : 9999;
  form.value[k] = Math.min(max, Math.max(0, num(form.value[k]) + d));
}
async function send(mode) {
  const b = num(form.value.b);
  const u = cur.value.unitsPerBox > 1 ? Math.min(num(form.value.u), cur.value.unitsPerBox - 1) : 0;
  busy.value = true;
  try {
    await call('POST', '/counts', { productId: cur.value.productId, boxes: b, units: u, mode: mode || null });
    say(mode === 'ADD' ? 'Ajouté (rangées ailleurs).' : mode === 'REPLACE' ? 'Comptage remplacé.' : 'Comptage envoyé.');
    cur.value = null; conflict.value = null; finished.value = false;
    await load();
  } catch (e) {
    if (e.code === 'ALREADY_COUNTED' && !mode) conflict.value = { others: (e.body && e.body.others) || [] };
    else if (e.status === 401) { cur.value = null; await load(); } else say(e.message);
  } finally { busy.value = false; }
}
async function finish() {
  try { await call('POST', '/finish', { done: !finished.value }); finished.value = !finished.value; say(finished.value ? 'La caisse voit que vous avez terminé. Merci !' : 'Comptage repris.'); } catch (e) { say(e.message); }
}
onMounted(async () => {
  try { me.value = JSON.parse(localStorage.getItem(KEY) || 'null'); joinName.value = localStorage.getItem('igs-ctl-phone-name') || ''; } catch (e) { me.value = null; }
  if (!qrToken && !me.value) { error.value = 'Lien incomplet : scannez le QR code affiché à la caisse.'; return; }
  if (me.value) { await load(); start(); }
});
onBeforeUnmount(() => { clearInterval(timer); clearTimeout(searchTimer); });
</script>

<style scoped>
.ph { max-width: 560px; margin: 0 auto; padding: 10px 12px 40px; font-family: Inter, sans-serif; color: var(--ink); background: var(--bg); min-height: 100vh; }
.phHead { display: flex; justify-content: space-between; align-items: center; gap: 8px; padding: 6px 2px 12px; }
.phHead small { display: block; color: var(--muted); font-size: 12px; }
.box { background: var(--card); border: 1px solid var(--line); border-radius: 14px; padding: 13px; margin-bottom: 10px; display: grid; gap: 8px; }
.box.slim { padding: 9px 12px; }
.box.err { border-color: var(--danger); color: var(--danger); }
.warnBox { border-color: var(--warnc); background: var(--warn-bg); }
.box h2 { margin: 0; font-size: 19px; }
.box p { margin: 0; color: var(--muted); font-size: 13.5px; }
.box label { font-size: 12px; font-weight: 700; color: var(--muted); }
.box input { font-size: 16px; padding: 11px; border-radius: 10px; }
.big { width: 100%; min-height: 48px; font-size: 15.5px; white-space: normal; }
.rowB { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.lnk { border: none; background: none; color: var(--brand); font-weight: 700; font-size: 14px; }
.qty { display: grid; grid-template-columns: 60px 1fr 60px; gap: 8px; }
.qty button { font-size: 26px; font-weight: 800; border-radius: 12px; border: 1px solid var(--line2); background: var(--softer); color: var(--ink); }
.qty input { text-align: center; font-size: 26px !important; font-weight: 800; }
.lotBtn { padding: 11px; border-radius: 10px; border: 1px solid var(--line2); background: var(--softer); color: var(--ink); font-weight: 700; text-align: left; }
.lotBtn small { color: var(--muted); font-weight: 400; }
.seg { display: flex; border: 1px solid var(--line2); border-radius: 10px; overflow: hidden; margin-bottom: 8px; }
.seg button { flex: 1; border: none; background: var(--card); padding: 9px 4px; font: inherit; font-size: 12.5px; font-weight: 700; color: var(--muted); }
.seg button.on { background: var(--brand); color: #fff; }
.rackT { font-size: 11px; font-weight: 800; letter-spacing: .06em; text-transform: uppercase; color: var(--muted); margin: 10px 2px 4px; }
.itemRow { display: grid; gap: 2px; width: 100%; text-align: left; padding: 11px 12px; margin-bottom: 6px; border-radius: 12px; border: 1px solid var(--line); background: var(--card); color: var(--ink); font-size: 14.5px; }
.itemRow.done { opacity: .8; }
.itemRow.minec { border-color: #8fd3a5; background: #f1fbf4; }
.itemRow small { color: var(--muted); font-size: 12px; }
.iName { font-weight: 700; }
.todoTxt { color: var(--warn-ink) !important; font-weight: 700; }
.warnTxt { color: var(--warn-ink) !important; font-weight: 700; }
.pend { background: var(--softer); border-radius: 99px; padding: 3px 9px; font-size: 12px; font-weight: 800; }
.hint { font-size: 12px !important; }
.flash { position: fixed; bottom: 18px; left: 50%; transform: translateX(-50%); background: #1B475D; color: #fff; font-weight: 700; padding: 9px 16px; border-radius: 99px; z-index: 50; max-width: 90vw; text-align: center; }
</style>
