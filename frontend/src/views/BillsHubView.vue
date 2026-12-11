<template>
  <div v-if="canQuotes" class="hubTabs">
    <button :class="{ on: tab === 'factures' }" @click="go('factures')"><AppIcon name="bill" :size="15" />Factures</button>
    <button :class="{ on: tab === 'proformas' }" @click="go('proformas')"><AppIcon name="list" :size="15" />Proformas (devis)</button>
  </div>
  <QuotesView v-if="tab === 'proformas' && canQuotes" />
  <BillsView v-else />
</template>

<script setup>
// Menu « Factures et proformas » : les deux registres de la caisse au même endroit (onglet mémorisé dans l'adresse).
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import AppIcon from '../components/AppIcon.vue';
import BillsView from './BillsView.vue';
import QuotesView from './QuotesView.vue';
import { useSession } from '../stores/session.js';

const session = useSession();
const route = useRoute();
const router = useRouter();
const canQuotes = computed(() => session.has('quotes'));
const tab = computed(() => (route.query.tab === 'proformas' ? 'proformas' : 'factures'));
const go = (t) => router.replace({ query: { ...route.query, tab: t === 'factures' ? undefined : t } });
</script>

<style scoped>
.hubTabs { display: flex; gap: 6px; margin-bottom: 12px; flex-wrap: wrap; }
.hubTabs button { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; cursor: pointer; }
.hubTabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
