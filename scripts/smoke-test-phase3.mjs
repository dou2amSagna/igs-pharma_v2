// Test de bout en bout de la phase 3 (approvisionnement, finance, tableaux de bord) contre une API démarrée
// avec les données de démonstration. Rejouable : chaque passage crée ses propres articles, BL et comptes.
// Usage : node scripts/smoke-test-phase3.mjs [http://localhost:8094] [motDePasseDemo]
import { randomUUID } from 'node:crypto';

const BASE = process.argv[2] ?? 'http://localhost:8094';
const DEMO_PASSWORD = process.argv[3] ?? 'demo1234';
const RUN = Date.now().toString().slice(-7); // suffixe unique par passage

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

const login = async (username) => (await call('POST', '/api/v1/auth/login', {
  body: { tenantCode: 'PH-DEMO', username, password: DEMO_PASSWORD, channel: 'WEB' },
})).json?.accessToken;
const file = (content, name, type) => { const f = new FormData(); f.append('file', new Blob([content], { type }), name); return f; };
const isPdf = (r) => r.status === 200 && r.bytes?.subarray(0, 5).toString() === '%PDF-';
const today = new Date().toLocaleDateString('sv-SE', { timeZone: 'Africa/Dakar' }); // AAAA-MM-JJ
const inTwoYears = (() => { const d = new Date(); d.setFullYear(d.getFullYear() + 2); return d; })();
const frDate = (d) => d.toLocaleDateString('fr-FR', { timeZone: 'Africa/Dakar' }); // JJ/MM/AAAA

const t = await login('titulaire');
const compta = await login('comptable');
check('Connexion titulaire et comptable', !!t && !!compta);

// ========================================================= approvisionnement
const suppliers = (await call('GET', '/api/v1/purchasing/suppliers', { token: t })).json ?? [];
const laborex = suppliers.find((s) => s.code === 'LABOREX');
check('Fournisseurs du référentiel proposés à la pharmacie', suppliers.length >= 5 && !!laborex,
  `${suppliers.length} fournisseurs, profil d'échange Laborex v${laborex?.exchangeProfileVersion}`);
check('Achats interdits au comptable', (await call('GET', '/api/v1/purchasing/suppliers', { token: compta })).status === 403);

const cip = `34009${RUN}${String(Math.floor(Math.random() * 10))}`.slice(0, 13);
const prod = await call('POST', '/api/v1/catalog/products', {
  token: t,
  body: {
    name: `Ibuprofène 400 mg cp B/30 (${RUN})`, purchasePriceBox: 1200, salePriceBox: 1800, unitsPerBox: 3,
    retailUnitLabel: 'plaquette', reorderMin: 4, reorderMax: 12, barcodes: [{ codeType: 'CIP', code: cip }],
  },
});
check('Article de test avec CIP', prod.status === 201, prod.json?.code);
const pid = prod.json?.id;

const sugg = (await call('GET', '/api/v1/purchasing/suggestions?coverDays=15&historyDays=30', { token: t })).json ?? [];
const mine = sugg.find((s) => s.productId === pid);
check('Suggestion de commande (stock nul sous le seuil)', mine?.suggestedBoxes === 12, `${mine?.suggestedBoxes} boîtes`);
const order = await call('POST', '/api/v1/purchasing/orders/from-suggestions', {
  token: t, body: { supplierId: laborex.id, productIds: [pid], coverDays: 15, historyDays: 30 },
});
check('BC créé depuis les suggestions', order.status === 201 && order.json.number?.startsWith('BC-'),
  `${order.json?.number}, ${order.json?.totalTtc} F TTC`);
const exportCheck = await call('GET', `/api/v1/purchasing/orders/${order.json.id}/export/check`, { token: t });
check('Contrôle des codes avant export', exportCheck.json?.mapped === 1 && exportCheck.json?.codeType === 'CIP');
const csvOrder = await call('GET', `/api/v1/purchasing/orders/${order.json.id}/export.csv`, { token: t });
const csvText = csvOrder.bytes?.toString('latin1') ?? '';
check('BC au format CSV de l\'extranet', csvOrder.status === 200 && csvText.startsWith('CODE;DESIGNATION;QUANTITE')
  && csvText.includes(`${cip};`), csvText.split('\r\n')[1]);
check('BC passé à « envoyé »', (await call('GET', `/api/v1/purchasing/orders/${order.json.id}`, { token: t })).json?.status === 'SENT');
check('BC PDF', isPdf(await call('GET', `/api/v1/purchasing/orders/${order.json.id}/pdf`, { token: t })));

// BL CSV du fournisseur : 10 boîtes + 1 gratuite au lieu de 12, une ligne inconnue
const blRef = `BL-${RUN}`;
const blCsv = `CODE;DESIGNATION;QUANTITE;UG;LOT;PEREMPTION;PU;TVA\n${cip};IBUPROFENE 400;10;1;LOT${RUN};${frDate(inTwoYears)};1 250;0\n`
  + `0000000000000;ARTICLE INCONNU ${RUN};1;0;;;500;0\n`;
const imp = await call('POST', `/api/v1/purchasing/deliveries/import?supplierId=${laborex.id}&orderId=${order.json.id}`, {
  token: t, form: file(blCsv, `${blRef}.csv`, 'text/csv'),
});
check('Import du BL CSV selon le profil du fournisseur', imp.status === 201 && imp.json.lines.length === 2,
  `${imp.json?.number}, ${imp.json?.unmatchedLines} ligne(s) non reconnue(s)`);
const l1 = imp.json?.lines?.[0];
check('Ligne rapprochée par CIP avec la commande', l1?.matchMethod === 'CIP' && l1?.orderedQty === 12,
  l1?.warnings?.join(' / '));
const blocked = await call('POST', `/api/v1/purchasing/deliveries/${imp.json.id}/validate`, { token: t, body: {} });
check('Validation bloquée tant qu\'une ligne n\'a pas d\'article', blocked.json?.code === 'DELIVERY_UNMATCHED');
const l2 = imp.json.lines[1];
await call('PUT', `/api/v1/purchasing/deliveries/${imp.json.id}/lines/${l2.id}`, {
  token: t, body: { rawCode: l2.rawCode, rawLabel: l2.rawLabel, quantity: 1, ignored: true },
});
const validated = await call('POST', `/api/v1/purchasing/deliveries/${imp.json.id}/validate`, { token: t, body: {} });
check('BL validé (ligne inconnue ignorée)', validated.json?.status === 'VALIDATED', validated.json?.code);
const after = (await call('GET', `/api/v1/catalog/products/${pid}`, { token: t })).json;
check('Entrée en stock (10 + 1 gratuite) et prix d\'achat mis à jour', after?.stock?.boxes === 11 && after?.purchasePriceBox === 1250,
  `${after?.stock?.boxes} boîtes, PA ${after?.purchasePriceBox} F`);
const orderAfter = (await call('GET', `/api/v1/purchasing/orders/${order.json.id}`, { token: t })).json;
check('Commande partiellement livrée', orderAfter?.status === 'PARTIAL');
check('Comparaison des prix fournisseurs', (await call('GET', `/api/v1/purchasing/products/${pid}/prices`, { token: t })).json?.[0]?.minPrice === 1250);

const candidates = (await call('GET', '/api/v1/purchasing/returns/candidates?withinDays=0', { token: t })).json ?? [];
if (candidates.length > 0) {
  const c = candidates[0];
  const ret = await call('POST', '/api/v1/purchasing/returns', {
    token: t, body: { supplierId: laborex.id, reason: 'EXPIRED', lines: [{ batchId: c.batchId, boxes: Math.min(1, c.boxes), units: c.boxes > 0 ? 0 : Math.min(1, c.units) }] },
  });
  const shipped = await call('POST', `/api/v1/purchasing/returns/${ret.json?.id}/ship`, { token: t });
  const credited = await call('POST', `/api/v1/purchasing/returns/${ret.json?.id}/credit`, {
    token: t, body: { creditReference: `AV-${RUN}`, amount: ret.json?.total ?? 0 },
  });
  check('Retour fournisseur d\'un lot périmé jusqu\'à l\'avoir', shipped.json?.status === 'SHIPPED' && credited.json?.status === 'CREDITED',
    `${ret.json?.number} ${c.productName} lot ${c.lotNumber}`);
} else {
  check('Retour fournisseur (aucun lot périmé restant dans la démo)', true, 'ignoré');
}

// ================================================================ finance
const bank = await call('POST', '/api/v1/finance/bank-accounts', {
  token: compta, body: { name: `CBAO ${RUN}`, bankName: 'CBAO', accountNumber: `SN-${RUN}`, openingBalance: 200000 },
});
check('Compte bancaire (comptable)', bank.status === 201);
await call('POST', `/api/v1/finance/bank-accounts/${bank.json.id}/cheque-books`, { token: compta, body: { firstNumber: 1001, lastNumber: 1025 } });
const dep = await call('POST', `/api/v1/finance/bank-accounts/${bank.json.id}/operations`, {
  token: compta, body: { type: 'DEPOSIT', depositKind: 'RECETTE', businessDate: today, amount: 30000, label: 'Versement recette', receiptNumber: `R-${RUN}` },
});
check('Versement de recette', dep.status === 201 && dep.json.amount === 30000);
const cats = (await call('GET', '/api/v1/finance/expense-categories', { token: compta })).json ?? [];
const woyofal = cats.find((c) => c.code === 'WOYOFAL');
const exp = await call('POST', '/api/v1/finance/expenses', {
  token: compta, body: { categoryId: woyofal.id, label: 'Recharge Woyofal', amount: 20000, paymentMethod: 'CHEQUE', paidFrom: 'BANK',
    bankAccountId: bank.json.id, energyKwh: 180, beneficiary: 'Senelec' },
});
check('Dépense payée par chèque (numéro attribué)', exp.status === 201 && exp.json.chequeNumber === 1001, `chèque n° ${exp.json?.chequeNumber}`);
const inv = await call('POST', '/api/v1/finance/supplier-invoices', {
  token: compta, body: { supplierId: laborex.id, supplierInvoiceNumber: `FA-${RUN}`, invoiceDate: today, periodFrom: today, periodTo: today,
    totalHt: 12500, totalVat: 0, autoMatchDeliveries: true },
});
check('Facture fournisseur rapprochée du BL', inv.status === 201 && inv.json.deliveryIds.includes(imp.json.id),
  `${inv.json?.deliveryIds?.length} BL, écart ${inv.json?.gapWithDeliveries} F`);
const pay = await call('POST', `/api/v1/finance/supplier-invoices/${inv.json.id}/payments`, {
  token: compta, body: { amount: 12500, method: 'TRANSFER', bankAccountId: bank.json.id, reference: `VIR-${RUN}` },
});
check('Facture réglée par virement', pay.json?.status === 'PAID');
const accounts = (await call('GET', '/api/v1/finance/bank-accounts', { token: compta })).json ?? [];
check('Solde bancaire', accounts.find((a) => a.id === bank.json.id)?.balance === 200000 + 30000 - 20000 - 12500,
  `${accounts.find((a) => a.id === bank.json.id)?.balance} F`);

// Bordereau IPM : une vente IPM du jour puis facturation, rejet partiel et règlement
let session = (await call('GET', '/api/v1/cash-sessions/current', { token: t })).json;
const openedHere = !session?.id;
if (openedHere) session = (await call('POST', '/api/v1/cash-sessions/open', { token: t, body: { team: 'MATIN', counts: [] } })).json;
const payers = (await call('GET', '/api/v1/third-party-payers', { token: t })).json ?? [];
const ipm = payers.find((p) => p.shortName === 'IPM-SAHEL') ?? payers[0];
const member = ipm && (await call('GET', `/api/v1/third-party-payers/${ipm.id}/members?q=IPM-0001`, { token: t })).json?.content?.[0];
let payerInvoice = null;
if (ipm && member) {
  const total = 2 * after.salePriceBox;
  const patient = total - Math.round(total * Number(member.coveragePct ?? ipm.defaultCoveragePct) / 100);
  const sale = await call('POST', '/api/v1/sales', {
    token: t, body: { clientUuid: randomUUID(), kind: 'SALE', lines: [{ productId: pid, mode: 'BOX', quantity: 2 }],
      payerId: ipm.id, memberId: member.id, payments: [{ method: 'CASH', amount: patient }] },
  });
  check('Vente IPM du jour', sale.status === 201, sale.json?.code ?? `${sale.json?.payerAmount} F à la charge de l'IPM`);
  payerInvoice = await call('POST', '/api/v1/finance/payer-invoices', {
    token: compta, body: { payerId: ipm.id, periodFrom: today, periodTo: today },
  });
  const line = payerInvoice.json?.lines?.find((l) => l.saleId === sale.json?.id);
  check('Bordereau IPM de la période', payerInvoice.status === 201 && !!line, `${payerInvoice.json?.number}, ${payerInvoice.json?.lines?.length} dossier(s), ${payerInvoice.json?.total} F`);
  check('Bordereau PDF', isPdf(await call('GET', `/api/v1/finance/payer-invoices/${payerInvoice.json.id}/pdf`, { token: compta })));
  await call('POST', `/api/v1/finance/payer-invoices/${payerInvoice.json.id}/send`, { token: compta });
  await call('POST', `/api/v1/finance/payer-invoices/${payerInvoice.json.id}/lines/${line.id}/reject`, {
    token: compta, body: { amount: 500, reason: 'Produit non couvert' },
  });
  const settled = await call('POST', `/api/v1/finance/payer-invoices/${payerInvoice.json.id}/payments`, {
    token: compta, body: { amount: payerInvoice.json.total - 500, method: 'TRANSFER', bankAccountId: bank.json.id, reference: `IPM-${RUN}` },
  });
  check('Rejet partiel puis règlement du bordereau', settled.json?.status === 'PAID' && settled.json?.rejectedAmount === 500);
} else {
  check('IPM de démonstration disponible', false, 'lancer d\'abord le scénario de la phase 2');
}

// ============================================================== rapports
const rec = await call('GET', `/api/v1/finance/reconciliations/${today}`, { token: compta });
check('Recette corrigée du jour', rec.status === 200 && rec.json.cashDeposited >= 30000,
  `CA ${rec.json?.revenue} F, espèces comptées ${rec.json?.cashCounted} F, versé ${rec.json?.cashDeposited} F`);
const decl = await call('PUT', `/api/v1/finance/reconciliations/${today}`, {
  token: compta, body: { amounts: [{ method: 'WAVE', declared: 1000, note: 'Relevé Wave' }] },
});
check('Rapprochement des relevés par mode', decl.json?.methods?.some((m) => m.method === 'WAVE' && m.declared === 1000));
const monthStart = `${today.slice(0, 8)}01`;
const sum = await call('GET', `/api/v1/finance/summary?from=${monthStart}&to=${today}`, { token: compta });
check('Résumé financier du mois', sum.status === 200 && sum.json.monthly.length === 12,
  `CA net ${sum.json?.netRevenue} F, marge ${sum.json?.grossMarginPct} %, dépenses ${sum.json?.expenses} F, TVA due ${sum.json?.vatDue} F`);
const journal = await call('GET', `/api/v1/finance/journals/SALES?from=${monthStart}&to=${today}&format=CSV`, { token: compta });
check('Journal des ventes CSV', journal.status === 200 && journal.bytes.toString('utf8').includes('Numéro'));
const opening = await call('POST', '/api/v1/finance/opening-balances/import?dryRun=true', {
  token: compta, form: file('type;code;nom;montant\nCUSTOMER;CLI-OUV;Client ouverture;15000\nPAYER;INCONNU;;100\n', 'ouverture.csv', 'text/csv'),
});
check('Soldes d\'ouverture : contrôle à blanc avec erreur détectée', opening.json?.dryRun && opening.json?.errors?.length === 1,
  opening.json?.errors?.[0]);

const ov = await call('GET', '/api/v1/dashboard/overview', { token: compta });
check('Tableau de bord du jour (CRJ, comparaisons, alertes)', ov.status === 200 && ov.json.comparisons.length === 3,
  `CA ${ov.json?.today?.revenue} F, ${ov.json?.today?.sales} ventes, ${ov.json?.alerts?.expiredBatches} lot(s) périmé(s)`);
const top = await call('GET', `/api/v1/dashboard/top-products?from=${monthStart}&to=${today}&by=QUANTITY&limit=5`, { token: compta });
check('Articles les plus vendus', top.status === 200 && Array.isArray(top.json), top.json?.[0]?.name);
check('Fréquentation horaire', (await call('GET', `/api/v1/dashboard/hourly?from=${monthStart}&to=${today}`, { token: compta })).json?.length === 24);
const stockValue = await call('GET', '/api/v1/dashboard/stock-value', { token: compta });
check('Valeur du stock', stockValue.json?.valueAtCost > 0, `${stockValue.json?.valueAtCost} F au coût, ${stockValue.json?.valueAtSalePrice} F au prix de vente`);
const xlsx = await call('GET', `/api/v1/dashboard/exports/cashiers?from=${monthStart}&to=${today}&format=XLSX`, { token: compta });
check('Export Excel du classement des caisses', xlsx.status === 200 && xlsx.bytes.subarray(0, 2).toString() === 'PK');
const rcv = await call('GET', '/api/v1/dashboard/receivables', { token: compta });
check('Créances clients à relancer', rcv.status === 200, `${rcv.json?.length} client(s)${rcv.json?.[0]?.whatsappLink ? ', lien WhatsApp prêt' : ''}`);

// Clôture de la session ouverte pour ce scénario
if (openedHere && session?.id) {
  const denoms = (await call('GET', '/api/v1/settings/cash-denominations', { token: t })).json ?? [];
  const report = (await call('GET', `/api/v1/cash-sessions/${session.id}/report`, { token: t })).json;
  let rest = report.live.expectedCash;
  const counts = [];
  for (const d of [...denoms].sort((a, b) => b.value - a.value)) {
    const q = Math.floor(rest / d.value);
    if (q > 0) { counts.push({ denominationId: d.id, quantity: q }); rest -= q * d.value; }
  }
  const closed = await call('POST', `/api/v1/cash-sessions/${session.id}/close`, {
    token: t, body: { counts, readings: [{ typeCode: 'TEMP_SALLE', value: 24 }, { typeCode: 'TEMP_FRIGO', value: 5 }, { typeCode: 'WOYOFAL', value: 120 }],
      differenceReason: rest ? 'Reliquat' : null },
  });
  check('Clôture de la session du scénario', closed.json?.status === 'CLOSED');
}

console.log(failures === 0 ? '\nTous les contrôles de la phase 3 sont passés.' : `\n${failures} contrôle(s) en échec.`);
process.exit(failures === 0 ? 0 : 1);
