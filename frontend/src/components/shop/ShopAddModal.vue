<template>
  <AppModal :title="'Ajouter à « ' + shop.name + ' »'" icon="store" size="lg" @close="$emit('close')">
    <div class="tabs"><button :class="{ on: tab === 'one' }" @click="tab = 'one'">Produit par produit</button><button :class="{ on: tab === 'line' }" @click="tab = 'line'">Ligne de produits</button></div>

    <p v-if="tab === 'line'" class="fHint" style="margin:10px 0">Une ligne, c'est une catégorie, un rayon ou une marque (Avène, Mustela…). Tous ses produits sont ajoutés d'un coup.</p>
    <div class="fGrid">
      <div class="field"><label>{{ tab === 'one' ? 'Produit' : 'Marque ou mot du nom' }}</label><input ref="qEl" v-model="q" type="text" :placeholder="tab === 'one' ? 'Nom, DCI, code ou laboratoire' : 'ex. AVENE'" @input="later"></div>
      <div class="field"><label>Catégorie</label><select v-model="cat" @change="refresh"><option value="">Toutes</option><option v-for="c in cats" :key="c.id" :value="c.id">{{ c.name }} ({{ c.count }})</option></select></div>
      <div v-if="shelves.length" class="field"><label>Rayon</label><select v-model="shelf" @change="refresh"><option value="">Tous</option><option v-for="s in shelves" :key="s.id" :value="s.id">{{ s.name }} ({{ s.count }})</option></select></div>
    </div>
    <label class="chk" style="margin:8px 0"><input v-model="inStock" type="checkbox" @change="refresh">En stock seulement</label>

    <template v-if="tab === 'one'">
      <div class="shAdd"><div v-for="p in items" :key="p.id" class="shAddRow">
        <ShopPhoto :product="p" :shop-id="shop.id" @done="Object.assign(p, $event)" />
        <div style="min-width:0;flex:1"><b>{{ p.name }}</b><small>{{ [p.category, fmtNum(p.stock) + ' en stock'].filter(Boolean).join(' · ') }}</small><small v-if="p.medicine" class="shCheck">Sans tableau, classé médicament : à vérifier</small><small v-if="!p.price" class="shCheck">Sans prix de vente : les clients ne le verront pas</small></div>
        <b class="shPrice">{{ m(p.price) }}</b>
        <span v-if="p.published" class="dpOpen on">Ajouté</span><button v-else class="btn primary sm" :disabled="busyId === p.id" :aria-label="'Ajouter ' + p.name" @click="add(p)"><AppIcon name="plus" :size="13" />Ajouter</button>
      </div>
        <p v-if="!items.length" class="fHint" style="text-align:center;padding:20px">{{ busy ? 'Recherche…' : 'Aucun produit à ajouter avec ces critères. Un produit absent se crée dans Catalogue › Produits.' }}</p></div>
      <p v-if="total > items.length" class="fHint">{{ items.length }} affichés sur {{ total }} : précisez la recherche.</p>
    </template>

    <template v-else>
      <div v-if="!lineOk" class="shBox fHint">Indiquez une marque, une catégorie ou un rayon.</div>
      <div v-else-if="!count" class="shBox fHint">{{ busy ? 'Calcul…' : '' }}</div>
      <div v-else class="shBox"><b style="font-size:17px">{{ count.matched }} produit{{ count.matched > 1 ? 's' : '' }} à ajouter</b>
        <small v-if="count.rx">{{ count.rx }} écarté(s) : sur ordonnance ou d'une liste, vente en ligne interdite.</small>
        <small v-if="count.noPrice">{{ count.noPrice }} écarté(s) : sans prix de vente.</small>
        <label v-if="count.medicines" class="chk" style="margin-top:8px;align-items:flex-start"><input v-model="meds" type="checkbox" style="margin-top:3px" @change="refresh"><span>Ajouter aussi {{ count.medicines }} produit(s) sans tableau classés « médicament » ou non classés.<br><small class="shCheck">Certaines fiches sont mal classées dans le catalogue (tramadol noté sans tableau, par exemple) : relisez la liste après l'ajout.</small></span></label></div>
    </template>

    <p class="fHint">Les médicaments sur ordonnance ou d'une liste ne sont jamais proposés ici.</p>
    <template #footer><button class="btn secondary" @click="$emit('close')">{{ done ? 'Terminé' : 'Fermer' }}</button><button v-if="tab === 'line'" class="btn primary" :disabled="!lineOk || busy || !count || !count.matched" @click="addLine"><AppIcon name="plus" :size="15" />Ajouter {{ count && count.matched ? 'ces ' + count.matched + ' produits' : 'la ligne' }}</button></template>
  </AppModal>
</template>

<script setup>
/** Ajout à une boutique : produit par produit (avec sa photo) ou toute une ligne (catégorie, rayon, marque), comptée avant l'ajout. */
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import ShopPhoto from './ShopPhoto.vue';
import { useUi } from '../../stores/ui.js';
import { java } from '../../api.js';
import { fmtNum } from '../../utils/format.js';
import { shopMoney } from '../../utils/shop.js';

const props = defineProps({ shop: { type: Object, required: true }, mode: { type: String, default: 'one' } });
const emit = defineEmits(['close', 'added']);
const ui = useUi();
const m = shopMoney;
const tab = ref(props.mode), q = ref(''), cat = ref(''), shelf = ref(''), inStock = ref(false), meds = ref(false);
const items = ref([]), total = ref(0), cats = ref([]), shelves = ref([]), count = ref(null), busy = ref(false), busyId = ref(''), done = ref(0), qEl = ref(null);
const lineOk = computed(() => q.value.trim().length >= 2 || !!cat.value || !!shelf.value);
const crit = () => ({ q: q.value.trim() || undefined, categoryId: cat.value || undefined, shelfId: shelf.value || undefined, inStock: inStock.value });
const at = '?shopId=' + props.shop.id;

let run = 0, timer = null;
async function refresh() {
  clearTimeout(timer);
  const n = ++run;
  busy.value = true;
  try {
    if (tab.value === 'one') {
      const r = await java.get('/shop/products', { ...crit(), shopId: props.shop.id, filter: 'add', size: 40 });
      if (n !== run) return;
      items.value = r.items; total.value = r.total; cats.value = r.categories; shelves.value = r.shelves;
    } else {
      count.value = null;
      const r = lineOk.value ? await java.post('/shop/products/line' + at, { ...crit(), medicines: meds.value, dryRun: true }) : null;
      if (n !== run) return;
      count.value = r;
    }
  } catch (e) { if (n === run) ui.error(e); }
  if (n === run) busy.value = false;
}
function later() { count.value = null; clearTimeout(timer); timer = setTimeout(refresh, 300); }
onBeforeUnmount(() => clearTimeout(timer));
watch(tab, refresh);
onMounted(async () => {
  if (qEl.value) qEl.value.focus();
  if (tab.value === 'line') { const r = await java.get('/shop/products', { shopId: props.shop.id, filter: 'pub', size: 1 }).catch(() => null); if (r) { cats.value = r.categories; shelves.value = r.shelves; } }
  refresh();
});

async function add(p) {
  busyId.value = p.id;
  try { Object.assign(p, await java.put('/shop/products/' + p.id + at, { published: true })); done.value++; emit('added'); } catch (e) { ui.error(e); }
  busyId.value = '';
}
async function addLine() {
  const r = await ui.run('Ajout des produits…', () => java.post('/shop/products/line' + at, { ...crit(), medicines: meds.value, dryRun: false }));
  if (!r) return;
  ui.toast(r.added + ' produit(s) ajouté(s) à la boutique.');
  emit('added'); emit('close');
}
</script>

<style scoped>
.shAdd { max-height: 46vh; overflow: auto; border: 1px solid var(--line); border-radius: 12px; }
.shAddRow { display: flex; gap: 10px; align-items: center; padding: 8px 12px; border-bottom: 1px solid var(--line); }
.shAddRow:last-child { border-bottom: 0; }
.shAddRow small, .shBox small { display: block; color: var(--muted); font-size: 12px; }
.shPrice { white-space: nowrap; font-size: 13px; }
small.shCheck { color: var(--warn-ink, #8a5a00); }
.shBox { border: 1px solid var(--line); border-radius: 12px; padding: 14px; margin: 8px 0; }
</style>
