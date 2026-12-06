<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Statistiques</h1><span class="cxSub" style="margin:0">Utilisation du logiciel et abonnements. Les chiffres de ventes des pharmacies leur appartiennent : la console ne les affiche pas.</span></div>
    <div v-if="!s" class="skel" style="height:300px"></div>
    <template v-else>
      <div class="cxKpis">
        <div class="cxKpi"><small>Pharmacies</small><b>{{ s.totals.tenants }}</b><span>{{ s.totals.suspended ? s.totals.suspended + ' suspendue(s)' : 'Aucune suspendue' }}</span></div>
        <div class="cxKpi"><small>Revenu mensuel récurrent</small><b>{{ money(s.totals.mrr) }}</b><span>{{ s.totals.paying }} payante(s) · {{ s.totals.trial }} à l'essai</span></div>
        <div class="cxKpi"><small>Utilisateurs</small><b>{{ s.totals.users }}</b><span>Comptes avec un accès</span></div>
        <div class="cxKpi"><small>Médicaments</small><b>{{ num(s.totals.products) }}</b><span>Toutes pharmacies</span></div>
      </div>
      <div class="cxGrid2">
        <div class="cxCard"><h2>Pharmacies actives (au moins une vente)</h2><CBars :labels="labels" :series="[{ name: 'Pharmacies actives', values: s.active }]" title="Pharmacies actives par mois" /></div>
        <div class="cxCard"><h2>Nouvelles pharmacies</h2><CBars :labels="labels" :series="[{ name: 'Nouvelles pharmacies', values: s.created }]" title="Nouvelles pharmacies par mois" /></div>
        <div class="cxCard"><h2>Abonnements encaissés (FCFA)</h2><CBars :labels="labels" :series="[{ name: 'Encaissé', values: s.paid }]" :format="money" title="Abonnements encaissés par mois" /></div>
        <div class="cxCard"><h2>Questions à l'assistant IA</h2><CBars :labels="labels" :series="[{ name: 'Questions', values: s.questions }]" title="Questions à l'assistant par mois" /></div>
      </div>
    </template>
  </div>
</template>
<script setup>
import { ref, computed, onMounted } from 'vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { money, num, monthShort } from './fmt.js';
import CBars from './CBars.vue';
const ui = useUi();
const s = ref(null);
const labels = computed(() => (s.value ? s.value.months.map(monthShort) : []));
onMounted(async () => { try { s.value = await capi.get('/stats'); } catch (e) { ui.error(e); } });
</script>
