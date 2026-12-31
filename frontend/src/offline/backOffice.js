// BL fournisseurs et avoirs clients pendant une coupure, tenus par le poste comme la vente et la caisse.
//  - BL saisi à la main (Achats · saisie du BL) : enregistré au journal, stock du poste mis à jour (lignes datées) ;
//  - BL chargé d'un fichier CSV / Excel : lu et rapproché du catalogue sur le poste (offline/blImport.js) ;
//    un PDF ou une photo se lit sur le serveur : le fichier est gardé sur le poste et proposé au retour du réseau ;
//  - brouillons de BL : gardés sur le poste, envoyés au serveur au retour du réseau ;
//  - avoirs clients : création, avoir en argent, paiement, client prévenu, remise, annulation ; remise à la caisse
//    par une vente de la coupure (le serveur rattache la vente à l'avoir).
// Au retour du réseau, routes/offline.js convertit le journal en opérations du serveur (/sync/push), dans l'ordre.
import { useSession } from '../stores/session.js';
import { api } from '../api.js';
import { idbGet, idbSet } from './idb.js';
import { encryptJson, decryptJson } from './crypto.js';
import { previewRows, matchLines } from './blImport.js';
import { previewOut, importLine } from '../backend/routes/purchases.js';
import { realId } from '../backend/mappers.js';
import { num, yes } from '../utils/format.js';

const fr = (n) => Math.round(num(n)).toLocaleString('fr-FR');
const nowIso = () => new Date().toISOString();
const pad = (n) => String(n).padStart(2, '0');
const localDay = (d = new Date()) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const stamp = (d = new Date()) => `${localDay(d)} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
const bodyOf = (e) => { try { return JSON.parse(e.body); } catch (x) { return { payload: {} }; } };
const me = () => { const u = useSession().user || {}; return { id: u.id, name: u.name || u.username || '' }; };
const WAIT_NET = 'attend le retour du réseau';

/* ------------------------------------------------------------------ petits stockages chiffrés du poste */
async function readBox(store, key) {
  const box = await idbGet(key);
  if (!box || !store._keys) return [];
  try { return await decryptJson(store._keys.data, box); } catch (e) { return []; }
}
async function writeBox(store, key, list) { await idbSet(key, await encryptJson(store._keys.data, list)); }

/* ------------------------------------------------------------------ stock de la copie du poste */
function addStock(snap, productId, boxes, salePrice) {
  const p = (snap.products || []).find((x) => x.ProductID === productId);
  if (!p) return;
  if (boxes && yes(p.StockTracking ?? 'YES')) p.CurrentStock = Math.round((num(p.CurrentStock) + boxes) * 1000000) / 1000000;
  if (num(salePrice) > 0) p.SellingPrice = num(salePrice);
}
const productOf = (snap, id) => (snap.products || []).find((x) => x.ProductID === id) || null;

/* ------------------------------------------------------------------ BL : saisie et chargement */
function supplierName(snap, id) {
  const s = (snap.suppliers || []).find((x) => x.SupplierID === id);
  return s ? s.SupplierName : '';
}
/** Ligne de la liste des achats pour un BL de la coupure (numéro provisoire HL-…, définitif au retour du réseau). */
function purchaseRow(e, snap) {
  const d = e.display || {};
  const sent = e.status === 'sent' && e.ref;
  return {
    PurchaseID: e.id, PurchaseUUID: e.id, PurchaseNo: sent ? e.ref : e.id, Date: d.date || '', SupplierID: d.supplierId || '', SupplierName: d.supplierName || supplierName(snap, d.supplierId),
    InvoiceNo: d.invoiceNo || '', Subtotal: d.ht || 0, TaxAmount: d.vat || 0, Total: d.total || 0, PaidAmount: d.paid || 0, PaymentStatus: d.paid >= d.total && d.total > 0 ? 'Paid' : d.paid > 0 ? 'Partial' : 'Unpaid',
    InvoiceID: '', Status: d.pendingLines ? 'Pending' : 'Received', PendingLines: d.pendingLines || 0,
    Notes: (sent ? 'Envoyé au serveur (' + e.ref + ')' : 'Enregistré pendant la coupure : envoyé au retour du réseau') + (d.notes ? ' · ' + d.notes : ''),
    CreatedBy: e.userName || '', CreatedAt: e.createdAt, Validated: true, Offline: true
  };
}
const isBl = (e) => e.type === 'purchase' || e.type === 'blImport';

async function recordEntry(store, body) {
  const snap = store._snap;
  const items = (body.items || []).filter((it) => it.productId);
  if (!items.length) throw new Error('Ajoutez au moins une ligne.');
  if (!body.supplierId) throw new Error('Choisissez un fournisseur dans la liste.');
  let ht = 0;
  let vat = 0;
  let pendingLines = 0;
  const shown = items.map((it) => {
    const f = num(it.conversionFactor) || 1;
    const lineHt = num(it.qty) * num(it.rate);
    ht += lineHt;
    vat += lineHt * num(it.taxRate) / 100;
    const delivered = it.delivered !== false;
    const dated = !!it.expiryDate;
    if (delivered && !dated) pendingLines++;
    const p = productOf(snap, it.productId) || {};
    return { PurchaseItemID: '', ProductID: it.productId, ProductName: p.ProductName || it.productName || '', Qty: num(it.qty), PurchaseUnit: '', ConversionFactor: f,
      StockQty: Math.round((num(it.qty) + num(it.freeQty)) * f), Rate: num(it.rate), TaxRate: num(it.taxRate), LineTotal: lineHt, BatchNo: it.batchNo || '', ExpiryDate: it.expiryDate || '',
      Pending: delivered && !dated, FreeQty: num(it.freeQty), RawCode: it.supplierCode || '', SalePrice: num(it.salePrice) || null, NotDelivered: !delivered,
      _enters: delivered && dated };
  });
  const total = Math.round(ht + vat);
  const paid = Math.round(num(body.paidAmount));
  const entry = await store.append('purchase', body, {
    label: 'BL ' + (supplierName(snap, body.supplierId) || 'fournisseur') + (body.invoiceNo ? ' n° ' + body.invoiceNo : '') + ' (' + items.length + ' ligne(s), ' + fr(total) + ')',
    total, ht: Math.round(ht), vat: Math.round(vat), paid, date: body.date || localDay(), supplierId: body.supplierId, supplierName: supplierName(snap, body.supplierId),
    invoiceNo: String(body.invoiceNo || '').trim(), notes: body.notes || '', pendingLines, items: shown.map(({ _enters, ...x }) => x)
  });
  // la copie du poste suit : lignes livrées et datées en stock (les autres attendent leur péremption), prix public repris
  shown.forEach((x) => addStock(snap, x.ProductID, x._enters ? x.StockQty : 0, x._enters ? x.SalePrice : 0));
  await store.storeSnapshot(snap);
  return { ok: true, purchaseId: entry.id, pendingLines, offline: true };
}

async function recordImport(store, body) {
  const snap = store._snap;
  if (body.mode === 'count') throw new Error('La mise du stock à la quantité du fichier ' + WAIT_NET + ' : enregistrez la réception (BL) ou réessayez une fois reconnecté.');
  if (!body.supplierId) throw new Error('Choisissez le fournisseur.');
  const lines = (body.lines || []).filter((l) => !l.skip && num(l.qty) >= 0);
  if (!lines.length) throw new Error('Aucune ligne à enregistrer.');
  const missing = lines.find((l) => !l.productId);
  if (missing) throw new Error(`Produit non reconnu : « ${missing.name} ». Choisissez une fiche existante ou décochez la ligne (la création de fiche ${WAIT_NET}).`);
  let ht = 0;
  let vat = 0;
  const shown = lines.map((l) => {
    const lineHt = num(l.qty) * num(l.price);
    const rate = l.vat !== null && l.vat !== undefined && l.vat !== '' ? num(l.vat) : num(l.taxRate);
    ht += lineHt;
    vat += lineHt * rate / 100;
    const p = productOf(snap, l.productId) || {};
    const delivered = l.delivered !== false;
    return { PurchaseItemID: '', ProductID: l.productId, ProductName: p.ProductName || l.productName || l.name, Qty: num(l.qty), PurchaseUnit: '', ConversionFactor: 1,
      StockQty: delivered ? Math.round(num(l.qty) + num(l.free)) : 0, Rate: num(l.price), TaxRate: rate, LineTotal: lineHt, BatchNo: l.lot || '', ExpiryDate: l.expiry || '',
      Pending: false, FreeQty: num(l.free), RawCode: l.code || '', SalePrice: num(l.salePrice) || null, NotDelivered: !delivered };
  });
  const total = Math.round(ht + vat);
  const entry = await store.append('blImport', body, {
    label: 'BL chargé ' + (body.fileName || '') + ' · ' + (supplierName(snap, body.supplierId) || 'fournisseur') + ' (' + lines.length + ' ligne(s), ' + fr(total) + ')',
    total, ht: Math.round(ht), vat: Math.round(vat), paid: 0, date: body.date || localDay(), supplierId: body.supplierId, supplierName: supplierName(snap, body.supplierId),
    invoiceNo: String(body.invoiceNo || '').trim(), notes: ('Import ' + (body.fileName || '')).trim(), pendingLines: 0, items: shown
  });
  // chargement d'un fichier : péremption absente acceptée (comme en ligne), toutes les lignes livrées entrent en stock
  shown.forEach((x) => addStock(snap, x.ProductID, x.StockQty, x.SalePrice));
  await store.storeSnapshot(snap);
  return { ok: true, mode: 'reception', purchaseId: entry.id, created: 0, offline: true };
}

/** PDF ou photo : lus par le serveur. Le fichier est gardé (chiffré) sur le poste et proposé au retour du réseau. */
async function keepFile(store, body) {
  const list = (await readBox(store, 'pendingFiles')).filter((f) => !(f.fileName === body.fileName && f.size === String(body.base64 || '').length));
  list.push({ id: 'F' + Date.now(), fileName: body.fileName || (body.kind === 'image' ? 'photo.jpg' : 'bl.pdf'), kind: body.kind, base64: body.base64, size: String(body.base64 || '').length,
    supplierId: body.supplierId || null, at: stamp(), userId: me().id });
  await writeBox(store, 'pendingFiles', list.slice(-20));
  throw new Error(`« ${body.fileName || 'Le fichier'} » est gardé sur ce poste : un PDF ou une photo se lit sur le serveur, il vous sera proposé dès le retour du réseau. `
    + 'Pour faire entrer le stock maintenant : chargez le fichier CSV ou Excel du grossiste, ou saisissez le BL à la main (Achats · saisie du BL).');
}

/* ------------------------------------------------------------------ brouillons de BL gardés sur le poste */
const draftRow = (d) => ({ id: d.id, supplierId: d.supplierId || '', supplierName: d.supplierName || '', reference: d.reference || '', lines: d.lines || 0, total: d.total || 0,
  version: d.version || 0, createdBy: d.by || '', updatedBy: d.by || '', updatedAt: d.updatedAt, offline: true });
async function drafts(store) { return (await readBox(store, 'drafts')).filter((d) => d.userId === me().id); }
async function saveDraft(store, body) {
  const all = await readBox(store, 'drafts');
  const local = String(body.id || '').startsWith('HLD-');
  const id = local ? body.id : 'HLD-' + Date.now().toString(36);
  const prev = all.find((d) => d.id === id || (!local && body.id && d.serverId === body.id));
  const d = { id: prev ? prev.id : id, serverId: prev ? prev.serverId : (local ? null : body.id || null), serverVersion: prev ? prev.serverVersion : (local ? null : body.version ?? null),
    supplierId: body.supplierId || '', supplierName: body.supplierName || '', reference: body.reference || '', lines: body.lines || 0, total: Math.round(num(body.total)),
    form: body.form, version: ((prev && prev.version) || 0) + 1, by: me().name, userId: me().id, updatedAt: stamp() };
  await writeBox(store, 'drafts', [...all.filter((x) => x.id !== d.id), d]);
  return { ok: true, draft: draftRow(d) };
}
async function dropDraft(store, id) {
  const all = await readBox(store, 'drafts');
  const d = all.find((x) => x.id === id || x.serverId === id);
  const rest = all.filter((x) => x !== d);
  // brouillon du serveur repris pendant la coupure puis enregistré en BL : retiré du serveur au retour du réseau
  const serverId = d ? d.serverId : (String(id).startsWith('HLD-') ? null : id);
  if (serverId) rest.push({ id: 'DEL-' + serverId, deleteServerId: serverId, userId: me().id });
  await writeBox(store, 'drafts', rest);
  return { ok: true };
}
/** Retour du réseau : brouillons du poste envoyés au serveur (repris ensuite sur n'importe quel poste). */
export async function pushDrafts(store) {
  if (!store._keys) return 0;
  const all = await readBox(store, 'drafts');
  const mine = all.filter((d) => d.userId === me().id);
  if (!mine.length) return 0;
  const keep = all.filter((d) => d.userId !== me().id);
  let sent = 0;
  for (const d of mine) {
    try {
      if (d.deleteServerId) { await api.del('/purchase-drafts/' + encodeURIComponent(d.deleteServerId)).catch((e) => { if (e.status !== 404) throw e; }); sent++; continue; }
      const b = { supplierId: d.supplierId, supplierName: d.supplierName, reference: d.reference, lines: d.lines, total: d.total, form: d.form };
      try { await api.post('/purchase-drafts', { ...b, id: d.serverId, version: d.serverVersion }); } catch (e) {
        // brouillon modifié ailleurs pendant la coupure : gardé comme un nouveau brouillon, rien n'est perdu
        if (!d.serverId || e.status === undefined) throw e;
        await api.post('/purchase-drafts', { ...b, id: null, version: null });
      }
      sent++;
    } catch (e) { keep.push(d); }
  }
  await writeBox(store, 'drafts', keep);
  return sent;
}

/** Fichiers PDF / photos chargés pendant la coupure, à lire maintenant (sans leur contenu). */
export async function pendingFiles(store) {
  return (await readBox(store, 'pendingFiles')).filter((f) => f.userId === me().id).map(({ base64, ...f }) => f); // eslint-disable-line no-unused-vars
}
export async function takePendingFile(store, id) {
  const all = await readBox(store, 'pendingFiles');
  const f = all.find((x) => x.id === id);
  if (f) await writeBox(store, 'pendingFiles', all.filter((x) => x !== f));
  return f || null;
}

/* ------------------------------------------------------------------ avoirs clients */
const SERVE_KEY = (a) => (a.offline ? { createRef: a.createRef, createUuid: a.createUuid } : { orderId: a.id });
export function findAvoir(snap, ref) {
  if (!ref || !snap || !snap.avoirs) return null;
  const real = realId(ref);
  return snap.avoirs.find((a) => a.id === ref || a.number === ref || a.id === real) || null;
}
/** Lien d'une vente de la coupure vers l'avoir qu'elle remet (avoir en ligne ou créé pendant la coupure). */
const UUID_RX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export function avoirLinkFor(snap, ref) {
  if (!ref) return null;
  const a = findAvoir(snap, ref);
  if (a) return SERVE_KEY(a);
  // avoir absent de la copie : rattaché seulement par son identifiant du serveur (sinon, à rattacher depuis la page Avoirs)
  const id = realId(ref);
  return UUID_RX.test(id) ? { orderId: id } : null;
}
function customerOf(snap, id) { return id ? (snap.customers || []).find((c) => c.CustomerID === id) || null : null; }
/** Solde d'avoir de la copie du poste : solde client négatif = avoir (positif = dette). */
function moveBalance(snap, customerId, name, phone, delta) {
  const c = customerOf(snap, customerId);
  if (c) c.Balance = num(c.Balance) + delta;
  const credits = snap.credits && Array.isArray(snap.credits.rows) ? snap.credits : (snap.credits = { rows: [] });
  if (!customerId) return Math.max(0, -delta);
  let row = credits.rows.find((x) => x.customerId === customerId);
  if (!row) { row = { customerId, name, avoir: 0, phone: phone || '', whatsapp: phone || '' }; credits.rows.push(row); }
  // dette du client soldée d'abord (comme le serveur) : l'avoir est ce qui reste au-delà
  row.avoir = c ? Math.max(0, -num(c.Balance)) : Math.max(0, num(row.avoir) - delta);
  return row.avoir;
}
function lineStatus(snap, l) {
  const p = productOf(snap, l.productId) || {};
  const stock = Math.floor(num(p.CurrentStock));
  const remaining = Math.max(0, num(l.quantity) - num(l.served));
  return { ...l, stockBoxes: stock, available: remaining === 0 || stock >= remaining, remaining };
}
function avoirMessages(a) {
  const s = useSession().settings || {};
  const pharmacy = s.BusinessName || 'la pharmacie';
  const due = a.lines.filter((l) => l.remaining > 0);
  const list = (due.length ? due : a.lines).map((l) => (l.remaining > 0 ? l.remaining : l.quantity) + ' × ' + l.name).join(', ');
  const rest = Math.max(0, a.total - a.deposit);
  a.readyMessage = `Bonjour ${a.customerName}, ici ${pharmacy}. Bonne nouvelle : ${list} ${due.length > 1 ? 'sont disponibles' : 'est disponible'} (avoir ${a.number}). `
    + (rest > 0 ? 'Reste à payer : ' + fr(rest) + ' F. Passez le récupérer à la pharmacie, ou répondez à ce message pour vous le faire livrer. ' : 'Déjà réglé : il suffit de passer le récupérer, ou de répondre à ce message pour vous le faire livrer. ') + 'À bientôt !';
  a.waitMessage = `Bonjour ${a.customerName}, ici ${pharmacy}. Votre avoir ${a.number} : ${list}. Payé : ${fr(a.deposit)} F${rest > 0 ? ', reste ' + fr(rest) + ' F' : ''}. Nous vous prévenons sur WhatsApp dès que le produit arrive.`;
}
/** État affiché, comme le serveur : WAIT, PART, READY, TOLD, DONE, CANCELLED (stock de la copie du poste). */
function refresh(snap, a) {
  a.lines = a.lines.map((l) => lineStatus(snap, l));
  const allOk = a.lines.every((l) => l.available);
  const some = a.lines.some((l) => l.remaining > 0 && l.available);
  a.served = a.lines.reduce((s, l) => s + num(l.served) * num(l.unitPrice), 0);
  if (a.status === 'COLLECTED') a.state = 'DONE';
  else if (a.status === 'CANCELLED') a.state = 'CANCELLED';
  else a.state = allOk ? (a.status === 'NOTIFIED' ? 'TOLD' : 'READY') : some ? 'PART' : 'WAIT';
  // messages WhatsApp du serveur gardés, sauf pour un avoir créé ou modifié pendant la coupure
  if (a.offline || a.touched) avoirMessages(a);
  return a;
}
const contactOf = (how, text) => ({ how, text: text || null, at: nowIso(), by: me().name, ok: true });
function needShift(store, what) {
  if (!store.myShift()) throw new Error('Ouvrez votre caisse pour ' + what + ' (l\'argent entre dans votre caisse ouverte).');
}

async function createAvoir(store, body) {
  const snap = store._snap;
  const name = String(body.customerName || '').trim();
  if (name.length < 2) throw new Error('Indiquez le nom du client.');
  const wanted = (body.lines || []).filter((l) => num(l.quantity) > 0);
  if (!wanted.length) throw new Error('Ajoutez au moins un produit.');
  const lines = wanted.map((l) => {
    const p = productOf(snap, l.productId);
    if (!p) throw new Error('Produit inconnu sur la copie de ce poste.');
    return { productId: l.productId, name: p.ProductName, quantity: Math.round(num(l.quantity)), unitPrice: Math.round(num(p.SellingPrice)), served: 0 };
  });
  const total = lines.reduce((s, l) => s + l.quantity * l.unitPrice, 0);
  const paid = Math.max(0, Math.min(total, Math.round(num(body.paid))));
  if (paid > 0) needShift(store, 'encaisser le paiement de l\'avoir');
  const c = customerOf(snap, body.customerId);
  const entry = await store.append('avoir', { ...body, paid }, { label: 'Avoir client ' + name + ' : ' + lines.map((l) => l.quantity + ' × ' + l.name).join(', ') + (paid ? ' (payé ' + fr(paid) + ')' : ''), total: paid });
  const a = {
    id: entry.id, number: entry.id, customerId: c ? c.CustomerID : null, customerName: name, phone: body.phone || (c && c.Mobile) || '', lines, total, deposit: paid,
    status: 'PENDING', saleId: null, notifiedAt: null, notes: body.notes || '', cancelReason: null, createdAt: nowIso(), createdBy: me().name, customerAvoir: 0,
    kind: 'AVOIR', delivery: body.delivery || 'PICKUP', deliveryAddress: body.deliveryAddress || null, readyAt: null,
    contacts: paid ? [contactOf('PAY', 'Payé ' + fr(paid) + ' F')] : [], saleIds: [], offline: true, createRef: entry.id, createUuid: bodyOf(entry).uuid || null
  };
  a.customerAvoir = paid ? moveBalance(snap, a.customerId, name, a.phone, -paid) : (c ? Math.max(0, -num(c.Balance)) : 0);
  refresh(snap, a);
  snap.avoirs = [a, ...(snap.avoirs || [])];
  await store.storeSnapshot(snap);
  return { ok: true, avoir: a };
}

async function moneyAvoir(store, body) {
  const snap = store._snap;
  const amount = Math.round(num(body.amount));
  if (!(amount > 0)) throw new Error('Indiquez le montant de l\'avoir.');
  if (body.received !== false) needShift(store, 'encaisser l\'avoir en argent');
  const c = customerOf(snap, body.customerId);
  const name = c ? c.CustomerName : String(body.customerName || '').trim();
  const debt = c ? Math.max(0, num(c.Balance)) : 0;
  await store.append('avoirMoney', body, { label: 'Avoir en argent ' + name + ' : ' + fr(amount) + (body.received !== false ? ' reçus' : ' accordés'), total: body.received !== false ? amount : 0 });
  const avoir = moveBalance(snap, c ? c.CustomerID : null, name, body.phone, -amount);
  await store.storeSnapshot(snap);
  return { ok: true, result: { customerId: c ? c.CustomerID : null, name, phone: body.phone || (c && c.Mobile) || '', avoir, debtSettled: Math.min(debt, amount) } };
}

async function avoirAction(store, ref, action, body) {
  const snap = store._snap;
  const a = findAvoir(snap, ref);
  if (!a) throw new Error('Avoir introuvable sur la copie de ce poste.');
  if (['COLLECTED', 'CANCELLED'].includes(a.status) && action !== 'contacts') throw new Error('Avoir déjà remis ou annulé.');
  const link = SERVE_KEY(a);
  a.touched = true;
  if (action === 'deposits') {
    const amount = Math.min(Math.round(num(body.amount)), Math.max(0, a.total - a.deposit));
    if (!(amount > 0)) throw new Error('Montant invalide.');
    needShift(store, 'encaisser sur l\'avoir');
    await store.append('avoirAction', { link, action: 'DEPOSIT', body: { ...body, amount } }, { label: 'Paiement de ' + fr(amount) + ' sur l\'avoir ' + a.number + ' (' + a.customerName + ')', total: amount });
    a.deposit += amount;
    a.contacts = [...(a.contacts || []), contactOf('PAY', 'Payé ' + fr(amount) + ' F')];
    a.customerAvoir = moveBalance(snap, a.customerId, a.customerName, a.phone, -amount);
  } else if (action === 'contacts') {
    await store.append('avoirAction', { link, action: 'CONTACT', body }, { label: 'Client prévenu (' + a.number + ', ' + a.customerName + ')', total: 0 });
    a.contacts = [...(a.contacts || []), contactOf(body.how, body.text)];
    if (a.status === 'PENDING' || a.status === 'AVAILABLE') {
      const ready = a.lines.map((l) => lineStatus(snap, l)).every((l) => l.available);
      if (ready) { a.status = 'NOTIFIED'; a.notifiedAt = nowIso(); }
    }
  } else if (action === 'delivery') {
    await store.append('avoirAction', { link, action: 'DELIVERY', body }, { label: 'Remise de ' + a.number + ' : ' + (body.delivery === 'DELIVERY' ? 'livraison' : 'retrait à la pharmacie'), total: 0 });
    a.delivery = body.delivery;
    a.deliveryAddress = body.delivery === 'DELIVERY' ? body.address || null : null;
  } else if (action === 'cancel') {
    const left = Math.max(0, a.deposit - a.served);
    if (body.refund && left > 0) needShift(store, 'rembourser le client');
    await store.append('avoirAction', { link, action: 'CANCEL', body }, { label: 'Annulation de l\'avoir ' + a.number + (body.refund && left ? ' (remboursé ' + fr(left) + ')' : ''), total: body.refund ? -left : 0 });
    a.status = 'CANCELLED';
    a.cancelReason = body.reason || null;
    if (body.refund && left > 0) a.customerAvoir = moveBalance(snap, a.customerId, a.customerName, a.phone, left);
  }
  refresh(snap, a);
  await store.storeSnapshot(snap);
  return { ok: true, avoir: a };
}

/** Vente de la coupure qui remet un avoir : produits remis, avoir soldé sur le poste (rattachement fait par le serveur). */
export function serveAvoir(snap, ref, items) {
  const a = findAvoir(snap, ref);
  if (!a || ['COLLECTED', 'CANCELLED'].includes(a.status)) return;
  items.forEach((it) => {
    const l = a.lines.find((x) => x.productId === it.ProductID && num(x.quantity) > num(x.served));
    if (l && (it.SaleUnit || 'box') === 'box') l.served = Math.min(num(l.quantity), num(l.served) + Math.round(num(it.Qty)));
  });
  if (a.lines.every((l) => num(l.served) >= num(l.quantity))) a.status = 'COLLECTED';
  a.contacts = [...(a.contacts || []), contactOf('SERVE', 'Remis à la caisse (vente de la coupure)')];
  a.touched = true;
  refresh(snap, a);
}
/** Paiement « Avoir client » (ou crédit) d'une vente de la coupure : solde du client suivi sur le poste. */
export function chargeCustomer(snap, customerId, amount) {
  if (customerId && amount > 0) moveBalance(snap, customerId, '', '', amount);
}

/* ------------------------------------------------------------------ aiguillage */
/** Réponse du poste pour un appel BL ou avoir pendant la coupure ; undefined si l'appel n'en fait pas partie. */
export async function backOffice(store, method, url, body) {
  const snap = store._snap;
  const path = url.split('?')[0];
  const m = (re) => path.match(re);
  let r;
  if (method === 'GET') {
    if (path === '/modules/suppliers') {
      if (!snap.suppliers) throw new Error('Fournisseurs absents de la copie de ce poste : connectez-vous une fois en ligne avec un compte « Achats ».');
      return { ok: true, rows: snap.suppliers };
    }
    if (path === '/modules/products') return { ok: true, rows: snap.products || [] };
    if (path === '/modules/categories') return { ok: true, rows: snap.categories || [] };
    if (path === '/finance/accounts') return { ok: true, rows: snap.accounts || [] };
    if (path === '/modules/purchases') return { ok: true, rows: store.journal.filter(isBl).map((e) => purchaseRow(e, snap)).reverse(), offline: true };
    if ((r = m(/^\/purchases\/last-entry\/([^/]+)$/))) {
      const p = productOf(snap, decodeURIComponent(r[1])) || {};
      return { ok: true, salePrice: num(p.SellingPrice), purchasePrice: num(p.PurchasePrice), vatRate: num(p.TaxRate), lastExpiry: '', lastLot: '', supplierCode: '', lastDeliveredOn: '' };
    }
    if (path === '/purchase-drafts') return { ok: true, rows: (await drafts(store)).filter((d) => !d.deleteServerId).map(draftRow) };
    if ((r = m(/^\/purchase-drafts\/([^/]+)$/))) {
      const id = decodeURIComponent(r[1]);
      const d = (await drafts(store)).find((x) => x.id === id || x.serverId === id);
      if (!d) throw new Error('Brouillon gardé sur le serveur : il sera disponible au retour du réseau. Saisissez le BL à nouveau si vous devez le faire entrer en stock maintenant.');
      return { ok: true, draft: draftRow(d), form: d.form };
    }
    if ((r = m(/^\/purchases\/([^/]+)$/)) && r[1] !== 'invoices' && r[1] !== 'trash') {
      const id = decodeURIComponent(r[1]);
      const e = store.journal.find((x) => isBl(x) && x.id === id);
      if (!e) throw new Error('Ce BL est sur le serveur : son détail ' + WAIT_NET + '.');
      return { ok: true, purchase: purchaseRow(e, snap), items: e.display.items || [] };
    }
    if (path === '/supply/ai-config') return { ok: true, configured: false, enabled: false, documents: false, reorder: false, provider: '', model: '', monthlyLimit: 0, usedThisMonth: 0 };
    if (path === '/supply/orders') return { ok: true, rows: [] };
    if (path === '/avoirs') {
      if (!snap.avoirs) throw new Error('Avoirs absents de la copie de ce poste : connectez-vous une fois en ligne avec un compte « Avoirs clients ».');
      snap.avoirs.forEach((a) => { if (a.offline || ['PENDING', 'AVAILABLE', 'NOTIFIED'].includes(a.status)) refresh(snap, a); });
      return { ok: true, rows: snap.avoirs };
    }
    // compte du client à la caisse : son avoir est proposé en paiement (« Avoir client »), comme en ligne
    if ((r = m(/^\/customers\/([^/]+)\/account$/))) {
      const c = customerOf(snap, realId(decodeURIComponent(r[1])));
      if (!c) throw new Error('Client absent de la copie de ce poste.');
      const bal = num(c.Balance);
      return { ok: true, customer: c, entries: [], balances: { debt: Math.max(0, bal), avoir: Math.max(0, -bal) }, creditAllowed: num(c.CreditLimit) > 0, orders: [], offline: true };
    }
    if (path === '/avoirs/settings') return { ok: true, settings: { ...(snap.avoirSettings || {}), autoNotify: false } };
    if (path === '/avoirs/credits') return { ok: true, credits: snap.credits || { rows: [] } };
    return undefined;
  }
  if (method === 'POST') {
    if (path === '/purchases') return recordEntry(store, body);
    if (path === '/purchases/last-expiries') return { ok: true, map: {} };
    if (path === '/purchase-drafts') return saveDraft(store, body);
    if (path === '/supply/import/preview') {
      if (body.kind === 'pdf' || body.kind === 'image') return keepFile(store, body);
      return { ok: true, ...previewOut(previewRows(body, snap.products, snap.takenAt), false), offline: true };
    }
    if (path === '/supply/match') return { ok: true, lines: matchLines(body.lines, snap.products, snap.takenAt).map(importLine) };
    if (path === '/supply/import/confirm') return recordImport(store, body);
    if (path === '/supply/import/products' || path === '/modules/products') throw new Error('La création de fiche ' + WAIT_NET + ' : choisissez une fiche existante, ou décochez la ligne et ajoutez-la au BL une fois reconnecté (« Produits oubliés »).');
    if (path === '/avoirs') return createAvoir(store, body);
    if (path === '/avoirs/money') return moneyAvoir(store, body);
    if ((r = m(/^\/avoirs\/([^/]+)\/(contacts|deposits|delivery|cancel)$/))) return avoirAction(store, decodeURIComponent(r[1]), r[2], body || {});
    return undefined;
  }
  if (method === 'DELETE' && (r = m(/^\/purchase-drafts\/([^/]+)$/))) return dropDraft(store, decodeURIComponent(r[1]));
  return undefined;
}
