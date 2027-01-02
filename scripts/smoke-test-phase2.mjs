// Test de bout en bout de la phase 2 (caisse) contre une API démarrée avec les données de démonstration.
// Rejouable : réutilise une session ouverte, crée l'IPM / le client de test s'ils n'existent pas.
// Usage : node scripts/smoke-test-phase2.mjs [http://localhost:8094] [motDePasseDemo] [pinTitulaire]
import { randomUUID } from 'node:crypto';

const BASE = process.argv[2] ?? 'http://localhost:8094';
const DEMO_PASSWORD = process.argv[3] ?? 'demo1234';
const PIN = process.argv[4] ?? '2468'; // PIN de test du titulaire démo (défini par ce script)

let failures = 0;
const check = (label, ok, extra = '') => {
  console.log(`${ok ? 'OK  ' : 'FAIL'} ${label}${extra !== '' ? ' - ' + extra : ''}`);
  if (!ok) failures++;
};

async function call(method, path, { token, body } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch(BASE + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const type = res.headers.get('content-type') ?? '';
  const json = type.includes('json') ? await res.json() : null;
  const bytes = json ? null : Buffer.from(await res.arrayBuffer());
  return { status: res.status, json, bytes, type };
}

const login = async (username) => (await call('POST', '/api/v1/auth/login', {
  body: { tenantCode: 'PH-DEMO', username, password: DEMO_PASSWORD, channel: 'WEB' },
})).json?.accessToken;

const isPdf = (r) => r.status === 200 && r.type.includes('pdf') && r.bytes.subarray(0, 5).toString() === '%PDF-';

// ------------------------------------------------------------- connexions
const t = await login('titulaire');
const c = await login('caissier');
check('Connexion titulaire et caissier', !!t && !!c);

const pin = await call('PUT', '/api/v1/auth/pin', { token: t, body: { currentPassword: DEMO_PASSWORD, pin: PIN } });
check('PIN du titulaire défini (validations)', pin.status === 204, pin.json?.code);
const approval = async (permission) => (await call('POST', '/api/v1/auth/approvals', {
  token: c, body: { username: 'titulaire', pin: PIN, permission },
})).json?.approvalToken;

const denoms = (await call('GET', '/api/v1/settings/cash-denominations', { token: c })).json ?? [];
check('Coupures XOF disponibles pour le comptage', denoms.length >= 10, `${denoms.length} coupures`);
const byValue = (v) => denoms.find((d) => d.value === v)?.id;
/** Décompose un montant en coupures (glouton), pour un comptage juste. */
const countsFor = (amount) => {
  const out = [];
  let rest = amount;
  for (const d of [...denoms].sort((a, b) => b.value - a.value)) {
    const q = Math.floor(rest / d.value);
    if (q > 0) { out.push({ denominationId: d.id, quantity: q }); rest -= q * d.value; }
  }
  return { counts: out, rest };
};

// --------------------------------------------------------------- sessions
async function ensureSession(token, team) {
  const cur = await call('GET', '/api/v1/cash-sessions/current', { token });
  if (cur.status === 200) return { session: cur.json, reused: true };
  const open = await call('POST', '/api/v1/cash-sessions/open', {
    token, body: { team, counts: [{ denominationId: byValue(5000), quantity: 2 }, { denominationId: byValue(1000), quantity: 5 }] },
  });
  return { session: open.json, reused: false, status: open.status };
}
const sc = await ensureSession(c, 'MATIN');
check('Session de caisse du caissier ouverte', !!sc.session?.id,
  sc.reused ? `session existante ${sc.session?.number}` : `${sc.session?.number}, fond ${sc.session?.openingFloat} F`);
if (!sc.reused) check('Fond de caisse = 15 000 F (2 x 5 000 + 5 x 1 000)', sc.session.openingFloat === 15000);
const again = await call('POST', '/api/v1/cash-sessions/open', { token: c, body: { team: 'MATIN', counts: [] } });
check('Une seule caisse ouverte à la fois pour la pharmacie', again.json?.code === 'CASH_SESSION_ALREADY_OPEN');

// --------------------------------------------------------------- articles
const doli = (await call('GET', '/api/v1/catalog/products?q=' + encodeURIComponent('doliprane 1000 mg'), { token: c })).json?.content?.[0];
check('Doliprane trouvé', !!doli, doli && `${doli.salePriceBox} F la boîte / ${doli.retailPrice} F la ${doli.retailUnitLabel}`);
const stockUnits = async (id) => {
  const p = (await call('GET', `/api/v1/catalog/products/${id}`, { token: c })).json;
  return p.stock.boxes * p.unitsPerBox + p.stock.units;
};
const line = (productId, mode, quantity) => ({ productId, mode, quantity });
const sale = (lines, payments, extra = {}) => ({ clientUuid: randomUUID(), kind: 'SALE', lines, payments, ...extra });

/** Rejouabilité : réapprovisionne la démo si les passages précédents ont épuisé le stock. */
async function ensureStock(productName, minBoxes) {
  const p = (await call('GET', `/api/v1/catalog/products?q=${encodeURIComponent(productName)}`, { token: t })).json?.content?.[0];
  if (!p || p.stock.boxes >= minBoxes) return;
  const exp = new Date(); exp.setFullYear(exp.getFullYear() + 2);
  const r = await call('POST', '/api/v1/stock/receipts', {
    token: t, body: { productId: p.id, lotNumber: `SMOKE-${Date.now()}`, expiryDate: exp.toISOString().slice(0, 10),
      boxes: minBoxes * 2, units: 0, type: 'RECEIPT' },
  });
  console.log(`     (réapprovisionnement de ${p.name} : ${r.status === 201 || r.status === 200 ? 'ok' : r.json?.code})`);
}
await ensureStock('doliprane 1000 mg', 15);
await ensureStock('amoxicilline 500 mg gél', 3);

// ------------------------------------------------- 1. vente boîte + détail
const before = await stockUnits(doli.id);
const lines1 = [line(doli.id, 'BOX', 1), line(doli.id, 'UNIT', 2)];
const prev = await call('POST', '/api/v1/sales/preview', { token: c, body: sale(lines1, []) });
const total1 = doli.salePriceBox + 2 * doli.retailPrice;
check('Aperçu : prix calculés par le serveur', prev.status === 200 && prev.json.total === total1, `${prev.json?.total} F`);
const tendered = Math.ceil(total1 / 1000) * 1000 + 1000;
const req1 = sale(lines1, [{ method: 'CASH', amount: total1 }], { cashTendered: tendered });
const s1 = await call('POST', '/api/v1/sales', { token: c, body: req1 });
check('Vente en espèces encaissée', s1.status === 201 && s1.json.number?.startsWith('V-'), s1.json?.number ?? s1.json?.code);
check('Monnaie rendue', s1.json?.changeAmount === tendered - total1, `${s1.json?.changeAmount} F`);
const after1 = await stockUnits(doli.id);
check('Stock FEFO décrémenté (1 boîte + 2 unités)', before - after1 === doli.unitsPerBox + 2, `${before} -> ${after1} unités`);
const replay = await call('POST', '/api/v1/sales', { token: c, body: req1 });
check('Renvoi idempotent (même clientUuid, synchro hors ligne)', replay.json?.id === s1.json?.id && (await stockUnits(doli.id)) === after1);

const mism = await call('POST', '/api/v1/sales', { token: c, body: sale([line(doli.id, 'BOX', 1)], [{ method: 'WAVE', amount: 10 }]) });
check('Paiement ≠ montant dû refusé', mism.json?.code === 'PAYMENT_MISMATCH');

// -------------------------------------------------------- 2. paiement mixte
const total2 = 2 * doli.salePriceBox;
const mixed = await call('POST', '/api/v1/sales', {
  token: c, body: sale([line(doli.id, 'BOX', 2)], [{ method: 'WAVE', amount: 1000, reference: 'WV-123' },
    { method: 'ORANGE_MONEY', amount: total2 - 1000 }]),
});
check('Paiement combiné Wave + Orange Money', mixed.status === 201 && mixed.json.payments.length === 2);

// ------------------------------------------------------------- 3. remises
const disc = sale([line(doli.id, 'BOX', 2)], [{ method: 'CASH', amount: Math.round(total2 * 0.8) }], { discountPct: 20 });
const d1 = await call('POST', '/api/v1/sales', { token: c, body: disc });
// remise libre pour tout vendeur (plus de plafond ni de validation) ; le titulaire est prévenu
check('Remise 20 % acceptée au caissier sans validation', d1.status === 201 && d1.json.discountTotal > 0 && !d1.json.discountApprovedBy, d1.json?.code || '');
const discTok = await approval('pos:discount');
check('Validation du titulaire par PIN', !!discTok);

// ---------------------------------------------------------- 4. ordonnance
const rxProduct = (await call('GET', '/api/v1/catalog/products?q=' + encodeURIComponent('amoxicilline 500 mg gél'), { token: c })).json?.content?.[0];
if (rxProduct?.rxRequired) {
  const rxPay = [{ method: 'CASH', amount: rxProduct.salePriceBox }];
  const r1 = await call('POST', '/api/v1/sales', { token: c, body: sale([line(rxProduct.id, 'BOX', 1)], rxPay) });
  check('Médicament sur ordonnance : vérification exigée', r1.json?.code === 'PRESCRIPTION_REQUIRED');
  const r2 = await call('POST', '/api/v1/sales', {
    token: c, body: sale([line(rxProduct.id, 'BOX', 1)], rxPay, {
      prescription: { verified: true, number: 'ORD-2026-001', prescriber: 'Dr Sy' },
      approvals: { 'rx:validate': await approval('rx:validate') },
    }),
  });
  check('Vente sur ordonnance tracée', r2.status === 201 && r2.json.prescriptionNumber === 'ORD-2026-001',
    `contrôlée par ${r2.json?.prescriptionCheckedBy ?? r2.json?.code}`);
} else {
  check('Article sur ordonnance présent dans la démo', false, 'Amoxicilline introuvable ou sans ordonnance');
}

// ----------------------------------------------------- 5. tiers payant IPM
let payers = (await call('GET', '/api/v1/third-party-payers', { token: t })).json ?? [];
let ipm = payers.find((p) => p.shortName === 'IPM-SAHEL');
if (!ipm) {
  ipm = (await call('POST', '/api/v1/third-party-payers', {
    token: t, body: { name: 'IPM Sahel', shortName: 'IPM-SAHEL', kind: 'IPM', defaultCoveragePct: 80, active: true },
  })).json;
}
let member = (await call('GET', `/api/v1/third-party-payers/${ipm.id}/members?q=IPM-0001`, { token: c })).json?.content?.[0];
if (!member) {
  member = (await call('POST', `/api/v1/third-party-payers/${ipm.id}/members`, {
    token: t, body: { name: 'Mamadou Diallo', memberNumber: 'IPM-0001', familyCode: 'FAM-01', active: true },
  })).json;
}
check('IPM et adhérent disponibles', !!ipm?.id && !!member?.id);
const payerBefore = (await call('GET', `/api/v1/third-party-payers/${ipm.id}/statement`, { token: t })).json?.balance ?? 0;
const patient = Math.round(total2 * 0.2);
const ipmSale = await call('POST', '/api/v1/sales', {
  token: c, body: sale([line(doli.id, 'BOX', 2)], [{ method: 'CASH', amount: patient }], { payerId: ipm.id, memberId: member.id }),
});
check('Vente IPM : part patient 20 %', ipmSale.status === 201 && ipmSale.json.patientAmount === patient
  && ipmSale.json.payerAmount === total2 - patient, `patient ${ipmSale.json?.patientAmount} F / IPM ${ipmSale.json?.payerAmount} F`);
const payerAfter = (await call('GET', `/api/v1/third-party-payers/${ipm.id}/statement`, { token: t })).json?.balance;
check('Part IPM portée au relevé du tiers payant', payerAfter === payerBefore + (total2 - patient), `${payerBefore} -> ${payerAfter}`);

// ----------------------------------------------------- 6. vente hors visa
const visaBody = {
  clientUuid: randomUUID(), kind: 'VISA', lines: [{ label: 'Commande spéciale (hors stock)', mode: 'BOX', quantity: 1, unitPrice: 12000 }],
  payments: [{ method: 'TRANSFER', amount: 12000, reference: 'VIR-01' }],
};
const v1 = await call('POST', '/api/v1/sales', { token: c, body: visaBody });
check('Vente hors visa interdite au caissier', v1.status === 403);
const st = await ensureSession(t, 'MATIN');
check('Le titulaire vend dans la caisse en cours, ouverte par le caissier', st.reused && st.session?.id === sc.session?.id, st.session?.number);
const v2 = await call('POST', '/api/v1/sales', { token: t, body: visaBody });
check('Vente hors visa par le titulaire, facturée', v2.status === 201 && v2.json.number?.startsWith('HV-'), v2.json?.number ?? v2.json?.code);

// ------------------------------------------------- 7. attente / proforma
const held = await call('POST', '/api/v1/sales/hold', { token: c, body: sale([line(doli.id, 'UNIT', 1)], []) });
const heldList = (await call('GET', '/api/v1/sales/held', { token: c })).json ?? [];
check('Vente mise en attente', held.status === 201 && heldList.some((h) => h.id === held.json.id));
const fromHeld = await call('POST', '/api/v1/sales', {
  token: c, body: sale([line(doli.id, 'UNIT', 1)], [{ method: 'FREE_MONEY', amount: doli.retailPrice }], { heldSaleId: held.json.id }),
});
const heldAfter = (await call('GET', '/api/v1/sales/held', { token: c })).json ?? [];
check('Vente en attente reprise et encaissée', fromHeld.status === 201 && !heldAfter.some((h) => h.id === held.json.id));
const quote = await call('POST', '/api/v1/sales/quotes', { token: c, body: sale([line(doli.id, 'BOX', 3)], []) });
check('Facture proforma', quote.status === 201 && quote.json.number?.startsWith('PF-'), quote.json?.number);
check('Proforma PDF', isPdf(await call('GET', `/api/v1/sales/${quote.json.id}/invoice.pdf`, { token: c })));

// -------------------------------------------------- 8. annulation / avoir
const beforeVoid = await stockUnits(doli.id);
const vo1 = await call('POST', `/api/v1/sales/${mixed.json.id}/void`, { token: c, body: { reason: 'Erreur de saisie' } });
check('Annulation sans validation refusée au caissier', vo1.json?.code === 'APPROVAL_REQUIRED');
const vo2 = await call('POST', `/api/v1/sales/${mixed.json.id}/void`, {
  token: c, body: { reason: 'Erreur de saisie', approvalToken: await approval('pos:void') },
});
check('Annulation validée par le titulaire', vo2.json?.status === 'VOIDED', vo2.json?.voidedBy);
check('Stock remis après annulation', (await stockUnits(doli.id)) - beforeVoid === 2 * doli.unitsPerBox);
const unitLine = s1.json.lines.find((l) => l.mode === 'UNIT');
const ret = await call('POST', `/api/v1/sales/${s1.json.id}/returns`, {
  token: c, body: { lines: [{ saleLineId: unitLine.id, quantity: 1 }], reason: 'Retour client', refundMethod: 'CASH',
    restock: true, approvalToken: await approval('pos:void') },
});
check('Avoir : retour d\'une unité remboursée en espèces', ret.status === 201 && ret.json.number?.startsWith('AV-')
  && ret.json.total === doli.retailPrice, `${ret.json?.number} ${ret.json?.total} F`);

// ----------------------------------------------- 9. tickets et vérification
const rc = await call('GET', `/api/v1/sales/${s1.json.id}/receipt.pdf`, { token: c });
check('Ticket 80 mm PDF avec QR', isPdf(rc), `${rc.bytes?.length} octets`);
check('Facture A4 PDF', isPdf(await call('GET', `/api/v1/sales/${ipmSale.json.id}/invoice.pdf`, { token: c })));
const sig = new URL(s1.json.verificationUrl).searchParams.get('s');
const pub = await call('GET', `/api/v1/public/receipts/${s1.json.id}?s=${sig}`);
check('Vérification publique du reçu (QR)', pub.status === 200 && pub.json.authentic && pub.json.number === s1.json.number,
  pub.json?.pharmacy);
const forged = await call('GET', `/api/v1/public/receipts/${s1.json.id}?s=0000000000`);
check('Signature falsifiée rejetée', forged.status === 404);

// ------------------------------------------- 10. clients, bons, demandes
let cust = (await call('GET', '/api/v1/customers?q=Sahel', { token: t })).json?.content?.[0];
if (!cust) {
  cust = (await call('POST', '/api/v1/customers', {
    token: t, body: { name: 'Entreprise Sahel Services', code: 'CLI-001', kind: 'COMPANY', creditLimit: 50000, active: true },
  })).json;
}
const balBefore = (await call('GET', `/api/v1/customers/${cust.id}/statement`, { token: t })).json?.balance ?? 0;
const credit = await call('POST', '/api/v1/sales', {
  token: t, body: sale([line(doli.id, 'BOX', 1)], [{ method: 'CREDIT', amount: doli.salePriceBox }], { customerId: cust.id }),
});
check('Vente sur bon (moratoire) au client', credit.status === 201, credit.json?.code);
const paid = await call('POST', `/api/v1/customers/${cust.id}/payments`, {
  token: t, body: { amount: doli.salePriceBox, method: 'WAVE', reference: 'WV-REG' },
});
check('Règlement du bon', paid.status === 200 && paid.json.balance === balBefore, `solde ${paid.json?.balance} F`);
const dem = await call('POST', '/api/v1/demands', { token: c, body: { label: 'Ventoline spray', origin: 'ORDONNANCE' } });
check('Article demandé indisponible enregistré', dem.status === 201);

// ---------------------------------------------- 11. mouvements et clôture
const out = await call('POST', `/api/v1/cash-sessions/${sc.session.id}/movements`, {
  token: c, body: { type: 'CASH_OUT', amount: 500, reason: 'Achat eau' },
});
check('Sortie d\'espèces', out.status === 201);
const live = (await call('GET', `/api/v1/cash-sessions/${sc.session.id}/report`, { token: c })).json;
const expected = live?.live?.expectedCash;
check('Rapport en cours : espèces théoriques', Number.isInteger(expected), `${expected} F, ${live?.live?.salesCount} ventes`);

async function close(token, session, label) {
  const report = (await call('GET', `/api/v1/cash-sessions/${session.id}/report`, { token })).json;
  const { counts, rest } = countsFor(report.live.expectedCash);
  const readings = [{ typeCode: 'TEMP_SALLE', value: 24 }, { typeCode: 'TEMP_FRIGO', value: 5 }, { typeCode: 'WOYOFAL', value: 132.5 }];
  return call('POST', `/api/v1/cash-sessions/${session.id}/close`, {
    token, body: { counts, readings, differenceReason: rest ? `Reliquat ${rest} F non comptable` : null, notes: label },
  });
}
const noRead = await call('POST', `/api/v1/cash-sessions/${sc.session.id}/close`, { token: c, body: { counts: [], readings: [] } });
check('Clôture sans relevés refusée', noRead.json?.code === 'READING_REQUIRED', noRead.json?.detail);
const gap = await call('POST', `/api/v1/cash-sessions/${sc.session.id}/close`, {
  token: c, body: { counts: [], readings: [{ typeCode: 'TEMP_SALLE', value: 24 }, { typeCode: 'TEMP_FRIGO', value: 5 }, { typeCode: 'WOYOFAL', value: 130 }] },
});
check('Écart non justifié refusé', gap.json?.code === 'CASH_DIFFERENCE_REASON_REQUIRED');
const closed = await close(c, sc.session, 'Clôture test phase 2');
check('Clôture : comptage juste', closed.json?.status === 'CLOSED' && closed.json.cashDifference === 0,
  `compté ${closed.json?.countedCash} F, écart ${closed.json?.cashDifference ?? closed.json?.code}`);
const rp = await call('GET', `/api/v1/cash-sessions/${sc.session.id}/report.pdf`, { token: c });
check('Rapport de caisse PDF', isPdf(rp), `${rp.bytes?.length} octets`);
const voidClosed = await call('POST', `/api/v1/sales/${s1.json.id}/void`, { token: t, body: { reason: 'trop tard' } });
check('Annulation impossible après clôture (avoir obligatoire)', voidClosed.json?.code === 'SALE_STATE');
const val = await call('POST', `/api/v1/cash-sessions/${sc.session.id}/validate`, { token: t });
check('Validation de la caisse par le titulaire', val.json?.status === 'VALIDATED', val.json?.validatedBy);
const none = await call('GET', '/api/v1/cash-sessions/current', { token: t });
check('Caisse clôturée : plus aucune caisse en cours pour l\'équipe', none.status !== 200, none.json?.code);

// ------------------------------------------------------- 12. CRJ / registre
const daily = await call('GET', '/api/v1/sales/summary/daily', { token: t });
check('Compte rendu journalier par équipe', daily.status === 200 && daily.json.global.sales > 0,
  `${daily.json?.global?.sales} ventes, CA ${daily.json?.global?.revenue} F, équipes ${daily.json?.teams?.map((x) => x.team).join('/')}`);
const reg = await call('GET', '/api/v1/readings?typeCode=TEMP_FRIGO', { token: t });
check('Registre des températures', reg.status === 200 && reg.json.totalElements > 0);
const forbidden = await call('GET', '/api/v1/cash-sessions', { token: c });
check('Liste des sessions réservée au titulaire', forbidden.status === 403);

console.log(failures === 0 ? '\nTous les contrôles de la phase 2 sont passés.' : `\n${failures} contrôle(s) en échec.`);
process.exit(failures === 0 ? 0 : 1);
