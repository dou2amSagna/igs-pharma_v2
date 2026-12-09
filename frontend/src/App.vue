<template>
  <router-view />
  <GlobalUi />
  <UpdateBanner />
</template>

<script setup>
import { onMounted } from 'vue';
import GlobalUi from './components/GlobalUi.vue';
import UpdateBanner from './components/UpdateBanner.vue';
import { useOffline } from './stores/offline.js';

// surveille le serveur (toutes les 15 s) et charge l'état hors ligne du poste
onMounted(() => { useOffline().init(); });
</script>
