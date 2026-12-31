<template>
  <div class="ph">
    <header class="phHead">
      <div><b>{{ st ? st.inventory.Title : 'Inventaire' }}</b><small v-if="st">{{ st.inventory.KindLabel }} · {{ st.counter.name }} · {{ st.inventory.pharmacy }} · {{ ended ? 'Terminé' : ST[st.inventory.Status] || st.inventory.Status }}</small></div>
      <span v-if="queue.length" class="pend">{{ queue.length }} à envoyer</span>
    </header>

    <!-- inventaire validé ou annulé sur l'ordinateur : téléphone déconnecté, sans proposer de revenir -->
    <div v-if="ended" class="box">
      <h2>✓ Inventaire terminé</h2>
      <p>{{ ended }}</p>
      <p v-if="queue.length" style="color:var(--danger)">{{ queue.length }} comptage(s) n'ont pas pu être envoyés avant la fin : signalez-les au responsable.</p>
    </div>

    <div v-else-if="error" class="box err">{{ error }}<button v-if="needJoin" class="btn primary" style="margin-top:10px" @click="rejoin">Rejoindre à nouveau</button></div>

    <!-- 1. Rejoindre -->
    <div v-else-if="!me" class="box">
      <h2>Rejoindre l'inventaire</h2>
      <p v-if="self">Session de comptage introuvable sur ce téléphone : revenez à la page Inventaires.</p>
      <p>Tapez votre prénom et votre nom : il accompagnera chaque comptage.</p>
      <input v-model="joinName" type="text" placeholder="Prénom Nom" autocomplete="name" @keydown.enter="join">
      <button class="btn primary big" @click="join">Commencer à compter</button>
    </div>

    <template v-else-if="st">
      <!-- comptage fermé / terminé -->
      <div v-if="closed" class="box">
        <h2>{{ st.inventory.Status === 'Counting' ? '✓ Comptage terminé' : 'Le comptage est fermé' }}</h2>
        <p>{{ st.mine.length }} comptage(s), tous reçus par l'ordinateur.</p>
        <p v-if="st.inventory.Status === 'Counting'">Ce téléphone reste relié : reprenez à tout moment pour compter d'autres boîtes ou corriger vos comptages, tant que l'inventaire n'est pas validé sur l'ordinateur.</p>
        <button v-if="st.inventory.Status === 'Counting'" class="btn secondary big" @click="resume">Reprendre le comptage</button>
      </div>

      <template v-else>
        <!-- ventes pendant le comptage -->
        <div v-for="a in st.asks" :key="a.ledgerId" class="box warnBox">
          <b>{{ fmt(a.qty) }} boîte(s) de {{ a.name }} vendue(s) au comptoir à {{ a.at.slice(11, 16) }}</b>
          <p>Était-elle déjà dans votre compte ?</p>
          <div class="row2"><button class="btn primary" @click="answer(a, true)">Oui, la retirer</button><button class="btn secondary" @click="answer(a, false)">Non, pas encore comptée</button></div>
        </div>

        <!-- compter un lot -->
        <div v-if="item" class="box">
          <div class="rowB"><b style="font-size:17px">{{ item.name }}</b><button class="btn ghost sm" @click="closeItem">Fermer</button></div>
          <p>Lot <b>{{ item.lotNo || '-' }}</b> · {{ item.expiryDate || 'sans date' }} · rayon {{ item.zone || '-' }}</p>
          <!-- garde-fou : lot déjà compté (par moi ou un autre) -->
          <div v-if="prevSame.length || sentHere" class="warnBox dupWarn">
            <b>⚠ Déjà compté</b>
            <p v-for="c in prevSame" :key="c.EntryID" style="margin:2px 0">{{ fmt(c.Qty) }} boîte(s){{ c.ExpiryDate ? ' · ' + monthTxt(c.ExpiryDate) : '' }} par <b>{{ c.Mine ? 'vous' : c.CounterName }}</b> à {{ (c.CountedAt || '').slice(11, 16) }}{{ c.Zone ? ' (' + c.Zone + ')' : '' }}</p>
            <p v-if="sentHere && !prevSame.length" style="margin:2px 0">Compté depuis ce téléphone (en cours d'envoi).</p>
            <p v-if="prevSame.some((c) => c.Locked)" class="hint" style="margin:4px 0 0"><b>Déjà validé.</b> Reprise de l'inventaire : comptez seulement les boîtes trouvées en plus, elles s'ajoutent au stock.</p>
            <p v-else class="hint" style="margin:4px 0 0">Mêmes boîtes ? Ne les ajoutez pas une seconde fois{{ prevMine.length ? ' : remplacez votre comptage' : '' }}. Ajoutez seulement des boîtes rangées ailleurs.</p>
          </div>
          <p v-else-if="prevOther.length" class="hint">Autres lots de cet article déjà comptés : {{ prevOther.map((c) => fmt(c.Qty) + ' (' + (c.LotNo || 'sans n°') + ')').join(', ') }}.</p>
          <label>Zone</label>
          <input v-model="zone" type="text" list="zl"><datalist id="zl"><option v-for="z in st.zones" :key="z" :value="z" /></datalist>
          <template v-if="st.inventory.Mode === 'check'">
            <button class="btn primary big" @click="send(1)">Présent dans le rayon</button>
            <button class="btn secondary big" @click="send(0)">Vérifié absent</button>
          </template>
          <template v-else>
            <label>Boîtes entières (fermées)</label>
            <div class="qty"><button @click="qty = Math.max(0, num(qty) - 1)">−</button><input v-model.number="qty" type="number" min="0" inputmode="numeric"><button @click="qty = num(qty) + 1">+</button></div>
            <!-- boîte ouverte : le reste se compte par plaquette, sachet, comprimé... -->
            <template v-for="(l, i) in (item.packs || [])" :key="l.name">
              <label>+ {{ l.name }}s de la boîte entamée</label>
              <div class="qty"><button @click="sub[i] = Math.max(0, num(sub[i]) - 1)">−</button><input v-model.number="sub[i]" type="number" min="0" inputmode="numeric"><button @click="sub[i] = num(sub[i]) + 1">+</button></div>
            </template>
            <p class="hint">0 veut dire « vérifié, absent ».<template v-if="(item.packs || []).length"> Total : {{ totalTxt }}</template></p>
            <!-- péremption : date du lot, sinon celle proposée pour l'inventaire ; le compteur l'ajuste en lisant la boîte -->
            <label>Péremption lue sur la boîte (jj / mm / aaaa)</label>
            <DateField v-model="exp" v-model:incomplete="expBad" big />
            <p v-if="exp === NOT_READ" class="hint">{{ notReadHint(item.expiryDate) }}</p>
            <template v-if="prevMine.length">
              <button class="btn primary big" @click="replaceMine(totalBoxes)">Remplacer mon comptage ({{ fmt(prevMine[prevMine.length - 1].Qty) }})</button>
              <button class="btn secondary big" @click="send(totalBoxes)">Ajouter : boîtes rangées ailleurs</button>
            </template>
            <template v-else-if="prevSame.length || sentHere">
              <button class="btn primary big" @click="send(totalBoxes)">Ajouter : boîtes rangées ailleurs</button>
              <button class="btn ghost" @click="closeItem">Mêmes boîtes : ne rien ajouter</button>
            </template>
            <button v-else class="btn primary big" @click="send(totalBoxes)">Valider</button>
            <button class="btn ghost" @click="toggleBoxMode">{{ boxMode ? 'Arrêter le comptage à la caméra' : 'Compter boîte par boîte avec la caméra' }}</button>
          </template>
        </div>

        <template v-else>
          <div v-if="st.counter.zones.length || st.counter.rangeFrom" class="box slim">Mes rayons : <b>{{ st.counter.zones.join(', ') || 'tous' }}</b> {{ st.counter.rangeFrom || st.counter.rangeTo ? '· produits de ' + (st.counter.rangeFrom || 'A') + ' à ' + (st.counter.rangeTo || 'Z') : '' }}</div>
          <div class="box slim">
            <button class="btn teal big" @click="startCam">📷 Scanner une boîte</button>
            <input v-model="search" type="search" placeholder="Chercher : nom, code-barres, lot">
          </div>
          <!-- article à plusieurs lots : rappel des lots pas encore comptés (sinon ils risquent de passer à zéro ou de rester faux) -->
          <div v-if="others" class="box warnBox">
            <b>{{ others.name }} : {{ others.lots.length > 1 ? others.lots.length + ' autres lots' : 'un autre lot' }} à compter</b>
            <p>Comptez aussi les boîtes de {{ others.lots.length > 1 ? 'ces lots' : 'ce lot' }}, ou indiquez qu'il n'y en a aucune.</p>
            <div v-for="x in others.lots" :key="x.itemId" class="row2 tight">
              <button class="btn primary" @click="openItem(x)">Compter {{ x.lotNo || 'sans n°' }} · {{ x.expiryDate || 'sans date' }}</button>
              <button class="btn secondary" @click="zeroLot(x)">Aucune boîte</button>
            </div>
            <button class="btn ghost" @click="others = null">Plus tard</button>
          </div>
          <div v-if="choices" class="box">
            <b>Quel lot est imprimé sur la boîte ?</b>
            <button v-for="c in choices" :key="c.itemId" class="lotBtn" @click="openItem(c)">{{ c.lotNo || 'sans n°' }} · {{ c.expiryDate || 'sans date' }}<span v-if="isDone(c)"> ✓ {{ byTxt(c) }}</span></button>
            <button class="btn ghost" @click="declare(choices[0].productId)">Aucun de ces lots ? Le déclarer</button>
          </div>
          <!-- liste complète, page par page : chaque compteur voit tout ce qui reste à compter ; les lots comptés par
               les autres téléphones sont cochés avec leur nom (relu toutes les 6 s) pour éviter les recomptages -->
          <div ref="listBox" class="box">
            <div class="rowB"><b>{{ search ? 'Résultats' : st.part.length ? 'Ma part' : 'Lots à compter' }}</b><span><b>{{ counts.done }}</b> / {{ counts.all }} comptés</span></div>
            <div class="bar" :title="pct + ' %'"><span :style="{ width: pct + '%' }"></span></div>
            <div class="seg">
              <button v-for="(l, k) in VIEWS" :key="k" type="button" :class="{ on: view === k }" @click="view = k">{{ l }}<small>{{ counts[k] }}</small></button>
            </div>
            <div v-if="pages > 1" class="pager">
              <button class="btn secondary" :disabled="pageNow <= 1" @click="go(pageNow - 1)">‹ Précédent</button>
              <span>Page <b>{{ pageNow }}</b> / {{ pages }}<small>lots {{ fromN }} à {{ toN }} sur {{ filtered.length }}</small></span>
              <button class="btn primary" :disabled="pageNow >= pages" @click="go(pageNow + 1)">Suivant ›</button>
            </div>
            <button v-for="x in list" :key="x.itemId" class="lotRow" :class="{ done: isDone(x) }" @click="openItem(x)"><span class="mark">{{ isDone(x) ? '✓' : '○' }}</span><span><b>{{ x.name }}</b><small>{{ x.lotNo || '-' }} · {{ x.expiryDate || '' }} · {{ x.zone }}</small><small v-if="isDone(x)" class="by">Compté par {{ byTxt(x) }}</small></span></button>
            <p v-if="!list.length" class="hint">{{ view === 'todo' && counts.all ? 'Tout est compté ici.' : view === 'done' ? 'Rien n\'est encore compté ici.' : 'Aucun lot. Cherchez par nom ou scannez une boîte.' }}</p>
            <div v-if="pages > 1" class="pager">
              <button class="btn secondary" :disabled="pageNow <= 1" @click="go(pageNow - 1, true)">‹ Précédent</button>
              <span>Page <b>{{ pageNow }}</b> / {{ pages }}</span>
              <button class="btn primary" :disabled="pageNow >= pages" @click="go(pageNow + 1, true)">Suivant ›</button>
            </div>
          </div>
          <div class="row2">
            <button class="btn secondary" @click="declare()">Lot absent de la liste ? Le déclarer</button>
            <button class="btn secondary" @click="unknownOpen = { name: '', barcode: lastCode, lotNo: '', expiryDate: '', qty: 1, zone }">Produit inconnu ? Le signaler</button>
          </div>
          <!-- mes comptages -->
          <div class="box">
            <b>Mes comptages</b>
            <div v-for="q in queue" :key="q.clientKey" class="entry"><span>{{ itemName(q.itemId) }} · {{ q.qty }} · {{ q.zone }}<template v-if="q.expiryDate"> · pér. {{ monthTxt(q.expiryDate) }}</template></span><span class="pend">À envoyer</span></div>
            <div v-for="e in st.mine" :key="e.EntryID" class="entry"><span>{{ e.ProductName }} ({{ e.LotNo || '-' }}) · <b>{{ fmt(e.Qty) }}</b> · {{ e.Zone }} · {{ e.CountedAt.slice(11, 16) }}<template v-if="e.ExpiryDate"> · pér. {{ monthTxt(e.ExpiryDate) }}</template></span>
              <span v-if="e.Locked" class="row3"><small>validé</small></span>
              <span v-else class="row3"><button @click="fix(e, 'correct')">Corriger</button><button @click="fix(e, 'recount')">Recompter</button><button @click="other(e)">Autre zone</button></span></div>
            <button v-if="queue.length" class="btn ghost" @click="flush">Envoyer maintenant</button>
          </div>
          <button class="btn primary big" @click="finish">J'ai terminé mon comptage</button>
        </template>
      </template>
    </template>

    <!-- caméra -->
    <div v-show="cam" class="camWrap"><div id="invReader"></div><button class="btn secondary big" @click="stopCam">Fermer la caméra</button><div v-if="flash" class="flash">{{ flash }}</div></div>

    <!-- déclarer un lot / produit inconnu -->
    <div v-if="declOpen" class="sheet"><div class="box">
      <b>Déclarer un lot</b>
      <label>Médicament</label><input v-model="declOpen.name" list="pl" type="text"><datalist id="pl"><option v-for="p in st.products" :key="p.ProductID" :value="p.ProductName" /></datalist>
      <label>N° de lot (facultatif)</label><input v-model="declOpen.lotNo" type="text">
      <label>Péremption (jj / mm / aaaa)</label><DateField v-model="declOpen.expiryDate" v-model:incomplete="declOpen.bad" big />
      <div class="row2"><button class="btn secondary" @click="declOpen = null">Annuler</button><button class="btn primary" @click="saveDecl">Ajouter et compter</button></div>
    </div></div>
    <!-- corriger / recompter un de mes comptages : quantité et péremption -->
    <div v-if="fixOpen" class="sheet"><div class="box">
      <b>{{ fixOpen.mode === 'recount' ? 'Recompter' : 'Corriger' }} : {{ fixOpen.e.ProductName }}</b>
      <p>{{ fixOpen.mode === 'recount' ? 'Nouveau comptage, à l\'heure de maintenant.' : 'Erreur de saisie : l\'heure du comptage est gardée.' }}</p>
      <label>Boîtes</label>
      <div class="qty"><button @click="fixOpen.qty = Math.max(0, num(fixOpen.qty) - 1)">−</button><input v-model.number="fixOpen.qty" type="number" min="0" step="any" inputmode="decimal"><button @click="fixOpen.qty = num(fixOpen.qty) + 1">+</button></div>
      <label>Péremption lue sur la boîte (jj / mm / aaaa)</label><DateField v-model="fixOpen.exp" v-model:incomplete="fixOpen.bad" big />
      <p v-if="fixOpen.exp === NOT_READ" class="hint">01/01/2000 : péremption du comptage inchangée.</p>
      <div class="row2"><button class="btn secondary" @click="fixOpen = null">Annuler</button><button class="btn primary" @click="saveFix">Enregistrer</button></div>
    </div></div>
    <div v-if="unknownOpen" class="sheet"><div class="box">
      <b>Produit inconnu du logiciel</b>
      <label>Nom lu sur la boîte</label><input v-model="unknownOpen.name" type="text">
      <label>Code-barres</label><input v-model="unknownOpen.barcode" type="text">
      <label>Lot</label><input v-model="unknownOpen.lotNo" type="text">
      <label>Péremption (jj / mm / aaaa)</label><DateField v-model="unknownOpen.expiryDate" v-model:incomplete="unknownOpen.bad" big />
      <label>Boîtes</label><input v-model.number="unknownOpen.qty" type="number" min="0">
      <label>Zone</label><input v-model="unknownOpen.zone" type="text">
      <div class="row2"><button class="btn secondary" @click="unknownOpen = null">Annuler</button><button class="btn primary" @click="saveUnknown">Signaler</button></div>
    </div></div>
    <div v-if="toast" class="toastPh">{{ toast }}</div>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, nextTick, onMounted, onBeforeUnmount } from 'vue';
import { useRoute } from 'vue-router';
import { API_ORIGIN } from '../utils/format.js';
import { describeStock } from '../utils/packaging.js';
import DateField from '../components/DateField.vue';

const ST = { Counting: 'En cours', ToValidate: 'Fermé', Validated: 'Validé', Cancelled: 'Annulé' };
const route = useRoute();
const t = String(route.query.t || '');
// « Compter avec ce téléphone » (membre connecté) : le jeton du compteur a été rangé par la page Inventaires
const self = String(route.query.self || '');
const KEY = self ? 'pharmapos-inv-self-' + self : 'pharmapos-inv-' + t.slice(0, 16);
const QKEY = KEY + '-q';
const load = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) || d; } catch (e) { return d; } };
const me = ref(load(KEY, null));
const queue = ref(load(QKEY, []));
const st = ref(null);
const error = ref('');
const needJoin = ref(false);
const joinName = ref('');
const search = ref('');
const item = ref(null);
const choices = ref(null);
/** Autres lots du dernier article compté, pas encore comptés : { name, lots } ou null. */
const others = ref(null);
/** Lots comptés depuis ce téléphone (cochés tout de suite, avant que l'état relu ne les marque comptés). */
const sentIds = reactive(new Set());
const zone = ref('');
/** Comptages déjà reçus pour l'article ouvert (alerte « déjà compté »). */
const prev = ref([]);
const sentHere = ref(false);
const prevSame = computed(() => (item.value ? prev.value.filter((c) => c.ItemID === item.value.itemId) : []));
// comptages de cette personne qu'elle peut remplacer (pas ceux déjà validés, pendant une reprise)
const prevMine = computed(() => prevSame.value.filter((c) => c.Mine && !c.Locked));
const prevOther = computed(() => (item.value ? prev.value.filter((c) => c.ItemID !== item.value.itemId) : []));
// quantité préremplie à 1 (la boîte qu'on a en main) et péremption préremplie (date du lot, sinon celle de l'inventaire)
const qty = ref(1);
// péremption en jj / mm / aaaa préremplie à 01/01/2000 = « non lue » : le lot garde sa date (ou prend celle proposée)
const NOT_READ = '2000-01-01';
const exp = ref(NOT_READ);
const expBad = ref(false);
let expLot = '';
const sub = ref([]);
const ended = ref('');
const fixOpen = ref(null);
/** Boîtes fermées + plaquettes / comprimés de la boîte ouverte → boîtes (fraction). */
const totalBoxes = computed(() => {
  if (!item.value) return qty.value;
  let per = 1;
  let t = num(qty.value);
  (item.value.packs || []).forEach((l, i) => { per *= l.per; t += num(sub.value[i]) / per; });
  if (qty.value === '' && !sub.value.some((x) => num(x))) return '';
  return Math.round(t * 1000000) / 1000000;
});
const totalTxt = computed(() => (item.value && totalBoxes.value !== '' ? describeStock({ Packaging: item.value.packs }, totalBoxes.value) : ''));
const boxMode = ref(false);
const cam = ref(false);
const flash = ref('');
const toast = ref('');
const lastCode = ref('');
const declOpen = ref(null);
const unknownOpen = ref(null);
let timer = null;
let reader = null;
const num = (v) => (Number.isFinite(Number(v)) ? Number(v) : 0);
const fmt = (v) => String(Math.round(num(v) * 100) / 100).replace('.', ',');
const saveQ = () => { try { localStorage.setItem(QKEY, JSON.stringify(queue.value)); } catch (e) { /* stockage plein */ } };
const say = (m) => { toast.value = m; setTimeout(() => { toast.value = ''; }, 2200); };
/** 2027-05-31 -> « 05/2027 » (les boîtes portent le mois et l'année). */
const monthTxt = (v) => (v && v.length >= 7 ? v.slice(5, 7) + '/' + v.slice(0, 4) : '');
const dayTxt = (v) => (v && v.length >= 10 ? v.slice(8, 10) + '/' + v.slice(5, 7) + '/' + v.slice(0, 4) : '');
/** Ce que veut dire 01/01/2000 laissé tel quel, pour ce lot. */
function notReadHint(lotDate) {
  if (lotDate) return 'Date du logiciel : ' + dayTxt(lotDate) + '. Laissez 01/01/2000 si la boîte n\'est pas lue : le lot garde sa date.';
  const def = st.value && st.value.inventory.DefaultExpiry;
  return def ? 'Lot sans date : laissez 01/01/2000 pour lui donner la date proposée (' + monthTxt(def) + '), ou tapez celle de la boîte.'
    : 'Lot sans date : tapez la date lue sur la boîte.';
}
/**
 * Péremption saisie -> valeur envoyée : 01/01/2000 (non lue) = '' (le lot garde sa date) ou, lot sans date, la date
 * proposée pour l'inventaire ; sinon la date tapée (AAAA-MM-JJ). null si la date est incomplète ou n'existe pas.
 */
function expiryToSend(v, bad, lotDate) {
  if (bad) return null;
  if (!v || v === NOT_READ) return lotDate ? '' : (st.value.inventory.DefaultExpiry || '');
  return v;
}

/** Serveur Java : /api/v1/public/inventory-phone/… (jeton du compteur dans l'en-tête X-Counter-Token). */
async function call(method, path, body) {
  const url = API_ORIGIN + '/api/v1/public/inventory-phone' + path.replace(/^\/inv-phone/, '');
  const res = await fetch(url, { method, headers: { 'Content-Type': 'application/json', 'X-Counter-Token': me.value ? me.value.counterToken : '' }, body: body ? JSON.stringify(body) : undefined });
  const j = await res.json().catch(() => ({ ok: false, error: 'Réponse invalide du serveur.' }));
  if (!res.ok || !j.ok) { const e = new Error(j.detail || j.message || j.error || 'Erreur ' + res.status); e.status = res.status; e.reason = j.reason || ''; throw e; }
  return j;
}
/** Inventaire validé ou annulé sur l'ordinateur : ce téléphone est déconnecté pour de bon. */
function endSession(message) {
  ended.value = message;
  clearInterval(timer);
  stopCam();
  try { localStorage.removeItem(KEY); } catch (e) { /* stockage indisponible */ }
}
/** Liste des lots : chargée une fois (et après une déclaration), l'état léger est relu toutes les 6 s. */
const cat = ref(null);
async function loadCat() { cat.value = await call('GET', '/inv-phone/catalog'); }
function inPart(c, x) {
  if (c.zones.length && !c.zones.includes(x.zone)) return false;
  const f = (x.name || '').charAt(0).toUpperCase();
  if (c.rangeFrom && f < c.rangeFrom.charAt(0)) return false;
  if (c.rangeTo && f > c.rangeTo.charAt(0)) return false;
  return true;
}
async function readState() {
  if (!cat.value) await loadCat();
  const s = await call('GET', '/inv-phone/state');
  const done = new Set(s.counted || []);
  const items = cat.value.items.map((x) => ({ ...x, counted: done.has(x.itemId) }));
  const scoped = s.counter.zones.length || s.counter.rangeFrom || s.counter.rangeTo;
  return { ...s, items, countedBy: s.countedBy || {}, products: cat.value.products, zones: cat.value.zones, part: scoped ? items.filter((x) => inPart(s.counter, x)) : [] };
}
const closed = computed(() => st.value && (st.value.counter.finished || st.value.inventory.Status !== 'Counting'));
/* ---------- liste des lots : complète, page par page (avant : 40 premiers seulement, le reste par la recherche) ---------- */
const PER = 25;
const VIEWS = { all: 'Tous', todo: 'À compter', done: 'Comptés' };
// « Tous » par défaut : les pages restent stables pendant que l'équipe compte (les lots se cochent sur place)
const view = ref('all');
const page = ref(1);
const listBox = ref(null);
const isDone = (x) => !!x && (x.counted || sentIds.has(x.itemId));
/** « vous », « Awa Diop », « vous, Moussa Ba »… ; compté ici mais pas encore relu : « vous (en cours d'envoi) ». */
function byTxt(x) {
  // le serveur note « Prénom Nom (téléphone) » pour un comptage fait au téléphone : le nom seul suffit ici
  const bare = (n) => String(n).replace(/\s*\(téléphone\)$/, '').trim();
  const names = [...new Set(((st.value && st.value.countedBy[x.itemId]) || '').split(', ').map(bare).filter(Boolean))];
  const mine = bare((st.value && st.value.counter.name) || '').toLowerCase();
  const out = names.map((n) => (n.toLowerCase() === mine ? 'vous' : n));
  if (!out.length) return sentIds.has(x.itemId) ? 'vous (en cours d\'envoi)' : 'l\'équipe';
  return out.join(', ');
}
const base = computed(() => {
  if (!st.value) return [];
  const q = search.value.trim().toLowerCase();
  if (q) return st.value.items.filter((x) => q.split(/\s+/).every((w) => [x.name, x.lotNo, x.barcode, x.zone].join(' ').toLowerCase().includes(w)));
  return st.value.part.length ? st.value.part : st.value.items;
});
const counts = computed(() => { const done = base.value.filter(isDone).length; return { all: base.value.length, todo: base.value.length - done, done }; });
const pct = computed(() => (counts.value.all ? Math.round((counts.value.done / counts.value.all) * 100) : 0));
const filtered = computed(() => (view.value === 'todo' ? base.value.filter((x) => !isDone(x)) : view.value === 'done' ? base.value.filter(isDone) : base.value));
const pages = computed(() => Math.max(1, Math.ceil(filtered.value.length / PER)));
// « À compter » se vide au fil des comptages : la page reste dans les bornes
const pageNow = computed(() => Math.min(page.value, pages.value));
const fromN = computed(() => (filtered.value.length ? (pageNow.value - 1) * PER + 1 : 0));
const toN = computed(() => Math.min(pageNow.value * PER, filtered.value.length));
const list = computed(() => filtered.value.slice((pageNow.value - 1) * PER, pageNow.value * PER));
watch([search, view], () => { page.value = 1; });
/** Page suivante / précédente ; depuis les boutons du bas, retour en haut de la liste. */
function go(n, fromBottom) {
  page.value = Math.max(1, Math.min(n, pages.value));
  if (fromBottom) nextTick(() => { if (listBox.value) listBox.value.scrollIntoView({ behavior: 'smooth', block: 'start' }); });
}
const itemName = (id) => { const x = st.value && st.value.items.find((i) => i.itemId === id); return x ? x.name : '#' + id; };

async function refresh() {
  if (!me.value) return;
  try { st.value = await readState(); error.value = ''; flush(); }
  catch (e) {
    if (e.status === 401 && e.reason === 'INVENTORY_CLOSED') endSession(e.message);
    else if (e.status === 401) { error.value = e.message; needJoin.value = true; }
    else if (!navigator.onLine || e.message === 'Failed to fetch') { /* Wi-Fi coupé : tout reste sur le téléphone */ }
    else error.value = e.message;
  }
}
async function join() {
  try {
    const r = await call('POST', '/inv-phone/join', { token: t, name: joinName.value });
    me.value = r; localStorage.setItem(KEY, JSON.stringify(r)); refresh();
    // même nom qu'avant : ses comptages sont gardés, inutile de recompter
    if (r.alreadyCounted) say('Vous retrouvez vos ' + r.alreadyCounted + ' comptage(s) : ne recomptez pas ces lots.');
  }
  catch (e) { say(e.message); }
}
function rejoin() { if (self) { location.href = '/inventories'; return; } me.value = null; localStorage.removeItem(KEY); error.value = ''; needJoin.value = false; }

function openItem(x) {
  choices.value = null;
  others.value = null;
  item.value = x;
  const mine = st.value.counter.zones;
  zone.value = x.zone && (!mine.length || mine.includes(x.zone)) ? x.zone : (zone.value || x.zone || 'Rayon');
  qty.value = 1;
  expLot = x.expiryDate || '';
  exp.value = NOT_READ;
  sub.value = (x.packs || []).map(() => '');
  prev.value = [];
  sentHere.value = sentIds.has(x.itemId);
  call('GET', '/inv-phone/product-counts?productId=' + encodeURIComponent(x.productId))
    .then((r) => { if (item.value && item.value.itemId === x.itemId) prev.value = r.counts || []; })
    .catch(() => { /* hors ligne : la coche ✓ de la liste reste l'indice */ });
  call('POST', '/inv-phone/current', { label: x.name + (x.lotNo ? ' (lot ' + x.lotNo + ')' : '') }).catch(() => {});
}
function closeItem() { item.value = null; prev.value = []; boxMode.value = false; stopCam(); call('POST', '/inv-phone/current', { label: '' }).catch(() => {}); }
/** Boîte par boîte à la caméra : le compte repart de zéro, chaque boîte scannée ajoute 1. */
function toggleBoxMode() {
  boxMode.value = !boxMode.value;
  if (boxMode.value) { qty.value = 0; startCam(); }
}
/** Le comptage reste sur le téléphone tant que l'ordinateur ne l'a pas reçu (même si le Wi-Fi coupe). */
function send(n) {
  if (n === '' || n === null || num(n) < 0) { say('Saisissez le nombre de boîtes.'); return; }
  const expiryDate = expiryToSend(exp.value, expBad.value, expLot);
  if (expiryDate === null) { say('Péremption incomplète : jour, mois et année, ex. 31/05/2027.'); return; }
  const done = item.value;
  queue.value.push({ itemId: done.itemId, qty: num(n), zone: zone.value, expiryDate, clientKey: Date.now().toString(36) + Math.random().toString(36).slice(2, 7) });
  sentIds.add(done.itemId);
  saveQ();
  say('Comptage enregistré.');
  closeItem();
  remindOtherLots(done);
  flush();
}
/** Mêmes boîtes recomptées : le dernier comptage de cette personne est remplacé (pas de doublon). */
async function replaceMine(n) {
  if (n === '' || n === null || num(n) < 0) { say('Saisissez le nombre de boîtes.'); return; }
  const expiryDate = expiryToSend(exp.value, expBad.value, expLot);
  if (expiryDate === null) { say('Péremption incomplète : jour, mois et année, ex. 31/05/2027.'); return; }
  const last = prevMine.value[prevMine.value.length - 1];
  try {
    await call('PUT', '/inv-phone/entries/' + last.EntryID, { qty: num(n), mode: 'recount', expiryDate });
    say('Comptage remplacé.');
    const done = item.value;
    closeItem();
    remindOtherLots(done);
    refresh();
  } catch (e) { say(e.message); }
}
/** Article à plusieurs lots : propose de compter les lots restants (ou de les noter sans boîte). */
function remindOtherLots(done) {
  const rest = st.value.items.filter((x) => x.productId === done.productId && x.itemId !== done.itemId && !isDone(x));
  others.value = rest.length ? { name: done.name, lots: rest } : null;
}
/** « Aucune boîte » : le lot est compté à 0 (vérifié, absent). */
function zeroLot(x) {
  queue.value.push({ itemId: x.itemId, qty: 0, zone: zone.value || x.zone || 'Rayon', expiryDate: '', clientKey: Date.now().toString(36) + Math.random().toString(36).slice(2, 7) });
  sentIds.add(x.itemId);
  saveQ();
  say('Lot noté sans boîte.');
  const left = others.value ? others.value.lots.filter((l) => l.itemId !== x.itemId) : [];
  others.value = left.length ? { name: others.value.name, lots: left } : null;
  flush();
}
let flushing = false;
async function flush() {
  if (flushing || !queue.value.length) return;
  flushing = true;
  try {
    while (queue.value.length) {
      try {
        await call('POST', '/inv-phone/entries', queue.value[0]);
      } catch (e) {
        // comptage refusé (lot inconnu, date illisible...) : le renvoyer ne servirait à rien, il ne bloque pas les suivants
        if (e.status !== 400) throw e;
        say('Comptage refusé : ' + e.message);
      }
      queue.value.shift();
      saveQ();
    }
    st.value = await readState();
  } catch (e) {
    if (e.status === 401 && e.reason === 'INVENTORY_CLOSED') endSession(e.message);
    else if (e.status && e.status !== 409) say(e.message);
  } finally { flushing = false; }
}
function fix(e, mode) { fixOpen.value = { e, mode, qty: e.Qty, exp: e.ExpiryDate ? e.ExpiryDate.slice(0, 10) : NOT_READ, bad: false }; }
async function saveFix() {
  const f = fixOpen.value;
  if (f.qty === '' || num(f.qty) < 0) { say('Saisissez le nombre de boîtes.'); return; }
  if (f.bad) { say('Péremption incomplète : jour, mois et année, ex. 31/05/2027.'); return; }
  // 01/01/2000 : péremption inchangée (null) ; sinon la date tapée
  const expiryDate = !f.exp || f.exp === NOT_READ ? null : f.exp;
  try { await call('PUT', '/inv-phone/entries/' + f.e.EntryID, { qty: num(f.qty), mode: f.mode, expiryDate }); fixOpen.value = null; say('Comptage corrigé.'); refresh(); } catch (err) { say(err.message); }
}
function other(e) { const x = st.value.items.find((i) => i.itemId === e.ItemID); if (x) { openItem(x); zone.value = ''; } }
async function answer(a, inCount) { try { await call('POST', '/inv-phone/sale-answer', { ledgerId: a.ledgerId, inCount }); refresh(); } catch (e) { say(e.message); } }
function declare(productId) {
  const p = productId && st.value.products.find((x) => x.ProductID === productId);
  declOpen.value = { name: p ? p.ProductName : '', lotNo: '', expiryDate: NOT_READ, bad: false };
  choices.value = null;
}
async function saveDecl() {
  const p = st.value.products.find((x) => x.ProductName === declOpen.value.name);
  if (!p) { say('Choisissez le médicament dans la liste.'); return; }
  try {
    if (declOpen.value.bad) { say('Péremption incomplète : jour, mois et année, ex. 31/05/2027.'); return; }
    const de = declOpen.value.expiryDate === NOT_READ ? '' : declOpen.value.expiryDate;
    const r = await call('POST', '/inv-phone/lots', { productId: p.ProductID, lotNo: declOpen.value.lotNo, expiryDate: de });
    declOpen.value = null;
    await refresh();
    const x = st.value.items.find((i) => i.itemId === r.itemId) || r.item;
    if (x) openItem(x);
  } catch (e) { say(e.message); }
}
async function saveUnknown() {
  const u = unknownOpen.value;
  if (u.bad) { say('Péremption incomplète : jour, mois et année, ex. 31/05/2027.'); return; }
  const { bad, ...body } = u;
  if (body.expiryDate === NOT_READ) body.expiryDate = '';
  try { await call('POST', '/inv-phone/unknowns', body); unknownOpen.value = null; say('Signalé au responsable.'); } catch (e) { say(e.message); }
}
async function finish() {
  await flush();
  if (queue.value.length) { say('Des comptages restent à envoyer : vérifiez le Wi-Fi.'); return; }
  try { await call('POST', '/inv-phone/finish', { done: true }); refresh(); } catch (e) { say(e.message); }
}
async function resume() { try { await call('POST', '/inv-phone/finish', { done: false }); refresh(); } catch (e) { say(e.message); } }

/* ---------- caméra : codes-barres et code carré (Data Matrix GS1 : produit, lot, péremption) ---------- */
function parseGs1(text) {
  const s = String(text).replace(/^\]d2|^\]C1/, '');
  const m = s.match(/^01(\d{14})/);
  if (!m) return null;
  const out = { gtin: m[1] };
  let rest = s.slice(16);
  while (rest.length) {
    const ai = rest.slice(0, 2);
    if (ai === '17') { const d = rest.slice(2, 8); out.expiry = `20${d.slice(0, 2)}-${d.slice(2, 4)}-${d.slice(4, 6) === '00' ? '28' : d.slice(4, 6)}`; rest = rest.slice(8); }
    else if (ai === '10' || ai === '21') { const end = rest.indexOf('\x1d', 2); const v = end === -1 ? rest.slice(2) : rest.slice(2, end); if (ai === '10') out.lot = v; rest = end === -1 ? '' : rest.slice(end + 1); }
    else break;
  }
  return out;
}
function onCode(text) {
  const g = parseGs1(text);
  const code = g ? g.gtin.replace(/^0/, '') : String(text).trim();
  lastCode.value = code;
  const norm = (v) => String(v).replace(/^0+/, '');
  const p = st.value.products.find((x) => (x.Codes && x.Codes.length ? x.Codes : [x.Barcode]).some((b) => b && (b === code || norm(b) === norm(code))));
  if (boxMode.value && item.value) {
    if (!p || p.ProductID !== item.value.productId) { flash.value = '✗ Autre produit : refusé'; setTimeout(() => { flash.value = ''; }, 900); return; }
    qty.value = num(qty.value) + 1;
    flash.value = '+1 (' + qty.value + ')';
    setTimeout(() => { flash.value = ''; }, 700);
    return;
  }
  stopCam();
  if (!p) { unknownOpen.value = { name: '', barcode: code, lotNo: g ? g.lot || '' : '', expiryDate: g && g.expiry ? g.expiry : NOT_READ, bad: false, qty: 1, zone: zone.value }; return; }
  const lots = st.value.items.filter((x) => x.productId === p.ProductID);
  if (g && (g.lot || g.expiry)) {
    const hit = lots.find((x) => (!g.lot || x.lotNo === g.lot) && (!g.expiry || x.expiryDate === g.expiry));
    if (hit) { openItem(hit); return; }
    // lot absent de la liste : ajouté tout de suite, même pour un médicament rangé dans un autre rayon
    call('POST', '/inv-phone/lots', { productId: p.ProductID, lotNo: g.lot || '', expiryDate: g.expiry || '' }).then(async (r) => { await refresh(); const x = st.value.items.find((i) => i.itemId === r.itemId) || r.item; if (x) openItem(x); }).catch((e) => say(e.message));
    return;
  }
  if (lots.length === 1) openItem(lots[0]);
  else if (lots.length > 1) choices.value = lots;
  else declare(p.ProductID);
}
async function startCam() {
  cam.value = true;
  try {
    const lib = await import('html5-qrcode');
    const F = lib.Html5QrcodeSupportedFormats;
    reader = reader || new lib.Html5Qrcode('invReader', { verbose: false, formatsToSupport: [F.EAN_13, F.EAN_8, F.UPC_A, F.CODE_128, F.CODE_39, F.ITF, F.DATA_MATRIX, F.QR_CODE], experimentalFeatures: { useBarCodeDetectorIfSupported: true } });
    let last = ''; let at = 0;
    await reader.start({ facingMode: 'environment' }, { fps: 10, qrbox: (w, h) => ({ width: Math.floor(Math.min(w * 0.85, 320)), height: Math.floor(Math.min(h * 0.5, 200)) }) }, (text) => {
      if (text === last && Date.now() - at < 1500) return;
      last = text; at = Date.now();
      try { if (navigator.vibrate) navigator.vibrate(50); } catch (e) { /* pas de vibreur */ }
      onCode(text);
    }, () => {});
  } catch (e) { cam.value = false; say(location.protocol !== 'https:' ? 'La caméra demande une adresse https.' : 'Caméra indisponible : autorisez l\'appareil photo.'); }
}
async function stopCam() { cam.value = false; if (reader) { try { await reader.stop(); } catch (e) { /* déjà arrêtée */ } } }

// téléphone rallumé ou onglet revenu au premier plan : la liste est relue tout de suite (comptages des autres)
function onVisible() { if (document.visibilityState === 'visible') refresh(); }
onMounted(() => { if (!t && !self) error.value = 'Lien incomplet : scannez à nouveau le QR code.'; refresh(); timer = setInterval(refresh, 6000); window.addEventListener('online', flush); document.addEventListener('visibilitychange', onVisible); });
onBeforeUnmount(() => { clearInterval(timer); stopCam(); window.removeEventListener('online', flush); document.removeEventListener('visibilitychange', onVisible); });
</script>

<style scoped>
.ph { max-width: 560px; margin: 0 auto; padding: 10px 12px 40px; font-family: Inter, sans-serif; color: var(--ink); background: var(--bg); min-height: 100vh; }
.phHead { display: flex; justify-content: space-between; align-items: center; gap: 8px; padding: 6px 2px 12px; }
.phHead small { display: block; color: var(--muted); font-size: 12px; }
.box { background: var(--card); border: 1px solid var(--line); border-radius: 14px; padding: 13px; margin-bottom: 10px; display: grid; gap: 8px; }
.box.slim { padding: 9px 12px; }
.box.err { border-color: var(--danger); color: var(--danger); }
.row2.tight { margin-bottom: 0; }
.warnBox { border-color: var(--warnc); background: var(--warn-bg); }
.box h2 { margin: 0; font-size: 19px; }
.box p { margin: 0; color: var(--muted); font-size: 13.5px; }
.box label { font-size: 12px; font-weight: 700; color: var(--muted); }
.box input { font-size: 16px; padding: 11px; border-radius: 10px; }
.big { width: 100%; min-height: 50px; font-size: 16px; }
.row2 { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; margin-bottom: 10px; }
.row2 .btn { white-space: normal; min-height: 46px; }
.rowB { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.qty { display: grid; grid-template-columns: 60px 1fr 60px; gap: 8px; }
.qty button { font-size: 26px; font-weight: 800; border-radius: 12px; border: 1px solid var(--line2); background: var(--softer); color: var(--ink); }
.qty input { text-align: center; font-size: 26px !important; font-weight: 800; }
.lotRow { display: grid; grid-template-columns: 26px 1fr; gap: 8px; text-align: left; padding: 9px 6px; border: none; border-top: 1px solid var(--line); background: none; color: var(--ink); font-size: 14px; }
.lotRow small { display: block; color: var(--muted); }
.lotRow .mark { font-weight: 800; }
.lotRow.done { opacity: .62; }
.lotRow.done .mark { color: var(--price); }
.lotRow .by { color: var(--price); font-weight: 600; }
.bar { height: 7px; border-radius: 99px; background: var(--softer); overflow: hidden; }
.bar span { display: block; height: 100%; background: var(--price); transition: width .3s; }
.seg { display: grid; grid-template-columns: repeat(3, 1fr); border: 1px solid var(--line2); border-radius: 10px; overflow: hidden; }
.seg button { border: none; background: var(--card); padding: 9px 4px; font: inherit; font-size: 13px; font-weight: 700; color: var(--muted); }
.seg button small { display: block; font-size: 11.5px; font-weight: 600; }
.seg button.on { background: var(--brand); color: #fff; }
.pager { display: grid; grid-template-columns: 1fr auto 1fr; gap: 8px; align-items: center; }
.pager .btn { min-height: 44px; font-size: 14.5px; }
.pager > span { text-align: center; font-size: 13.5px; }
.pager small { display: block; color: var(--muted); font-size: 11.5px; }
.lotBtn { padding: 12px; border-radius: 10px; border: 1px solid var(--line2); background: var(--softer); color: var(--ink); font-weight: 700; text-align: left; }
.entry { display: grid; gap: 4px; padding: 7px 0; border-top: 1px solid var(--line); font-size: 13px; }
.row3 { display: flex; gap: 6px; }
.row3 button { flex: 1; padding: 6px; border-radius: 8px; border: 1px solid var(--line2); background: var(--softer); color: var(--ink); font-size: 12px; font-weight: 700; }
.pend { background: var(--warn-bg); color: var(--warn-ink); border-radius: 99px; padding: 3px 9px; font-size: 11.5px; font-weight: 800; }
.hint { font-size: 12px !important; }
.camWrap { position: fixed; inset: 0; background: #000; z-index: 50; display: flex; flex-direction: column; justify-content: center; gap: 12px; padding: 12px; }
.camWrap :deep(video) { width: 100% !important; border-radius: 12px; }
.flash { position: absolute; top: 20px; left: 50%; transform: translateX(-50%); background: #fff; color: #000; font-weight: 800; padding: 8px 16px; border-radius: 99px; }
.sheet { position: fixed; inset: 0; background: rgba(0, 0, 0, .45); z-index: 40; display: flex; align-items: flex-end; padding: 10px; }
.sheet .box { width: 100%; max-height: 90vh; overflow: auto; }
.toastPh { position: fixed; bottom: 18px; left: 50%; transform: translateX(-50%); background: var(--ink); color: var(--card); padding: 10px 16px; border-radius: 99px; font-size: 13.5px; z-index: 60; }
</style>
