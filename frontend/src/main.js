import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import router from './router.js';
import './assets/main.css';
import './assets/features.css';
import { startTableFit } from './utils/tableFit.js';

const app = createApp(App);
app.use(createPinia());
app.use(router);
app.mount('#app');
// tableaux sans défilement horizontal (fiches « libellé : valeur » quand ils ne tiennent pas)
startTableFit();

// Application disponible sans internet (caisse hors ligne) : uniquement la version compilée.
// Adresse propre à chaque construction : après une mise en ligne, le service worker se réinstalle et garde
// toutes les pages de la nouvelle version (sinon seules celles déjà ouvertes restaient disponibles sans réseau)
if (import.meta.env.PROD && 'serviceWorker' in navigator) {
  window.addEventListener('load', () => navigator.serviceWorker.register('/sw.js?v=' + encodeURIComponent(__APP_BUILD__)).catch(() => {}));
}
