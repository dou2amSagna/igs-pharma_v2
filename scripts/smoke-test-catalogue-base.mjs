// Test de bout en bout : catalogue de base (export IGS v1) et rayons de base.
//   node scripts/smoke-test-catalogue-base.mjs [http://localhost:8094] [admin@igs-pharma.com] [Admin@12345]
// Rejouable : crée à chaque passage une pharmacie de test et y charge le catalogue de base.
const BASE = process.argv[2] ?? 'http://localhost:8094';
const ADMIN_EMAIL = process.argv[3] ?? 'admin@igs-pharma.com';
const ADMIN_PASSWORD = process.argv[4] ?? 'Admin@12345';
let failures = 0;

const check = (label, ok, extra = '') => {
  console.log(`${ok ? 'OK  ' : 'FAIL'} ${label}${extra ? ' - ' + extra : ''}`);
  if (!ok) failures++;
};

async function call(method, path, { token, body } = {}) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(BASE + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* corps non JSON */ }
  return { status: res.status, json };
}

// 1. Référentiel global
const consoleLogin = await call('POST', '/api/console/v1/auth/login', { body: { email: ADMIN_EMAIL, password: ADMIN_PASSWORD } });
check('Connexion console', consoleLogin.status === 200, `HTTP ${consoleLogin.status}`);
const ct = consoleLogin.json?.accessToken;

const cats = (await call('GET', '/api/console/v1/reference/categories', { token: ct })).json ?? [];
const rayons = cats.filter((c) => c.active && /^R\d+$/.test(c.code));
check('22 rayons de base actifs (R1 à R22)', rayons.length === 22, `${rayons.length} rayons`);
check('Anciennes catégories génériques désactivées', cats.filter((c) => c.active && !/^R\d+$/.test(c.code)).length === 0);

const all = await call('GET', '/api/console/v1/reference/products?size=1', { token: ct });
check('Catalogue de base chargé dans le référentiel', all.json?.totalElements >= 6400, `${all.json?.totalElements} fiches`);

const asp = (await call('GET', `/api/console/v1/reference/products?q=${encodeURIComponent('aspirine cp 500MG b/1000')}`, { token: ct })).json?.content?.[0];
check('Fiche CH fusionnée (aspirine B/1000 : 100 unités, 120 F l’unité)',
  asp?.unitsPerBox === 100 && asp?.publicPriceRetail === 120 && asp?.publicPriceBox === 12008, JSON.stringify(asp && {
    u: asp.unitsPerBox, d: asp.publicPriceRetail, b: asp.publicPriceBox }));
check('Prix d’achat indicatif, tableau C, rubrique R2',
  asp?.purchasePriceBox === 8577 && asp?.drugSchedule === 'C' && asp?.rubric === 'R2');

const rubrics = (await call('GET', '/api/console/v1/reference/values?listType=RUBRIC', { token: ct }));
if (rubrics.status === 200) {
  check('Liste des rubriques = rayons de base', (rubrics.json ?? []).filter((v) => v.listType === 'RUBRIC').length === 22);
}

// 2. Nouvelle pharmacie + chargement du catalogue de base
const code = 'PH-CAT-' + Math.floor(Math.random() * 9000 + 1000);
const created = await call('POST', '/api/console/v1/tenants', {
  token: ct,
  body: {
    code,
    info: { name: 'Pharmacie Catalogue', city: 'Thiès', phone: '771234560' },
    subscription: { plan: 'STANDARD', start: '2026-01-01', end: '2027-01-01', amount: 25000 },
    owner: { username: 'titulaire', firstName: 'Awa', lastName: 'Diop' },
  },
});
check('Création pharmacie', created.status === 201, `HTTP ${created.status}`);
const tenantId = created.json?.tenant?.id;
const started = Date.now();
const load = await call('POST', `/api/console/v1/tenants/${tenantId}/catalog/load`, { token: ct, body: {} });
check('Chargement du catalogue de base dans la pharmacie', load.status === 200 && load.json?.productsCreated >= 6400
  && load.json?.categoriesCreated === 22, `${JSON.stringify(load.json)} en ${Math.round((Date.now() - started) / 1000)} s`);
const again = await call('POST', `/api/console/v1/tenants/${tenantId}/catalog/load`, { token: ct, body: {} });
check('Second chargement sans doublon', again.json?.productsCreated === 0 && again.json?.productsSkipped >= 6400);

// 3. Côté pharmacie : rayons, fiche, nouveau rayon
const tempPassword = created.json?.owner?.temporaryPassword;
const first = await call('POST', '/api/v1/auth/login', { body: { tenantCode: code, username: 'titulaire', password: tempPassword } });
await call('POST', '/api/v1/auth/change-password', {
  token: first.json?.accessToken, body: { currentPassword: tempPassword, newPassword: 'Titulaire123' },
});
const t = (await call('POST', '/api/v1/auth/login', { body: { tenantCode: code, username: 'titulaire', password: 'Titulaire123' } })).json?.accessToken;
check('Connexion du titulaire', !!t);

const tcats = (await call('GET', '/api/v1/catalog/categories', { token: t })).json ?? [];
check('Rayons de base dans la pharmacie', tcats.length === 22 && tcats.some((c) => c.name === 'SIROPS'), `${tcats.length} rayons`);

const p = (await call('GET', `/api/v1/catalog/products?q=${encodeURIComponent('aspirine cp 500MG b/1000')}`, { token: t })).json?.content?.[0];
const r2 = tcats.find((c) => c.name.startsWith('TABLEAU C'));
check('Article : rayon, détail CH, prix d’achat et de vente', p && p.categoryId === r2?.id && p.retailEnabled
  && p.unitsPerBox === 100 && p.retailPrice === 120 && p.salePriceBox === 12008 && p.purchasePriceBox === 8577,
  JSON.stringify(p && { cat: p.categoryId === r2?.id, ch: p.retailEnabled, u: p.unitsPerBox, pa: p.purchasePriceBox }));

const syrup = (await call('GET', `/api/v1/catalog/products?q=${encodeURIComponent('FLOXAPËN SP 125MG')}`, { token: t })).json?.content?.[0];
check('Forme, dosage, conditionnement et accents réparés', syrup?.form === 'Sirop' && syrup?.dosage === '125 MG'
  && syrup?.packaging === 'F/100ML', JSON.stringify(syrup && { f: syrup.form, d: syrup.dosage, c: syrup.packaging }));

const newShelf = await call('POST', '/api/v1/catalog/categories', { token: t, body: { name: 'ANTIPALUDEENS', sortOrder: 23 } });
check('Création d’un nouveau rayon par la pharmacie', newShelf.status === 201 || newShelf.status === 200, `HTTP ${newShelf.status}`);

console.log(failures === 0 ? '\nTous les contrôles du catalogue de base sont passés.' : `\n${failures} contrôle(s) en échec.`);
process.exit(failures === 0 ? 0 : 1);
