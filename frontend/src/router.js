import { createRouter, createWebHistory } from 'vue-router';
import { useSession } from './stores/session.js';
import { useUi } from './stores/ui.js';
import { configureApi, configureOffline } from './api.js';
import { useOffline, offlineEligible } from './stores/offline.js';
import { usePos } from './stores/pos.js';
import AppLayout from './layouts/AppLayout.vue';
import LoginView from './views/LoginView.vue';
import { NAV, homeFor, ME_PATHS } from './nav.js';

export { NAV, homeFor };

// pendant une coupure : caisse, Achat - BL (saisie et chargement des BL), avoirs clients et aide ; le reste attend
// le retour du réseau (l'approvisionnement aussi : commandes aux grossistes)
const OFFLINE_MODULES = ['pos', 'help', 'purchases', 'avoirs'];
const offlinePage = (m) => OFFLINE_MODULES.includes(m.module) && m.option !== 'supply';

// Ces pages sont chargées dès la connexion, sans attendre qu'on les ouvre : un poste resté sur la caisse
// doit pouvoir ouvrir Achat - BL ou les avoirs une fois le réseau coupé (le service worker les garde aussi,
// mais il peut être encore en train de s'installer juste après une mise en ligne)
const warmed = new Set();
const xlsxLib = () => import('xlsx');
function warmOfflinePages(session) {
  if (!offlineEligible(session) || session.space === 'me') return;
  const loaders = NAV.filter((n) => typeof n.component === 'function' && offlinePage(n) && session.sees({ module: n.module, option: n.option })).map((n) => n.component);
  // lecture des BL Excel sur le poste (Chargement BL)
  if (session.sees({ module: 'purchases' })) loaders.push(xlsxLib);
  const todo = loaders.filter((l) => !warmed.has(l));
  if (!todo.length) return;
  todo.forEach((l) => warmed.add(l));
  const run = () => todo.forEach((l) => Promise.resolve().then(l).catch(() => warmed.delete(l)));
  if (window.requestIdleCallback) window.requestIdleCallback(run, { timeout: 4000 }); else setTimeout(run, 1500);
}

// page pas encore sur ce poste et réseau coupé, ou nouvelle version en ligne (ancien fichier retiré du serveur) :
// un message au lieu d'un clic sans effet ; avec le réseau, la page est rechargée une fois sur la nouvelle version
// (jamais pendant une vente en cours : le panier serait perdu)
const CHUNK_ERROR = /dynamically imported module|Importing a module script failed|Unable to preload|error loading dynamically/i;
const RELOAD_KEY = 'igs-page-reload';

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', name: 'login', component: LoginView, meta: { public: true } },
    // console IGS (développeurs) : créer et suivre les pharmacies, migrations, assistance, supervision — comptes séparés
    { path: '/console', name: 'console', component: () => import('./views/ConsoleView.vue'), meta: { public: true } },
    // page ouverte sur le téléphone après avoir scanné le QR code de la caisse (sans connexion)
    { path: '/scan', name: 'scan', component: () => import('./views/ScanView.vue'), meta: { public: true } },
    // téléphone d'un compteur d'inventaire (QR code commun de l'équipe, sans compte)
    { path: '/inventaire', name: 'inventaire', component: () => import('./views/InventoryPhoneView.vue'), meta: { public: true } },
    // téléphone d'un compteur du contrôle de stock après caisse (QR code affiché à la caisse, sans compte)
    { path: '/controle', name: 'controle', component: () => import('./views/StockControlPhoneView.vue'), meta: { public: true } },
    // téléphone qui ajuste le stock (Gestion des stocks › Ajuster le stock, QR code valable 4 h, sans compte)
    { path: '/ajuster', name: 'ajuster', component: () => import('./views/StockAdjustPhoneView.vue'), meta: { public: true } },
    // boutique en ligne de la pharmacie : page client sans compte (lien partagé par WhatsApp, QR code au comptoir)
    { path: '/boutique/:slug', name: 'boutique', component: () => import('./views/ShopPublicView.vue'), meta: { public: true } },
    {
      path: '/',
      component: AppLayout,
      children: [
        { path: '', redirect: () => homeFor(useSession()) },
        ...NAV.filter((n) => n.path).map((n) => ({ path: n.path, component: n.component, props: n.props || false, meta: { module: n.module, option: n.option, title: n.label } }))
      ]
    },
    { path: '/:pathMatch(.*)*', redirect: '/' }
  ]
});

router.beforeEach((to) => {
  const session = useSession();
  if (to.meta.public) return session.loggedIn && to.name === 'login' ? homeFor(session) : true;
  if (!session.loggedIn) return { name: 'login' };
  // connecté par l'onglet « Personnel » : Mon espace seul (pointage, planning, congés, bulletins, messagerie)
  if (session.space === 'me' && !ME_PATHS.includes(to.path)) return '/me';
  // pendant une coupure : seules les pages utilisables hors ligne (voir OFFLINE_MODULES)
  const off = useOffline();
  if (!off.online && to.meta.module && !offlinePage(to.meta) && offlineEligible(session) && session.space !== 'me') {
    useUi().toast('« ' + (to.meta.title || 'Cette page') + ' » attend le retour du réseau.', true);
    return session.has('pos') ? '/pos' : session.has('purchases') ? '/purchasing' : '/avoirs-clients';
  }
  if (to.meta.module && !session.sees({ module: to.meta.module, option: to.meta.option })) {
    useUi().toast('Vous n\'avez pas accès à ce module.', true);
    return homeFor(session);
  }
  return true;
});

router.afterEach((to, from, failure) => {
  if (failure) return;
  try { sessionStorage.removeItem(RELOAD_KEY); } catch (e) { /* stockage indisponible */ }
  const session = useSession();
  if (session.loggedIn && !to.meta.public && useOffline().online) warmOfflinePages(session);
});

router.onError((err, to) => {
  if (!CHUNK_ERROR.test(String((err && err.message) || err))) return;
  const path = to ? to.fullPath : location.pathname;
  let again = false;
  try { again = sessionStorage.getItem(RELOAD_KEY) === path; } catch (e) { again = true; }
  if (useOffline().online && navigator.onLine && !again && !(usePos().cart || []).length) {
    try { sessionStorage.setItem(RELOAD_KEY, path); } catch (e) { /* stockage indisponible */ }
    location.assign(path);
    return;
  }
  const name = to && to.meta.title ? '« ' + to.meta.title + ' »' : 'Cette page';
  useUi().toast(useOffline().online
    ? name + ' n\'a pas pu s\'ouvrir : rechargez la page (nouvelle version d\'IGS Pharma).'
    : name + ' n\'a pas encore été chargée sur ce poste : elle s\'ouvrira au retour du réseau.', true);
});

configureApi({
  getToken: () => useSession().token,
  setToken: (t) => useSession().setToken(t),
  unauthorized: () => { useSession().clear(); router.push('/login'); }
});

configureOffline({
  active: () => useOffline().active,
  available: () => useOffline().available,
  handle: (method, url, body) => useOffline().handle(method, url, body),
  // copie du poste lue avant d'annoncer la coupure : le message dit alors si le travail continue hors ligne
  down: async () => { const o = useOffline(); await o.whenUnlocked(); if (!o.available) await o.unlockOnce(); if (o.online) o.goOffline(); }
});

export default router;
