import { createRouter, createWebHistory } from 'vue-router';
import { useSession } from './stores/session.js';
import { useUi } from './stores/ui.js';
import { configureApi, configureOffline } from './api.js';
import { useOffline, offlineEligible } from './stores/offline.js';
import AppLayout from './layouts/AppLayout.vue';
import LoginView from './views/LoginView.vue';
import { NAV, homeFor, ME_PATHS } from './nav.js';

export { NAV, homeFor };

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
  // pendant une coupure : caisse, Achat - BL (saisie et chargement des BL), avoirs clients et aide ; le reste attend
  // le retour du réseau (l'approvisionnement aussi : commandes aux grossistes)
  const off = useOffline();
  const offlineOk = ['pos', 'help', 'purchases', 'avoirs'].includes(to.meta.module) && to.meta.option !== 'supply';
  if (!off.online && to.meta.module && !offlineOk && offlineEligible(session) && session.space !== 'me') {
    useUi().toast('« ' + (to.meta.title || 'Cette page') + ' » attend le retour du réseau.', true);
    return session.has('pos') ? '/pos' : session.has('purchases') ? '/purchasing' : '/avoirs-clients';
  }
  if (to.meta.module && !session.sees({ module: to.meta.module, option: to.meta.option })) {
    useUi().toast('Vous n\'avez pas accès à ce module.', true);
    return homeFor(session);
  }
  return true;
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
  down: async () => { const o = useOffline(); if (o.online) o.goOffline(); await o.whenUnlocked(); if (!o._keys) await o.unlock(); }
});

export default router;
