// Console IGS (équipe IGS) : traduction des appels de la console du template vers /api/console/v1 du backend Java.
// Jeton séparé des comptes des pharmacies ; double authentification (TOTP) exigée par le serveur.
import { API_ORIGIN } from '../utils/format.js';
import { qs } from './http.js';
import { dt, day } from './mappers.js';

const BASE = API_ORIGIN + '/api/console/v1';
const KEY = 'igs-console-token';
export const consoleToken = { get: () => { try { return sessionStorage.getItem(KEY) || ''; } catch (e) { return ''; } }, set: (t) => { try { if (t) sessionStorage.setItem(KEY, t); else sessionStorage.removeItem(KEY); } catch (e) { /* stockage indisponible */ } } };
let onExpired = () => {};
export const onConsoleExpired = (fn) => { onExpired = fn; };

async function raw(method, path, body, { noRefresh = false, form = null } = {}) {
  const send = (t) => {
    const headers = t ? { Authorization: 'Bearer ' + t } : {};
    let payload;
    if (form) payload = form;
    else if (body !== undefined) { headers['Content-Type'] = 'application/json'; payload = JSON.stringify(body); }
    return fetch(BASE + path, { method, headers, body: payload, credentials: 'include' }).catch(() => { throw new Error('Impossible de joindre le serveur.'); });
  };
  let res = await send(consoleToken.get());
  if (res.status === 401 && !noRefresh && consoleToken.get()) {
    const r = await fetch(BASE + '/auth/refresh', { method: 'POST', credentials: 'include' }).catch(() => null);
    if (r && r.ok) { consoleToken.set((await r.json()).accessToken); res = await send(consoleToken.get()); }
    if (res.status === 401) { consoleToken.set(''); onExpired(); }
  }
  if (!res.ok) {
    let b = null;
    try { b = await res.json(); } catch (e) { /* sans corps */ }
    const first = b && Array.isArray(b.errors) && b.errors[0];
    const err = new Error((first && first.message) || (b && (b.detail || b.title)) || `Erreur du serveur (${res.status}).`);
    err.status = res.status; err.code = b && b.code;
    throw err;
  }
  if (res.status === 204) return null;
  const type = res.headers.get('content-type') || '';
  return type.includes('json') ? res.json() : res;
}
const c = {
  get: (p, q) => raw('GET', p + qs(q)),
  post: (p, b = {}, o) => raw('POST', p, b, o),
  put: (p, b = {}) => raw('PUT', p, b),
  del: (p) => raw('DELETE', p)
};
/** Accès direct à l'API console Java (écrans Utilisateurs, Rôles, Imports / exports, Profils types). */
export const cj = { ...c, form: (p, form) => raw('POST', p, undefined, { form }) };
/** Téléchargement d'un fichier produit par la console (export, modèle). */
export async function cdownload(path, fallbackName) {
  const res = await raw('GET', path);
  const blob = await res.blob();
  const cd = res.headers.get('content-disposition') || '';
  const name = (cd.match(/filename="?([^";]+)/) || [])[1] || fallbackName;
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob); a.download = name; document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 5000);
}
const pages = async (p, q = {}) => { const out = []; for (let page = 0; page < 20; page++) { const r = await c.get(p, { ...q, page, size: 200 }); const xs = Array.isArray(r) ? r : r.content || []; out.push(...xs); if (Array.isArray(r) || page + 1 >= (r.totalPages || 0)) break; } return out; };

/* ------------------------------------------------------------------ aiguillage */
const ROUTES = [];
const route = (method, pattern, fn) => {
  const keys = [];
  const rx = new RegExp('^' + pattern.replace(/\/:(\w+)/g, (_, k) => { keys.push(k); return '/([^/]+)'; }) + '/?$');
  ROUTES.push({ method, rx, keys, fn });
};
export async function consoleDispatch(method, url, body) {
  const [path, search = ''] = url.split('?');
  const query = Object.fromEntries(new URLSearchParams(search));
  for (const r of ROUTES) {
    if (r.method !== method) continue;
    const m = path.match(r.rx);
    if (!m) continue;
    const params = {};
    r.keys.forEach((k, i) => { params[k] = decodeURIComponent(m[i + 1]); });
    const out = await r.fn({ params, query, body: body || {} });
    return { ok: true, ...(Array.isArray(out) ? { rows: out } : out || {}) };
  }
  throw new Error('Cette fonction de la console n\'est pas encore disponible sur le serveur IGS Pharma v2.');
}

/* ------------------------------------------------------------------ connexion */
const ROLE_FR = { SUPER_ADMIN: 'Administrateur', CONFIGURATOR: 'Configurateur', SUPPORT: 'Support', SALES: 'Commercial' };
// totpSetupRequired : le serveur exige la double authentification et ce compte ne l'a pas encore activée
const devOf = (me, extra = {}) => ({ id: me.id, email: me.email, name: me.fullName, role: ROLE_FR[me.role] || me.role, roleCode: me.role, admin: me.role === 'SUPER_ADMIN', totp: me.totpEnabled, totpSetupRequired: !!me.totpSetupRequired, mustChange: false, ...extra });

route('POST', '/login', async ({ body }) => {
  try {
    const t = await c.post('/auth/login', { email: body.email, password: body.password, totpCode: body.code || null }, { noRefresh: true });
    return { token: t.accessToken, dev: devOf(t.user, { totpSetupRequired: t.totpSetupRequired, defaultCode: !!t.defaultCode }) };
  } catch (e) {
    if (e.code === 'TOTP_REQUIRED') return { needCode: true };
    throw e;
  }
});
route('POST', '/logout', async () => { await c.post('/auth/logout', {}, { noRefresh: true }).catch(() => {}); return {}; });
route('GET', '/me', async () => {
  const me = await c.get('/auth/ping');
  const d = await c.get('/dashboard').catch(() => null);
  const badges = d ? { pharmacies: (d.expiredSubscriptions || []).length, supervision: Object.values(d.syncConflictsByTenant || {}).reduce((a, x) => a + x, 0) } : {};
  return { dev: devOf(me), badges, brand: 'IGS Pharma' };
});
route('POST', '/password', async () => { throw new Error('Le mot de passe de la console se change par l\'administrateur IGS (réinitialisation du compte).'); });
// double authentification : activation par l'application d'authentification (Google Authenticator, Authy…)
route('POST', '/totp/setup', async ({ body }) => { const s = await c.post('/auth/totp/setup', { password: body.password || null }); return { secret: s.secret, url: s.otpauthUri, uri: s.otpauthUri, otpauth: s.otpauthUri }; });
route('POST', '/totp/enable', async ({ body }) => {
  await c.post('/auth/totp/confirm', { code: body.code });
  return renewToken();
});
route('POST', '/totp/default-code', async ({ body }) => {
  await c.post('/auth/totp/default-code', { code: body.code });
  return renewToken();
});
/** Le jeton en cours a été émis sans double authentification : on en obtient un nouveau qui la porte. */
async function renewToken() {
  const r = await fetch(BASE + '/auth/refresh', { method: 'POST', credentials: 'include' }).catch(() => null);
  if (r && r.ok) consoleToken.set((await r.json()).accessToken);
  return { renewed: !!(r && r.ok) };
}

/* ------------------------------------------------------------------ équipe IGS */
route('GET', '/developers', async () => ({ rows: (await c.get('/platform-users')).map((u) => ({ DevID: u.id, Name: u.fullName, Email: u.email, Role: ROLE_FR[u.role] || u.role, Totp: u.totpEnabled ? 'YES' : 'NO', Status: u.active === false ? 'Inactive' : 'Active', CreatedAt: u.createdAt || '', LastLogin: u.lastLoginAt || '' })) }));
route('POST', '/developers/:id/totp-reset', async ({ params }) => { await c.post('/platform-users/' + params.id + '/totp/reset', {}); return {}; });
route('POST', '/default-codes/view', () => c.post('/platform-users/default-codes/view', {}));
route('POST', '/default-codes/renew', () => c.post('/platform-users/default-codes/renew', {}));
route('POST', '/developers', async ({ body }) => {
  const role = Object.entries(ROLE_FR).find(([, v]) => v === body.Role)?.[0] || (['SUPER_ADMIN', 'CONFIGURATOR', 'SUPPORT', 'SALES'].includes(body.Role) ? body.Role : 'SUPPORT');
  await c.post('/platform-users', { email: body.Email, fullName: body.Name, role, password: body.Password });
  return {};
});
route('DELETE', '/developers/:id', async ({ params }) => { await c.post('/platform-users/' + params.id + '/deactivate', {}); return {}; });

/* ------------------------------------------------------------------ pharmacies */
const ST = { ACTIVE: 'Active', SUSPENDED: 'Suspended', TRIAL: 'Active', DRAFT: 'Draft', CLOSED: 'Closed' };
let tenantsCache = [];
async function tenants() { tenantsCache = await pages('/tenants'); return tenantsCache; }
async function tenantIdOf(code) {
  let t = tenantsCache.find((x) => x.code === code || x.id === code);
  if (!t) t = (await tenants()).find((x) => x.code === code || x.id === code);
  if (!t) throw new Error('Pharmacie introuvable : ' + code);
  return t.id;
}
// abonnement : à jour, à renouveler (15 jours), en retard, non suivi
function subOf(t) {
  if (t.subscriptionPlan === 'DEMO') return { key: 'none', label: 'Démonstration', until: '' };
  if (!t.subscriptionEnd) return { key: 'none', label: 'Non suivi', until: '' };
  const days = Math.floor((new Date(t.subscriptionEnd) - new Date(new Date().toISOString().slice(0, 10))) / 86400000);
  if (days < 0) return { key: 'late', label: 'En retard', until: t.subscriptionEnd };
  if (days <= 15) return { key: 'soon', label: 'À renouveler', until: t.subscriptionEnd };
  return { key: 'ok', label: 'À jour', until: t.subscriptionEnd };
}
// paiements enregistrés dans les notes de l'abonnement (une ligne « Paiement … » par encaissement)
const PAY_RX = /^Paiement (\d+) F \(([^)]*)\) le (\d{2})\/(\d{2})\/(\d{4})(?: · (\d+) mois)?(?: · jusqu'au (\d{4}-\d{2}-\d{2}))?/;
function paymentsOf(notes) {
  return String(notes || '').split('\n').map((l, i) => {
    const m = l.match(PAY_RX);
    if (!m) return null;
    const [method, ref] = m[2].split(/, réf\.? /);
    return { PayID: i, PaidAt: m[5] + '-' + m[4] + '-' + m[3], InvoiceNo: ref || '', Amount: Number(m[1]), Months: m[6] || '', Method: method, NewExpiry: m[7] || '' };
  }).filter(Boolean).reverse();
}
function tenantRow(t, u = {}) {
  const owners = (u.owners || []).map((o) => ({ Name: o.name, Username: o.username, Email: o.email || '', Phone: o.phone || '' }));
  const lastAct = [u.lastActivity, u.lastLogin, u.lastSale].filter(Boolean).sort().pop() || '';
  return {
    Code: t.code, TenantID: t.id, Name: t.name, Address: t.address || '', City: t.city || '', Phone: t.phone || '', Email: t.email || '', Ninea: t.ninea || '', Rc: t.rcNumber || '',
    Status: ST[t.status] || t.status, Refusal: t.statusReason || '', Plan: t.subscriptionPlan || '', MonthlyFee: t.subscriptionAmount || 0, ExpiresAt: day(t.subscriptionEnd),
    Sub: subOf(t), IsDemo: t.subscriptionPlan === 'DEMO' ? 'YES' : 'NO', AutoSuspend: 'NO', Notes: (t.subscriptionNotes || '').split('\n').filter((l) => !PAY_RX.test(l)).join('\n'),
    Disabled: [], AiConfig: { enabled: false }, CreatedAt: t.createdAt,
    M: { owners, users: u.users ?? null, activeUsers: u.activeUsers ?? null, products: u.products ?? null, inStock: u.productsInStock ?? null, units: u.units ?? null, lastSale: u.lastSale || '', sales30: u.sales30 || 0 },
    Act: { lastAct, key: lastAct ? 'used' : 'never' }
  };
}
const PLANS = ['Standard', 'Premium', 'DEMO'];
route('GET', '/tenants', async () => {
  const [list, usage, devs] = await Promise.all([tenants(), c.get('/tenants-overview').catch(() => []), c.get('/platform-users').catch(() => [])]);
  const byId = Object.fromEntries(usage.map((u) => [u.tenantId, u]));
  const rows = list.map((t) => tenantRow(t, byId[t.id]));
  const real = rows.filter((r) => r.IsDemo !== 'YES');
  return {
    rows, plans: PLANS, devs: devs.filter((d) => d.active !== false).map((d) => d.fullName),
    totals: { n: real.length, suspended: real.filter((r) => r.Status === 'Suspended').length, demo: rows.length - real.length,
      users: rows.reduce((a, r) => a + (r.M.users || 0), 0), withSales: real.filter((r) => r.M.sales30 > 0).length }
  };
});
// identifiant proposé d'après le nom : « Pharmacie Serigne Saliou » -> PH-SERIGNE-SALIOU (30 caractères au plus,
// mots entiers, suffixe -2, -3… si l'identifiant est déjà pris)
const CODE_STOP = new Set(['PHARMACIE', 'PHARMA', 'OFFICINE', 'DE', 'DU', 'DES', 'LA', 'LE', 'LES', 'L', 'D', 'ET']);
route('GET', '/tenants/suggest-code', async ({ query }) => {
  const words = String(query.name || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toUpperCase().split(/[^A-Z0-9]+/).filter((w) => w && !CODE_STOP.has(w));
  let base = 'PH';
  for (const w of words) { if ((base + '-' + w).length > 27) break; base += '-' + w; }
  if (base === 'PH') base = 'PH-' + (words[0] || 'PHARMACIE').slice(0, 24);
  const taken = new Set((tenantsCache.length ? tenantsCache : await tenants().catch(() => [])).map((t) => t.code));
  let code = base;
  for (let i = 2; taken.has(code) && i < 100; i++) code = base + '-' + i;
  return { code };
});

async function tenantDetail(id) {
  const [t, usage] = await Promise.all([c.get('/tenants/' + id), c.get('/tenants-overview', { tenantId: id }).catch(() => [])]);
  const row = tenantRow(t, usage[0]);
  return { tenant: row, plans: PLANS, options: [], metrics: row.M, payments: paymentsOf(t.subscriptionNotes), support: { allowed: true, until: 'always' }, users: [] };
}
route('GET', '/tenants/:code', async ({ params }) => tenantDetail(await tenantIdOf(params.code)));

const split = (n) => { const p = String(n || '').trim().split(/\s+/); return { firstName: p.length > 1 ? p.slice(0, -1).join(' ') : p[0] || 'Titulaire', lastName: p.length > 1 ? p[p.length - 1] : p[0] || 'Titulaire' }; };
route('POST', '/tenants', async ({ body }) => {
  const o = (body.Owners || []).find((x) => x.username) || {};
  // période d'essai : 0 = abonnement sans échéance (non suivi)
  const months = body.TrialMonths === undefined || body.TrialMonths === '' ? 1 : Number(body.TrialMonths) || 0;
  const end = new Date(); end.setMonth(end.getMonth() + months);
  const r = await c.post('/tenants', {
    code: body.Code ? String(body.Code).toUpperCase() : null,
    info: { name: body.Name, address: body.Address || null, city: body.City || null, phone: body.Phone || null, email: body.Email || null, ninea: body.Ninea || null, rcNumber: body.Rc || null },
    defaultLanguage: 'fr', currencyCode: 'XOF', timezone: 'Africa/Dakar',
    subscription: { plan: body.IsDemo || body.Demo ? 'DEMO' : body.Plan || 'Standard', start: new Date().toISOString().slice(0, 10), end: months ? end.toISOString().slice(0, 10) : null, amount: Number(body.MonthlyFee) || 0, notes: null },
    owner: { username: o.username, ...split(o.name), email: o.email || null, phone: o.phone || null }
  });
  // mots de passe provisoires générés par le serveur (à changer à la première connexion)
  const accounts = [{ username: o.username, name: o.name, phone: o.phone || '', password: (r.owner && r.owner.temporaryPassword) || '(envoyé par e-mail)' }];
  const others = (body.Owners || []).filter((x) => x.username && x !== o);
  if (others.length) {
    const roles = await c.get('/tenants/' + r.tenant.id + '/roles');
    const owner = (roles.content || roles).find((x) => x.code === 'TITULAIRE');
    for (const x of others) {
      const u = await c.post('/tenants/' + r.tenant.id + '/users', { username: x.username, ...split(x.name), email: x.email || null, phone: x.phone || null, whatsapp: x.phone || null, roleIds: [owner.id] });
      accounts.push({ username: x.username, name: x.name, phone: x.phone || '', password: u.temporaryPassword || '(envoyé par e-mail)' });
    }
  }
  await tenants();
  return { code: r.tenant.code, name: r.tenant.name, accounts };
});

route('PUT', '/tenants/:code', async ({ params, body }) => {
  const id = await tenantIdOf(params.code);
  const t = await c.get('/tenants/' + id);
  if (body.Status === 'Suspended') await c.post('/tenants/' + id + '/deactivate', { reason: body.SuspendReason || null });
  else if (body.Status === 'Active') await c.post('/tenants/' + id + '/activate', { reason: null });
  const infoKeys = ['Name', 'Address', 'City', 'Phone', 'Email', 'Ninea', 'Rc'];
  if (infoKeys.some((k) => body[k] !== undefined)) {
    await c.put('/tenants/' + id + '/info', {
      name: body.Name ?? t.name, legalName: t.legalName, arreteNumber: t.arreteNumber, authorizationDate: t.authorizationDate, dpmNumber: t.dpmNumber,
      ninea: body.Ninea ?? t.ninea, rcNumber: body.Rc ?? t.rcNumber, address: body.Address ?? t.address, city: body.City ?? t.city, region: t.region,
      phone: body.Phone ?? t.phone, phone2: t.phone2, email: (body.Email ?? t.email) || null, website: t.website, latitude: t.latitude, longitude: t.longitude
    });
  }
  if (['Plan', 'MonthlyFee', 'ExpiresAt', 'Notes', 'IsDemo'].some((k) => body[k] !== undefined)) {
    let plan = body.Plan ?? t.subscriptionPlan;
    if (body.IsDemo === 'YES') plan = 'DEMO';
    else if (body.IsDemo === 'NO' && plan === 'DEMO') plan = 'Standard';
    const pays = String(t.subscriptionNotes || '').split('\n').filter((l) => PAY_RX.test(l));
    const notes = body.Notes !== undefined ? [body.Notes, ...pays].filter(Boolean).join('\n') : t.subscriptionNotes;
    await c.put('/tenants/' + id + '/subscription', { plan, start: t.subscriptionStart, end: body.ExpiresAt === undefined ? t.subscriptionEnd : body.ExpiresAt || null, amount: Number(body.MonthlyFee ?? t.subscriptionAmount) || 0, notes });
  }
  if (body.NewCode) throw new Error('L\'identifiant d\'une pharmacie ne se change pas sur IGS Pharma v2.');
  await tenants();
  return tenantDetail(id);
});

// comptes de la pharmacie : réinitialisation (mot de passe provisoire du serveur), activation, ajout d'un titulaire
route('POST', '/tenants/:code/accounts', async ({ params, body }) => {
  const id = await tenantIdOf(params.code);
  if (body.UserID && body.Toggle) {
    const users = await c.get('/tenants/' + id + '/users', { size: 200 });
    const u = (users.content || users).find((x) => x.id === body.UserID);
    await c.post('/tenants/' + id + '/users/' + body.UserID + (u && u.status === 'ACTIVE' ? '/suspend' : '/activate'), {});
    return {};
  }
  if (body.UserID) {
    const r = await c.post('/tenants/' + id + '/users/' + body.UserID + '/reset-password', {});
    if (r.temporaryPassword) body.Password = r.temporaryPassword;
    return {};
  }
  const roles = await c.get('/tenants/' + id + '/roles');
  const owner = (roles.content || roles).find((r) => r.code === 'TITULAIRE');
  const r = await c.post('/tenants/' + id + '/users', { username: body.Username, ...split(body.Name), email: body.Email || null, roleIds: [owner.id] });
  body.Password = r.temporaryPassword || '(envoyé par e-mail)';
  return {};
});

// encaissement de l'abonnement : prolonge l'échéance du nombre de mois payés
route('POST', '/tenants/:code/payments', async ({ params, body }) => {
  const id = await tenantIdOf(params.code);
  const t = await c.get('/tenants/' + id);
  const base = t.subscriptionEnd && t.subscriptionEnd > new Date().toISOString().slice(0, 10) ? new Date(t.subscriptionEnd) : new Date();
  base.setMonth(base.getMonth() + (Number(body.Months) || 1));
  const end = base.toISOString().slice(0, 10);
  const paid = body.PaidAt ? new Date(body.PaidAt) : new Date();
  const note = `Paiement ${Number(body.Amount) || 0} F (${body.Method || 'Espèces'}${body.Ref ? ', réf. ' + String(body.Ref).replace(/[()\n]/g, ' ') : ''}) le ${paid.toLocaleDateString('fr-FR')} · ${Number(body.Months) || 1} mois · jusqu'au ${end}`;
  await c.put('/tenants/' + id + '/subscription', { plan: t.subscriptionPlan, start: t.subscriptionStart, end, amount: t.subscriptionAmount, notes: [t.subscriptionNotes, note].filter(Boolean).join('\n') });
  return { invoice: note, expiresAt: end };
});

/* ---------------------------------------------------------- journal et statistiques */
// journal d'audit de toutes les pharmacies et de la console : date et heure, auteur, pharmacie, détail ; période filtrée
// par le serveur (du … au … inclus, heure du poste), recherche dans les lignes reçues (4 000 au plus)
const ACTOR_FR = { PLATFORM_USER: 'Console', USER: 'Pharmacie', SYSTEM: 'Système', ANONYMOUS: 'Sans compte' };
const dayStart = (d, plus = 0) => { if (!d) return undefined; const x = new Date(d + 'T00:00:00'); x.setDate(x.getDate() + plus); return x.toISOString(); };
const detailValue = (v) => (v === true ? 'oui' : v === false ? 'non' : v && typeof v === 'object' ? JSON.stringify(v) : String(v));
const detailText = (o) => (o && typeof o === 'object'
  ? Object.entries(o).filter(([, v]) => v !== null && v !== undefined && v !== '').map(([k, v]) => k + ' : ' + detailValue(v)).join(' · ')
  : String(o || ''));
route('GET', '/journal', async ({ query }) => {
  const [list, ts] = await Promise.all([pages('/audit', { from: dayStart(query.from), to: dayStart(query.to, 1) }), tenantsCache.length ? tenantsCache : tenants().catch(() => [])]);
  const names = Object.fromEntries(ts.map((t) => [t.id, t.name + ' (' + t.code + ')']));
  const rows = list.map((a) => ({
    LogID: a.id, At: dt(a.createdAt), Dev: a.actorName || '', Kind: ACTOR_FR[a.actorType] || a.actorType || '', Action: a.action,
    TenantName: a.tenantId ? names[a.tenantId] || a.tenantId : '', Target: [a.entityType, a.entityId].filter(Boolean).join(' '),
    Detail: detailText(a.details), Ip: a.ipAddress || ''
  }));
  const fold = (s) => String(s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase();
  const q = fold(query.q).trim();
  return { rows: q ? rows.filter((r) => fold([r.Dev, r.Kind, r.Action, r.TenantName, r.Target, r.Detail, r.Ip].join(' ')).includes(q)) : rows };
});
route('GET', '/stats', async () => {
  const [d, list, usage] = await Promise.all([c.get('/dashboard'), tenants(), c.get('/tenants-overview').catch(() => [])]);
  const demoIds = new Set(list.filter((t) => t.subscriptionPlan === 'DEMO').map((t) => t.id));
  const realUsage = usage.filter((u) => !demoIds.has(u.tenantId));
  // 12 derniers mois (AAAA-MM), pharmacies créées par mois ; ventes et encaissements restent propres à chaque pharmacie
  const months = [];
  const now = new Date();
  for (let i = 11; i >= 0; i--) { const x = new Date(now.getFullYear(), now.getMonth() - i, 1); months.push(x.getFullYear() + '-' + String(x.getMonth() + 1).padStart(2, '0')); }
  const real = list.filter((t) => t.subscriptionPlan !== 'DEMO');
  const active = real.filter((t) => t.status === 'ACTIVE');
  return {
    months,
    totals: { tenants: list.length, suspended: list.filter((t) => t.status === 'SUSPENDED').length, mrr: active.reduce((a, t) => a + (Number(t.subscriptionAmount) || 0), 0),
      paying: active.filter((t) => Number(t.subscriptionAmount) > 0).length, trial: active.filter((t) => !(Number(t.subscriptionAmount) > 0)).length, users: d.totalUsers, products: usage.reduce((a, u) => a + (u.products || 0), 0) },
    active: months.map((m, i) => (i === months.length - 1 ? realUsage.filter((u) => u.sales30 > 0).length : 0)), created: months.map((m) => list.filter((t) => String(t.createdAt || '').slice(0, 7) === m).length),
    paid: months.map(() => 0), questions: months.map(() => 0)
  };
});

/* ------------------------------------------------------------- catalogue de référence */
let refSuppliers = null;
route('GET', '/catalog', async ({ query }) => {
  const [r, sups] = await Promise.all([
    c.get('/reference/products', { q: query.q || undefined, size: 200, page: Number(query.page) || 0 }),
    refSuppliers || c.get('/reference/suppliers').then((x) => { refSuppliers = x; return x; }).catch(() => [])
  ]);
  const rows = (r.content || []).map((g) => ({
    // code article de chaque grossiste (« CIP fournisseur ») : { idGrossiste: code }
    Sup: Object.fromEntries((g.codes || []).filter((x) => x.codeType === 'SUPPLIER' && x.supplierId).map((x) => [x.supplierId, x.code])),
    RefID: g.id, Name: g.designation, Dci: g.dci || '', Dosage: g.dosage || '', Form: g.form || '', Lab: g.laboratory || '', Price: g.publicPriceBox || 0,
    Code: ((g.codes || []).find((x) => x.codeType === 'CIP') || {}).code || '', Barcode: ((g.codes || []).find((x) => x.codeType === 'EAN') || {}).code || '',
    List: { A: 'I', C: 'II', B: 'Stupéfiant' }[g.drugSchedule] || '', Status: g.status
  }));
  return { rows, total: r.totalElements || rows.length, suppliers: (sups || []).map((s) => ({ id: s.id, code: s.code, name: s.name })) };
});
// codes article des grossistes : nombre par grossiste, synchronisation référentiel <-> pharmacies
route('GET', '/catalog/supplier-codes', async () => ({ rows: await c.get('/reference/supplier-codes') }));
route('POST', '/catalog/supplier-codes/sync', async ({ body }) => c.post('/reference/supplier-codes/sync?harvest=' + (body.harvest !== false) + '&prefill=' + (body.prefill !== false), {}));

/* -------------------------------------------- classement du catalogue (référentiel) */
// contrôle à blanc (apply false) puis enregistrement ; seuls les champs vides des articles sont remplis
route('POST', '/tenants/:code/catalog/classify', async ({ params, body }) => {
  const id = await tenantIdOf(params.code);
  const q = new URLSearchParams({ apply: String(!!body?.apply), shelves: String(!!body?.shelves) });
  return c.post('/tenants/' + id + '/catalog/classify?' + q, {});
});

/* -------------------------------------------------------------- migration IGS v1 */
route('GET', '/tenants/:code/migration', async ({ params }) => {
  const id = await tenantIdOf(params.code);
  const jobs = await c.get('/tenants/' + id + '/migrations').catch(() => []);
  return { files: [], batches: (Array.isArray(jobs) ? jobs : jobs.content || []).map((j) => ({ BatchID: j.id, Status: j.status, CreatedAt: dt(j.createdAt), Summary: j.summary ? JSON.stringify(j.summary) : '' })), plan: {}, profiles: [] };
});
// dump SQL d'IGS v1 : déposé puis importé en simulation (preview) ou pour de bon (apply)
route('POST', '/tenants/:code/migration/files', async ({ params, body }) => {
  const id = await tenantIdOf(params.code);
  const bin = atob(String(body.base64 || '').replace(/^data:[^,]*,/, ''));
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  const form = new FormData();
  form.append('file', new Blob([bytes], { type: 'application/sql' }), body.name || 'igs-v1.sql');
  const job = await raw('POST', '/tenants/' + id + '/migrations/igs-v1?apply=false', undefined, { form });
  return { file: { FileID: job.jobId || job.id, Name: body.name, Status: 'Simulation lancée' } };
});
