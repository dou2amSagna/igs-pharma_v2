// Menu de l'application : chaque page = un module de droits (meta.module), comme dans l'ancienne version.
// IGS Dico : une seule vue pour toutes ses pages (le cadre n'est pas rechargé d'une page à l'autre, voir DicoView)
const DicoView = () => import('./views/DicoView.vue');

export const NAV = [
  // menus déroulants, les plus utilisés en haut (Caisse et Outils de gestion ouverts d'office) ; une page seule s'affiche sans menu
  { sec: 'Officine' },
  { accordion: 'caisse', label: 'Caisse', icon: 'pos', open: true },
  { path: 'pos', parent: 'caisse', module: 'pos', label: 'Caisse / Dispensation', icon: 'pos', component: () => import('./views/PosView.vue') },
  { path: 'dispensing', parent: 'caisse', module: 'kot', label: 'File de dispensation', icon: 'kot', component: () => import('./views/DispensingView.vue') },
  { path: 'shifts', parent: 'caisse', module: 'shifts', label: 'Sessions de caisse', icon: 'clock', component: () => import('./views/ShiftsView.vue') },
  { path: 'counters', parent: 'caisse', module: 'tables', label: 'Comptoirs', icon: 'table', component: () => import('./views/CountersView.vue') },
  { path: 'avoirs-clients', parent: 'caisse', module: 'avoirs', label: 'Avoirs clients', icon: 'wallet', component: () => import('./views/AvoirsView.vue') },
  { path: 'orders', parent: 'caisse', module: 'orders', label: 'Commandes en attente', icon: 'hold', component: () => import('./views/OrdersView.vue') },
  { accordion: 'gestion', label: 'Outils de gestion', icon: 'dash', open: true },
  { path: 'dashboard', parent: 'gestion', module: 'dashboard', label: 'Tableau de bord', icon: 'dash', component: () => import('./views/DashboardView.vue') },
  { path: 'purchasing', parent: 'gestion', module: 'purchases', label: 'Achat - BL', icon: 'cart', props: { part: 'purchases' }, component: () => import('./views/ProcurementView.vue') },
  { path: 'procurement', parent: 'gestion', module: 'purchases', option: 'supply', label: 'Approvisionnement', icon: 'truck', props: { part: 'supply' }, component: () => import('./views/ProcurementView.vue') },
  { path: 'inventory', parent: 'gestion', module: 'inventory', label: 'Gestion des stocks', icon: 'layers', component: () => import('./views/InventoryView.vue') },
  { path: 'inventories', parent: 'gestion', module: 'inventories', label: 'Inventaires', icon: 'list', component: () => import('./views/InventoriesView.vue') },
  { path: 'bills', parent: 'gestion', module: 'bills', label: 'Factures et proformas', icon: 'bill', component: () => import('./views/BillsHubView.vue') },
  { path: 'manual-invoices', parent: 'gestion', module: 'bills', label: 'Factures manuelles', icon: 'edit', component: () => import('./views/ManualInvoicesView.vue') },
  { accordion: 'catalogue', label: 'Catalogue et stock', icon: 'box' },
  { path: 'products', parent: 'catalogue', module: 'products', label: 'Produits', icon: 'box', component: () => import('./views/ProductsView.vue') },
  { path: 'rayons', parent: 'catalogue', module: 'rayons', label: 'Classement par rayon', icon: 'layers', component: () => import('./views/RayonsView.vue') },
  { path: 'product-alerts', parent: 'catalogue', module: 'inventory', label: 'Alertes produits', icon: 'alert', component: () => import('./views/ProductAlertsView.vue') },
  { path: 'requested', parent: 'catalogue', module: 'requests', label: 'Produits demandés', icon: 'list', component: () => import('./views/RequestsView.vue') },
  { path: 'suppliers', parent: 'catalogue', module: 'suppliers', label: 'Fournisseurs', icon: 'truck', component: () => import('./views/SuppliersView.vue') },
  { path: 'pharmaml', parent: 'catalogue', module: 'pharmaml', label: 'Pharma ML (répartiteurs)', icon: 'network', component: () => import('./views/PharmaMlView.vue') },
  { path: 'promotions', parent: 'catalogue', module: 'promos', label: 'Promotions', icon: 'tag', component: () => import('./views/PromotionsView.vue') },
  { path: 'shop', parent: 'catalogue', module: 'shop', label: 'Boutique en ligne', icon: 'store', component: () => import('./views/ShopView.vue') },
  { path: 'depots', parent: 'catalogue', module: 'depots', label: 'Dépôts', icon: 'store', component: () => import('./views/DepotsView.vue') },
  { accordion: 'clients', label: 'Clients', icon: 'users' },
  { path: 'customers', parent: 'clients', module: 'customers', label: 'Clients', icon: 'users', component: () => import('./views/CustomersView.vue') },
  { path: 'customer-credits', parent: 'clients', module: 'credits', label: 'Crédits clients', icon: 'wallet', component: () => import('./views/CustomerCreditsView.vue') },
  { path: 'fiche-client-ipm', parent: 'clients', module: 'clientfile', label: 'Fiche Client & IPM', icon: 'user', component: () => import('./views/FicheClientIpmView.vue') },
  { path: 'insurance', parent: 'clients', module: 'insurance', label: 'Tiers payant (IPM)', icon: 'shield', component: () => import('./views/InsuranceView.vue') },
  { path: 'customer-orders', parent: 'clients', module: 'custorders', label: 'Commandes clients', icon: 'cart', component: () => import('./views/CustomerOrdersView.vue') },
  { path: 'relances-voeux', parent: 'clients', module: 'relances', label: 'Relances et vœux WhatsApp', icon: 'whatsapp', component: () => import('./views/RelancesView.vue') },
  { accordion: 'audits', label: 'Audits et rapports', icon: 'chart' },
  { path: 'reports', parent: 'audits', module: 'reports', label: 'Rapports', icon: 'chart', component: () => import('./views/ReportsView.vue') },
  { path: 'stats', parent: 'audits', module: 'dashboard', label: 'Statistiques', icon: 'updown', component: () => import('./views/StatsView.vue') },
  { path: 'financial-audit', parent: 'audits', module: 'finaudit', label: 'Audit financier', icon: 'search', component: () => import('./views/FinancialAuditView.vue') },
  { path: 'product-audit', parent: 'audits', module: 'inventory', label: 'Audit des produits', icon: 'eye', component: () => import('./views/ProductAuditView.vue') },
  { path: 'rx-register', parent: 'audits', module: 'rxregister', label: 'Ordonnancier', icon: 'rx', component: () => import('./views/RxRegisterView.vue') },
  { accordion: 'finance', label: 'Finance', icon: 'wallet' },
  { path: 'finance', parent: 'finance', module: 'finance', label: 'Finances', icon: 'chart', component: () => import('./views/FinanceView.vue') },
  { path: 'expenses', parent: 'finance', module: 'expenses', label: 'Dépenses', icon: 'wallet', component: () => import('./views/ExpensesView.vue') },
  { path: 'accounting', parent: 'finance', module: 'accounting', label: 'Comptabilité', icon: 'layers', component: () => import('./views/AccountingView.vue') },
  { accordion: 'pharmacie', label: 'La pharmacie', icon: 'pin' },
  { path: 'duties', parent: 'pharmacie', module: 'help', option: 'duties', label: 'Gardes de la pharmacie', icon: 'calendar', component: () => import('./views/DutiesView.vue') },
  { path: 'position', parent: 'pharmacie', module: 'position', label: 'Position de la pharmacie', icon: 'pin', component: () => import('./views/PositionView.vue') },
  // IGS Dico (public/igs-dico) : médicaments, cours, dictionnaires et bibliothèque pour toute l'équipe ; accès réglé par la
  // console IGS (formule, suspension), l'administration d'IGS Dico est dans la console
  { accordion: 'dico', label: 'IGS Dico', icon: 'book' },
  { path: 'dico/meds', parent: 'dico', module: 'dico', label: 'Médicaments', icon: 'pill', component: DicoView },
  { path: 'dico/subst', parent: 'dico', module: 'dico', label: 'Substitution', icon: 'swap', component: DicoView },
  { path: 'dico/patho', parent: 'dico', module: 'dico', label: 'Pathologies', icon: 'steth', component: DicoView },
  { path: 'dico/cours', parent: 'dico', module: 'dico', label: 'Cours', icon: 'grad', component: DicoView },
  { path: 'dico/lang', parent: 'dico', module: 'dico', label: 'Dictionnaire des langues', icon: 'globe', component: DicoView },
  { path: 'dico/anat', parent: 'dico', module: 'dico', label: 'Anatomie', icon: 'body', component: DicoView },
  { path: 'dico/lib', parent: 'dico', module: 'dico', label: 'Bibliothèque', icon: 'book', component: DicoView },
  // pages ouvertes par un onglet d'une autre (hors menu)
  { path: 'quotes', module: 'quotes', label: 'Proformas (devis)', icon: 'bill', hide: true, component: () => import('./views/QuotesView.vue') },
  { path: 'supply', module: 'purchases', option: 'supply', label: 'Approvisionnement', icon: 'truck', hide: true, component: () => import('./views/SupplyView.vue') },
  { path: 'purchases', module: 'purchases', label: 'Achats', icon: 'cart', hide: true, component: () => import('./views/PurchasesView.vue') },
  { sec: 'Personnel' },
  { path: 'me', module: 'me', label: 'Mon espace', icon: 'user', component: () => import('./views/MeView.vue') },
  { path: 'messages', module: 'messages', label: 'Messagerie', icon: 'mail', component: () => import('./views/MessagesView.vue') },
  // menu déroulant (accordéon) : les pages qui portent parent: 'adminassist' s'affichent dessous
  { accordion: 'adminassist', label: 'Assistance administrative', icon: 'brief' },
  { path: 'scanner', parent: 'adminassist', module: 'admindocs', label: 'Scanner de documents', icon: 'scan', component: () => import('./views/ScannerView.vue') },
  { path: 'letterhead', parent: 'adminassist', module: 'admindocs', label: 'Papier à en-tête', icon: 'letterhead', component: () => import('./views/LetterheadView.vue') },
  { path: 'letters', parent: 'adminassist', module: 'admindocs', label: 'Modèles de lettres', icon: 'doc', component: () => import('./views/LettersView.vue') },
  { path: 'pdf-sign', parent: 'adminassist', module: 'admindocs', label: 'Cachet et signature PDF', icon: 'stamp', component: () => import('./views/PdfSignView.vue') },
  { path: 'documents', parent: 'adminassist', module: 'documents', label: 'Documents utiles', icon: 'print', component: () => import('./views/DocumentsView.vue') },
  { path: 'cards', parent: 'adminassist', module: 'cards', label: 'Cartes de visite', icon: 'users', component: () => import('./views/CardsView.vue') },
  { path: 'mail-register', module: 'mailreg', label: 'Courrier', icon: 'mail', component: () => import('./views/MailRegisterView.vue') },
  { path: 'hr', module: 'hrspace', label: 'Espace RH', icon: 'users', component: () => import('./views/HrView.vue') },
  { path: 'clock', module: 'clock', label: 'Pointage', icon: 'clock', component: () => import('./views/ClockView.vue') },
  { sec: 'Administration' },
  { path: 'supervision', module: 'supervision', label: 'Supervision', icon: 'monitor', component: () => import('./views/SupervisionView.vue') },
  { path: 'import-export', module: 'importexport', label: 'Import / Export', icon: 'updown', group: 'admin', bottom: true, component: () => import('./views/ImportExportView.vue') },
  { path: 'migration', module: 'users', label: 'Migration des données', icon: 'upload', group: 'admin', bottom: true, component: () => import('./views/MigrationRequestView.vue') },
  { path: 'users', module: 'users', label: 'Utilisateurs', icon: 'shield', group: 'admin', bottom: true, component: () => import('./views/UsersView.vue') },
  { path: 'lists', module: 'lists', label: 'Listes', icon: 'list', group: 'admin', bottom: true, component: () => import('./views/ListsView.vue') },
  { path: 'settings', module: 'settings', label: 'Paramètres', icon: 'gear', group: 'admin', bottom: true, component: () => import('./views/SettingsView.vue') },
  { path: 'offline', module: 'offline', label: 'Caisse hors ligne', icon: 'refresh', group: 'admin', bottom: true, component: () => import('./views/OfflineView.vue') },
  { path: 'audit', module: 'audit', label: 'Journal d\'audit', icon: 'search', group: 'admin', bottom: true, component: () => import('./views/AuditView.vue') },
  { sec: 'Aide et support' },
  { path: 'admin', module: 'help', label: 'Administration', icon: 'shield', bottom: true, component: () => import('./views/AdminView.vue') },
  { path: 'assistant', module: 'help', option: 'ai', label: 'Assistant IA', icon: 'sparkle', bottom: true, component: () => import('./views/AssistantView.vue') },
  { path: 'support', module: 'help', label: 'Aide et support', icon: 'whatsapp', bottom: true, component: () => import('./views/SupportView.vue') },
  { path: 'help', module: 'help', label: 'Mode d\'emploi', icon: 'help', bottom: true, component: () => import('./views/HelpView.vue') }
];

/**
 * Onglets du menu : le titulaire a Officine et RH, un compte au seul profil RH n'a que RH, les autres n'ont que
 * l'officine (leur page Mon espace y est, rubrique Personnel). Connecté par l'onglet « Personnel » de la page de
 * connexion : Mon espace seul, sans retour possible vers l'officine (il faut se déconnecter).
 */
export function spacesFor(session) {
  if (session.space === 'me') return ['me'];
  const roles = (session.permissions && session.permissions.roles) || [];
  const rh = session.has('hrspace') && (session.isAdmin || roles.includes('RH'));
  if (rh && !session.isAdmin && roles.length && roles.every((r) => r === 'RH')) return ['rh'];
  return rh ? ['office', 'rh'] : ['office'];
}
/** Pages ouvertes à une connexion par l'onglet « Personnel » (Mon espace et sa messagerie). */
export const ME_PATHS = ['/me', '/messages'];

export function homeFor(session) {
  if (session.space === 'me') return '/me';
  if (spacesFor(session)[0] === 'rh') return '/hr';
  if (session.has('pos')) return '/pos';
  if (session.has('kot')) return '/dispensing';
  if (session.has('dashboard')) return '/dashboard';
  // gérant de dépôt : sa caisse et son stock sont dans l'écran Dépôts
  if (session.has('depots')) return '/depots';
  return '/me';
}

