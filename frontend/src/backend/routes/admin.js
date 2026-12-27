// Administration : utilisateurs et profils, journal d'audit, listes paramétrables, paramètres de la pharmacie.
import { route } from '../registry.js';
import { java, call } from '../http.js';
import { dt, alias, realId } from '../mappers.js';
import { settingsCache } from '../settings.js';
import { useUi } from '../../stores/ui.js';

const list = (r) => (Array.isArray(r) ? r : (r && r.content) || []);
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

/** Mot de passe provisoire généré par le serveur : montré une seule fois au titulaire. */
async function showTemporary(username, r) {
  if (!r || !r.temporaryPassword) {
    if (r && r.emailSent) await useUi().ask({ title: 'Compte ' + username, icon: 'check', message: 'Un e-mail avec un mot de passe provisoire a été envoyé à l\'utilisateur.', buttons: [{ label: 'OK', value: true, cls: 'primary' }] });
    return;
  }
  const u = r.user || {};
  let phone = String(u.whatsapp || u.phone || '').replace(/[^\d]/g, '').replace(/^00/, '');
  if (phone.length === 9 && /^[37]/.test(phone)) phone = '221' + phone;
  const until = r.temporaryPasswordExpiresAt ? ' (valable jusqu\'au ' + new Date(r.temporaryPasswordExpiresAt).toLocaleString('fr-FR') + ')' : '';
  const choice = await useUi().ask({
    title: 'Mot de passe provisoire', icon: 'lock',
    message: `Identifiant : <b>${esc(username)}</b><br>Mot de passe provisoire : <b style="font-size:18px;letter-spacing:1px">${esc(r.temporaryPassword)}</b><br><br>`
      + (r.whatsappSent ? 'Les accès partent automatiquement sur son WhatsApp (message IGS Pharma). ' : '')
      + (r.emailSent ? `Un e-mail a aussi été mis en file d'envoi vers ${esc(u.email || '')}.` + (r.whatsappSent ? '' : ' S\'il n\'arrive pas, envoyez-le par WhatsApp.') : (r.whatsappSent ? '' : 'Communiquez-le à l\'utilisateur, par exemple par WhatsApp.'))
      + ` Il devra le changer à sa première connexion${until}.`,
    buttons: [{ label: 'Envoyer par WhatsApp', value: 'wa', cls: 'secondary' }, { label: 'C\'est noté', value: true, cls: 'primary' }]
  });
  if (choice === 'wa') {
    const text = [`Bonjour ${u.firstName || ''},`, 'Votre compte IGS Pharma :', `Identifiant : ${username}`, `Mot de passe provisoire : ${r.temporaryPassword}`,
      'Il vous sera demandé de le changer à la première connexion.', `Connexion : ${location.origin}/login`].join('\n');
    window.open('https://wa.me/' + phone + '?text=' + encodeURIComponent(text), '_blank', 'noopener');
  }
}

/* ------------------------------------------------------------------ utilisateurs */
let rolesCache = null;
async function roles() { if (!rolesCache) rolesCache = list(await java.get('/roles')); return rolesCache; }
const STATUS = { ACTIVE: 'Active', SUSPENDED: 'Inactive', DISABLED: 'Inactive', LOCKED: 'Inactive' };

function userRow(u) {
  const role = (u.roles || [])[0];
  return {
    UserID: alias(u.username, u.id), UserUUID: u.id, Name: [u.firstName, u.lastName].filter(Boolean).join(' '), FirstName: u.firstName, LastName: u.lastName, Username: u.username,
    Email: u.email || '', Phone: u.phone || '', WhatsApp: u.whatsapp || '', Team: u.team || '', JobTitle: u.jobTitle || '', Matricule: u.matricule || '',
    Role: role ? role.name : '', RoleID: role ? role.id : '', Profile: role ? role.code : '', Roles: (u.roles || []).map((r) => r.name).join(', '),
    RoleIDs: (u.roles || []).map((r) => r.id), Owner: (u.roles || []).some((r) => r.code === 'TITULAIRE'),
    Status: STATUS[u.status] || u.status, LastLogin: dt(u.lastLoginAt), CreatedAt: dt(u.createdAt), AvatarURL: u.avatarMediaId ? '/api/v1/media/' + u.avatarMediaId + '/content' : '',
    MustChangePassword: u.mustChangePassword ? 'YES' : 'NO', OpenShift: false, SeesPayroll: 'NO', ManagesStaff: 'NO', CanCash: 'NO'
  };
}
const splitName = (name) => { const p = String(name || '').trim().split(/\s+/); return p.length > 1 ? { firstName: p.slice(0, -1).join(' '), lastName: p[p.length - 1] } : { firstName: p[0] || '', lastName: p[0] || '' }; };

route('GET', '/users', async () => {
  rolesCache = null;
  const [users, rs] = await Promise.all([java.all('/users', {}, 100, 5), roles()]);
  // droits individuels de chacun (badge « Droits » de l'écran Équipe et droits)
  const ov = await Promise.all(users.map((u) => java.get('/users/' + u.id + '/permission-overrides').catch(() => [])));
  return {
    rows: users.map((u, i) => ({ ...userRow(u), Overrides: list(ov[i]) })),
    roles: rs.map((r) => r.name),
    roleList: rs.map((r) => ({ id: r.id, code: r.code, name: r.name, permissions: r.permissions || [] }))
  };
});

/* ---------------------------------------------- équipe et droits (le titulaire crée les comptes, profils et droits) */
let catalogCache = null;
route('GET', '/users/rights/catalog', async () => {
  if (!catalogCache) catalogCache = list(await java.get('/permissions'));
  return { rows: catalogCache };
});
route('GET', '/users/:id/rights', async ({ params }) => ({ rows: list(await java.get('/users/' + realId(params.id) + '/permission-overrides')) }));
// changer le profil : les droits du nouveau profil s'appliquent à la prochaine connexion de la personne
route('PUT', '/users/:id/role', async ({ params, body }) => {
  const u = await java.put('/users/' + realId(params.id) + '/roles', { roleIds: [body.RoleID] });
  return userRow(u);
});
// accorder (granted: true) ou retirer (false) un droit par rapport au profil
route('POST', '/users/:id/rights', async ({ params, body }) =>
  java.post('/users/' + realId(params.id) + '/permission-overrides', { permissionCode: body.code, granted: !!body.granted }));
// revenir au droit du profil
route('DELETE', '/users/:id/rights/:oid', async ({ params }) => {
  await java.del('/users/' + realId(params.id) + '/permission-overrides/' + params.oid);
  return {};
});

route('POST', '/users', async ({ body }) => {
  const rs = await roles();
  const role = body.NewRoleID ? rs.find((r) => r.id === body.NewRoleID) : rs.find((r) => r.name === body.Role || r.code === body.Role);
  const { firstName, lastName } = body.FirstName ? { firstName: body.FirstName, lastName: body.LastName } : splitName(body.Name);
  const info = { firstName, lastName, email: body.Email || null, phone: body.Phone || null, whatsapp: body.WhatsApp || null, matricule: body.Matricule || null, jobTitle: body.JobTitle || null, team: body.Team || null, language: null };
  const uid = body.UserID ? realId(body.UserID) : null;
  if (uid) {
    await java.put('/users/' + uid, info);
    if (role && role.id !== body.RoleID) await java.put('/users/' + uid + '/roles', { roleIds: [role.id] });
    if (body.Status === 'Inactive') await java.post('/users/' + uid + '/suspend', {}).catch(() => {});
    return { id: uid, mode: 'updated' };
  }
  // nouveau compte créé par le titulaire (ou un délégué) : mot de passe provisoire montré une fois, envoi par WhatsApp possible
  if (!role) throw new Error('Choisissez le profil de la personne.');
  const username = String(body.Username || '').trim().toLowerCase();
  if (!/^[a-z0-9._-]{3,60}$/.test(username)) throw new Error('Identifiant : 3 caractères au moins, lettres sans accent, chiffres, point, tiret ou souligné.');
  const r = await java.post('/users', { username, ...info, roleIds: [role.id] });
  await showTemporary(r.user.username, r);
  return { id: r.user.id, mode: 'created' };
});

// réinitialisation : le serveur génère un mot de passe provisoire (le mot de passe saisi n'est pas utilisé)
route('POST', '/users/:id/password', async ({ params }) => {
  const r = await java.post('/users/' + params.id + '/reset-password', {});
  await showTemporary(r.user.username, r);
  return {};
});

route('POST', '/users/:id/toggle', async ({ params }) => {
  const u = await java.get('/users/' + params.id);
  const active = u.status === 'ACTIVE';
  await java.post('/users/' + params.id + (active ? '/suspend' : '/activate'), {});
  return { status: active ? 'Inactive' : 'Active' };
});

/* ------------------------------------------------------------------ journal d'audit */
route('GET', '/modules/audit', async ({ query }) => {
  const max = Math.min(Number(query.limit) || 2000, 5000);
  const rows = await java.all('/audit', {}, 200, Math.ceil(max / 200));
  return {
    rows: rows.slice(0, max).map((a, i) => ({
      AuditID: a.id || i, Timestamp: dt(a.occurredAt || a.createdAt || a.at), Username: a.actorName || a.actor || a.username || '', Role: a.actorType || '',
      Action: a.action, Module: a.entityType || '', RecordID: a.entityId || '', Details: a.details ? (typeof a.details === 'string' ? a.details : JSON.stringify(a.details)) : '', IP: a.ipAddress || ''
    }))
  };
});

/* ---------------------------------------------------------------- paramètres */
// Les réglages de la pharmacie (nom, coordonnées, devise, modules) sont gérés depuis la console IGS ; la pharmacie
// règle ses seuils, ses moyens de paiement et le bas de page de ses documents.
route('PUT', '/settings', async ({ body }) => {
  const cur = settingsCache.get();
  const tasks = [];
  // fiche de la pharmacie (serveur : visible sur tous les postes, factures et documents)
  const ID = { BusinessName: 'name', LegalName: 'legalName', TaxID: 'ninea', RCCM: 'rcNumber', Address: 'address', City: 'city', Phone: 'phone', Email: 'email', Website: 'website' };
  const txt = (v) => String(v ?? '').trim();
  if (Object.keys(ID).some((k) => body[k] !== undefined && txt(body[k]) !== txt(cur[k]))) {
    const idBody = {};
    Object.entries(ID).forEach(([k, f]) => { idBody[f] = txt(body[k] !== undefined ? body[k] : cur[k]) || null; });
    if (!idBody.name) throw new Error('Le nom de la pharmacie est obligatoire.');
    tasks.push(java.put('/settings/pharmacy', idBody));
  }
  if (['NearExpiryDays', 'ExpiryRiskDays', 'OrderCoverDays', 'OrderHistoryDays', 'DormantMonths', 'ReturnExpiryMonths'].some((k) => body[k] !== undefined)) {
    const months = (v, max) => Math.max(1, Math.min(max, Math.round(Number(v)) || 6));
    tasks.push(java.put('/settings/thresholds', {
      expiryWarningDays: Number(body.NearExpiryDays ?? cur.NearExpiryDays) || 90, expiryRiskDays: Number(body.ExpiryRiskDays ?? cur.ExpiryRiskDays) || 30,
      orderCoverDays: Number(body.OrderCoverDays ?? cur.OrderCoverDays) || 15, orderHistoryDays: Number(body.OrderHistoryDays ?? cur.OrderHistoryDays) || 60,
      dormantMonths: months(body.DormantMonths ?? cur.DormantMonths, 36), returnExpiryMonths: months(body.ReturnExpiryMonths ?? cur.ReturnExpiryMonths, 24)
    }));
  }
  // représentant légal et mention au-dessus de la signature : serveur (tous les postes, tous les documents)
  // comparé à la valeur du serveur (et non à l'ancienne valeur du poste, qui part ainsi au serveur au premier enregistrement)
  const srvSig = cur.BrandingOnServer || {};
  if ((body.OwnerName !== undefined && txt(body.OwnerName) !== txt(srvSig.ownerName)) || (body.SignatureLabel !== undefined && txt(body.SignatureLabel) !== txt(srvSig.signatureLabel))) {
    tasks.push(java.put('/settings/branding/signature-text', { ownerName: txt(body.OwnerName ?? cur.OwnerName) || null, signatureLabel: txt(body.SignatureLabel ?? cur.SignatureLabel) || null }));
  }
  if (body.ReceiptFooterText !== undefined && body.ReceiptFooterText !== cur.ReceiptFooterText) {
    tasks.push(java.put('/settings/documents', { footerText: body.ReceiptFooterText, documentColor: cur.DocumentColor || null }).catch(() => null));
  }
  if (body.CardPaymentEnabled !== undefined && body.CardPaymentEnabled !== cur.CardPaymentEnabled) {
    const card = (cur.PaymentMethods || []).find((m) => m.method === 'CARD');
    tasks.push(java.put('/settings/payment-methods/CARD', { active: body.CardPaymentEnabled === 'YES', feePct: card ? card.feePct : 0 }));
  }
  if (body.DutyAlertDays !== undefined && String(body.DutyAlertDays) !== String(cur.DutyAlertDays)) {
    tasks.push(java.put('/duties/alert-days', { alertDays: Math.max(0, Math.min(30, Number(body.DutyAlertDays) || 0)) }));
  }
  await Promise.all(tasks);
  // réglages d'affichage propres au poste (non gérés par le serveur v2) : gardés sur ce navigateur
  // logo, signature, cachet, signataire : gardés sur le serveur, jamais recopiés sur le poste
  try {
    const keep = { ...JSON.parse(localStorage.getItem('igs-local-settings') || '{}'), ...body };
    ['BrandingOnServer', 'OwnerName', 'SignatureLabel', 'DocDesign'].forEach((k) => delete keep[k]);
    // image du serveur : jamais recopiée ; ancienne image du poste : gardée tant que le serveur n'en a pas
    ['LogoImageURL', 'SignatureImageURL', 'StampImageURL'].forEach((k) => { if (String(keep[k] || '').includes('/api/v1/public/branding/')) delete keep[k]; });
    localStorage.setItem('igs-local-settings', JSON.stringify(keep));
  } catch (e) { /* stockage indisponible */ }
  const data = await settingsCache.load(true);
  return { data, settings: data };
});

/* ------------------------------------------------- logo, signature et cachet (Administration › Organisation) */
const IMAGE_KIND = { logo: 'logo', signature: 'signature', stamp: 'stamp' };
const LEGACY_KEY = { logo: 'LogoImageURL', signature: 'SignatureImageURL', stamp: 'StampImageURL' };
/** Ancienne valeur gardée sur ce poste seulement : retirée, le serveur fait foi. */
function dropLocal(kind) {
  try { const l = JSON.parse(localStorage.getItem('igs-local-settings') || '{}'); delete l[LEGACY_KEY[kind]]; localStorage.setItem('igs-local-settings', JSON.stringify(l)); } catch (e) { /* stockage indisponible */ }
}
route('POST', '/settings/branding-image', async ({ body }) => {
  const kind = IMAGE_KIND[body.kind];
  if (!kind) throw new Error('Image inconnue.');
  const bin = atob(String(body.base64 || '').replace(/^data:[^,]*,/, ''));
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  const form = new FormData();
  form.append('file', new Blob([bytes], { type: body.type || 'image/png' }), body.name || kind + '.png');
  await call('POST', '/settings/branding/' + kind, undefined, { form });
  dropLocal(body.kind);
  return { data: await settingsCache.load(true) };
});
route('DELETE', '/settings/branding-image/:kind', async ({ params }) => {
  const kind = IMAGE_KIND[params.kind];
  if (!kind) throw new Error('Image inconnue.');
  await java.del('/settings/branding/' + kind);
  dropLocal(params.kind);
  return { data: await settingsCache.load(true) };
});

/* ------------------------------------------------- relevés de conservation */
// Types de relevés (températures, humidité, compteur Woyofal) : plage autorisée, actif, saisie obligatoire à la clôture.
const bound = (v) => (v === '' || v === null || v === undefined || !Number.isFinite(Number(v)) ? null : Number(v));
route('GET', '/settings/reading-types', async () => ({ rows: await java.get('/readings/types') }));
route('PUT', '/settings/reading-types/:id', async ({ params, body }) => ({
  type: await java.put('/readings/types/' + params.id, {
    label: String(body.label || '').trim(), unit: String(body.unit || '').trim(), minValue: bound(body.minValue), maxValue: bound(body.maxValue),
    requiredAtClose: !!body.requiredAtClose, active: !!body.active
  })
}));
