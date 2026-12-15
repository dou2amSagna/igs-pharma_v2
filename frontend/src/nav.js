// Menu de l'application : chaque page = un module de droits (meta.module), comme dans l'ancienne version.
export const NAV = [
  { sec: 'Opérations' },
  { path: 'pos', module: 'pos', label: 'Caisse / Dispensation', icon: 'pos', component: () => import('./views/PosView.vue') },
  { path: 'orders', module: 'orders', label: 'Commandes en attente', icon: 'hold', component: () => import('./views/OrdersView.vue') },
  { path: 'counters', module: 'tables', label: 'Comptoirs', icon: 'table', component: () => import('./views/CountersView.vue') },
  { path: 'dispensing', module: 'kot', label: 'File de dispensation', icon: 'kot', component: () => import('./views/DispensingView.vue') },
  { path: 'bills', module: 'bills', label: 'Factures et proformas', icon: 'bill', component: () => import('./views/BillsHubView.vue') },
  { path: 'manual-invoices', module: 'bills', label: 'Factures manuelles', icon: 'edit', component: () => import('./views/ManualInvoicesView.vue') },
  { path: 'quotes', module: 'quotes', label: 'Proformas (devis)', icon: 'bill', hide: true, component: () => import('./views/QuotesView.vue') },
  { path: 'depots', module: 'depots', label: 'Dépôts', icon: 'store', component: () => import('./views/DepotsView.vue') },
  { path: 'customer-orders', module: 'custorders', label: 'Commandes clients', icon: 'cart', component: () => import('./views/CustomerOrdersView.vue') },
  { path: 'duties', module: 'help', option: 'duties', label: 'Gardes de la pharmacie', icon: 'calendar', component: () => import('./views/DutiesView.vue') },
  { path: 'rx-register', module: 'rxregister', label: 'Ordonnancier', icon: 'rx', component: () => import('./views/RxRegisterView.vue') },
  { path: 'position', module: 'position', label: 'Position de la pharmacie', icon: 'pin', component: () => import('./views/PositionView.vue') },
  { sec: 'Analyse' },
  { path: 'dashboard', module: 'dashboard', label: 'Tableau de bord', icon: 'dash', component: () => import('./views/DashboardView.vue') },
  { path: 'stats', module: 'dashboard', label: 'Statistiques', icon: 'updown', component: () => import('./views/StatsView.vue') },
  { path: 'reports', module: 'reports', label: 'Rapports', icon: 'chart', component: () => import('./views/ReportsView.vue') },
  { sec: 'Catalogue & stock' },
  { path: 'products', module: 'products', label: 'Produits', icon: 'box', component: () => import('./views/ProductsView.vue') },
  { path: 'inventory', module: 'inventory', label: 'Gestion des stocks', icon: 'layers', component: () => import('./views/InventoryView.vue') },
  { path: 'inventories', module: 'inventories', label: 'Inventaires', icon: 'list', component: () => import('./views/InventoriesView.vue') },
  { path: 'product-audit', module: 'inventory', label: 'Audit des produits', icon: 'eye', component: () => import('./views/ProductAuditView.vue') },
  { path: 'requested', module: 'requests', label: 'Produits demandés', icon: 'list', component: () => import('./views/RequestsView.vue') },
  { path: 'procurement', module: 'purchases', option: 'supply', label: 'Approvisionnement', icon: 'truck', props: { part: 'supply' }, component: () => import('./views/ProcurementView.vue') },
  { path: 'purchasing', module: 'purchases', label: 'Achat - BL', icon: 'cart', props: { part: 'purchases' }, component: () => import('./views/ProcurementView.vue') },
  { path: 'pharmaml', module: 'pharmaml', label: 'Pharma ML (répartiteurs)', icon: 'network', component: () => import('./views/PharmaMlView.vue') },
  { path: 'supply', module: 'purchases', option: 'supply', label: 'Approvisionnement', icon: 'truck', hide: true, component: () => import('./views/SupplyView.vue') },
  { path: 'purchases', module: 'purchases', label: 'Achats', icon: 'cart', hide: true, component: () => import('./views/PurchasesView.vue') },
  { path: 'suppliers', module: 'suppliers', label: 'Fournisseurs', icon: 'truck', component: () => import('./views/SuppliersView.vue') },
  { sec: 'Clients & finances' },
  { path: 'customers', module: 'customers', label: 'Clients', icon: 'users', component: () => import('./views/CustomersView.vue') },
  { path: 'customer-credits', module: 'credits', label: 'Crédits clients', icon: 'wallet', component: () => import('./views/CustomerCreditsView.vue') },
  { path: 'insurance', module: 'insurance', label: 'Tiers payant (IPM)', icon: 'shield', component: () => import('./views/InsuranceView.vue') },
  { path: 'finance', module: 'finance', label: 'Finances', icon: 'chart', component: () => import('./views/FinanceView.vue') },
  { path: 'expenses', module: 'expenses', label: 'Dépenses', icon: 'wallet', component: () => import('./views/ExpensesView.vue') },
  { path: 'accounting', module: 'accounting', label: 'Comptabilité', icon: 'layers', component: () => import('./views/AccountingView.vue') },
  { path: 'financial-audit', module: 'finaudit', label: 'Audit financier', icon: 'search', component: () => import('./views/FinancialAuditView.vue') },
  { path: 'shifts', module: 'shifts', label: 'Caisse & sessions', icon: 'clock', component: () => import('./views/ShiftsView.vue') },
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

export function homeFor(session) {
  if (session.has('pos')) return '/pos';
  if (session.has('kot')) return '/dispensing';
  if (session.has('dashboard')) return '/dashboard';
  // gérant de dépôt : sa caisse et son stock sont dans l'écran Dépôts
  if (session.has('depots')) return '/depots';
  return '/me';
}

