// Test de bout en bout de la phase 1 (catalogue, stock, inventaire, imports / exports, référentiel).
// Prérequis : API démarrée avec les données de démonstration (DEMO_DATA_ENABLED=true).
// Usage : node scripts/smoke-test-phase1.mjs [http://localhost:8094] [motDePasseDemo] [emailAdmin] [motDePasseAdmin]
import { randomUUID } from 'node:crypto';

const BASE = process.argv[2] ?? 'http://localhost:8094';
const DEMO_PASSWORD = process.argv[3] ?? 'demo1234';
const ADMIN_EMAIL = process.argv[4] ?? 'admin@igs-pharma.com';
const ADMIN_PASSWORD = process.argv[5] ?? 'Admin@12345';

let failures = 0;
const check = (label, ok, extra = '') => {
  console.log(`${ok ? 'OK  ' : 'FAIL'} ${label}${extra !== '' ? ' - ' + extra : ''}`);
  if (!ok) failures++;
};

async function call(method, path, { token, body, form } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch(BASE + path, { method, headers, body: form ?? (body ? JSON.stringify(body) : undefined) });
  const type = res.headers.get('content-type') ?? '';
  const json = type.includes('json') ? await res.json() : null;
  const bytes = json ? null : Buffer.from(await res.arrayBuffer());
  return { status: res.status, json, bytes, type };
}

const login = async (username, channel = 'WEB') => {
  const r = await call('POST', '/api/v1/auth/login', {
    body: { tenantCode: 'PH-DEMO', username, password: DEMO_PASSWORD, channel },
  });
  return r.json?.accessToken;
};

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function waitJob(path, token) {
  for (let i = 0; i < 40; i++) {
    const r = await call('GET', path, { token });
    if (r.json && ['VALIDATED', 'COMPLETED', 'FAILED'].includes(r.json.status)) return r.json;
    await sleep(250);
  }
  return null;
}

// --------------------------------------------------------------- connexion
const t = await login('titulaire');
check('Connexion titulaire démo', !!t);

// --------------------------------------------------------------- catalogue
const search = await call('GET', '/api/v1/catalog/products?q=' + encodeURIComponent('doliprane 1000 mg'), { token: t });
check('Recherche « doliprane 1000 mg »', search.status === 200 && search.json.totalElements === 1);
const doli = search.json.content[0];
check('Doliprane vendu en boîte et au détail (CH)', doli.retailEnabled && doli.unitsPerBox === 8 && doli.retailPrice === 650,
  `${doli.salePriceBox} F la boîte / ${doli.retailPrice} F la ${doli.retailUnitLabel}`);
check('Stock Doliprane = 26 boîtes + 1 plaquette', doli.stock.boxes === 26 && doli.stock.units === 1,
  `${doli.stock.boxes} boîtes + ${doli.stock.units} unités`);
const lookup = await call('GET', '/api/v1/catalog/products/lookup?code=3400936094931', { token: t });
check('Recherche par code-barres (douchette)', lookup.status === 200 && lookup.json.id === doli.id);

const created = await call('POST', '/api/v1/catalog/products', {
  token: t,
  body: {
    name: 'Paracétamol Denk 500 mg cp B/20', internalCode: 'PARA500', dci: 'Paracétamol', dosage: '500 mg',
    form: 'Comprimé', purchasePriceBox: 600, salePriceBox: 850, retailEnabled: true, unitsPerBox: 2,
    retailUnitLabel: 'plaquette', retailPrice: 450, reorderMin: 3, reorderMax: 15,
    barcodes: [{ codeType: 'EAN', code: '4031571000011' }],
  },
});
check('Création d\'un article au détail', created.status === 201, `complétude ${created.json?.completeness} %`);
const pid = created.json?.id;
const dup = await call('POST', '/api/v1/catalog/products', {
  token: t, body: { name: 'Doublon', purchasePriceBox: 1, salePriceBox: 2, barcodes: [{ code: '4031571000011' }] },
});
check('Code-barres en double refusé', dup.status === 409 && dup.json?.code === 'BARCODE_TAKEN');

// ------------------------------------------------------------ préremplissage
const sugg = await call('GET', '/api/v1/catalog/prefill/suggestions?q=amoxicilin', { token: t });
check('Suggestions du référentiel par nom approchant', sugg.status === 200 && sugg.json.length > 0,
  sugg.json?.[0]?.designation);
const incomplete = await call('POST', '/api/v1/catalog/products', {
  token: t, body: { name: 'Efferalgan', purchasePriceBox: 1000, salePriceBox: 1500, barcodes: [{ code: '3400934998331-X' }] },
});
const s2 = await call('GET', `/api/v1/catalog/prefill/suggestions?code=3400934998331`, { token: t });
check('Suggestion par code-barres', s2.json?.[0]?.matchedBy === 'CODE');
// La fiche Efferalgan est déjà liée à l'article chargé : le préremplissage doit être refusé (pas de doublon)
const apply = await call('POST', `/api/v1/catalog/products/${incomplete.json?.id}/prefill`, {
  token: t, body: { globalProductId: s2.json?.[0]?.globalProductId, overwrite: false },
});
check('Fiche de référence déjà liée : refusée', apply.status === 409);

// --------------------------------------------------------------------- stock
const rec = await call('POST', '/api/v1/stock/receipts', {
  token: t, body: { productId: pid, lotNumber: 'P1', expiryDate: '2028-06-30', boxes: 10, units: 0, purchasePriceBox: 600 },
});
check('Entrée de stock (lot P1, 10 boîtes)', rec.status === 201 && rec.json.boxes === 10);
await call('POST', '/api/v1/stock/receipts', {
  token: t, body: { productId: pid, lotNumber: 'P0', expiryDate: '2027-01-31', boxes: 2, units: 0 },
});
const dec = await call('POST', '/api/v1/stock/decondition', {
  token: t, body: { batchId: rec.json.batches.find((b) => b.lotNumber === 'P1').id, boxes: 1 },
});
check('Déconditionnement d\'une boîte (CH)', dec.status === 200 && dec.json.units === 2, `${dec.json?.boxes} boîtes + ${dec.json?.units} unités`);
const adj = await call('POST', '/api/v1/stock/adjustments', {
  token: t, body: { productId: pid, boxesDelta: -3, unitsDelta: 0, reason: 'DAMAGED', comment: 'Casse' },
});
const p0 = adj.json?.batches?.find((b) => b.lotNumber === 'P0');
check('Ajustement FEFO : le lot qui périme en premier sort d\'abord', adj.status === 200 && !p0,
  `reste ${adj.json?.boxes} boîtes`);
const badReason = await call('POST', '/api/v1/stock/adjustments', {
  token: t, body: { productId: pid, boxesDelta: -1, unitsDelta: 0, reason: 'INCONNU' },
});
check('Motif d\'ajustement inconnu refusé', badReason.status === 400);
const mv = await call('GET', `/api/v1/stock/movements?productId=${pid}`, { token: t });
check('Historique des mouvements', mv.status === 200 && mv.json.totalElements >= 4, `${mv.json?.totalElements} mouvements`);
const expired = await call('GET', '/api/v1/stock/alerts/expired', { token: t });
check('Alerte lots périmés', expired.json?.some((a) => a.lotNumber === 'VC0125'));
const expiring = await call('GET', '/api/v1/stock/alerts/expiring?days=90', { token: t });
check('Alerte péremption proche (90 j)', expiring.json?.length >= 3, `${expiring.json?.length} lots`);
const toOrder = await call('GET', '/api/v1/stock/alerts/to-order', { token: t });
check('Articles à commander', toOrder.json?.some((s) => s.productName.startsWith('Flagyl')), `${toOrder.json?.length} articles`);

// --------------------------------------------------------------- inventaire
const inv = await call('POST', '/api/v1/inventories', {
  token: t, body: { name: 'Inventaire test rayon R1', location: 'SALES_FLOOR', scope: 'PARTIAL' },
});
check('Planification d\'inventaire', inv.status === 201);
await call('POST', `/api/v1/inventories/${inv.json.id}/start`, { token: t });
const caissier = await login('caissier', 'MOBILE');
check('Connexion caissier sur mobile', !!caissier);
const c1 = randomUUID();
const counts1 = await call('POST', `/api/v1/inventories/${inv.json.id}/counts`, {
  token: caissier, body: { counts: [{ clientUuid: c1, productId: pid, boxes: 4, units: 1 }] },
});
const assistant = await login('assistant');
const counts2 = await call('POST', `/api/v1/inventories/${inv.json.id}/counts`, {
  token: assistant, body: { counts: [{ clientUuid: randomUUID(), productId: pid, boxes: 2, units: 0 },
    { clientUuid: c1, productId: pid, boxes: 4, units: 1 }] },
});
check('Comptages simultanés (2 appareils) et doublon ignoré', counts1.json?.accepted === 1
  && counts2.json?.accepted === 1 && counts2.json?.duplicates === 1);
const close = await call('POST', `/api/v1/inventories/${inv.json.id}/close`, { token: t });
check('Clôture et écarts', close.status === 200 && close.json.lines >= 1,
  `écart total ${close.json?.totalValueDiff} F, lignes avec écart ${close.json?.linesWithGap}`);
const after = await call('GET', `/api/v1/stock/products/${pid}`, { token: t });
check('Stock ajusté au compté (6 boîtes + 1 unité = 13 unités)', after.json?.totalUnits === 13,
  `${after.json?.boxes} boîtes + ${after.json?.units} unités`);

// --------------------------------------------------------------- droits
const forbidden = await call('POST', '/api/v1/catalog/products', {
  token: caissier, body: { name: 'X', purchasePriceBox: 1, salePriceBox: 1 },
});
check('Caissier : création d\'article refusée', forbidden.status === 403);
const mobileAdjust = await call('POST', '/api/v1/stock/adjustments', {
  token: caissier, body: { productId: pid, boxesDelta: -1, unitsDelta: 0, reason: 'DAMAGED' },
});
check('Mobile : ajustement de stock refusé', mobileAdjust.status === 403);

// --------------------------------------------------------- imports / exports
const csv = [
  'code;nom;dci;dosage;forme;categorie;rayon;tableau;prix_achat;prix_vente;vente_detail;unites_par_boite;prix_detail;codes_barres',
  'IMP1;Ibuprofène 400 mg cp B/30;Ibuprofène;400 mg;Comprimé;Douleur et fièvre;R1;;1500;2100;oui;3;800;6111111111111',
  'IMP2;Produit sans prix;;;;;;Z;abc;100;non;;;',
  'IMP3;Sérum physiologique 5 ml B/20;Chlorure de sodium;0,9 %;Unidose;Bébé et maman;R1;;900;1300;non;1;;6111111111112',
].join('\n');
const fd = () => { const f = new FormData(); f.append('file', new Blob([csv], { type: 'text/csv' }), 'articles.csv'); return f; };
const dry = await call('POST', '/api/v1/imports?type=PRODUCTS&dryRun=true', { token: t, form: fd() });
const dryJob = await waitJob(`/api/v1/imports/${dry.json?.id}`, t);
check('Import catalogue : contrôle à blanc', dryJob?.status === 'VALIDATED' && dryJob.inserted === 2 && dryJob.skipped === 1,
  `${dryJob?.inserted} ok, ${dryJob?.skipped} rejetée(s) : ${dryJob?.errors?.[0]?.message}`);
const notYet = await call('GET', '/api/v1/catalog/products/lookup?code=6111111111111', { token: t });
check('Rien d\'enregistré après le contrôle à blanc', notYet.status === 404);
const real = await call('POST', '/api/v1/imports?type=PRODUCTS&dryRun=false', { token: t, form: fd() });
const realJob = await waitJob(`/api/v1/imports/${real.json?.id}`, t);
check('Import catalogue validé', realJob?.status === 'COMPLETED' && realJob.inserted === 2);
const stockCsv = 'code;lot;peremption;boites;unites;prix_achat\nIMP1;IB01;03/2028;12;2;1500\nIMP3;SP01;31/12/2027;20;0;900\n';
const sf = new FormData(); sf.append('file', new Blob([stockCsv], { type: 'text/csv' }), 'stock.csv');
const stockJob = await waitJob(`/api/v1/imports/${(await call('POST', '/api/v1/imports?type=OPENING_STOCK&dryRun=false', { token: t, form: sf })).json?.id}`, t);
check('Import du stock d\'ouverture', stockJob?.status === 'COMPLETED' && stockJob.inserted === 2);
const ibu = await call('GET', '/api/v1/catalog/products/lookup?code=6111111111111', { token: t });
check('Stock importé (12 boîtes + 2 unités)', ibu.json?.stock?.boxes === 12 && ibu.json?.stock?.units === 2);
const xlsx = await call('GET', '/api/v1/exports/products?format=XLSX', { token: t });
check('Export catalogue Excel', xlsx.status === 200 && xlsx.bytes?.subarray(0, 2).toString() === 'PK', `${xlsx.bytes?.length} octets`);
const csvExport = await call('GET', '/api/v1/exports/stock?format=CSV', { token: t });
check('Export stock CSV', csvExport.status === 200 && csvExport.bytes?.toString('utf8').includes('Doliprane'));
const tpl = await call('GET', '/api/v1/imports/templates/OPENING_STOCK?format=CSV', { token: t });
check('Modèle d\'import', tpl.status === 200 && tpl.bytes?.toString('utf8').includes('peremption'));

// ------------------------------------------------------------- console
const consoleLogin = await call('POST', '/api/console/v1/auth/login', { body: { email: ADMIN_EMAIL, password: ADMIN_PASSWORD } });
const ct = consoleLogin.json?.accessToken;
const refs = await call('GET', '/api/console/v1/reference/products?q=' + encodeURIComponent('coartem 20/120'), { token: ct });
check('Console : recherche dans le référentiel', refs.status === 200 && refs.json.totalElements === 1);
const contributions = await call('GET', '/api/console/v1/reference/contributions', { token: ct });
check('Console : propositions des pharmacies', contributions.status === 200 && contributions.json.totalElements >= 1,
  `${contributions.json?.totalElements} en attente`);
const newTenant = await call('POST', '/api/console/v1/tenants', {
  token: ct, body: { info: { name: 'Pharmacie Chargement', city: 'Thiès' }, owner: { username: 'titulaire', firstName: 'A', lastName: 'B' } },
});
check('Console : création avec code généré', newTenant.status === 201, newTenant.json?.tenant?.code);
const load = await call('POST', `/api/console/v1/tenants/${newTenant.json?.tenant?.id}/catalog/load`, { token: ct, body: {} });
check('Console : chargement du catalogue et des catégories', load.status === 200 && load.json.productsCreated >= 11,
  `${load.json?.categoriesCreated} catégories, ${load.json?.productsCreated} articles, ${load.json?.barcodesCreated} codes`);
const refCsv = 'designation;dci;dosage;forme;unites_par_boite;categorie;prix_public;ean;cip;fournisseur;code_fournisseur\n'
  + 'Paracétamol Biogaran 1 g cp B/8;Paracétamol;1 g;Comprimé;8;ANTALGIQUES;1200;3400930000099;3000099;LABOREX;PARA1GB\n';
const rf = new FormData(); rf.append('file', new Blob([refCsv], { type: 'text/csv' }), 'referentiel.csv');
const refJob = await call('POST', '/api/console/v1/reference/imports?dryRun=false', { token: ct, form: rf });
const refDone = await waitJob(`/api/console/v1/reference/imports/${refJob.json?.id}`, ct);
check('Console : import du référentiel (codes EAN, CIP, fournisseur)', refDone?.status === 'COMPLETED' && refDone.inserted === 1,
  refDone?.errors?.[0]?.message ?? '');

console.log(failures === 0 ? '\nTous les contrôles de la phase 1 sont OK' : `\n${failures} contrôle(s) en échec`);
process.exit(failures === 0 ? 0 : 1);
