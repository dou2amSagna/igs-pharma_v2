// Test de bout en bout : champs personnalisés (fin de la phase 1) et phase 4 (pointage géolocalisé
// avec QR tournant, synchronisation hors ligne, données du poste). Rejouable.
// Usage : node scripts/smoke-test-phase4.mjs [http://localhost:8094] [motDePasseDemo]
import { randomUUID } from 'node:crypto';

const BASE = process.argv[2] ?? 'http://localhost:8094';
const DEMO_PASSWORD = process.argv[3] ?? 'demo1234';
const REF = { latitude: 14.6928, longitude: -17.4467 }; // Dakar Plateau

let failures = 0;
const check = (label, ok, extra = '') => {
  console.log(`${ok ? 'OK  ' : 'FAIL'} ${label}${extra !== '' ? ' - ' + extra : ''}`);
  if (!ok) failures++;
};

async function call(method, path, { token, body, device } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (device) headers['X-Device-Id'] = device;
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch(BASE + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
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

// ------------------------------------------------------------ champs personnalisés
let field = (await call('GET', '/api/v1/settings/custom-fields', { token: t })).json?.find((f) => f.code === 'zone_stockage');
if (!field) {
  const created = await call('POST', '/api/v1/settings/custom-fields', { token: t, body: {
    code: 'zone_stockage', label: 'Zone de stockage', fieldType: 'LIST', options: ['Frigo', 'Coffre', 'Rayon'],
    searchable: true, showInList: true,
  } });
  field = created.json;
  check('Champ personnalisé créé (liste)', created.status === 201, created.json?.code);
}
const doli = (await call('GET', '/api/v1/catalog/products?q=' + encodeURIComponent('doliprane 1000 mg'), { token: t })).json?.content?.[0];
check('Article de démonstration trouvé', !!doli);
const req = { ...doli, attributes: { ...(doli.attributes ?? {}), zone_stockage: 'rayon' } };
const upd = await call('PUT', `/api/v1/catalog/products/${doli.id}`, { token: t, body: req });
check('Valeur saisie et normalisée (« rayon » -> « Rayon »)', upd.json?.attributes?.zone_stockage === 'Rayon', upd.json?.code);
const bad = await call('PUT', `/api/v1/catalog/products/${doli.id}`, { token: t,
  body: { ...req, attributes: { ...req.attributes, zone_stockage: 'Cave' } } });
check('Valeur hors liste refusée', bad.status === 400);
const filtered = (await call('GET', '/api/v1/catalog/products?q=doliprane&cf.zone_stockage=Rayon', { token: c })).json?.content ?? [];
check('Filtre cf.zone_stockage', filtered.some((p) => p.id === doli.id));

// ------------------------------------------------------------------- pointage
const enrollment = (await call('POST', '/api/v1/devices/enrollments?kind=POS', { token: t })).json;
const enrolled = (await call('POST', '/api/v1/devices/enroll', { body: { token: enrollment?.token, name: 'Caisse principale (smoke)' } })).json;
check('Caisse principale enregistrée par QR', !!enrolled?.deviceId);
const ref = await call('PUT', `/api/v1/devices/${enrolled?.deviceId}/reference`, { token: t, body: REF });
check('Caisse principale = appareil de référence (coordonnées)', ref.status === 200, ref.json?.code);

const qr = await call('GET', '/api/v1/attendance/qr', { token: c, device: enrolled?.deviceId });
check('QR de pointage affiché sur la caisse principale (30 s)', qr.status === 200 && qr.json?.payload?.startsWith('IGS-ATT|PH-DEMO|'),
  qr.json?.payload);
const qrElsewhere = await call('GET', '/api/v1/attendance/qr', { token: c, device: randomUUID() });
check('QR refusé sur un autre poste', qrElsewhere.status === 403);

const pointer = (kind, position, payload = qr.json?.payload) => call('POST', '/api/v1/attendance/check', { token: s,
  body: { clientUuid: randomUUID(), kind, qrPayload: payload, accuracyM: 15, ...position } });
let arrival = await pointer('IN', { latitude: REF.latitude + 0.0004, longitude: REF.longitude });
if (arrival.json?.code === 'ATTENDANCE_SEQUENCE') { // rejeu : départ précédent non pointé
  await pointer('OUT', REF);
  arrival = await pointer('IN', { latitude: REF.latitude + 0.0004, longitude: REF.longitude });
}
check('Arrivée pointée sur mobile, dans la zone', arrival.status === 201 && arrival.json?.locationStatus === 'IN_ZONE',
  `${arrival.json?.distanceM} m`);
const forged = await pointer('OUT', REF, 'IGS-ATT|PH-DEMO|1|0000000000000000');
check('QR falsifié ou expiré refusé', forged.json?.code === 'ATTENDANCE_QR_INVALID');
// trop loin de la pharmacie (V68) : pointage refusé et signalé au titulaire, puis accepté sur place
const far = await pointer('OUT', { latitude: REF.latitude + 0.02, longitude: REF.longitude });
check('Départ hors zone refusé', far.status === 403 && far.json?.code === 'ATTENDANCE_OUT_OF_ZONE', far.json?.detail);
const departure = await pointer('OUT', REF);
check('Départ pointé dans la zone', departure.status === 201 && departure.json?.locationStatus === 'IN_ZONE', `${departure.json?.distanceM} m`);
const presence = (await call('GET', '/api/v1/attendance/presence', { token: t })).json ?? [];
check('Présences du jour (titulaire)', presence.some((p) => p.userName?.includes('Sarr')), `${presence.length} employé(s)`);
const alerts = (await call('GET', '/api/v1/notifications', { token: t })).json?.content ?? [];
check('Alerte « pointage hors zone » au titulaire', alerts.some((n) => n.messageType === 'ATTENDANCE_OUT_OF_ZONE'));

// ----------------------------------------------------------- hors ligne : données du poste
const reference = await call('GET', '/api/v1/sync/reference', { token: c });
check('Données de référence du poste', reference.status === 200 && reference.json?.denominations?.length > 0,
  `${reference.json?.customers?.length} client(s), hors ligne max ${reference.json?.limits?.offlineMaxHours} h`);
const page0 = await call('GET', '/api/v1/sync/catalog?size=50', { token: c });
check('Catalogue du poste (lots et stock)', page0.status === 200 && page0.json?.items?.length > 0, `suite : ${page0.json?.hasMore}`);
const since = page0.json?.next;

// --------------------------------------------------- hors ligne : retour de la connexion
const cur = await call('GET', '/api/v1/cash-sessions/current', { token: c });
if (cur.status !== 200) {
  await call('POST', '/api/v1/cash-sessions/open', { token: c, body: { team: 'MATIN', counts: [] } });
}
const saleOf = (boxes) => {
  const clientUuid = randomUUID();
  return { clientUuid, type: 'SALE', offlineNumber: `OFF-SMOKE-${clientUuid.slice(0, 4)}`, offlineAt: new Date().toISOString(),
    sale: { clientUuid, lines: [{ productId: doli.id, mode: 'BOX', quantity: boxes }],
      payments: [{ method: 'CASH', amount: doli.salePriceBox * boxes }] } };
};
const ok = saleOf(1);
const conflict = saleOf(100000);
const push = await call('POST', '/api/v1/sync/push', { token: c, body: { operations: [ok, conflict] } });
const [r1, r2] = push.json?.results ?? [];
check('Vente hors ligne synchronisée (numéro définitif)', r1?.outcome === 'APPLIED' && r1?.number?.startsWith('V-'), r1?.number);
check('Conflit signalé (stock insuffisant)', r2?.outcome === 'CONFLICT' && r2?.errorCode === 'STOCK_INSUFFICIENT');
const replay = await call('POST', '/api/v1/sync/push', { token: c, body: { operations: [ok] } });
check('Renvoi de la file : aucun doublon', replay.json?.results?.[0]?.outcome === 'DUPLICATE'
  && replay.json.results[0].resultId === r1?.resultId);
const conflicts = (await call('GET', '/api/v1/sync/operations?status=CONFLICT', { token: t })).json?.content ?? [];
check('Écran des conflits (titulaire)', conflicts.some((o) => o.clientUuid === conflict.clientUuid));
const discard = await call('POST', `/api/v1/sync/operations/${r2?.operationId}/discard`, { token: t,
  body: { reason: 'Quantité saisie par erreur' } });
check('Conflit abandonné avec motif', discard.json?.status === 'DISCARDED');
const delta = await call('GET', `/api/v1/sync/catalog?since=${encodeURIComponent(since)}&size=200`, { token: c });
check('Delta du catalogue après la vente', delta.json?.items?.some((i) => i.product.id === doli.id));

// ------------------------------------------------------- frais Wave / Orange Money (recoupement IGS v1)
const pm = (await call('GET', '/api/v1/settings/payment-methods', { token: c })).json ?? [];
check('Frais Wave par défaut : 1 % (comme en v1)', pm.some((m) => m.method === 'WAVE' && Number(m.feePct) === 1));
const waveSale = saleOf(1);
waveSale.sale.payments = [{ method: 'WAVE', amount: doli.salePriceBox }];
const wr = (await call('POST', '/api/v1/sales', { token: c, body: waveSale.sale })).json;
const expectedFee = Math.round(doli.salePriceBox / 100);
check('Frais retenus sur le paiement Wave (à la charge de la pharmacie)',
  wr?.payments?.[0]?.feeAmount === expectedFee && wr?.total === doli.salePriceBox, `${wr?.payments?.[0]?.feeAmount} F`);
const th = await call('GET', '/api/v1/settings/thresholds', { token: t });
check('Seuils de la pharmacie (péremption, commandes)', th.status === 200 && th.json?.orderCoverDays > 0);

console.log(failures === 0 ? '\nPhase 4 : tous les contrôles sont passés.' : `\n${failures} contrôle(s) en échec.`);
process.exit(failures === 0 ? 0 : 1);
