// Droits du backend Java (permissions « domaine:action » et profils IGS) traduits en modules du menu du front.
//
// Profils IGS v2 : TITULAIRE (accès total), ASSISTANT, CAISSIER, COMPTABLE, RH, STAGIAIRE.
// Le titulaire est « admin » côté front ; pour les autres, chaque module est ouvert par une permission Java.

// module du front -> permissions Java qui l'ouvrent (lecture) ; WRITE : permissions qui autorisent la modification
const READ = {
  pos: ['pos:sell'],
  orders: ['pos:sell'],
  tables: ['pos:sell'],
  kot: ['pos:sell'],
  bills: ['pos:sell', 'finance:read'],
  quotes: ['pos:sell'],
  custorders: ['pos:sell'],
  // avoirs clients (produit payé d'avance) : toute caisse ; promotions : lecture caisse et catalogue, création catalogue
  avoirs: ['pos:sell'],
  promos: ['catalog:read', 'pos:sell'],
  // relances des débiteurs, vœux et annonces WhatsApp ; fiche client et IPM (relevés, versements, reçus)
  relances: ['credit:manage'],
  clientfile: ['credit:manage'],
  rayons: ['catalog:read'],
  // boutique en ligne : commandes des clients (caisse) ; réglages et produits en ligne (shop:manage)
  shop: ['shop:orders', 'shop:manage'],
  rxregister: ['rx:validate', 'report:regulatory'],
  dashboard: ['finance:read', 'stock:read'],
  reports: ['finance:read', 'report:regulatory'],
  products: ['catalog:read'],
  inventory: ['stock:read'],
  inventories: ['inventory:count', 'inventory:validate'],
  purchases: ['purchase:manage'],
  suppliers: ['purchase:manage'],
  customers: ['pos:sell', 'credit:manage'],
  // crédits clients : toute caisse voit les dettes et encaisse les remboursements ; accorder un crédit = credit:manage
  credits: ['pos:sell', 'credit:manage'],
  insurance: ['credit:manage', 'finance:read'],
  finance: ['finance:read'],
  expenses: ['finance:write'],
  accounting: ['finance:read'],
  finaudit: ['finance:read'],
  shifts: ['cash:session', 'cash:validate'],
  me: [],
  messages: [],
  cards: [],
  documents: [],
  // outils de l'officine : position et assistance administrative (lecture : toute l'équipe), Pharma ML (achats)
  position: [],
  admindocs: [],
  pharmaml: ['purchase:manage'],
  mailreg: ['settings:write', 'hr:manage', 'finance:write'],
  requests: ['pos:sell', 'purchase:manage', 'stock:read'],
  hr: ['hr:manage'],
  hrstaff: ['hr:manage'],
  payview: ['payroll:read', 'payroll:manage'],
  clock: ['attendance:self'],
  importexport: ['import:run', 'export:run'],
  users: ['users:manage'],
  lists: ['settings:write'],
  settings: ['settings:write'],
  offline: ['device:manage', 'pos:sell'],
  audit: ['audit:read'],
  supervision: ['supervision:access'],
  // dépôts : le titulaire les gère tous, le gérant de dépôt n'accède qu'au sien (contrôle fait par le serveur)
  depots: ['depot:manage', 'depot:operate'],
  // IGS Dico (médicaments, cours, dictionnaires, bibliothèque) : toute l'équipe, en lecture
  dico: [],
  help: []
};

const WRITE = {
  pos: ['pos:sell'], orders: ['pos:sell'], tables: ['pos:sell'], kot: ['pos:sell'], bills: ['pos:void'],
  quotes: ['pos:sell'], custorders: ['pos:sell'], avoirs: ['pos:sell'], promos: ['catalog:write'],
  relances: ['credit:manage'], clientfile: ['credit:manage'], rayons: ['catalog:write'], shop: ['shop:manage'], rxregister: ['rx:validate'],
  products: ['catalog:write'], inventory: ['stock:adjust'], inventories: ['inventory:count'],
  purchases: ['purchase:manage'], suppliers: ['purchase:manage'], customers: ['pos:sell', 'credit:manage'],
  credits: ['credit:manage'], insurance: ['credit:manage'], finance: ['finance:write'], expenses: ['finance:write'], accounting: ['finance:write'], finaudit: ['finance:write'],
  shifts: ['cash:session'], me: [], messages: [], cards: [], documents: [], position: ['settings:write', 'rx:validate'], admindocs: ['settings:write', 'rx:validate'], pharmaml: ['purchase:manage'], mailreg: ['settings:write', 'hr:manage', 'finance:write'], requests: ['purchase:manage', 'stock:adjust'], hr: ['hr:manage'], hrstaff: ['hr:manage'], clock: ['attendance:self'],
  importexport: ['import:run'], users: ['users:manage'], lists: ['settings:write'], settings: ['settings:write'],
  offline: ['device:manage'], supervision: ['supervision:access'], depots: ['depot:manage', 'depot:operate']
};

// profil Java -> rôle et profil du front (libellés et comportements de l'ancien backend)
const ROLE = {
  TITULAIRE: { role: 'Admin', profile: 'owner' },
  ASSISTANT: { role: 'Pharmacist', profile: 'pharmacist' },
  CAISSIER: { role: 'Cashier', profile: 'cashier' },
  COMPTABLE: { role: 'Accountant', profile: 'accountant' },
  RH: { role: 'Manager', profile: 'manager' },
  STAGIAIRE: { role: 'Pharmacist', profile: 'pharmacist' },
  GERANT_DEPOT: { role: 'Depot', profile: 'depot' }
};

export function roleOf(roles = []) {
  for (const code of ['TITULAIRE', 'ASSISTANT', 'RH', 'COMPTABLE', 'CAISSIER', 'STAGIAIRE', 'GERANT_DEPOT']) {
    if (roles.includes(code)) return { code, ...ROLE[code] };
  }
  return { code: roles[0] || '', role: 'Viewer', profile: 'viewer' };
}

/** Droits au format du front ({ admin, modules, writes, ... }) à partir de la réponse /auth/me. */
export function permissionsFromMe(me, disabled = []) {
  const perms = new Set(me.permissions || []);
  const roles = me.roles || [];
  const r = roleOf(roles);
  const admin = roles.includes('TITULAIRE');
  const has = (list) => list.length === 0 || list.some((p) => perms.has(p));
  const modules = admin ? ['*'] : Object.keys(READ).filter((m) => has(READ[m]));
  const writes = admin ? ['*'] : Object.keys(WRITE).filter((m) => modules.includes(m) && has(WRITE[m]));
  return {
    admin,
    modules,
    writes,
    profile: r.profile,
    // encaisser dans la caisse en cours : tout vendeur ; l'ouvrir ou la clôturer demande cash:session (WRITE.shifts)
    canCash: perms.has('pos:sell') || perms.has('cash:session'),
    seesRevenue: perms.has('finance:read'),
    canVoidRefund: perms.has('pos:void'),
    finance: perms.has('finance:write'),
    javaPermissions: [...perms],
    roles,
    disabled: disabled.slice()
  };
}

/** Utilisateur au format du front. */
export function userFromMe(me) {
  const name = [me.firstName, me.lastName].filter(Boolean).join(' ') || me.username;
  return {
    id: me.id,
    username: me.username,
    name,
    role: roleOf(me.roles || []).role,
    roleCode: roleOf(me.roles || []).code,
    email: me.email || '',
    phone: me.phone || '',
    team: me.team || '',
    avatar: me.avatarMediaId ? '/api/v1/media/' + me.avatarMediaId + '/content' : '',
    tenant: me.tenant || null,
    mustChangePassword: !!me.mustChangePassword
  };
}
