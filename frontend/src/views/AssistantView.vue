<template>
  <PageHead :title="rh ? 'Assistant RH' : 'Assistant IA'" :sub="rh ? 'Un interlocuteur pour comprendre votre activité et retrouver la bonne page : congés, retards, planning, contrats.' : 'Posez vos questions sur la pharmacie : ventes, stock, péremptions, fournisseurs, caisses, utilisation du logiciel.'" />
  <div v-if="rh" class="rhBand"><AppIcon name="shield" :size="14" /> Données accessibles à votre rôle · au {{ new Date().toLocaleDateString('fr-FR') }} · les salaires de chacun, les coordonnées et les motifs d'absence ne sont jamais envoyés à l'IA.</div>
  <div v-if="rh && !chat.length" class="rhCards">
    <button v-for="c in CARDS" :key="c.t" class="rhCard" @click="ask(c.q)"><AppIcon :name="c.i" :size="18" /><span><b>{{ c.t }}</b><small>{{ c.q }}</small></span></button>
  </div>
  <div class="card asstPage"><AssistantChat ref="chatCmp" /></div>
</template>

<script setup>
import { computed, ref } from 'vue';
import { useRoute } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AssistantChat from '../components/AssistantChat.vue';
import { chat } from '../utils/assistant.js';

const route = useRoute();
const rh = computed(() => route.query.topic === 'rh');
const chatCmp = ref(null);
const CARDS = [
  { t: 'Congés et absences', i: 'palm', q: 'Qui est absent ou en congé cette semaine, et quelles demandes attendent ma réponse ?' },
  { t: 'Retards et présences', i: 'clock', q: 'Qui a eu le plus de retards ce mois-ci ?' },
  { t: 'Contrats', i: 'users', q: 'Quels contrats ou périodes d\'essai se terminent dans les 30 prochains jours ?' },
  { t: 'Planning et gardes', i: 'calendar', q: 'Qui est de garde ce week-end ?' }
];
const ask = (q) => { if (chatCmp.value) chatCmp.value.send(q); };
</script>

<style scoped>
.asstPage { height: calc(100vh - 230px); min-height: 460px; overflow: hidden; padding: 0; display: flex; flex-direction: column; }
.rhBand { display: flex; align-items: center; gap: 6px; font-size: 12px; color: var(--muted); background: var(--softer); border: 1px solid var(--line); border-radius: 10px; padding: 7px 12px; margin-bottom: 10px; }
.rhCards { display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: 10px; margin-bottom: 10px; }
.rhCard { display: flex; gap: 10px; align-items: flex-start; text-align: left; padding: 12px; border-radius: 12px; border: 1px solid var(--line); background: var(--card); color: var(--ink); cursor: pointer; font: inherit; }
.rhCard:hover { border-color: var(--brand); }
.rhCard span { display: grid; gap: 3px; }
.rhCard small { color: var(--muted); font-size: 12px; }
.rhCard :deep(.ic) { color: var(--brand); flex: none; margin-top: 2px; }
</style>
