<template>
  <PageHead title="Audit des produits" sub="Toutes les actions sur un produit : quantité initiale, entrées, sorties, annulations, quantité finale, entre deux dates." />
  <ProductAuditTab ref="tabEl" />
</template>

<script setup>
// Suivi de l'évolution d'un produit (ouvert depuis le menu, ou par l'œil de « Produits & stock »).
import { ref, onMounted, watch } from 'vue';
import { useRoute } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import ProductAuditTab from '../components/stock/ProductAuditTab.vue';
import { usePos } from '../stores/pos.js';

const route = useRoute();
const pos = usePos();
const tabEl = ref(null);

async function openFromRoute() {
  const id = route.query.product;
  if (!id || !tabEl.value) return;
  if (!pos.products.length) { try { await pos.ensureCatalog(); } catch (e) { /* catalogue indisponible */ } }
  const p = pos.product(String(id));
  if (p) tabEl.value.open(p);
}
onMounted(openFromRoute);
watch(() => route.query.product, openFromRoute);
</script>
