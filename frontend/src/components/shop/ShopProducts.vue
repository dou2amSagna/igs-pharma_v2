<template>
  <div class="card"><div class="cardHead"><h3>Produits de « {{ shop.name }} »</h3>
    <div style="display:flex;gap:6px;flex-wrap:wrap"><button class="btn primary" @click="adding = 'one'"><AppIcon name="plus" :size="15" />Ajouter un produit</button><button class="btn secondary" @click="adding = 'line'"><AppIcon name="list" :size="15" />Ajouter une ligne de produits</button></div></div>
    <div class="cardBody" style="padding-bottom:0"><div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center"><input v-model="q" type="text" placeholder="Rechercher dans la boutique" aria-label="Rechercher dans la boutique" style="width:240px" @input="search">
      <label class="chk"><input v-model="noPhoto" type="checkbox">Sans photo seulement</label></div>
      <p class="fHint">Le client voit « Disponible », « Bientôt épuisé » ou « Épuisé », jamais le stock exact. La photo est celle de la fiche article : ajoutée ici, elle apparaît aussi à la caisse et dans vos autres boutiques.</p></div>
    <div class="tableWrap"><table class="dt"><thead><tr><th>Photo</th><th>Produit</th><th>Catégorie</th><th class="num">Stock</th><th class="num">Prix</th><th class="num">Prix promo</th><th>Description courte</th><th></th></tr></thead><tbody>
      <tr v-for="p in shown" :key="p.id">
        <td><ShopPhoto :product="p" :shop-id="shop.id" @done="Object.assign(p, $event)" /></td>
        <td><b>{{ p.name }}</b><small v-if="p.rx" class="shWarn">sur ordonnance : non affiché aux clients</small><small v-else-if="!p.price" class="shWarn">sans prix de vente : non affiché aux clients</small></td><td>{{ p.category }}</td><td class="num">{{ fmtNum(p.stock) }}</td><td class="num">{{ m(p.price) }}</td>
        <td class="num"><input type="number" min="0" :value="p.promoPrice || ''" placeholder="—" :aria-label="'Prix promo de ' + p.name" style="width:90px;text-align:right" @change="promo(p, $event.target)"></td>
        <td><input type="text" :value="p.description || ''" maxlength="120" placeholder="ex. Boîte de 30 comprimés" :aria-label="'Description de ' + p.name" style="min-width:190px" @change="save(p, { description: $event.target.value.trim() })"></td>
        <td><button class="btn ghost sm" style="color:var(--danger)" :title="'Retirer ' + p.name + ' de la boutique'" @click="remove(p)"><AppIcon name="trash" :size="14" />Retirer</button></td></tr>
      <tr v-if="!shown.length"><td colspan="8" class="fHint" style="padding:22px;text-align:center">{{ busy ? 'Chargement…' : q || noPhoto ? 'Aucun produit ne correspond.' : 'Cette boutique est vide. Ajoutez un produit, ou toute une ligne d\'un coup.' }}</td></tr></tbody></table></div>
    <div v-if="total > PAGE" class="cardBody" style="display:flex;gap:8px;align-items:center;justify-content:flex-end"><small class="fHint">{{ page * PAGE + 1 }}–{{ Math.min(total, (page + 1) * PAGE) }} sur {{ total }}</small><button class="btn ghost sm" :disabled="page === 0" @click="load(page - 1)">‹ Précédents</button><button class="btn ghost sm" :disabled="(page + 1) * PAGE >= total" @click="load(page + 1)">Suivants ›</button></div>
  </div>
  <ShopAddModal v-if="adding" :shop="shop" :mode="adding" @close="adding = ''" @added="load(0)" />
</template>

<script setup>
/** Produits d'une boutique : photo, prix promo, description, retrait ; ajout d'un produit ou d'une ligne entière. */
import { ref, computed, watch, onBeforeUnmount } from 'vue';
import AppIcon from '../AppIcon.vue';
import ShopPhoto from './ShopPhoto.vue';
import ShopAddModal from './ShopAddModal.vue';
import { useUi } from '../../stores/ui.js';
import { java } from '../../api.js';
import { fmtNum } from '../../utils/format.js';
import { shopMoney } from '../../utils/shop.js';

const props = defineProps({ shop: { type: Object, required: true } });
const emit = defineEmits(['count']);
const PAGE = 50;
const ui = useUi();
const m = shopMoney;
const items = ref([]), total = ref(0), page = ref(0), busy = ref(false), q = ref(''), noPhoto = ref(false), adding = ref('');
const shown = computed(() => (noPhoto.value ? items.value.filter((p) => !p.imageMediaId) : items.value));
const at = () => '?shopId=' + props.shop.id;

async function load(n = 0) {
  busy.value = true;
  const id = props.shop.id;
  const r = await java.get('/shop/products', { shopId: id, filter: 'pub', q: q.value.trim() || undefined, page: n, size: PAGE }).catch((e) => { ui.error(e); return null; });
  if (id !== props.shop.id) return; // boutique changée entre-temps
  busy.value = false;
  if (!r) return;
  items.value = r.items; total.value = r.total; page.value = n; emit('count', r.published);
}
let timer = null;
function search() { clearTimeout(timer); timer = setTimeout(() => load(0), 300); }
onBeforeUnmount(() => clearTimeout(timer));
watch(() => props.shop.id, () => { q.value = ''; items.value = []; load(0); }, { immediate: true });

async function save(p, change) {
  const body = { published: true, promoPrice: p.promoPrice || null, description: p.description || '', ...change };
  try { Object.assign(p, await java.put('/shop/products/' + p.id + at(), body)); return true; } catch (e) { ui.error(e); return false; }
}
function promo(p, input) {
  const v = Math.round(+input.value || 0);
  if (v > 0 && v >= p.price) { ui.toast('Le prix promo doit être inférieur au prix (' + m(p.price) + ').', true); input.value = p.promoPrice || ''; return; }
  save(p, { promoPrice: v > 0 ? v : null });
}
async function remove(p) {
  if ((p.promoPrice || p.description) && !(await ui.confirm('Retirer de la boutique', p.name + ' : son prix promo et sa description dans cette boutique seront perdus.', 'Retirer', true))) return;
  if (await save(p, { published: false })) { ui.toast(p.name + ' retiré de la boutique.'); load(items.value.length > 1 ? page.value : Math.max(0, page.value - 1)); }
}
</script>

<style scoped>
.shWarn { display: block; color: var(--danger); }
</style>
