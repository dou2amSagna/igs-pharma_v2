// Connexion, session, paramètres de la pharmacie, listes et appels de fond du menu.
import { route } from '../registry.js';
import { java, registeredDeviceId, withToken, refreshToken } from '../http.js';
import { permissionsFromMe, userFromMe } from '../permissions.js';
import { settingsCache } from '../settings.js';
import { dt } from '../mappers.js';

// Assistance IGS (bouton WhatsApp, téléphone, mail) : réglée au déploiement du front
const ENV = (import.meta.env || {});
export const SUPPORT = {
  name: ENV.VITE_SUPPORT_NAME || 'Assistance IGS Pharma',
  whatsapp: ENV.VITE_SUPPORT_WHATSAPP || '',
  phone: ENV.VITE_SUPPORT_PHONE || '',
  email: ENV.VITE_SUPPORT_EMAIL || '',
  hours: ENV.VITE_SUPPORT_HOURS || 'Lundi au samedi, 8 h - 20 h'
};

/** Session complète au format du front après connexion ou renouvellement. */
export async function sessionFromToken(token) {
  return withToken(token.accessToken, async () => {
    const me = token.user || await java.get('/auth/me');
    const settings = await settingsCache.load(true).catch(() => settingsCache.defaults());
    // IGS Dico suspendu par la console (pharmacie ou utilisateur) : le menu « IGS Dico » n'apparaît pas
    const dico = await java.get('/dico/access').catch(() => null);
    const disabled = dico && dico.enabled === false ? ['dico'] : [];
    return { token: token.accessToken, expiresAt: token.expiresAt, user: userFromMe(me), permissions: permissionsFromMe(me, disabled), settings };
  });
}

// IGS Dico : accès de l'utilisateur connecté (formule, suspension, niveau des contenus), relu à chaque ouverture
route('GET', '/dico/access', () => java.get('/dico/access'));

route('POST', '/auth/login', async ({ body }) => {
  const t = await java.post('/auth/login', {
    tenantCode: String(body.tenantCode || '').trim().toUpperCase(),
    username: String(body.username || '').trim(),
    password: body.password,
    channel: body.channel || 'WEB',
    deviceId: registeredDeviceId() || undefined
  }, { noRefresh: true });
  return sessionFromToken(t);
});

// Onglet « Personnel » de la connexion : mêmes identifiants (pharmacie, identifiant, mot de passe) que /auth/login,
// seule la page d'arrivée change (Mon espace)

/**
 * Validation d'un responsable pour une action sensible (prix modifié, remise, annulation) : identifiant + PIN du
 * responsable, qui doit lui-même avoir le droit demandé. Renvoie un jeton à joindre à la vente (valable quelques minutes).
 */
route('POST', '/auth/approval', async ({ body }) => {
  const r = await java.post('/auth/approvals', { username: String(body.username || '').trim(), pin: String(body.pin || ''), permission: body.permission });
  return { token: r.approvalToken, approverName: r.approverName, expiresAt: r.expiresAt };
});

route('POST', '/auth/logout', async () => { await java.post('/auth/logout', {}, { noRefresh: true }).catch(() => {}); return {}; });

route('GET', '/auth/me', async () => {
  const me = await java.get('/auth/me');
  return { user: userFromMe(me), permissions: permissionsFromMe(me) };
});

// changement du mot de passe ; le jeton est ensuite renouvelé : tant que le mot de passe était provisoire, il ne portait aucun droit
route('POST', '/password', async ({ body }) => {
  await java.post('/auth/change-password', { currentPassword: body.oldPassword ?? body.currentPassword, newPassword: body.newPassword });
  const token = await refreshToken();
  const me = await java.get('/auth/me');
  return { token, user: userFromMe(me), permissions: permissionsFromMe(me) };
});

route('GET', '/health', async () => ({}));

// Avant connexion : le serveur v2 ne publie pas les réglages d'une pharmacie (nom et logo affichés après connexion)
route('GET', '/public/settings', async () => ({ data: {} }));
route('GET', '/tenant/info', async ({ query }) => ({ tenant: { code: String(query.code || '').toUpperCase(), name: '' } }));

// copie : l'écran Paramètres modifie ses champs en place ; s'il tenait l'objet du cache, l'enregistrement comparait
// la fiche avec elle-même, ne voyait aucun changement et n'envoyait rien au serveur (nom, adresse, e-mail…)
route('GET', '/settings', async () => ({ data: { ...(await settingsCache.load(true)) } }));

// Listes paramétrables (formes, unités de détail, motifs…) : listes de référence du backend
const LIST_TYPES = { Unit: 'RETAIL_UNIT', Form: 'FORM', AdjustmentReason: 'ADJUSTMENT_REASON', Rubric: 'RUBRIC', Team: 'TEAM' };
route('GET', '/lists', async () => {
  const grouped = {};
  const rows = [];
  await Promise.all(Object.entries(LIST_TYPES).map(async ([front, type]) => {
    const vals = await java.get('/catalog/reference-values', { listType: type }).catch(() => []);
    grouped[front] = vals.filter((v) => v.active !== false).map((v) => v.label);
    vals.forEach((v) => rows.push({ ListID: v.id, ListType: front, ListValue: v.label, SortOrder: v.sortOrder, Status: v.active === false ? 'Inactive' : 'Active', Code: v.code }));
  }));
  return { rows, grouped };
});

// Appels de fond du menu : fonctions de la plateforme Node pas (encore) portées en v2 -> réponses vides
route('GET', '/announcements', async () => ({ rows: [] }));
route('POST', '/announcements/:id/hide', async () => ({}));
route('GET', '/terms/pending', async () => ({ terms: null }));
route('POST', '/terms/sign', async () => ({}));
route('GET', '/security/alerts', async () => ({ rows: [] }));
route('POST', '/security/answer', async () => ({}));

// Aide et support : coordonnées de l'assistance IGS (WhatsApp conservé) ; tickets non portés en v2
route('GET', '/support/info', async () => ({ ...SUPPORT, categories: ['Caisse', 'Stock', 'Achats', 'Comptes', 'Autre'], priorities: ['Normale', 'Urgente'] }));
/* Notifications du serveur pour l'utilisateur connecté (prix modifié en caisse, écart de caisse...) */
route('GET', '/notifications/list', async () => {
  const [page, count] = await Promise.all([java.get('/notifications', { size: 15 }), java.get('/notifications/unread-count')]);
  return {
    unread: Number(count && count.count) || 0,
    rows: (page.content || []).map((n) => ({ id: n.id, type: n.messageType, title: n.title, body: n.body || '', link: n.link || '', read: !!n.readAt, at: dt(n.createdAt) }))
  };
});
route('POST', '/notifications/read-all', async () => { await java.post('/notifications/read-all'); return {}; });
route('POST', '/notifications/:id/read', async ({ params }) => { await java.post('/notifications/' + params.id + '/read'); return {}; });

route('GET', '/support/unread', async () => {
  const r = await java.get('/notifications/unread-count').catch(() => null);
  return { unread: 0, notifications: r && typeof r === 'object' ? (r.count ?? r.unread ?? 0) : Number(r) || 0 };
});
