<template>
  <div class="ph">
    <header class="phHead">
      <div><b>Ajuster le stock</b><small v-if="me">{{ me.pharmacy }} · {{ me.name }}</small></div>
      <span v-if="done.length" class="pend">{{ done.length }} ajusté(s)</span>
    </header>

    <div v-if="ended" class="box">
      <h2>Ajustement terminé</h2>
      <p>{{ ended }}</p>
    </div>

    <div v-else-if="error" class="box err">{{ error }}</div>

    <div v-else-if="!me" class="box">
      <h2>Ajuster le stock avec ce téléphone</h2>
      <p>Tapez votre prénom et votre nom : il accompagne chaque ajustement du stock.</p>
      <input v-model="joinName" type="text" placeholder="Prénom Nom" autocomplete="name" @keydown.enter="join">
      <button class="btn primary big" :disabled="busy" @click="join">Commencer</button>
    </div>

    <template v-else>
      <!-- produit choisi : compte du rayon, vérification de l'écart, validation -->
      <div v-if="cur" class="box entryBox">
        <div class="rowB"><b>{{ cur.productName }}</b><button class="lnk" @click="reset">Fermer</button></div>
        <p v-if="cur.rack">Rayon {{ cur.rack }}</p>
        <template v-if="!check">
          <label>Boîtes entières comptées</label>
          <div class="qty"><button @click="step('b', -1)">−</button><input v-model="form.b" type="number" min="0" inputmode="numeric" @focus="$event.target.select()"><button @click="step('b', 1)">+</button></div>
          <template v-if="cur.unitsPerBox > 1">
            <label>{{ unitWord(cur) }} de la boîte entamée (sur {{ cur.unitsPerBox }})</label>
            <div class="qty"><button @click="step('u', -1)">−</button><input v-model="form.u" type="number" min="0" :max="cur.unitsPerBox - 1" inputmode="numeric" @focus="$event.target.select()"><button @click="step('u', 1)">+</button></div>
          </template>
          <label>Motif</label>
          <select v-model="form.reason"><option v-for="r in me.reasons" :key="r" :value="r">{{ r }}</option></select>
          <p class="hint">Comptez d'abord : le stock du logiciel s'affiche à l'étape suivante. 0 si vous n'en trouvez aucune.</p>
          <button class="btn primary big" :disabled="busy" @click="verify">Vérifier l'écart</button>
        </template>
        <template v-else>
          <div class="cmp">
            <div><small>Stock du logiciel</small><b>{{ qtyTxt(cur, check.beforeUnits) }}</b></div>
            <div><small>Compté au rayon</small><b>{{ qtyTxt(cur, check.afterUnits) }}</b></div>
          </div>
          <p class="gap" :class="check.deltaUnits < 0 ? 'neg' : check.deltaUnits > 0 ? 'posv' : ''">{{ check.deltaUnits === 0 ? 'Aucun écart : le stock est juste.' : 'Écart : ' + (check.deltaUnits > 0 ? '+' : '−') + qtyTxt(cur, Math.abs(check.deltaUnits)) }}</p>
          <button v-if="check.deltaUnits !== 0" class="btn primary big" :disabled="busy" @click="apply">Valider : le stock devient {{ qtyTxt(cur, check.afterUnits) }}</button>
          <button class="btn secondary big" :disabled="busy" @click="check = null">Recompter</button>
        </template>
      </div>

      <template v-else>
        <div class="box slim">
          <input v-model="q" type="search" placeholder="Chercher un produit : nom ou code-barres" @input="search">
          <button v-for="h in hits" :key="h.productId" class="lotBtn" @click="pick(h)">{{ h.productName }}<small v-if="h.rack"> · {{ h.rack }}</small></button>
          <p v-if="q.trim().length >= 2 && searched && !hits.length" class="hint">Aucun produit trouvé.</p>
        </div>
        <div v-if="done.length" class="rackT">Ajustés avec ce téléphone</div>
        <div v-for="d in done" :key="d.at" class="itemRow minec">
          <span class="iName">{{ d.productName }}</span>
          <small>{{ d.before }} → {{ d.after }} · {{ time(d.at) }}</small>
        </div>
      </template>
    </template>
    <div v-if="toast" class="flash">{{ toast }}</div>
  </div>
</template>

<script setup>
// Téléphone d'ajustement du stock (sans compte) : QR code de Gestion des stocks › Ajuster le stock, nom tapé, produit
// cherché, compte du rayon, écart vérifié puis validé (le stock du logiciel devient ce compte).
import { ref, onMounted, onBeforeUnmount } from 'vue';
import { useRoute } from 'vue-router';
import { API_ORIGIN } from '../utils/format.js';

const route = useRoute();
const KEY = 'igs-adj-phone';
const saved = (() => { try { return JSON.parse(localStorage.getItem(KEY) || 'null'); } catch (e) { return null; } })();
const token = String(route.query.t || (saved && saved.token) || '');
const me = ref(saved && saved.token === token ? saved : null);
const error = ref('');
const ended = ref('');
const joinName = ref((() => { try { return localStorage.getItem('igs-ctl-phone-name') || ''; } catch (e) { return ''; } })());
const busy = ref(false);
const cur = ref(null);
const form = ref({ b: 0, u: 0, reason: '' });
const check = ref(null);
const q = ref('');
const hits = ref([]);
const searched = ref(false);
const done = ref([]);
const toast = ref('');

const num = (v) => (Number.isFinite(Number(v)) ? Math.max(0, Math.round(Number(v))) : 0);
const time = (v) => (v ? new Date(v).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }) : '');
const plural = (w, k) => (k > 1 && !/[sxz]$/i.test(w) ? w + 's' : w);
const unitWord = (it) => { const w = String(it.unitName || 'unité').trim() || 'unité'; return plural(w.charAt(0).toUpperCase() + w.slice(1), 2); };
/** Unités (boîtes sans vente au détail) en « 3 boîtes + 2 comprimés ». */
function qtyTxt(it, units) {
  if (units < 0) return '−' + qtyTxt(it, -units); // stock négatif (vendu hors stock)
  const k = it.unitsPerBox > 1 ? it.unitsPerBox : 1;
  const b = Math.floor(units / k);
  const u = units % k;
  const name = String(it.unitName || 'unité').trim() || 'unité';
  return b + ' ' + plural('boîte', b) + (u ? ' + ' + u + ' ' + plural(name, u) : '');
}
const say = (m) => { toast.value = m; setTimeout(() => { toast.value = ''; }, 2400); };

/** Serveur Java : /api/v1/public/stock-adjust-phone/… (jeton du QR code dans l'en-tête X-Adjust-Token). */
async function call(method, path, body) {
  const res = await fetch(API_ORIGIN + '/api/v1/public/stock-adjust-phone' + path, {
    method, headers: { 'Content-Type': 'application/json', 'X-Adjust-Token': token }, body: body ? JSON.stringify(body) : undefined
  });
  const j = await res.json().catch(() => ({}));
  if (!res.ok) {
    const e = new Error(j.detail || j.title || 'Erreur ' + res.status);
    e.status = res.status;
    if (res.status === 401) { ended.value = e.message; try { localStorage.removeItem(KEY); } catch (x) { /* stockage indisponible */ } }
    throw e;
  }
  return j;
}
async function join() {
  const name = joinName.value.trim();
  if (name.length < 2) { say('Tapez votre prénom et votre nom.'); return; }
  busy.value = true;
  try {
    const r = await call('POST', '/join', { token, name });
    me.value = { token, name: r.name, pharmacy: r.pharmacy, reasons: r.reasons || [] };
    try { localStorage.setItem(KEY, JSON.stringify(me.value)); localStorage.setItem('igs-ctl-phone-name', r.name); } catch (e) { /* stockage indisponible */ }
  } catch (e) { if (e.status !== 401) error.value = e.message; } finally { busy.value = false; }
}
let searchTimer = null;
function search() {
  clearTimeout(searchTimer);
  searched.value = false;
  const t = q.value.trim();
  if (t.length < 2) { hits.value = []; return; }
  searchTimer = setTimeout(async () => {
    try { hits.value = await call('GET', '/search?q=' + encodeURIComponent(t)); } catch (e) { hits.value = []; }
    searched.value = true;
  }, 250);
}
function pick(h) {
  cur.value = { ...h, unitsPerBox: h.unitsPerBox || 1 };
  form.value = { b: 0, u: 0, reason: (me.value.reasons || [])[0] || '' };
  check.value = null; q.value = ''; hits.value = [];
}
function reset() { cur.value = null; check.value = null; }
function step(k, d) {
  const max = k === 'u' ? cur.value.unitsPerBox - 1 : 99999;
  form.value[k] = Math.min(max, Math.max(0, num(form.value[k]) + d));
}
const body = (dryRun) => ({
  productId: cur.value.productId, boxes: num(form.value.b), units: cur.value.unitsPerBox > 1 ? Math.min(num(form.value.u), cur.value.unitsPerBox - 1) : 0,
  reason: form.value.reason, name: me.value.name, dryRun
});
async function verify() {
  busy.value = true;
  try { check.value = await call('POST', '/adjust', body(true)); } catch (e) { if (e.status !== 401) say(e.message); } finally { busy.value = false; }
}
async function apply() {
  busy.value = true;
  try {
    const r = await call('POST', '/adjust', body(false));
    done.value.unshift({ productName: r.productName, before: qtyTxt(cur.value, r.beforeUnits), after: qtyTxt(cur.value, r.afterUnits), at: new Date().toISOString() });
    say('Stock mis à jour.');
    reset();
  } catch (e) { if (e.status !== 401) say(e.message); } finally { busy.value = false; }
}
onMounted(() => { if (!token) error.value = 'Lien incomplet : scannez le QR code affiché dans Gestion des stocks › Ajuster le stock.'; });
onBeforeUnmount(() => clearTimeout(searchTimer));
</script>

<style scoped>
.ph { max-width: 560px; margin: 0 auto; padding: 10px 12px 40px; font-family: Inter, sans-serif; color: var(--ink); background: var(--bg); min-height: 100vh; }
.phHead { display: flex; justify-content: space-between; align-items: center; gap: 8px; padding: 6px 2px 12px; }
.phHead small { display: block; color: var(--muted); font-size: 12px; }
.box { background: var(--card); border: 1px solid var(--line); border-radius: 14px; padding: 13px; margin-bottom: 10px; display: grid; gap: 8px; }
.box.slim { padding: 9px 12px; }
.box.err { border-color: var(--danger); color: var(--danger); }
.box h2 { margin: 0; font-size: 19px; }
.box p { margin: 0; color: var(--muted); font-size: 13.5px; }
.box label { font-size: 12px; font-weight: 700; color: var(--muted); }
.box input, .box select { font-size: 16px; padding: 11px; border-radius: 10px; }
.big { width: 100%; min-height: 48px; font-size: 15.5px; white-space: normal; }
.rowB { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.lnk { border: none; background: none; color: var(--brand); font-weight: 700; font-size: 14px; }
.qty { display: grid; grid-template-columns: 60px 1fr 60px; gap: 8px; }
.qty button { font-size: 26px; font-weight: 800; border-radius: 12px; border: 1px solid var(--line2); background: var(--softer); color: var(--ink); }
.qty input { text-align: center; font-size: 26px !important; font-weight: 800; }
.lotBtn { padding: 11px; border-radius: 10px; border: 1px solid var(--line2); background: var(--softer); color: var(--ink); font-weight: 700; text-align: left; }
.lotBtn small { color: var(--muted); font-weight: 400; }
.cmp { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.cmp div { display: grid; gap: 2px; padding: 10px; border-radius: 12px; background: var(--softer); text-align: center; }
.cmp small { color: var(--muted); font-size: 12px; }
.cmp b { font-size: 17px; }
.gap { font-weight: 800; font-size: 15px !important; text-align: center; color: var(--ink) !important; }
.gap.neg { color: var(--danger) !important; }
.gap.posv { color: #15803d !important; }
.rackT { font-size: 11px; font-weight: 800; letter-spacing: .06em; text-transform: uppercase; color: var(--muted); margin: 10px 2px 4px; }
.itemRow { display: grid; gap: 2px; width: 100%; text-align: left; padding: 11px 12px; margin-bottom: 6px; border-radius: 12px; border: 1px solid var(--line); background: var(--card); color: var(--ink); font-size: 14.5px; }
.itemRow.minec { border-color: #8fd3a5; background: #f1fbf4; }
.itemRow small { color: var(--muted); font-size: 12px; }
.iName { font-weight: 700; }
.pend { background: var(--softer); border-radius: 99px; padding: 3px 9px; font-size: 12px; font-weight: 800; }
.hint { font-size: 12px !important; }
.flash { position: fixed; bottom: 18px; left: 50%; transform: translateX(-50%); background: #1B475D; color: #fff; font-weight: 700; padding: 9px 16px; border-radius: 99px; z-index: 50; max-width: 90vw; text-align: center; }
</style>
