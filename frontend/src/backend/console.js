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
const devOf = (me, extra = {}) => ({ id: me.id, email: me.email, name: me.fullName, role: ROLE_FR[me.role] || me.role, roleCode: me.role, admin: me.role === 'SUPER_ADMIN', totp: me.totpEnabled, mustChange: false, ...extra });

route('POST', '/login', async ({ body }) => {
  try {
    const t = await c.post('/auth/login', { email: body.email, password: body.password, totpCode: body.code || null }, { noRefresh: true });
    return { token: t.accessToken, dev: devOf(t.user, { totpSetupRequired: t.totpSetupRequired }) };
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
route('POST', '/totp/setup', async () => { const s = await c.post('/auth/totp/setup', {}); return { secret: s.secret, uri: s.otpauthUri, otpauth: s.otpauthUri }; });
route('POST', '/totp/enable', async ({ body }) => { await c.post('/auth/totp/confirm', { code: body.code }); return {}; });

/* ------------------------------------------------------------------ équipe IGS */
route('GET', '/developers', async () => ({ rows: (await c.get('/platform-users')).map((u) => ({ DevID: u.id, Name: u.fullName, Email: u.email, Role: ROLE_FR[u.role] || u.role, Totp: u.totpEnabled ? 'YES' : 'NO', Status: 'Active' })) }));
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
function tenantRow(t) {
  return {
    Code: t.code, TenantID: t.id, Name: t.name, Address: t.address || '', City: t.city || '', Phone: t.phone || '', Email: t.email || '', Ninea: t.ninea || '', Rc: t.rcNumber || '',
    Status: ST[t.status] || t.status, Refusal: t.statusReason || '', Plan: t.subscriptionPlan || '', MonthlyFee: t.subscriptionAmount || 0, ExpiresAt: day(t.subscriptionEnd),
    Sub: t.subscriptionExpired ? 'Expiré' : t.subscriptionEnd ? 'Payé jusqu\'au ' + new Date(t.subscriptionEnd).toLocaleDateString('fr-FR') : '', IsDemo: t.subscriptionPlan === 'DEMO' ? 'YES' : 'NO',
    AutoSuspend: 'NO', Notes: t.subscriptionNotes || '', Disabled: [], AiConfig: { enabled: false }, CreatedAt: dt(t.createdAt), Owners: '', Act: dt(t.updatedAt), M: 0
  };
}
route('GET', '/tenants', async () => {
  const rows = (await tenants()).map(tenantRow);
  return { rows, plans: ['DEMO', 'Standard', 'Premium'], devs: [], totals: { n: rows.length, suspended: rows.filter((r) => r.Status === 'Suspended').length, demo: rows.filter((r) => r.IsDemo === 'YES').length, users: 0, withSales: 0 } };
});
route('GET', '/tenants/suggest-code', async ({ query }) => ({ code: 'PH-' + String(query.name || '').normalize('NFD').replace(/[^A-Za-z0-9]+/g, '').toUpperCase().slice(0, 10) }));

async function tenantDetail(id) {
  const [t, users] = await Promise.all([c.get('/tenants/' + id), c.get('/tenants/' + id + '/users', { size: 200 }).catch(() => ({ content: [] }))]);
  const list = Array.isArray(users) ? users : users.content || [];
  return {
    tenant: tenantRow(t), plans: ['DEMO', 'Standard', 'Premium'], options: [], metrics: { users: list.length }, payments: [], support: { allowed: true },
    users: list.map((u) => ({ UserID: u.id, Name: [u.firstName, u.lastName].filter(Boolean).join(' '), Username: u.username, Email: u.email || '', Role: (u.roles || []).map((r) => r.name).join(', '), Status: u.status === 'ACTIVE' ? 'Active' : 'Inactive', LastLogin: dt(u.lastLoginAt), CanCash: 'NO' }))
  };
}
route('GET', '/tenants/:code', async ({ params }) => tenantDetail(await tenantIdOf(params.code)));

const split = (n) => { const p = String(n || '').trim().split(/\s+/); return { firstName: p.length > 1 ? p.slice(0, -1).join(' ') : p[0] || 'Titulaire', lastName: p.length > 1 ? p[p.length - 1] : p[0] || 'Titulaire' }; };
route('POST', '/tenants', async ({ body }) => {
  const o = (body.Owners || []).find((x) => x.username) || {};
  const months = Number(body.TrialMonths) || 1;
  const end = new Date(); end.setMonth(end.getMonth() + months);
  const r = await c.post('/tenants', {
    code: body.Code ? String(body.Code).toUpperCase() : null,
    info: { name: body.Name, address: body.Address || null, city: body.City || null, phone: body.Phone || null, email: body.Email || null, ninea: body.Ninea || null, rcNumber: body.Rc || null },
    defaultLanguage: 'fr', currencyCode: 'XOF', timezone: 'Africa/Dakar',
    subscription: { plan: body.IsDemo || body.Demo ? 'DEMO' : body.Plan || 'Standard', start: new Date().toISOString().slice(0, 10), end: end.toISOString().slice(0, 10), amount: Number(body.MonthlyFee) || 0, notes: null },
    owner: { username: o.username, ...split(o.name), email: o.email || null, phone: null }
  });
  // mots de passe provisoires générés par le serveur (à changer à la première connexion)
  const accounts = [{ username: o.username, password: (r.owner && r.owner.temporaryPassword) || '(envoyé par e-mail)' }];
  const others = (body.Owners || []).filter((x) => x.username && x !== o);
  if (others.length) {
    const roles = await c.get('/tenants/' + r.tenant.id + '/roles');
    const owner = (roles.content || roles).find((x) => x.code === 'TITULAIRE');
    for (const x of others) {
      const u = await c.post('/tenants/' + r.tenant.id + '/users', { username: x.username, ...split(x.name), email: x.email || null, roleIds: [owner.id] });
      accounts.push({ username: x.username, password: u.temporaryPassword || '(envoyé par e-mail)' });
    }
  }
  await tenants();
  return { code: r.tenant.code, accounts };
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
  if (['Plan', 'MonthlyFee', 'ExpiresAt', 'Notes'].some((k) => body[k] !== undefined)) {
    await c.put('/tenants/' + id + '/subscription', { plan: body.Plan ?? t.subscriptionPlan, start: t.subscriptionStart, end: body.ExpiresAt || t.subscriptionEnd, amount: Number(body.MonthlyFee ?? t.subscriptionAmount) || 0, notes: body.Notes ?? t.subscriptionNotes });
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
  const note = `Paiement ${Number(body.Amount) || 0} F (${body.Method || 'Espèces'}) le ${new Date().toLocaleDateString('fr-FR')}`;
  await c.put('/tenants/' + id + '/subscription', { plan: t.subscriptionPlan, start: t.subscriptionStart, end, amount: t.subscriptionAmount, notes: [t.subscriptionNotes, note].filter(Boolean).join('\n') });
  return { invoice: note, expiresAt: end };
});

/* ---------------------------------------------------------- journal et statistiques */
route('GET', '/journal', async () => ({ rows: (await pages('/audit')).map((a) => ({ Date: dt(a.createdAt), Dev: a.actorName || '', Action: a.action, Target: [a.entityType, a.entityId].filter(Boolean).join(' '), Details: a.details ? JSON.stringify(a.details) : '' })) }));
route('GET', '/stats', async () => {
  const [d, list] = await Promise.all([c.get('/dashboard'), tenants()]);
  // 12 derniers mois (AAAA-MM), pharmacies créées par mois ; ventes et encaissements restent propres à chaque pharmacie
  const months = [];
  const now = new Date();
  for (let i = 11; i >= 0; i--) { const x = new Date(now.getFullYear(), now.getMonth() - i, 1); months.push(x.getFullYear() + '-' + String(x.getMonth() + 1).padStart(2, '0')); }
  const real = list.filter((t) => t.subscriptionPlan !== 'DEMO');
  const active = real.filter((t) => t.status === 'ACTIVE');
  return {
    months,
    totals: { tenants: list.length, suspended: list.filter((t) => t.status === 'SUSPENDED').length, mrr: active.reduce((a, t) => a + (Number(t.subscriptionAmount) || 0), 0),
      paying: active.filter((t) => Number(t.subscriptionAmount) > 0).length, trial: active.filter((t) => !(Number(t.subscriptionAmount) > 0)).length, users: d.totalUsers, products: 0 },
    active: months.map(() => 0), created: months.map((m) => list.filter((t) => String(t.createdAt || '').slice(0, 7) === m).length),
    paid: months.map(() => 0), questions: months.map(() => 0)
  };
});

/* ------------------------------------------------------------- catalogue de référence */
route('GET', '/catalog', async ({ query }) => {
  const r = await c.get('/reference/products', { q: query.q || undefined, size: 200, page: Number(query.page) || 0 });
  const rows = (r.content || []).map((g) => ({
    RefID: g.id, Name: g.designation, Dci: g.dci || '', Dosage: g.dosage || '', Form: g.form || '', Lab: g.laboratory || '', Price: g.publicPriceBox || 0,
    Code: ((g.codes || []).find((x) => x.codeType === 'CIP') || {}).code || '', Barcode: ((g.codes || []).find((x) => x.codeType === 'EAN') || {}).code || '',
    List: { A: 'I', C: 'II', B: 'Stupéfiant' }[g.drugSchedule] || '', Status: g.status
  }));
  return { rows, total: r.totalElements || rows.length };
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
