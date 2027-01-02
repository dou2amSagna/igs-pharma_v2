// Test de fumée de bout en bout de l'API IGS Pharma.
// Usage : node scripts/smoke-test.mjs [http://localhost:8094] [emailAdmin] [motDePasseAdmin]
const BASE = process.argv[2] ?? 'http://localhost:8094';
const ADMIN_EMAIL = process.argv[3] ?? 'admin@igs-pharma.com';
const ADMIN_PASSWORD = process.argv[4] ?? 'Admin@12345';

let failures = 0;
const check = (label, ok, extra = '') => {
  console.log(`${ok ? 'OK  ' : 'FAIL'} ${label}${extra ? ' - ' + extra : ''}`);
  if (!ok) failures++;
};

async function call(method, path, { token, body, cookie } = {}) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (cookie) headers.Cookie = cookie;
  const res = await fetch(BASE + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* corps non JSON */ }
  const setCookie = res.headers.getSetCookie?.() ?? [];
  return { status: res.status, json, setCookie };
}

const cookieFrom = (setCookie) => setCookie.map((c) => c.split(';')[0]).join('; ');

// 1. Console
const consoleLogin = await call('POST', '/api/console/v1/auth/login', { body: { email: ADMIN_EMAIL, password: ADMIN_PASSWORD } });
check('Connexion console', consoleLogin.status === 200, `HTTP ${consoleLogin.status}`);
const ct = consoleLogin.json?.accessToken;

const code = 'PH-SMK-' + Math.floor(Math.random() * 9000 + 1000);
const created = await call('POST', '/api/console/v1/tenants', {
  token: ct,
  body: {
    code,
    info: { name: 'Pharmacie Smoke', city: 'Dakar', phone: '771234567' },
    subscription: { plan: 'STANDARD', start: '2026-01-01', end: '2026-02-01', amount: 25000 },
    owner: { username: 'titulaire', firstName: 'Awa', lastName: 'Diop' },
  },
});
check('Création pharmacie', created.status === 201, `HTTP ${created.status} ${created.json?.code ?? ''}`);
const tempPassword = created.json?.owner?.temporaryPassword;
check('Mot de passe provisoire du titulaire', !!tempPassword);

// 2. Connexion titulaire avec mot de passe provisoire
const login = await call('POST', '/api/v1/auth/login', { body: { tenantCode: code, username: 'titulaire', password: tempPassword } });
check('Connexion titulaire', login.status === 200, `HTTP ${login.status}`);
check('Changement de mot de passe exigé', login.json?.mustChangePassword === true);
check('Aucun droit avant changement', login.json?.user?.permissions?.length === 0);
let cookie = cookieFrom(login.setCookie);
check('Cookie de renouvellement HttpOnly', login.setCookie.some((c) => c.includes('igs_rt=') && c.includes('HttpOnly')));

const change = await call('POST', '/api/v1/auth/change-password', {
  token: login.json?.accessToken, body: { currentPassword: tempPassword, newPassword: 'Titulaire123' },
});
check('Changement de mot de passe', change.status === 204, `HTTP ${change.status}`);

// 3. Renouvellement + rotation
const refresh = await call('POST', '/api/v1/auth/refresh', { cookie });
check('Renouvellement', refresh.status === 200, `HTTP ${refresh.status}`);
check('Droits titulaire après renouvellement', (refresh.json?.user?.permissions?.length ?? 0) > 20,
  `${refresh.json?.user?.permissions?.length} droits`);
const oldCookie = cookie;
cookie = cookieFrom(refresh.setCookie);
const at = refresh.json?.accessToken;

const reuse = await call('POST', '/api/v1/auth/refresh', { cookie: oldCookie });
check('Réutilisation d\'un ancien jeton refusée', reuse.status === 401 && reuse.json?.code === 'REFRESH_TOKEN_REUSED',
  `HTTP ${reuse.status} ${reuse.json?.code}`);
const afterReuse = await call('POST', '/api/v1/auth/refresh', { cookie });
check('Session révoquée après réutilisation', afterReuse.status === 401, `HTTP ${afterReuse.status}`);

// 4. Nouvelle session, endpoints métier
const login2 = await call('POST', '/api/v1/auth/login', { body: { tenantCode: code, username: 'titulaire', password: 'Titulaire123' } });
check('Reconnexion', login2.status === 200);
const t2 = login2.json?.accessToken;
const ping = await call('GET', '/api/v1/auth/ping', { token: t2 });
check('Keepalive', ping.status === 200);
const users = await call('GET', '/api/v1/users', { token: t2 });
check('Liste des utilisateurs', users.status === 200 && users.json?.totalElements === 1);
const roles = await call('GET', '/api/v1/roles', { token: t2 });
check('Profils copiés des modèles', roles.status === 200 && roles.json?.length === 8, `${roles.json?.length} profils`);
const caissierRole = roles.json?.find((r) => r.code === 'CAISSIER');
// le titulaire crée les comptes de son équipe (droit users:manage, depuis V42) ; l'équipe IGS le peut aussi depuis la console
const byOwner = await call('POST', '/api/v1/users', {
  token: t2, body: { username: 'caissier0', firstName: 'Moussa', lastName: 'Fall', roleIds: [caissierRole?.id] },
});
check('Compte de son équipe créé par le titulaire', byOwner.status === 201 && !!byOwner.json?.temporaryPassword, `HTTP ${byOwner.status}`);
const newUser = await call('POST', `/api/console/v1/tenants/${created.json?.tenant?.id}/users`, {
  token: ct, body: { username: 'caissier1', firstName: 'Moussa', lastName: 'Fall', roleIds: [caissierRole?.id] },
});
check('Création du caissier par l\'équipe IGS', newUser.status === 201 && !!newUser.json?.temporaryPassword);
const grant = await call('POST', `/api/v1/users/${newUser.json?.user?.id}/permission-overrides`, {
  token: t2, body: { permissionCode: 'finance:read', granted: true },
});
check('Droit individuel accordé par le titulaire', grant.status === 200 && grant.json?.granted === true, `HTTP ${grant.status}`);
const den = await call('GET', '/api/v1/settings/cash-denominations', { token: t2 });
check('Coupures XOF', den.status === 200 && den.json?.length === 14, `${den.json?.length}`);
const forbidden = await call('PUT', `/api/console/v1/tenants/${created.json?.tenant?.id}/roles/${caissierRole?.id}/permissions`,
  { token: t2, body: ['pos:sell'] });
check('Le gérant ne peut pas modifier les droits (console)', forbidden.status === 401 || forbidden.status === 403,
  `HTTP ${forbidden.status}`);

// 5. Isolation entre pharmacies (RLS)
const code2 = 'PH-SMK-' + Math.floor(Math.random() * 9000 + 1000);
const created2 = await call('POST', '/api/console/v1/tenants', {
  token: ct, body: { code: code2, info: { name: 'Autre pharmacie' }, owner: { username: 'titulaire', firstName: 'B', lastName: 'C' } },
});
check('Deuxième pharmacie', created2.status === 201);
const otherUser = await call('GET', `/api/v1/users/${created2.json?.owner?.user?.id}`, { token: t2 });
check('Utilisateur d\'une autre pharmacie invisible', otherUser.status === 404, `HTTP ${otherUser.status}`);

// 6. Console : tableau de bord, alertes, audit
const dash = await call('GET', '/api/console/v1/dashboard', { token: ct });
check('Tableau de bord console', dash.status === 200, `users=${dash.json?.totalUsers}`);
const expired = await call('GET', '/api/console/v1/tenants/alerts/expired-subscriptions', { token: ct });
check('Alerte abonnement échu', expired.status === 200 && expired.json?.some((a) => a.code === code));
const audit = await call('GET', '/api/v1/audit?size=5', { token: t2 });
check('Journal d\'audit pharmacie', audit.status === 200 && audit.json?.totalElements > 0, `${audit.json?.totalElements} entrées`);
const verify = await call('GET', '/api/v1/audit/verify', { token: t2 });
check('Intégrité du journal', verify.json?.intact === true);
const docs = await call('GET', '/v3/api-docs/1-application');
check('OpenAPI disponible', docs.status === 200);

console.log(failures === 0 ? '\nTous les contrôles sont OK' : `\n${failures} contrôle(s) en échec`);
process.exit(failures === 0 ? 0 : 1);
