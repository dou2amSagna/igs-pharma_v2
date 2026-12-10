<template>
  <PageHead title="Achat / Approvisionnement" sub="Préparer et envoyer les commandes, saisir ou charger les BL, suivre les factures et les retours fournisseurs." />
  <nav class="procTabs" aria-label="Achat / Approvisionnement">
    <div v-for="g in groups" :key="g.label" class="pGroup">
      <span class="pgLabel">{{ g.label }}</span>
      <div class="pgBtns">
        <button v-for="t in g.tabs" :key="t.k" :class="{ on: tab === t.k }" :aria-current="tab === t.k ? 'page' : undefined" @click="go(t.k)"><AppIcon :name="t.icon" :size="15" />{{ t.label }}</button>
      </div>
    </div>
  </nav>
  <p v-if="tab === 'purchases'" class="fHint mb14">Erreur sur un BL enregistré (quantité, article ou code) : ouvrez l'achat (œil) puis « Corriger » sur la ligne ; le stock suit et le titulaire est prévenu. BL saisi deux fois : corbeille.</p>
  <SupplyView v-if="SUPPLY_TABS[tab]" :hub="SUPPLY_TABS[tab]" />
  <PurchasesView v-else-if="tab === 'purchases' || tab === 'invoices'" :hub="tab === 'invoices' ? 'inv' : 'in'" />
  <SupplierReturns v-else-if="tab === 'returns'" @cancel-bl="cancelBl" />
</template>

<script setup>
// Menu « Achat / Approvisionnement » : tout le circuit fournisseur au même endroit, onglet mémorisé dans l'adresse
// (?tab=...). Les écrans existants (Approvisionnement, Achats) sont affichés ici sans leur en-tête.
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import SupplyView from './SupplyView.vue';
import PurchasesView from './PurchasesView.vue';
import SupplierReturns from '../components/purchasing/SupplierReturns.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';

const SUPPLY_TABS = { prep: 'prep', orders: 'orders', import: 'import', ai: 'ai' };
const session = useSession();
const ui = useUi();
const route = useRoute();
const router = useRouter();
const supply = computed(() => session.sees({ module: 'purchases', option: 'supply' }));
const groups = computed(() => [
  supply.value && { label: 'Commander', tabs: [
    { k: 'prep', label: 'Préparation de commande', icon: 'chart' },
    { k: 'orders', label: 'Bons de commande', icon: 'list' }
  ] },
  { label: 'Réceptionner', tabs: [
    { k: 'purchases', label: 'Achats · saisie du BL', icon: 'cart' },
    supply.value && { k: 'import', label: 'Chargement BL (CSV, Excel, PDF)', icon: 'upload' }
  ].filter(Boolean) },
  { label: 'Fournisseurs', tabs: [
    { k: 'invoices', label: 'Factures fournisseurs', icon: 'bill' },
    { k: 'returns', label: 'Retours fournisseurs', icon: 'truck' }
  ] },
  supply.value && session.isAdmin && { label: 'IA', tabs: [{ k: 'ai', label: 'Aide à la commande (IA)', icon: 'info' }] }
].filter(Boolean));
const keys = computed(() => groups.value.flatMap((g) => g.tabs.map((t) => t.k)));
const tab = computed(() => (keys.value.includes(route.query.tab) ? route.query.tab : keys.value[0]));
const go = (k) => router.replace({ query: { ...route.query, tab: k } });
function cancelBl() {
  go('purchases');
  ui.toast('Choisissez l\'achat (BL) à annuler, puis la corbeille : le stock est retiré et le titulaire prévenu.');
}
</script>

<style scoped>
.procTabs { display: flex; gap: 10px 18px; flex-wrap: wrap; margin-bottom: 14px; padding: 10px 12px; border: 1px solid var(--line); border-radius: 14px; background: var(--card); }
.pGroup { display: flex; flex-direction: column; gap: 5px; }
.pgLabel { font-size: 10.5px; font-weight: 800; letter-spacing: .06em; text-transform: uppercase; color: var(--muted); }
.pgBtns { display: flex; gap: 6px; flex-wrap: wrap; }
.pgBtns button { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 12px; font-weight: 700; font-size: 13px; cursor: pointer; }
.pgBtns button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
