// Test de bout en bout : fonctions ajoutées pour reprendre une pharmacie venant de PillTrack (06/12/2026).
// Rapports serveur et exports CSV / Excel, export complet (ZIP), statistiques, lots bloqués, téléphone scanner
// de la caisse, pointage par code à 6 chiffres, charges récurrentes, nettoyage du catalogue. Rejouable.
// Usage : node scripts/smoke-test-parite-pilltrack.mjs [http://localhost:8094] [motDePasseDemo]
import { randomUUID } from 'node:crypto';

const BASE = process.argv[2] ?? 'http://localhost:8094';
const DEMO_PASSWORD = process.argv[3] ?? 'demo1234';
const REF = { latitude: 14.6928, longitude: -17.4467 }; // Dakar Plateau

let failures = 0;
const check = (label, ok, extra = '') => {
  console.log(`${ok ? 'OK  ' : 'FAIL'} ${label}${extra !== '' ? ' - ' + extra : ''}`);
  if (!ok) failures++;
};

async function call(method, path, { token, body, device, raw } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (device) headers['X-Device-Id'] = device;
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch(BASE + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  if (raw) return { status: res.status, type: res.headers.get('content-type') ?? '', bytes: new Uint8Array(await res.arrayBuffer()) };
  const type = res.headers.get('content-type') ?? '';
  return { status: res.status, json: type.includes('json') ? await res.json() : null };
}

const login = async (username, channel = 'WEB') => (await call('POST', '/api/v1/auth/login', {
  body: { tenantCode: 'PH-DEMO', username, password: DEMO_PASSWORD, channel },
})).json?.accessToken;

const t = await login('titulaire');
const c = await login('caissier');
const s = await login('stagiaire', 'MOBILE');
check('Connexions titulaire, caissier, stagiaire (mobile)', !!t && !!c && !!s);
const today = new Date().toISOString().slice(0, 10);
const yearAgo = new Date(Date.now() - 365 * 86400000).toISOString().slice(0, 10);

// ------------------------------------------------------------------ rapports
const catalog = (await call('GET', '/api/v1/reports', { token: t })).json ?? [];
check('Catalogue des rapports serveur (titulaire)', catalog.length >= 20, catalog.length);
let broken = [];
for (const r of catalog) {
  const res = await call('GET', `/api/v1/reports/${r.key}?from=${yearAgo}&to=${today}`, { token: t });
  if (res.status !== 200 || !res.json?.columns?.length) broken.push(r.key + ':' + res.status);
}
check('Chaque rapport se calcule sur un an', broken.length === 0, broken.join(', '));
const csv = await call('GET', '/api/v1/reports/stock_lots/export?format=CSV', { token: t, raw: true });
check('Export CSV d\'un rapport (BOM UTF-8, « ; »)', csv.status === 200 && csv.bytes[0] === 0xEF
  && new TextDecoder().decode(csv.bytes).includes('Article;'));
const xlsx = await call('GET', `/api/v1/reports/monthly_pnl/export?format=XLSX&from=${yearAgo}`, { token: t, raw: true });
check('Export Excel d\'un rapport', xlsx.status === 200 && xlsx.bytes[0] === 0x50 && xlsx.bytes[1] === 0x4B);
check('Le caissier ne voit pas le compte de résultat', (await call('GET', '/api/v1/reports/monthly_pnl', { token: c })).status === 403);

const zip = await call('GET', '/api/v1/reports/full-export', { token: t, raw: true });
const zipText = new TextDecoder('latin1').decode(zip.bytes);
check('Export complet : archive ZIP', zip.status === 200 && zip.type.includes('zip') && zip.bytes[0] === 0x50);
check('Export complet : LISEZ-MOI et CSV attendus', ['LISEZ-MOI.txt', 'catalogue.csv', 'ventes-lignes.csv', 'journal.csv', 'pointages.csv']
  .every((f) => zipText.includes(f)));
check('Export complet refusé sans le droit d\'export', (await call('GET', '/api/v1/reports/full-export', { token: c })).status === 403);

// ------------------------------------------------------------------ statistiques
const st = (await call('GET', `/api/v1/dashboard/stats?from=${new Date(Date.now() - 29 * 86400000).toISOString().slice(0, 10)}&to=${today}`, { token: t })).json;
check('Statistiques : période précédente et carte jour × heure', st?.heatmap?.cells?.length === 7 && st?.deltas?.length === 10 && !!st?.previousFrom);

// ------------------------------------------------------------------ lots bloqués
// articles en stock (la démo de la CI est réduite : on cherche d'abord un article connu, puis page par page)
let level = ((await call('GET', '/api/v1/stock/levels?size=50&q=' + encodeURIComponent('doliprane'), { token: t })).json?.content ?? [])
  .filter((l) => l.boxes > 0);
for (let page = 0; !level.length && page < 10; page++) {
  const r = (await call('GET', `/api/v1/stock/levels?size=200&page=${page}`, { token: t })).json;
  level = (r?.content ?? []).filter((l) => l.boxes > 0);
  if (!r || page + 1 >= (r.totalPages ?? 0)) break;
}
let lot = null;
for (const l of level) {
  const p = (await call('GET', `/api/v1/stock/products/${l.productId}`, { token: t })).json;
  lot = (p?.batches ?? []).find((b) => !b.expired && b.sealedBoxes > 0);
  if (lot) break;
}
check('Lot vendable trouvé', !!lot);
if (lot) {
  check('Blocage sans motif refusé', (await call('POST', `/api/v1/stock/batches/${lot.id}/block`, { token: t, body: { blocked: true } })).status === 400);
  const b = (await call('POST', `/api/v1/stock/batches/${lot.id}/block`, { token: t, body: { blocked: true, reason: 'Rappel (smoke)' } })).json;
  check('Lot bloqué avec motif', b?.blocked === true && b?.blockedReason === 'Rappel (smoke)');
  const tr = await call('GET', `/api/v1/stock/batches/${lot.id}/sales`, { token: t });
  check('Clients ayant acheté le lot', tr.status === 200 && Array.isArray(tr.json?.sales));
  const u = (await call('POST', `/api/v1/stock/batches/${lot.id}/block`, { token: t, body: { blocked: false } })).json;
  check('Lot débloqué', u?.blocked === false);
}

// ------------------------------------------------------------------ téléphone scanner
const pair = await call('POST', '/api/v1/scanner/pairings', { token: c });
check('Appairage créé par le caissier (QR + code à 6 chiffres)', pair.status === 201 && /^\d{6}$/.test(pair.json?.code ?? ''));
const tok = pair.json?.token;
const joined = await call('POST', '/api/v1/public/scanner/join', { body: { code: pair.json?.code } });
check('Téléphone relié par le code, sans compte', joined.json?.token === tok);
const hello = await call('POST', `/api/v1/public/scanner/${tok}/hello`, { body: { deviceId: 'smoke-phone', label: 'Téléphone (smoke)' } });
check('Téléphone présenté à la caisse', hello.json?.phoneNumber >= 1);
const doli = (await call('GET', '/api/v1/catalog/products?q=' + encodeURIComponent('doliprane 1000 mg'), { token: t })).json?.content?.[0];
const code = doli?.barcodes?.[0]?.code ?? doli?.internalCode;
const scan = await call('POST', `/api/v1/public/scanner/${tok}/scan`, { body: { code, deviceId: 'smoke-phone' } });
check('Code-barres reconnu et envoyé au panier', scan.status === 200 && scan.json?.productId === doli?.id, scan.json?.state);
const unk = await call('POST', `/api/v1/public/scanner/${tok}/scan`, { body: { code: 'INCONNU-' + randomUUID().slice(0, 6), deviceId: 'smoke-phone' } });
check('Code inconnu signalé (pas d\'erreur)', unk.status === 200 && unk.json?.state === 'unknown');
await call('DELETE', `/api/v1/scanner/pairings/${tok}`, { token: c });
check('Appairage fermé : le téléphone est refusé', (await call('POST', `/api/v1/public/scanner/${tok}/scan`, { body: { code, deviceId: 'smoke-phone' } })).status === 404);

// ------------------------------------------------------------------ pointage par code
const enrollment = (await call('POST', '/api/v1/devices/enrollments?kind=POS', { token: t })).json;
const enrolled = (await call('POST', '/api/v1/devices/enroll', { body: { token: enrollment?.token, name: 'Caisse principale (parité)' } })).json;
await call('POST', `/api/v1/devices/${enrolled?.deviceId}/approve`, { token: t });
await call('PUT', `/api/v1/devices/${enrolled?.deviceId}/reference`, { token: t, body: REF });
const qr = (await call('GET', '/api/v1/attendance/qr', { token: t, device: enrolled?.deviceId })).json;
check('QR de pointage avec code à 6 chiffres', /^\d{6}$/.test(qr?.shortCode ?? ''));
const mine = (await call('GET', '/api/v1/attendance/me?size=1', { token: s })).json?.content?.[0];
const kind = mine && mine.kind === 'IN' && Date.now() - Date.parse(mine.recordedAt) < 16 * 3600000 ? 'OUT' : 'IN';
const wrong = await call('POST', '/api/v1/attendance/check', { token: s, body: { clientUuid: randomUUID(), kind, qrPayload: qr.shortCode === '000000' ? '111111' : '000000', ...REF } });
check('Mauvais code refusé', wrong.status === 422);
const punch = await call('POST', '/api/v1/attendance/check', { token: s, body: { clientUuid: randomUUID(), kind, qrPayload: qr?.shortCode, latitude: REF.latitude, longitude: REF.longitude, accuracyM: 15 } });
check('Pointage avec le code à 6 chiffres, dans la zone', punch.status === 201 && punch.json?.locationStatus === 'IN_ZONE', punch.json?.locationStatus ?? punch.status);

// ------------------------------------------------------------------ charges récurrentes et catalogue
const cats = (await call('GET', '/api/v1/finance/expense-categories', { token: t })).json ?? [];
const start = new Date(); start.setMonth(start.getMonth() - 1);
const charge = await call('POST', '/api/v1/finance/recurring-charges', { token: t, body: { label: 'Loyer (smoke) ' + randomUUID().slice(0, 6),
  categoryId: cats[0]?.id, amount: 100000, vatAmount: 0, dayOfMonth: 1, startMonth: start.toISOString().slice(0, 7), active: true } });
check('Charge récurrente créée', charge.status === 201);
const list1 = (await call('GET', '/api/v1/finance/recurring-charges', { token: t })).json ?? [];
const list2 = (await call('GET', '/api/v1/finance/recurring-charges', { token: t })).json ?? [];
const one = (l) => l.find((x) => x.id === charge.json?.id);
check('Deux mois inscrits, une seule fois', one(list1)?.periods === 2 && one(list2)?.periods === 2, one(list1)?.periods);
await call('PUT', `/api/v1/finance/recurring-charges/${charge.json?.id}`, { token: t, body: { ...charge.json, label: 'Loyer (smoke) arrêté', categoryId: cats[0]?.id, startMonth: charge.json?.startMonth, active: false } });
const dry = (await call('POST', '/api/v1/catalog/products/deactivate-unused', { token: t })).json;
check('Nettoyage du catalogue : comptage à blanc', dry?.dryRun === true && dry?.deactivated === 0);

console.log(failures ? `\n${failures} échec(s)` : '\nTout est OK');
process.exit(failures ? 1 : 0);
