<template>
  <AppModal :title="'Équivalents de ' + product.ProductName" icon="refresh" size="lg" @close="$emit('close')">
    <p class="fHint" style="margin-top:0">Même molécule (DCI : <b>{{ product.DCI || '-' }}</b>). En stock d'abord, puis même dosage, même forme et prix croissant.
      <template v-if="outNow"> <b style="color:var(--danger)">{{ product.ProductName }} est épuisé.</b></template></p>
    <div v-if="!list.length" class="empty"><div class="eIc"><AppIcon name="search" :size="30" /></div>Aucun équivalent dans le catalogue.</div>
    <div v-else class="tScroll">
      <table class="dt">
        <thead><tr><th>Produit</th><th>Dosage / forme</th><th class="num">Stock</th><th class="num">Prix</th><th class="num">Écart</th><th></th></tr></thead>
        <tbody>
          <tr v-for="s in list" :key="s.p.ProductID" :style="s.inStock ? '' : 'opacity:.55'">
            <td><b>{{ s.p.ProductName }}</b><div class="fHint" style="margin:0">{{ s.p.Brand || '' }}</div></td>
            <td><span v-if="s.sameDose" class="pill ok">même dosage</span><span v-else-if="s.otherDose" class="pill warn">autre dosage</span>
              <span v-if="s.sameForm" class="pill lime" style="margin-left:3px">même forme</span></td>
            <td class="num"><b :style="{ color: s.inStock ? 'var(--price)' : 'var(--danger)' }">{{ s.inStock ? fmtNum(s.stock) : 'épuisé' }}</b></td>
            <td class="num">{{ m(s.price) }}</td>
            <td class="num" :style="{ color: s.diff > 0 ? 'var(--danger)' : s.diff < 0 ? 'var(--price)' : '' }">{{ s.diff > 0 ? '+' : '' }}{{ s.diff ? m(s.diff) : '=' }}</td>
            <td><button class="btn primary sm" :disabled="!s.inStock && !allowNegative" @click="$emit('add', s.p.ProductID)"><AppIcon name="plus" :size="13" />Ajouter</button></td>
          </tr>
        </tbody>
      </table>
    </div>
    <template #footer>
      <button v-if="outNow" class="btn secondary" @click="$emit('request', product)"><AppIcon name="plus" :size="14" />Noter « {{ product.ProductName }} » comme demandé</button>
      <button class="btn ghost" @click="$emit('close')">Fermer</button>
    </template>
  </AppModal>
</template>

<script setup>
import { computed } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import { useSession } from '../../stores/session.js';
import { money, fmtNum, num, yes } from '../../utils/format.js';

const props = defineProps({ product: { type: Object, required: true }, list: { type: Array, default: () => [] } });
defineEmits(['close', 'add', 'request']);
const session = useSession();
const m = (v) => money(v, session.settings);
const allowNegative = computed(() => yes((session.settings || {}).AllowNegativeStock));
const outNow = computed(() => yes(props.product.StockTracking) && num(props.product.CurrentStock) <= 0);
</script>
