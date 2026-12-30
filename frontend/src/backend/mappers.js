// Conversions entre les objets du backend Java (camelCase, UUID, montants entiers XOF, Instant ISO)
// et les enregistrements attendus par les écrans du template (colonnes « ProductName », « YES »/« NO », dates locales).

export const yn = (b) => (b ? 'YES' : 'NO');
export const isYes = (v) => v === true || String(v).toUpperCase() === 'YES';
const n = (v) => (Number.isFinite(Number(v)) ? Number(v) : 0);
const pad = (x) => String(x).padStart(2, '0');

/** Instant ISO -> « AAAA-MM-JJ HH:MM:SS » en heure locale (format des écrans). */
export function dt(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return String(iso);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}
export const day = (v) => (v ? String(v).slice(0, 10) : '');

/* ------------------------------------------------------------------ produits */

// Tableaux de l'officine (A = liste I, C = liste II, B = stupéfiants) <-> listes du template.
// ST = « sans tableau » (code 4 d'IGS v1) : vente libre, comme NONE.
const SCHEDULE_TO_LIST = { A: 'I', C: 'II', B: 'Stupéfiant', ST: '', NONE: '' };
const LIST_TO_SCHEDULE = { I: 'A', II: 'C', 'Stupéfiant': 'B', '': 'NONE' };
const CODE_TYPES = { EAN: 'Barcode', CIP: 'ProductCode' };

/** Article Java (+ lots du poste) -> produit du template (stock exprimé en boîtes, fractions pour le détail). */
export function productFromJava(p, batches = null, categories = {}, shelves = {}) {
  const upb = p.retailEnabled && p.unitsPerBox > 1 ? p.unitsPerBox : 1;
  const ean = (p.barcodes || []).find((b) => b.codeType === 'EAN');
  const cip = (p.barcodes || []).find((b) => b.codeType === 'CIP');
  let stockBoxes;
  let lots;
  // boîtes fermées et unités au détail (boîtes entamées) : affichage « 4 boîtes + 1 entamée (31 plaquettes) »
  let sealed;
  let loose;
  if (Array.isArray(batches)) {
    lots = batches.map((b) => ({ LotID: b.id, LotNo: b.lotNumber || '', ExpiryDate: day(b.expiryDate), Qty: Math.round(((b.sealedBoxes || 0) + (b.looseUnits || 0) / upb) * 10000) / 10000,
      SealedBoxes: b.sealedBoxes || 0, LooseUnits: upb > 1 ? b.looseUnits || 0 : 0, ReceivedAt: day(b.receivedAt) }))
      .filter((l) => l.Qty > 0)
      .sort((a, b) => (a.ExpiryDate || '9999').localeCompare(b.ExpiryDate || '9999'));
    stockBoxes = lots.reduce((a, l) => a + l.Qty, 0);
    sealed = lots.reduce((a, l) => a + l.SealedBoxes, 0);
    loose = lots.reduce((a, l) => a + l.LooseUnits, 0);
  } else {
    const st = p.stock || {};
    stockBoxes = upb > 1 ? (st.totalUnits || 0) / upb : (st.boxes || 0);
    sealed = st.boxes || 0;
    loose = upb > 1 ? st.units || 0 : 0;
    lots = [];
  }
  const cat = categories[p.categoryId];
  return {
    ProductID: p.id,
    ProductCode: p.internalCode || (cip ? cip.code : ''),
    Barcode: ean ? ean.code : (cip ? cip.code : ''),
    ProductName: p.name,
    Category: cat ? cat.name : '',
    CategoryID: p.categoryId || '',
    SubCategory: p.rubric || '',
    ProductType: 'Médicament',
    Brand: p.laboratory || '',
    DCI: p.dci || '',
    Dosage: p.dosage || '',
    Form: p.form || '',
    SizeVolume: p.packaging || '',
    Unit: p.form || '',
    SellingPrice: n(p.salePriceBox),
    PurchasePrice: n(p.purchasePriceBox),
    TaxRate: n(p.vatRate),
    StockTracking: yn(p.trackStock !== false), Watched: yn(!!p.watched),
    CurrentStock: Math.round(stockBoxes * 10000) / 10000,
    SealedBoxes: sealed,
    LooseUnits: loose,
    ReorderLevel: n(p.reorderMin),
    MaxStock: n(p.reorderMax),
    PrescriptionRequired: yn(p.rxRequired),
    DrugList: SCHEDULE_TO_LIST[p.drugSchedule] || '',
    DrugSchedule: p.drugSchedule || 'NONE',
    // pris en charge par le tiers payant : oui sauf article exclu sur sa fiche (la « liste sociale » d'IGS v1 est une autre information)
    Reimbursable: yn(!(p.attributes && (p.attributes.payerExcluded === true || p.attributes.freePrice === true))),
    SocialList: yn(p.socialList),
    // conditionnement à vérifier (reprise) : invendable tant que la fiche n'est pas revue et enregistrée
    UnitSetupRequired: yn(p.unitSetupRequired), UnitSetupNote: p.unitSetupNote || '',
    UnitsPerBox: upb > 1 ? upb : 0,
    UnitName: p.retailEnabled ? (p.retailUnitLabel || 'unité') : '',
    UnitPrice: p.retailEnabled ? n(p.retailPrice) : 0,
    RetailEnabled: yn(p.retailEnabled),
    Packaging: '',
    RackLocation: shelves[p.shelfId] ? shelves[p.shelfId].name : '',
    ShelfID: p.shelfId || '',
    ImageURL: p.imageMediaId ? '/api/v1/media/' + p.imageMediaId + '/content' : '',
    Status: p.status === 'INACTIVE' ? 'Inactive' : 'Active',
    ExpiryDate: lots.length ? lots[0].ExpiryDate : '',
    BatchNo: lots.length ? lots[0].LotNo : '',
    // dernier arrivage encore en stock (étiquettes : « Reçu le »)
    LastReceived: lots.reduce((a, l) => (l.ReceivedAt && l.ReceivedAt > a ? l.ReceivedAt : a), ''),
    Lots: lots,
    Completeness: p.completeness,
    MissingFields: p.missingFields || [],
    ProductFamily: p.productFamily || '',
    Attributes: p.attributes || {},
    Barcodes: p.barcodes || [],
    GlobalProductID: p.globalProductId || '',
    UpdatedAt: dt(p.updatedAt),
    _java: p
  };
}

/** Exclusion du tiers payant gardée dans les attributs de la fiche (« Pris en charge (tiers payant) ? » NON). */
function payerAttrs(attrs, reimbursable) {
  const out = { ...attrs };
  if (reimbursable === undefined) return out;
  // false = de nouveau pris en charge (le serveur retire la clé), true = à la charge du patient
  out.payerExcluded = !isYes(reimbursable);
  return out;
}

/** Produit saisi dans le formulaire du template -> ProductRequest Java (les champs absents gardent la valeur Java). */
export function productToJava(rec, existing = null, categoriesByName = {}) {
  const e = existing || {};
  const barcodes = [...(e.barcodes || []).filter((b) => !['EAN', 'CIP'].includes(b.codeType))];
  const bc = String(rec.Barcode ?? '').trim();
  const pc = String(rec.ProductCode ?? '').trim();
  if (bc) barcodes.push({ codeType: /^\d{7}$/.test(bc) ? 'CIP' : 'EAN', code: bc });
  else (e.barcodes || []).filter((b) => b.codeType === 'EAN').forEach((b) => barcodes.push(b));
  if (/^\d{7}$/.test(pc) && !barcodes.some((b) => b.code === pc)) barcodes.push({ codeType: 'CIP', code: pc });
  else (e.barcodes || []).filter((b) => b.codeType === 'CIP' && !barcodes.some((x) => x.code === b.code)).forEach((b) => barcodes.push(b));
  const upb = n(rec.UnitsPerBox ?? e.unitsPerBox);
  const retail = rec.RetailEnabled !== undefined ? isYes(rec.RetailEnabled) : (upb > 1 || !!e.retailEnabled);
  const cat = rec.Category !== undefined ? categoriesByName[String(rec.Category).toLowerCase()] : null;
  const pick = (v, fallback) => (v === undefined ? fallback : v);
  return {
    name: String(pick(rec.ProductName, e.name) || '').trim(),
    internalCode: /^\d{7}$/.test(pc) ? (e.internalCode || null) : (pc || e.internalCode || null),
    dci: pick(rec.DCI, e.dci) || null,
    dosage: pick(rec.Dosage, e.dosage) || null,
    form: pick(rec.Form ?? rec.Unit, e.form) || null,
    packaging: pick(rec.SizeVolume, e.packaging) || null,
    laboratory: pick(rec.Brand, e.laboratory) || null,
    categoryId: cat ? cat.id : (rec.CategoryID || e.categoryId || null),
    shelfId: rec.ShelfID || e.shelfId || null,
    drugSchedule: rec.DrugList !== undefined ? (rec.DrugList === '' && e.drugSchedule === 'ST' ? 'ST' : (LIST_TO_SCHEDULE[rec.DrugList] || 'NONE')) : (e.drugSchedule || 'NONE'),
    rubric: pick(rec.SubCategory, e.rubric) || null,
    socialList: rec.SocialList !== undefined ? isYes(rec.SocialList) : !!e.socialList,
    rxRequired: rec.PrescriptionRequired !== undefined ? isYes(rec.PrescriptionRequired) : !!e.rxRequired,
    vatRate: rec.TaxRate !== undefined && rec.TaxRate !== '' ? n(rec.TaxRate) : (e.vatRate ?? 0),
    purchasePriceBox: Math.round(n(pick(rec.PurchasePrice, e.purchasePriceBox))),
    salePriceBox: Math.round(n(pick(rec.SellingPrice, e.salePriceBox))),
    retailEnabled: retail && upb > 1,
    unitsPerBox: upb > 1 ? Math.round(upb) : 1,
    retailUnitLabel: retail && upb > 1 ? (rec.UnitName || e.retailUnitLabel || 'unité') : null,
    retailPrice: retail && upb > 1 && n(rec.UnitPrice ?? e.retailPrice) > 0 ? Math.round(n(rec.UnitPrice ?? e.retailPrice)) : null,
    reorderMin: Math.round(n(pick(rec.ReorderLevel, e.reorderMin))),
    reorderMax: Math.round(n(pick(rec.MaxStock, e.reorderMax))),
    trackStock: rec.StockTracking !== undefined ? isYes(rec.StockTracking) : e.trackStock !== false,
    attributes: payerAttrs(rec.Attributes || e.attributes || {}, rec.Reimbursable),
    barcodes,
    globalProductId: rec.GlobalProductID || e.globalProductId || null,
    productFamily: rec.ProductFamily || null
  };
}

/* -------------------------------------------------------------- paiements */

export const PAY_TO_JAVA = {
  'Espèces': 'CASH', Wave: 'WAVE', 'Orange Money': 'ORANGE_MONEY', 'Free Money': 'FREE_MONEY',
  'Carte bancaire': 'CARD', Carte: 'CARD', 'Chèque': 'CHEQUE', Virement: 'TRANSFER', 'Crédit': 'CREDIT',
  'Crédit client': 'CREDIT', 'Tiers payant': 'THIRD_PARTY'
};
export const PAY_FROM_JAVA = {
  CASH: 'Espèces', WAVE: 'Wave', ORANGE_MONEY: 'Orange Money', FREE_MONEY: 'Free Money', CARD: 'Carte bancaire',
  CHEQUE: 'Chèque', TRANSFER: 'Virement', CREDIT: 'Crédit client', THIRD_PARTY: 'Tiers payant',
  CUSTOMER_CREDIT: 'Avoir sur le compte client', MIXED: 'Plusieurs modes'
};
const fmtAmount = (v) => Math.round(Number(v) || 0).toLocaleString('fr-FR').replace(/\u202f|\u00a0/g, ' ');
/** « Wave 425 + Espèces 1 000 » : détail d'un paiement ou d'un remboursement par mode. */
export const splitText = (parts) => (parts || []).filter((p) => Number(p.amount) > 0)
  .map((p) => (PAY_FROM_JAVA[p.method] || p.method) + ' ' + fmtAmount(p.amount)).join(' + ');
export function payMethod(mode) {
  if (PAY_TO_JAVA[mode]) return PAY_TO_JAVA[mode];
  if (/cr[ée]dit/i.test(mode)) return 'CREDIT';
  // avoir du client (acompte, avoir gardé) : payé sur son compte, dans la limite de l'avoir
  if (/avoir/i.test(mode)) return 'CREDIT';
  throw new Error('Moyen de paiement « ' + mode + ' » inconnu du serveur IGS Pharma v2.');
}

/* ------------------------------------------------------------------ ventes */

const STATUS = { COMPLETED: 'Completed', VOIDED: 'Void', HELD: 'Held', QUOTE: 'Quote', CONVERTED: 'Converted' };

/** Vente Java -> { bill, items, payments } au format Bills / BillItems / Payments du template. */
export function saleFromJava(s, productsById = {}) {
  const payments = (s.payments || []).map((p, i) => ({
    PaymentID: s.id + '-' + i, BillID: s.id, DateTime: dt(s.completedAt || s.createdAt), PaymentMode: PAY_FROM_JAVA[p.method] || p.method,
    Amount: n(p.amount), Reference: p.reference || '', FeeAmount: n(p.feeAmount), Type: 'Sale', ShiftID: s.sessionId || '', Username: s.cashierName || ''
  }));
  const items = (s.lines || []).map((l) => {
    const p = productsById[l.productId] || {};
    const upb = n(p.UnitsPerBox) > 1 ? n(p.UnitsPerBox) : 1;
    const stockQty = l.mode === 'UNIT' ? l.quantity / upb : l.quantity;
    const lots = (l.allocations || []).map((a) => ({ lotNo: a.lotNumber || '', expiryDate: day(a.expiryDate), qty: Math.round((n(a.boxes) + n(a.units) / upb) * 10000) / 10000 }));
    return {
      BillItemID: l.id, BillID: s.id, ProductID: l.productId, ProductName: l.label, Category: p.Category || '',
      Qty: l.quantity, StockQty: stockQty, SaleUnit: l.mode === 'UNIT' ? 'unit' : 'box', UnitName: l.mode === 'UNIT' ? (p.UnitName || 'unité') : '',
      Price: n(l.unitPrice), ItemDiscount: n(l.discountAmount), TaxRate: n(l.vatRate), TaxAmount: 0, LineTotal: n(l.lineTotal),
      // prix modifié à la caisse : prix catalogue au moment de la vente et motif
      ListPrice: l.listPrice === null || l.listPrice === undefined ? null : n(l.listPrice), PriceEdited: yn(l.listPrice !== null && l.listPrice !== undefined),
      PriceNote: l.priceNote || '',
      PrescriptionRequired: yn(l.rxRequired), ReturnedQty: n(l.returnedQty), LotsJSON: JSON.stringify(lots),
      BatchNo: lots.map((x) => x.lotNo).filter(Boolean).join(', '), ExpiryDate: lots.length ? lots[0].expiryDate : ''
    };
  });
  const modes = [...new Set(payments.map((p) => p.PaymentMode))];
  // retours d'articles (avoirs) : montant remboursé et état de la facture
  const refunded = (s.lines || []).reduce((a, l) => a + (l.quantity ? Math.round(n(l.lineTotal) * n(l.returnedQty) / l.quantity) : 0), 0);
  const allBack = (s.lines || []).length > 0 && (s.lines || []).every((l) => n(l.returnedQty) >= l.quantity);
  const refundStatus = s.status === 'COMPLETED' && refunded > 0 ? (allBack ? 'Refunded' : 'Partial Refund') : null;
  const bill = {
    BillID: s.id, BillNo: s.number, DateTime: dt(s.completedAt || s.createdAt), OrderID: '', OrderType: s.orderType || 'Vente directe',
    TableNumber: '', CustomerID: s.customerId || '', CustomerName: s.customerName || 'Client de passage', Mobile: s.customerPhone || '',
    Cashier: s.cashierName || '', ShiftID: s.sessionId || '', Team: s.team || '', ItemCount: items.length, Subtotal: n(s.subtotal),
    DiscountAmount: n(s.discountTotal), TaxAmount: 0, ServiceCharge: 0, Tip: 0, GrandTotal: n(s.total), PaidAmount: n(s.paidAmount),
    ChangeDue: n(s.changeAmount), PaymentMode: modes.length > 1 ? 'Combiné' : (modes[0] || ''),
    // paiement combiné : part de chaque mode (« Wave 425 + Espèces 1 000 »)
    PaymentDetail: modes.length > 1 ? splitText(s.payments || []) : '', Status: refundStatus || STATUS[s.status] || s.status,
    Kind: s.kind, RefundAmount: refunded, VoidRefundReason: s.voidReason || '', VoidedBy: s.voidedBy || '', RxVerified: yn(!!s.prescriptionCheckedBy),
    PrescriptionRef: s.prescriptionNumber || '', PrescriberName: s.prescriber || '', Notes: s.notes || '',
    InsurerID: s.payerId || '', CoverageRate: n(s.coveragePct), InsurerShare: n(s.payerAmount), PatientShare: n(s.patientAmount),
    VerificationURL: s.verificationUrl || '', ValidUntil: day(s.validUntil)
  };
  return { bill, items, payments, kotNumbers: [] };
}

/* ------------------------------------------------------------------ clients */

export function customerFromJava(c, members = []) {
  const m = members.find((x) => x.customerId === c.id && x.active);
  return {
    CustomerID: c.id, CustomerCode: c.code || '', CustomerName: c.name, Mobile: c.phone || '', WhatsApp: c.whatsapp || '',
    Email: c.email || '', Address: c.address || '', Kind: c.kind || 'INDIVIDUAL', CreditLimit: n(c.creditLimit),
    Balance: n(c.balance), LoyaltyPoints: 0, Status: c.active ? 'Active' : 'Inactive', Notes: c.notes || '', DateOfBirth: '',
    InsurerID: m ? m.payerId : '', MemberNo: m ? m.memberNumber : '', MemberID: m ? m.id : '', Coverage: m ? n(m.effectiveCoveragePct ?? m.coveragePct) : ''
  };
}

export function customerToJava(rec, existing = {}) {
  return {
    name: String(rec.CustomerName ?? existing.name ?? '').trim(),
    code: rec.CustomerCode ?? existing.code ?? null,
    phone: rec.Mobile ?? existing.phone ?? null,
    whatsapp: rec.WhatsApp ?? existing.whatsapp ?? null,
    email: (rec.Email ?? existing.email) || null,
    address: rec.Address ?? existing.address ?? null,
    kind: rec.Kind || existing.kind || 'INDIVIDUAL',
    creditLimit: Math.round(n(rec.CreditLimit ?? existing.creditLimit)),
    active: rec.Status !== undefined ? rec.Status !== 'Inactive' : existing.active !== false,
    notes: rec.Notes ?? existing.notes ?? null
  };
}

export function payerFromJava(p) {
  return {
    InsurerID: p.id, Name: p.name, ShortName: p.shortName || '', Kind: p.kind, Type: p.kind, DefaultCoverage: n(p.defaultCoveragePct),
    Phone: p.phone || '', Email: p.email || '', Address: p.address || '', Status: p.active ? 'Active' : 'Inactive',
    Balance: n(p.balance), RequireRef: 'NO', AutoMonthly: yn(!!p.autoMonthly)
  };
}

/* ------------------------------------------------------------ sessions de caisse */

const SESSION_STATUS = { OPEN: 'Open', CLOSED: 'Closed', VALIDATED: 'Closed' };
// les écrans affichent ShiftID : numéro lisible de la session ; l'UUID Java est retrouvé par shiftUuid()
const SHIFT_IDS = {};
export const shiftUuid = (idOrNumber) => SHIFT_IDS[idOrNumber] || idOrNumber;
export function shiftFromJava(s) {
  if (!s) return null;
  const sum = s.summary || {};
  if (s.number) SHIFT_IDS[s.number] = s.id;
  return {
    ShiftID: s.number || s.id, ShiftUUID: s.id, ShiftNo: s.number, Team: s.team || '', Username: s.cashierName || '', CashierID: s.cashierId,
    OpeningTime: dt(s.openedAt), ClosingTime: dt(s.closedAt), OpeningCash: n(s.openingFloat), ExpectedCash: s.expectedCash ?? '',
    ClosingCash: s.countedCash ?? '', Difference: s.cashDifference ?? '', DifferenceReason: s.differenceReason || '',
    Status: SESSION_STATUS[s.status] || s.status, JavaStatus: s.status, Validated: yn(!!s.validatedAt), ValidatedBy: s.validatedBy || '',
    Notes: s.notes || '', TotalSales: n(sum.salesTotal ?? sum.total), CashSales: n(sum.cash ?? sum.CASH), Summary: sum,
    OriginalClosing: sum.cashierCountedCash ?? '', OriginalOpening: sum.cashierOpeningFloat ?? '',
    Corrections: [...(sum.corrections || []).map((c) => c.what === 'SALE'
      ? `Vente ${c.sale} corrigée (${c.difference > 0 ? '+' : ''}${c.difference}) : attendu ${c.from} → ${c.to} par ${c.by} : ${c.reason}`
      : c.what === 'PAYMENT_UPDATED' || c.what === 'PAYMENT_DELETED'
        ? `Versement de ${c.customer} ${c.what === 'PAYMENT_DELETED' ? 'supprimé' : 'modifié'} : attendu ${c.from} → ${c.to} par ${c.by} : ${c.reason}`
        : `${c.what === 'COUNT' ? 'Comptage' : 'Fond'} ${c.from} → ${c.to} par ${c.by} : ${c.reason}`),
    ...(sum.forcedClose ? [`Fermée par ${sum.forcedBy} : ${sum.forcedReason}${sum.countedUnknown ? ' (tiroir non compté)' : ''}`] : [])].join(' ; ')
  };
}

/* ------------------------------------------------------ numéros lisibles <-> UUID */
// Les écrans affichent l'identifiant (PurchaseID, InvID…) : on y met le numéro lisible du serveur
// (BL-2026-00012) et l'aiguilleur retrouve l'UUID Java quand ce numéro revient dans une URL.
const ALIASES = {};
export function alias(number, uuid) {
  if (!uuid) return number || '';
  if (!number) return uuid;
  ALIASES[number] = uuid;
  return number;
}
export const realId = (x) => ALIASES[x] || x;
