<template>
  <PageHead :title="part === 'supply' ? 'Approvisionnement' : 'Achat - BL'"
    :sub="part === 'supply' ? 'Préparer et envoyer les commandes aux grossistes, avec l\'aide à la commande (IA).' : 'Saisir ou charger les bons de livraison, suivre les factures et les retours fournisseurs.'" />
  <nav class="procTabs" :aria-label="part === 'supply' ? 'Approvisionnement' : 'Achat - BL'">
    <div v-for="g in groups" :key="g.label" class="pGroup">
      <span class="pgLabel">{{ g.label }}</span>
      <div class="pgBtns">
        <button v-for="t in g.tabs" :key="t.k" :class="{ on: tab === t.k }" :aria-current="tab === t.k ? 'page' : undefined" @click="go(t.k)"><AppIcon :name="t.icon" :size="15" />{{ t.label }}</button>
      </div>
    </div>
  </nav>
  <div v-if="!off.online && part !== 'supply' && tab !== 'import'" class="offNote mb14"><b>Hors ligne</b> : la saisie du BL et le chargement d'un fichier CSV ou Excel continuent sur ce poste ; le stock suit tout de suite et tout part au serveur au retour du réseau.
    Factures fournisseurs, corbeille, retours, correction d'un BL déjà envoyé et création de fiches attendent le réseau.</div>
  <p v-if="tab === 'purchases'" class="fHint mb14">Erreur sur un BL enregistré (article, code, quantité, gratuites, prix, lot, péremption) : ouvrez l'achat (œil) puis « Corriger » sur la ligne ; le stock suit et le titulaire est prévenu. Produit livré mais oublié sur le BL : bouton Modifier (crayon) › « Produits oubliés ». BL saisi deux fois : bouton corbeille (restaurable depuis l'onglet Corbeille). Saisie interrompue : « Mettre en brouillon ».</p>
  <SupplyView v-if="SUPPLY_TABS[tab]" :hub="SUPPLY_TABS[tab]" />
  <PurchasesView v-else-if="tab === 'purchases' || tab === 'invoices' || tab === 'trash'" :hub="tab === 'invoices' ? 'inv' : tab === 'trash' ? 'trash' : 'in'" />
  <SupplierReturns v-else-if="tab === 'returns'" @cancel-bl="cancelBl" />
</template>

<script setup>
// Deux menus sur le même écran, onglet mémorisé dans l'adresse (?tab=...) :
// - Approvisionnement (/procurement) : préparation de commande, bons de commande, aide à la commande (IA) ;
// - Achat - BL (/purchasing) : saisie et chargement des BL, factures et retours fournisseurs.
// Un ancien lien vers l'autre menu (notification « BL modifié »…) y est redirigé.
import { computed, watchEffect } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import SupplyView from './SupplyView.vue';
import PurchasesView from './PurchasesView.vue';
import SupplierReturns from '../components/purchasing/SupplierReturns.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { useOffline } from '../stores/offline.js';

const props = defineProps({ part: { type: String, default: 'purchases' } });
const SUPPLY_TABS = { prep: 'prep', orders: 'orders', import: 'import', ai: 'ai' };
const PART_OF = { prep: 'supply', orders: 'supply', ai: 'supply', purchases: 'purchases', import: 'purchases', invoices: 'purchases', returns: 'purchases', trash: 'purchases' };
const session = useSession();
const ui = useUi();
const off = useOffline();
const route = useRoute();
const router = useRouter();
const supply = computed(() => session.sees({ module: 'purchases', option: 'supply' }));
const groups = computed(() => (props.part === 'supply'
  ? [
    { label: 'Commander', tabs: [
      { k: 'prep', label: 'Préparation de commande', icon: 'chart' },
      { k: 'orders', label: 'Bons de commande', icon: 'list' }
    ] },
    session.isAdmin && { label: 'IA', tabs: [{ k: 'ai', label: 'Assistant IA', icon: 'sparkle' }] }
  ]
  : [
    { label: 'Réceptionner', tabs: [
      { k: 'purchases', label: 'Achats · saisie du BL', icon: 'cart' },
      supply.value && { k: 'import', label: 'Chargement BL (CSV, Excel, PDF)', icon: 'upload' },
      { k: 'trash', label: 'Corbeille', icon: 'trash' }
    ].filter(Boolean) },
    { label: 'Fournisseurs', tabs: [
      { k: 'invoices', label: 'Factures fournisseurs', icon: 'bill' },
      { k: 'returns', label: 'Retours fournisseurs', icon: 'truck' }
    ] }
  ]).filter(Boolean));
const keys = computed(() => groups.value.flatMap((g) => g.tabs.map((t) => t.k)));
const tab = computed(() => (keys.value.includes(route.query.tab) ? route.query.tab : keys.value[0]));
const go = (k) => router.replace({ query: { ...route.query, tab: k } });
// onglet de l'autre menu (ancien lien « Achat / Approvisionnement ») : on y bascule
watchEffect(() => {
  const want = route.query.tab;
  const other = PART_OF[want];
  if (other && other !== props.part) router.replace({ path: other === 'supply' ? '/procurement' : '/purchasing', query: { ...route.query } });
});
function cancelBl() {
  go('purchases');
  ui.toast('Choisissez l\'achat (BL) à annuler, puis le bouton corbeille : le stock est retiré, le titulaire prévenu ; l\'achat reste restaurable (onglet Corbeille).');
}
</script>

<style scoped>
.offNote { background: var(--warn-bg); color: var(--warn-ink); border-radius: 12px; padding: 11px 13px; line-height: 1.5; font-size: 13.5px; }
.offNote.info { background: var(--card); color: var(--ink); border: 1px solid var(--line); }
.procTabs { display: flex; gap: 10px 18px; flex-wrap: wrap; margin-bottom: 14px; padding: 10px 12px; border: 1px solid var(--line); border-radius: 14px; background: var(--card); }
.pGroup { display: flex; flex-direction: column; gap: 5px; }
.pgLabel { font-size: 10.5px; font-weight: 800; letter-spacing: .06em; text-transform: uppercase; color: var(--muted); }
.pgBtns { display: flex; gap: 6px; flex-wrap: wrap; }
.pgBtns button { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 12px; font-weight: 700; font-size: 13px; cursor: pointer; }
.pgBtns button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
