<template>
  <AppModal title="Détail de la dispensation" icon="expand" size="xl" @close="$emit('close')">
    <div class="cdSearch">
      <AppIcon name="search" :size="16" />
      <input ref="qEl" v-model="q" type="search" placeholder="Rechercher sur les lignes, ou un produit à ajouter" aria-label="Rechercher sur les lignes, ou un produit à ajouter" @keydown.enter.prevent="addFirst">
    </div>
    <ul v-if="suggest.length" class="cdSuggest" aria-label="Produits à ajouter">
      <li v-for="p in suggest" :key="p.ProductID"><button type="button" @click="add(p)"><b>{{ p.ProductName }}</b><span>{{ m(p.SellingPrice) }} · stock {{ stockLabel(p, p.CurrentStock) }}</span><AppIcon name="plus" :size="14" /></button></li>
    </ul>
    <div class="tScroll">
      <table class="dt cdTable">
        <thead><tr><th>#</th><th>Produit</th><th class="num">Prix unitaire</th><th style="text-align:center">Quantité</th><th class="num">Remise ligne</th><th class="num">Montant</th><th></th></tr></thead>
        <tbody>
          <tr v-if="!lines.length"><td colspan="7" class="cdEmpty">{{ pos.cart.length ? 'Aucune ligne ne correspond.' : 'Panier vide : cherchez un produit ci-dessus pour l\'ajouter.' }}</td></tr>
          <tr v-for="(c, i) in lines" :key="c.key">
            <td>{{ i + 1 }}</td>
            <td><b>{{ c.name }}</b><span v-if="c.unitName" class="pill lime" style="margin-left:4px">{{ c.unitName }}</span><span v-if="c.drugList" class="tag-rx" style="background:var(--danger)">Liste {{ c.drugList }}</span>
              <small v-if="c.priceEdited" class="cdEdited">Prix modifié (catalogue {{ m(c.listPrice) }})</small></td>
            <td class="num"><button type="button" class="cdPrice" :title="pos.canEditPrice ? 'Modifier le prix ou la remise' : 'Remise sur la ligne'" @click="$emit('edit-line', c)">{{ m(c.price) }}<AppIcon name="edit" :size="11" /></button></td>
            <td><div class="qtyCtl cdQty"><button type="button" :aria-label="'Retirer une unité de ' + c.name" @click="pos.setQty(c.key, -1)"><AppIcon name="minus" :size="12" /></button><span class="qv">{{ c.qty }}</span><button type="button" :aria-label="'Ajouter une unité de ' + c.name" @click="pos.setQty(c.key, 1)"><AppIcon name="plus" :size="12" /></button></div></td>
            <td class="num">{{ num(c.itemDiscount) ? '-' + m(c.itemDiscount) : '-' }}</td>
            <td class="num"><b>{{ m(c.qty * c.price - num(c.itemDiscount)) }}</b></td>
            <td><button type="button" class="rowBtn del" :title="'Retirer ' + c.name" @click="pos.removeLine(c.key)"><AppIcon name="trash" :size="14" /></button></td>
          </tr>
        </tbody>
      </table>
    </div>
    <template #footer>
      <div class="cdTot"><span>Sous-total <b>{{ m(t.subtotal) }}</b></span><span v-if="t.discount">Remise <b style="color:var(--danger)">-{{ m(t.discount) }}</b></span><span class="cdGrand">Total <b>{{ m(t.total) }}</b></span></div>
      <button class="btn secondary" @click="$emit('close')"><AppIcon name="cart" :size="15" />Retour au panier</button>
      <button v-if="canCash" class="btn primary" :disabled="!pos.cart.length" @click="$emit('pay')"><AppIcon name="check" :size="15" />Valider · {{ m(t.patientShare) }}</button>
    </template>
  </AppModal>
</template>

<script setup>
// Panier en grand : lignes, prix, quantités, remises, et ajout d'un produit sans revenir à la grille.
import { ref, computed, onMounted, nextTick } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { usePos } from '../../stores/pos.js';
import { useSession } from '../../stores/session.js';
import { money, num, fmtNum } from '../../utils/format.js';
import { stockLabel } from '../../utils/packaging.js';
import { fold, searchWords, matchesAll } from '../../utils/search.js';

defineProps({ canCash: { type: Boolean, default: true } });
defineEmits(['close', 'pay', 'edit-line']);
const pos = usePos();
const session = useSession();
const m = (v) => money(v, session.settings || {});
const t = computed(() => pos.totals);
const q = ref('');
const qEl = ref(null);
const words = computed(() => searchWords(q.value));
const lines = computed(() => (words.value.length ? pos.cart.filter((c) => matchesAll(fold(c.name), words.value)) : pos.cart));
const suggest = computed(() => {
  if (!words.value.length || q.value.trim().length < 2) return [];
  const out = [];
  for (const p of pos.products) {
    if (p.Status !== 'Active') continue;
    if (matchesAll(fold([p.ProductName, p.DCI, p.ProductCode, p.Barcode].join(' ')), words.value)) out.push(p);
    if (out.length >= 40) break;
  }
  return out.sort((a, b) => (num(b.CurrentStock) > 0) - (num(a.CurrentStock) > 0)).slice(0, 8);
});
function add(p) { pos.addToCart(p.ProductID); q.value = ''; nextTick(() => qEl.value && qEl.value.focus()); }
function addFirst() { if (suggest.value.length && !lines.value.length) add(suggest.value[0]); }
onMounted(() => nextTick(() => qEl.value && qEl.value.focus()));
</script>

<style scoped>
.cdSearch { display: flex; align-items: center; gap: 8px; border: 1px solid var(--line2); border-radius: 12px; padding: 0 12px; background: var(--card); margin-bottom: 8px; }
.cdSearch input { border: none; background: none; flex: 1; height: 42px; font-size: 14px; outline: none; }
.cdSuggest { list-style: none; margin: 0 0 10px; padding: 4px; border: 1px solid var(--line); border-radius: 12px; display: grid; gap: 2px; background: var(--softer); }
.cdSuggest button { width: 100%; display: flex; align-items: center; gap: 10px; border: none; background: none; padding: 7px 9px; border-radius: 8px; cursor: pointer; text-align: left; font: inherit; color: var(--ink); }
.cdSuggest button:hover { background: var(--card); }
.cdSuggest b { flex: 1; }
.cdSuggest span { color: var(--muted); font-size: 12px; }
.cdTable td { vertical-align: middle; }
.cdEmpty { text-align: center; color: var(--muted); padding: 24px !important; }
.cdEdited { display: block; color: var(--warn-ink); font-size: 11px; }
.cdPrice { display: inline-flex; gap: 5px; align-items: center; border: 1px dashed var(--line2); background: var(--card); color: var(--ink); border-radius: 8px; padding: 4px 8px; font: inherit; font-weight: 700; cursor: pointer; }
.cdQty { justify-content: center; }
.cdTot { display: flex; gap: 16px; align-items: baseline; flex-wrap: wrap; margin-right: auto; font-size: 13px; }
.cdGrand { font-size: 16px; }
.cdGrand b { color: var(--price); }
</style>
