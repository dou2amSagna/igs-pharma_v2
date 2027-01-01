#!/usr/bin/env node
// Conversion d'une extraction Meditect (JSON de l'API, récupéré depuis la session du titulaire) en archive au format
// PillTrack, pour la reprendre avec l'importeur existant (console › Migration, script pilltrack/migrate-pilltrack.mjs
// avec --source=meditect).
//
//   node scripts/meditect/meditect-to-pilltrack.mjs <extraction.json[.gz]> <dossier-de-sortie> [--since=AAAA-MM-JJ] [--avoirs-since=AAAA-MM-JJ] [--code=PH-XXX]
//
// Stock, lots, catalogue et inventaires : repris en entier. Historique (ventes, caisses, BL, commandes, factures clients) :
// depuis --since seulement (par défaut les 28 jours qui précèdent l'extraction). Avoirs clients (produits payés, pas encore
// remis : « vouchers ») depuis --avoirs-since (par défaut les 60 jours qui précèdent l'extraction), en avoirs IGS.
// Textes repris visibles dans IGS : « l'ancien logiciel », jamais le nom du logiciel d'origine.
//
// Écrit dans le dossier : csv-pilltrack/*.csv, LISEZ-MOI.txt, <nom>.zip (l'archive à reprendre) et conversion.json
// (volumes, contrôles et points d'attention), et fiche-pharmacie.json pour scripts/onboarding/create-pharmacy.mjs
// (coordonnées, profils Meditect traduits en droits IGS, comptes du personnel). Les données sont réelles : le dossier de sortie reste hors du dépôt Git.
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';

const [input, outDir] = process.argv.slice(2).filter((a) => !a.startsWith('--'));
const codeArg = process.argv.slice(2).find((a) => a.startsWith('--code='))?.slice(7);
const sinceArg = process.argv.slice(2).find((a) => a.startsWith('--since='))?.slice(8);
const avoirsSinceArg = process.argv.slice(2).find((a) => a.startsWith('--avoirs-since='))?.slice(15);
if (!input || !outDir) {
  console.error('Usage : node meditect-to-pilltrack.mjs <extraction.json[.gz]> <dossier-de-sortie>');
  process.exit(1);
}
const raw = fs.readFileSync(input);
const X = JSON.parse((input.endsWith('.gz') ? zlib.gunzipSync(raw) : raw).toString('utf8'));
const D = X.data ?? X;
const extractedAt = X.finishedAt ?? X.startedAt ?? new Date().toISOString();
const since = sinceArg ? new Date(sinceArg + 'T00:00:00Z').toISOString()
  : new Date(Date.parse(extractedAt.slice(0, 10) + 'T00:00:00Z') - 28 * 86400000).toISOString();
const recent = (iso) => !!iso && iso >= since;
const avoirsSince = avoirsSinceArg ? new Date(avoirsSinceArg + 'T00:00:00Z').toISOString()
  : new Date(Date.parse(extractedAt.slice(0, 10) + 'T00:00:00Z') - 60 * 86400000).toISOString();
// historique limité à la fenêtre ; stock, catalogue et inventaires complets
const all = { sales: D.sales ?? [], deliveries: D.deliveries ?? [], orders: D.orderDetails ?? [], registers: D.cashRegisters ?? [] };
D.sales = all.sales.filter((s) => recent(s.soldAt ?? s.createdAt));
D.deliveries = all.deliveries.filter((d) => recent(d.deliveredAt ?? d.createdAt) || recent(d.createdAt));
D.orderDetails = all.orders.filter((o) => o && recent(o.createdAt));
D.cashRegisters = all.registers.filter((c) => recent(c.createdAt));
D.billDetails = (D.billDetails ?? []).filter((b) => b && (recent(b.createdAt) || recent(b.updatedAt)));
const movDates = (D.movements ?? []).map((m) => m.createdAt).sort();
D.movements = (D.movements ?? []).filter((m) => recent(m.createdAt));
const notes = [];
const note = (m) => notes.push(m);

// ------------------------------------------------------------------ outils

const pad = (n) => String(n).padStart(2, '0');
/** Dakar = UTC toute l'année : l'heure UTC de l'API est l'heure locale. */
const dt = (iso) => {
  if (!iso) return '';
  const d = new Date(iso);
  return `${pad(d.getUTCDate())}/${pad(d.getUTCMonth() + 1)}/${d.getUTCFullYear()} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}:${pad(d.getUTCSeconds())}`;
};
const day = (iso) => (iso ? dt(iso.length === 10 ? iso + 'T00:00:00Z' : iso).slice(0, 10) : '');
const key = (s) => String(s ?? '').normalize('NFD').replace(/\p{M}/gu, '').toUpperCase().replace(/[^A-Z0-9/]+/g, ' ').trim();
const clean = (s) => String(s ?? '').replace(/\s+/g, ' ').trim();
const person = (u) => (u ? clean(`${u.lastName ?? ''} ${u.firstName ?? ''}`) : '');
const sum = (a, f) => a.reduce((t, x) => t + (f(x) || 0), 0);

const files = {};
function csv(name, headers, rows) {
  const q = (v) => '"' + String(v ?? '').replace(/"/g, '""') + '"';
  files[name] = '﻿' + [headers.map(q).join(';'), ...rows.map((r) => headers.map((h) => q(r[h])).join(';'))].join('\r\n') + '\r\n';
  return rows.length;
}

// ------------------------------------------------------------------ catalogue : une fiche par libellé

const allPP = [...(D.products ?? []), ...(D.productsArchived ?? [])];
const groups = new Map(); // libellé normalisé → { label, members[] }
for (const p of allPP) {
  const k = key(p.product?.label);
  if (!k) continue;
  if (!groups.has(k)) groups.set(k, { key: k, members: [] });
  groups.get(k).members.push(p);
}
const groupOfPP = new Map();
const groupOfProduct = new Map();
for (const g of groups.values()) {
  // fiche de référence : active d'abord, puis celle qui a du stock
  g.members.sort((a, b) => (a.isArchived - b.isArchived) || (b.quantity - a.quantity));
  g.main = g.members[0];
  g.label = clean(g.main.product.label).slice(0, 250);
  g.active = g.members.some((m) => !m.isArchived);
  for (const m of g.members) {
    groupOfPP.set(m.id, g);
    groupOfProduct.set(m.productId, g);
  }
  if (g.members.length > 1) note(`Fiches Meditect en double fusionnées sous « ${g.label} » (${g.members.length} fiches)`);
}
const stockItem = new Map();
for (const p of allPP) for (const s of p.stockItems ?? []) stockItem.set(s.id, { ...s, pp: p });

const BARCODE_TYPES = new Set(['GTIN_13', 'GTIN_14', 'GTIN_12', 'GTIN_8', 'CIP_13', 'ACL_13', 'UCD_13']);
const latest = (lots) => [...lots].sort((a, b) => String(b.createdAt).localeCompare(String(a.createdAt)))[0];

for (const g of groups.values()) {
  const lots = g.members.flatMap((m) => (m.stockItems ?? []).filter((s) => !s.isArchived));
  const box = lots.filter((s) => !s.packaging);
  const loose = lots.filter((s) => s.packaging);
  const ref = latest(box.filter((s) => s.quantity > 0)) ?? latest(box);
  g.purchase = Math.round(ref?.purchasePrice ?? g.main.averagePurchasePrice ?? 0);
  g.sale = Math.round(ref?.salePrice ?? g.main.averageSalePrice ?? 0);
  g.vat = g.main.taxRate ?? 0;
  // vente au détail (déconditionnement) : unités par boîte = prix d'achat de la boîte / prix d'achat de l'unité
  const looseRef = latest(loose) ?? null;
  const unitPurchase = looseRef?.purchasePrice ?? g.main.depackagedPurchasePrices?.[0];
  const unitSale = looseRef?.salePrice ?? g.main.depackagedSalePrices?.[0];
  g.upb = 1;
  // conditionnement lu dans le libellé (« B/100 », « bte/50 », « PAQUET/24 ») quand les prix ne le donnent pas
  const fromLabel = +((g.label.match(/(?:\bB|BTE|BT|BOITE|PAQUET|AMPB|ETUI)\s*\/\s*(\d{1,4})\b/gi) ?? []).pop()?.match(/(\d+)\s*$/)?.[1] ?? 0);
  if (loose.some((l) => l.quantity > 0) && !(unitPurchase > 0 && unitSale > 0 && g.purchase > 0) && fromLabel >= 2) {
    g.upb = fromLabel;
    g.unitPrice = Math.round(unitSale > 0 ? unitSale : g.sale / fromLabel);
    g.unitName = 'unité';
    note(`Unités par boîte lues dans le libellé (${fromLabel}) : « ${g.label} »`);
  } else if (unitPurchase > 0 && unitSale > 0 && g.purchase > 0) {
    const n = Math.round(g.purchase / unitPurchase);
    if (n >= 2) {
      g.upb = n;
      g.unitPrice = Math.round(unitSale);
      g.unitName = clean(looseRef?.packaging?.name ?? 'unité').toLowerCase();
      if (g.unitName === 'boîte' || g.unitName === 'boite') g.unitName = 'unité';
    } else {
      note(`Déconditionnement non repris (unités par boîte introuvables) : « ${g.label} »`);
    }
  }
  // stock : lots négatifs déduits des autres lots du même article (premier périmé, premier sorti)
  const net = lots.map((s) => ({ ...s, q: s.quantity }));
  for (const neg of net.filter((s) => s.q < 0)) {
    let owe = -neg.q;
    neg.q = 0;
    const pool = net.filter((s) => s.q > 0 && !!s.packaging === !!neg.packaging)
      .sort((a, b) => String(a.expiration ?? '9999').localeCompare(String(b.expiration ?? '9999')));
    for (const s of pool) {
      const t = Math.min(owe, s.q);
      s.q -= t;
      owe -= t;
      if (!owe) break;
    }
    g.negative = (g.negative ?? 0) + (-neg.quantity);
    if (owe) note(`Stock négatif non compensé (${owe}) : « ${g.label} » (repris à 0)`);
  }
  g.lots = net.filter((s) => s.q > 0);
  g.boxes = sum(g.lots.filter((s) => !s.packaging), (s) => s.q);
  g.units = sum(g.lots.filter((s) => s.packaging), (s) => s.q);
  if (g.units && g.upb < 2) {
    note(`Vente au détail sans conditionnement retrouvé : ${g.units} unité(s) reprises comme boîtes : « ${g.label} »`);
    // détail sans conditionnement connu : les unités deviennent des boîtes plutôt que d'être perdues
    for (const s of g.lots) if (s.packaging) s.packaging = null;
    g.boxes += g.units;
    g.units = 0;
  }
  const storages = {};
  for (const s of lots) if (s.storage?.name) storages[s.storage.name] = (storages[s.storage.name] ?? 0) + 1;
  g.shelf = Object.entries(storages).sort((a, b) => b[1] - a[1])[0]?.[0] ?? g.main.storages?.[0]?.name ?? '';
  g.codes = [...new Set(g.members.flatMap((m) => (m.product?.codes ?? []).filter((c) => BARCODE_TYPES.has(c.type))
    .map((c) => String(c.code).replace(/\D/g, '')).filter((c) => c.length >= 7)))];
  g.category = g.main.product?.category?.label ?? '';
  g.min = g.members.map((m) => m.minimumThreshold).find((x) => x != null) ?? '';
  g.max = g.members.map((m) => m.maximumQuantity).find((x) => x != null) ?? '';
  g.nextExpiry = g.lots.map((s) => s.expiration).filter(Boolean).sort()[0] ?? '';
}
if (sum([...groups.values()], (g) => g.negative)) {
  note(`Lots négatifs dans Meditect (${[...groups.values()].filter((g) => g.negative).length} articles) : déduits des autres lots `
    + `du même article`);
}

const catalogueRows = [...groups.values()].map((g) => ({
  'Médicament': g.label, 'Dosage': '', 'DCI': '', 'Forme': '', 'Catégorie': g.category, 'Code': '',
  'Codes-barres': g.codes.join(' '), 'Rayon': g.shelf, 'Prix d’achat': g.purchase, 'Prix public': g.sale, 'TVA %': g.vat,
  'Seuil minimum': g.min, 'Stock maximum': g.max, 'Liste': '',
  'Unité au détail': g.upb > 1 ? g.unitName : '', 'Unités par boîte': g.upb > 1 ? g.upb : '',
  'Prix à l’unité': g.upb > 1 ? g.unitPrice : '', 'Stock (boîtes)': g.boxes, 'Vrac (unités)': g.units,
  // fiche archivée dans Meditect : reprise seulement si l'historique l'utilise (ventes, BL, inventaires)
  'Statut': g.active ? 'Actif' : 'Jamais reçu', 'Prochaine péremption': day(g.nextExpiry), 'Actif': g.active ? 'oui' : 'non',
}));

const stockRows = [];
for (const g of groups.values()) {
  for (const s of g.lots) {
    const unit = !!s.packaging;
    const cost = unit ? Math.round(s.purchasePrice * g.upb) : Math.round(s.purchasePrice);
    stockRows.push({
      'Médicament': g.label, 'Dosage': '', 'Code': '', 'Catégorie': g.category, 'Rayon': s.storage?.name ?? g.shelf,
      'Lot': clean(s.batch), 'Péremption': day(s.expiration), 'Boîtes': unit ? 0 : s.q, 'Vrac (unités)': unit ? s.q : 0,
      'Coût unitaire': cost, 'Valeur (achat)': Math.round(s.q * s.purchasePrice), 'Prix public': unit ? Math.round(s.salePrice * g.upb) : Math.round(s.salePrice),
      'Reçu le': day(s.createdAt), 'État': s.expiration && s.expiration < new Date().toISOString().slice(0, 10) ? 'Périmé' : 'Disponible',
    });
  }
}

// ------------------------------------------------------------------ rayons, fournisseurs

const shelves = {};
for (const p of allPP) for (const s of p.stockItems ?? []) {
  if (!s.storage?.name) continue;
  const k = s.storage.name;
  shelves[k] ??= { n: 0, reserve: 0 };
  shelves[k].n++;
  if (s.location && s.location !== 'AISLE') shelves[k].reserve++;
}
const shelfRows = Object.entries(shelves).sort((a, b) => a[0].localeCompare(b[0], 'fr', { numeric: true }))
  .map(([name, v], i) => ({ 'Rayon': name, 'Type': v.reserve > v.n / 2 ? 'Réserve' : 'Rayon', 'Ordre': i + 1, 'Médicaments': v.n }));

const suppliers = new Map();
const addSupplier = (w, active = true) => {
  if (!w?.name) return;
  const k = key(w.name);
  if (!suppliers.has(k)) suppliers.set(k, { 'Nom': clean(w.name), 'Contact': '', 'Téléphone': '', 'E-mail': '', 'Délai de paiement (jours)': '', 'Actif': active ? 'oui' : 'non' });
};
for (const d of D.deliveries ?? []) addSupplier(d.wholesaler);
for (const o of D.orderDetails ?? []) addSupplier(o?.wholesaler);

// ------------------------------------------------------------------ BL (livraisons) et commandes

const commandeRows = [];
const commandeLineRows = [];
const movementRows = [];
const usedNumbers = new Set();
const number = (wanted, fallback) => {
  let n = clean(wanted).replace(/[;"]/g, '').slice(0, 22) || fallback;
  for (let i = 2; usedNumbers.has(n); i++) n = `${clean(wanted).slice(0, 19) || fallback}-${i}`;
  usedNumbers.add(n);
  return n;
};
let unknownLines = 0;
for (const d of [...(D.deliveries ?? [])].sort((a, b) => String(a.createdAt).localeCompare(String(b.createdAt)))) {
  const num = number(d.identifier, 'BL' + day(d.deliveredAt ?? d.createdAt).split('/').reverse().join('') + '-' + d.id.slice(0, 4));
  const status = d.status === 'VALIDATED' ? 'Reçue' : d.status === 'CANCELED' ? 'Annulée' : 'Brouillon';
  let total = 0;
  for (const r of d.records ?? []) {
    const g = groupOfProduct.get(r.productId);
    if (!g) { unknownLines++; continue; }
    const billed = r.billedUnits ?? 0;
    const free = r.freeUnits ?? 0;
    const qty = billed + free;
    if (qty <= 0) continue;
    // unités gratuites : coût moyen de la ligne (le total du BL reste celui facturé)
    const cost = Math.round((r.purchasePrice ?? 0) * billed / qty);
    total += Math.round((r.purchasePrice ?? 0) * billed);
    commandeLineRows.push({ 'Commande': num, 'Médicament': g.label, 'Dosage': '', 'Commandé': qty, 'Reçu': status === 'Reçue' ? qty : 0, 'Coût unitaire': cost });
    for (const b of r.batches ?? []) {
      movementRows.push({
        'Date': dt(d.deliveredAt ?? d.createdAt), 'Médicament': g.label, 'Dosage': '', 'Lot': clean(b.batch), 'Péremption': day(b.expiration),
        'Mouvement': 'Réception', 'Motif': 'Bon de livraison', 'Boîtes': b.deliveredUnits ?? 0, 'Vrac (unités)': b.depackagedUnits ?? 0,
        'Note': free ? `dont ${free} gratuite(s)` : '', 'Dispensation': '', 'Commande': num, 'Inventaire': '', 'Par': '',
      });
    }
  }
  const extra = [d.comment, d.supplierDiscount ? `remise fournisseur ${d.supplierDiscount}` : null, d.holdingTax ? `précompte ${d.holdingTax}` : null,
    d.identifier ? `BL d'origine ${d.identifier}` : null].filter(Boolean).join(' · ');
  commandeRows.push({
    'Numéro': num, 'Fournisseur': clean(d.wholesaler?.name), 'Statut': status, 'Créée le': dt(d.createdAt), 'Attendue le': '',
    'Reçue le': status === 'Reçue' ? dt(d.deliveredAt ?? d.createdAt) : '', 'Total': total, 'Notes': extra,
    'Annulation': status === 'Annulée' ? 'Annulé dans l’ancien logiciel' : '',
  });
}
for (const o of D.orderDetails ?? []) {
  if (!o) continue;
  const num = number(o.identifier ? 'BC-' + o.identifier : 'BC' + day(o.createdAt).split('/').reverse().join(''), 'BC-' + o.id.slice(0, 6));
  const st = { PREPARED: 'Brouillon', TRANSMITTED: 'Envoyée', SENT: 'Envoyée', CANCELED: 'Annulée' }[o.status] ?? 'Envoyée';
  let total = 0;
  for (const r of o.records ?? []) {
    const g = groupOfPP.get(r.pharmacyProductId) ?? groupOfProduct.get(r.productId);
    if (!g || !(r.quantity > 0)) { if (!g) unknownLines++; continue; }
    total += Math.round(r.quantity * (r.price ?? 0));
    commandeLineRows.push({ 'Commande': num, 'Médicament': g.label, 'Dosage': '', 'Commandé': r.quantity, 'Reçu': 0, 'Coût unitaire': Math.round(r.price ?? 0) });
  }
  commandeRows.push({
    'Numéro': num, 'Fournisseur': clean(o.wholesaler?.name), 'Statut': st, 'Créée le': dt(o.createdAt), 'Attendue le': '', 'Reçue le': '',
    'Total': total, 'Notes': `Commande de l’ancien logiciel (${o.status})`, 'Annulation': st === 'Annulée' ? 'Annulée dans l’ancien logiciel' : '',
  });
}
if (unknownLines) note(`${unknownLines} ligne(s) de BL ou de commande sur un article inconnu de Meditect : non reprises`);

// ------------------------------------------------------------------ inventaires

const invRows = [];
const countRows = [];
const invNames = new Map();
for (const inv of [...(D.inventoryDetails ?? [])].filter(Boolean).sort((a, b) => String(a.createdAt).localeCompare(String(b.createdAt)))) {
  let name = clean(inv.label) || 'Inventaire';
  const n = (invNames.get(name) ?? 0) + 1;
  invNames.set(name, n);
  if (n > 1) name = `${name} (n° ${n})`;
  const recs = inv.inventoryRecords ?? [];
  invRows.push({
    'Inventaire': name, 'Type': inv.hasGap ? 'Avec écarts' : 'Sans écart', 'Périmètre': recs.length >= 1000 ? 'Global' : 'Partiel',
    'Statut': inv.status === 'VALIDATED' ? 'Validé' : 'En cours', 'Créé par': clean(inv.userName), 'Créé le': dt(inv.createdAt),
    'Démarré le': dt(inv.createdAt), 'Validé le': inv.status === 'VALIDATED' ? dt(inv.updatedAt) : '',
    'Validé par': inv.status === 'VALIDATED' ? clean(inv.userName) : '',
  });
  for (const r of recs) {
    const g = groupOfPP.get(r.pharmacyProductId);
    for (const s of r.inventoryStockItemRecords ?? []) {
      const si = stockItem.get(s.stockItemId);
      const unit = !!si?.packaging && (g?.upb ?? 1) > 1;
      countRows.push({
        'Inventaire': name, 'Médicament': g?.label ?? clean(r.product?.label), 'Dosage': '', 'Lot': clean(si?.batch), 'Péremption': day(s.expiration),
        'Zone': clean(s.storageName), 'Boîtes': unit ? 0 : s.countedQuantity ?? 0, 'Vrac (unités)': unit ? s.countedQuantity ?? 0 : 0,
        'Compté par': clean(inv.userName), 'Début': dt(inv.createdAt), 'Fin': dt(inv.updatedAt),
      });
    }
  }
}

const roleName = (u) => clean(u.role?.name ?? u.role?.label ?? u.role);
// ------------------------------------------------------------------ fiche de la pharmacie (comptes et profils)

// droits Meditect (claims) → droits IGS
const CLAIM_TO_PERM = {
  'sales:create': ['pos:sell', 'catalog:read', 'stock:read'], 'sales:read': ['catalog:read'], 'sales:addDiscounts': ['pos:discount'],
  'sales:update': ['pos:void'], 'sales:unpackPharmacyProducts': ['stock:decondition'],
  'cashRegisters:manageOwn': ['cash:session'], 'cashRegisters:manageAll': ['cash:session', 'cash:validate'],
  'clients:edit': ['credit:manage'], 'billing:manage': ['credit:manage', 'finance:read'],
  'deliveries:manage': ['purchase:manage'], 'deliveries:validate': ['purchase:manage'], 'orders:create': ['purchase:manage'],
  'orders:receive': ['purchase:manage'], 'orders:send': ['purchase:manage'],
  'inventories:create': ['inventory:count'], 'inventories:validate': ['inventory:count', 'inventory:validate'],
  'stocks:read': ['stock:read', 'catalog:read'], 'stocks:createProducts': ['catalog:write'], 'stocks:updateProducts': ['catalog:write', 'price:write'],
  'products:editOwn': ['catalog:write', 'price:write'], 'stocks:removeProducts': ['catalog:write'],
  'users:manage': ['users:manage'], 'events:read': ['audit:read'],
};
// profils IGS existants pour les rôles Meditect équivalents ; les autres deviennent des profils propres à la pharmacie
const SAME_ROLE = { 'TITULAIRE': 'TITULAIRE', 'ASSISTANT': 'ASSISTANT', 'CAISSIER': 'CAISSIER', 'ADMINISTRATIF COMPTABLE': 'COMPTABLE' };
const roleKey = (name) => key(String(name ?? '').replace(/\//g, ' '));
const roleCode = (name) => SAME_ROLE[roleKey(name)] ?? roleKey(name).replace(/ /g, '_').replace(/[^A-Z0-9_]/g, '').slice(0, 40);
const ficheRoles = (D.roles ?? []).filter((r) => !SAME_ROLE[roleKey(r.name)]).map((r) => ({
  code: roleCode(r.name), name: clean(r.name),
  permissions: [...new Set(['attendance:self', ...(r.claims ?? []).flatMap((c) => CLAIM_TO_PERM[typeof c === 'string' ? c : c.name] ?? [])])].sort(),
  meditect: (r.claims ?? []).map((c) => (typeof c === 'string' ? c : c.name)),
}));
const ascii = (x) => String(x ?? '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^a-z0-9]+/g, '');
const usernames = new Set();
const username = (u) => {
  const first = ascii(String(u.firstName ?? '').replace(/^dr\.?\s*/i, ''));
  const last = ascii(u.lastName);
  let base = [first, last].filter(Boolean).join('.') || 'utilisateur';
  base = base.slice(0, 40);
  let n = base;
  for (let i = 2; usernames.has(n); i++) n = base + i;
  usernames.add(n);
  return n;
};
const roleOf = (u) => D.roles?.find((r) => r.id === (u.roleId ?? u.role?.id)) ?? D.roles?.find((r) => key(r.name) === key(roleName(u)));
const staff = (D.users ?? []).filter((u) => !u.deletedAt).map((u) => {
  const r = roleOf(u);
  // « DR . » : titre, pas un prénom ; prénom en minuscules accentuées, nom en capitales
  const bare = clean(clean(u.firstName).replace(/^dr\b\.?/i, '')).replace(/^\.+$/, '');
  const first = bare ? bare.toLowerCase().replace(/(^|[\s-])\p{L}/gu, (m) => m.toUpperCase()) : 'Dr';
  return { username: username(u), firstName: first, lastName: clean(u.lastName).toUpperCase() || 'NOM', phone: clean(u.phone) || undefined,
    jobTitle: clean(r?.name ?? roleName(u)) || undefined, role: roleCode(r?.name ?? roleName(u)), owner: !!r?.isOwnerRole || key(r?.name) === 'TITULAIRE',
    meditectLastLogin: u.lastLoginAt ?? null, meditectId: u.id };
});
// corrections faites à la main dans une fiche déjà générée (identifiant, prénom, nom) : conservées d'une conversion à l'autre
const fichePath = path.join(outDir, 'fiche-pharmacie.json');
const previous = fs.existsSync(fichePath) ? JSON.parse(fs.readFileSync(fichePath, 'utf8')) : null;
for (const u of staff) {
  const old = [previous?.owner, ...(previous?.users ?? [])].find((x) => x && x.meditectId === u.meditectId);
  if (old) Object.assign(u, { username: old.username, firstName: old.firstName, lastName: old.lastName });
}
const owner = staff.find((u) => u.owner) ?? staff[0];
const igsUser = new Map(staff.map((u) => [u.meditectId, u]));
const displayName = (id, fallback) => { const u = igsUser.get(id); return u ? `${u.firstName} ${u.lastName}` : clean(fallback); };
const P = D.pharmacy ?? {};
const ficheOut = () => ({
  code: (codeArg ?? ('PH-' + key(clean(D.pharmacy?.name)).replace(/^PHARMACIE /, '').replace(/ /g, '-'))).slice(0, 30),
  info: { name: (clean(D.pharmacy?.name) || 'Pharmacie').replace(/\b\w+/g, (w) => w[0] + w.slice(1).toLowerCase()), address: clean(P.address) || undefined, city: 'Dakar',
    phone: clean(P.phone) || undefined, ninea: clean(P.taxIdentifierNumber) || undefined, rcNumber: clean(P.rccm) || undefined,
    ...(previous?.info ?? {}) },
  owner: owner && { username: owner.username, firstName: owner.firstName, lastName: owner.lastName, phone: owner.phone, meditectId: owner.meditectId },
  roles: ficheRoles.map(({ meditect, ...r }) => r),
  users: staff.filter((u) => u !== owner).map(({ owner: _o, meditectLastLogin: _l, ...u }) => u),
  meditect: { roles: ficheRoles.map((r) => ({ code: r.code, droitsMeditect: r.meditect })), lastLogins: staff.map((u) => ({ username: u.username, last: u.meditectLastLogin })) },
});


// ------------------------------------------------------------------ ventes, paiements (mouvements de caisse)

const movBySale = new Map();
const otherMov = [];
for (const m of D.movements ?? []) {
  if (m.origin === 'SALE' && m.originId) {
    if (!movBySale.has(m.originId)) movBySale.set(m.originId, []);
    movBySale.get(m.originId).push(m);
  } else {
    otherMov.push(m);
  }
}
const operator = (m) => {
  const k = key(m.phoneOperator);
  return k.includes('WAVE') ? 'Wave' : k.includes('ORANGE') ? 'Orange Money' : k.includes('FREE') ? 'Free Money' : 'Mobile Money';
};
const methodLabel = (m) => (m.type === 'CASH' ? 'Espèces' : m.type === 'MOBILE_MONEY' ? operator(m) : m.type === 'CARD' ? 'Carte bancaire'
  : m.type === 'CHEQUE' ? 'Chèque' : m.type === 'TRANSFER' ? 'Virement' : null);
const patientName = (p) => (p ? clean(p.contact ? `${p.contact.lastName ?? ''} ${p.contact.firstName ?? ''}` : `${p.lastName ?? ''} ${p.firstName ?? ''}`) || clean(p.name) : '');

// nom d'un client Meditect (« OUSSEYNOU DOCTEUR » sur ses factures) → nom de sa fiche patient (« DOCTEUR OUSSEYNOU »),
// le même partout (patients, ventes à crédit, comptes clients) pour que l'importeur les rattache
const clientById = new Map((D.clients ?? []).map((c) => [c.id, c]));
const personById = new Map((D.persons ?? []).map((p) => [p.id, p]));
const canonClient = (id, n) => (personById.has(id) ? patientName(personById.get(id)) : '') || clean(clientById.get(id)?.name) || clean(n);

// client d'une vente à crédit : la facture Meditect (bill) qui la regroupe
const creditClient = new Map();
for (const b of D.billDetails ?? []) {
  for (const p of b?.payments ?? []) {
    if (p.saleId) creditClient.set(p.saleId, canonClient(b.clientId, b.clientName) || patientName(p.creditMetadata?.person) || clean(p.creditMetadata?.buyerName));
  }
}
const rxRows = [];
const prescribers = new Map();
let rxNo = 0;
const saleRows = [];
const saleLineRows = [];
const salePayRows = [];
const saleNumbers = new Set();
const saleNumById = new Map();
const payTypes = {};
let creditTotal = 0;
let noMovement = 0;
for (const s of [...(D.sales ?? [])].sort((a, b) => String(a.soldAt ?? a.createdAt).localeCompare(String(b.soldAt ?? b.createdAt)))) {
  if (s.deletedAt && s.status !== 'CANCELED') continue; // version remplacée par une modification de la vente
  if (s.status === 'PROFORMA') continue; // proforma : pas une vente
  let num = clean(s.identifier) || s.id.slice(0, 13);
  for (let i = 2; saleNumbers.has(num); i++) num = `${clean(s.identifier)}-${i}`;
  saleNumbers.add(num);
  saleNumById.set(s.id, num);
  const at = s.soldAt ?? s.createdAt;
  const movs = movBySale.get(s.id) ?? [];
  const discount = sum(movs.filter((m) => m.type === 'DISCOUNT'), (m) => m.amount);
  let paid = movs.filter((m) => methodLabel(m));
  const types = s.paymentTypes ?? [];
  if (!movs.length && s.status === 'CLOSED' && !types.includes('CREDIT') && types.length === 1 && types[0] !== 'DISCOUNT') {
    // mouvement de caisse absent : un seul moyen de paiement, il couvre le total
    paid = [{ type: types[0], amount: (s.total ?? 0) - discount, createdAt: s.soldAt, phoneOperator: null, reference: null }];
    noMovement++;
  }
  const paidTotal = sum(paid, (m) => m.amount);
  (s.paymentTypes ?? []).forEach((t) => { payTypes[t] = (payTypes[t] ?? 0) + 1; });
  const voided = s.status === 'CANCELED';
  // Meditect : total = somme des lignes avant remise ; la remise est un mouvement de caisse à part
  const total = Math.round((s.total ?? 0) - discount);
  const credit = voided ? 0 : Math.max(0, total - paidTotal);
  if (credit) creditTotal += credit;
  let cost = 0;
  let vat = 0;
  for (const r of s.records ?? []) {
    const g = groupOfPP.get(r.stockItem?.pharmacyProductId);
    const unit = !!r.stockItem?.packaging && (g?.upb ?? 1) > 1;
    const lineTotal = Math.round((r.quantity ?? 0) * (r.price ?? 0));
    const lineCost = Math.round((r.quantity ?? 0) * (r.stockItem?.purchasePrice ?? 0));
    const rate = g?.vat ?? 0;
    cost += lineCost;
    vat += rate ? lineTotal - lineTotal / (1 + rate / 100) : 0;
    saleLineRows.push({
      'Dispensation': num, 'Date': dt(at), 'Médicament': g?.label ?? clean(r.productLabel), 'Dosage': '', 'Quantité': r.quantity,
      'Dispensé à': unit ? 'Unité' : 'Boîte', 'Prix unitaire': Math.round(r.price ?? 0), 'Remise': 0, 'TVA %': rate, 'Total TTC': lineTotal,
      'Coût d’achat': lineCost,
    });
  }
  const rx = (s.records ?? []).map((r) => r.metadata).find((m) => m && (m.lastName || m.firstName || m.patient || m.identifier));
  if (rx) {
    const doctor = clean(`${rx.lastName ?? ''} ${rx.firstName ?? ''}`) || 'Prescripteur non renseigné';
    if (!prescribers.has(key(doctor))) {
      prescribers.set(key(doctor), { 'Nom': doctor, 'Détail': [clean(rx.specialty), clean(rx.hospital)].filter(Boolean).join(' · '), 'N° d’ordre': '', 'Téléphone': clean(rx.phone) });
    }
    rxRows.push({ 'N° de registre': String(++rxNo), 'Date': dt(at), 'Dispensation': num, 'Prescripteur': doctor, 'Date de l’ordonnance': day(at),
      'Référence': clean(rx.identifier), 'Patient': clean(rx.patient) || patientName(s.patient), 'Adresse': '' });
  }
  for (const m of paid) {
    salePayRows.push({ 'Dispensation': num, 'Date': dt(m.createdAt ?? at), 'Moyen': methodLabel(m), 'Opérateur': m.type === 'MOBILE_MONEY' ? operator(m) : '',
      'Référence': clean(m.reference), 'Montant': Math.round(m.amount) });
  }
  const main = paid.length ? methodLabel([...paid].sort((a, b) => b.amount - a.amount)[0]) : credit ? 'Crédit' : 'Espèces';
  saleRows.push({
    'Numéro': num, 'Date': dt(at), 'Client': creditClient.get(s.id) || patientName(s.patient), 'Préparée par': displayName(s.userSellerId ?? s.userId, s.seller), 'Encaissée par': displayName(s.userId, s.seller),
    'Paiement': paid.length > 1 ? 'Mixte' : main, 'Opérateur': '', 'Articles': (s.records ?? []).length, 'Total TTC': total, 'TVA': Math.round(vat),
    'Coût d’achat': cost, 'Remise': Math.round(discount), 'Motif de la remise': discount ? 'Remise de l’ancien logiciel' : '', 'À crédit': credit,
    'Payé avec l’avoir': '', 'Organisme': '', 'Part de l’organisme': '', 'Avoirs': '',
    'Annulée': voided ? `${dt(s.updatedAt ?? at).slice(0, 16)} — annulée dans l’ancien logiciel` : '', 'Importée de l’ancien logiciel': '',
  });
}

// ------------------------------------------------------------------ avoirs clients (produits payés, remis plus tard)

// Meditect : un « voucher » par produit manquant d'une vente payée ; quantity = encore dû, initialQuantity = payé.
const saleById = new Map((D.sales ?? []).map((s) => [s.id, s]));
const allVouchers = D.vouchers ?? [];
const vouchers = allVouchers.filter((v) => v && v.createdAt >= avoirsSince);
const avoirNumbers = new Set();
let avoirsUnknown = 0;
const avoirRows = vouchers.sort((a, b) => String(a.createdAt).localeCompare(String(b.createdAt))).map((v) => {
  const s = v.sale ? saleById.get(v.sale.id) : null;
  const ticket = clean(v.sale?.identifier);
  let num = 'AV-' + (ticket || v.id.slice(0, 8));
  for (let i = 2; avoirNumbers.has(num); i++) num = `AV-${ticket || v.id.slice(0, 8)}-${i}`;
  avoirNumbers.add(num);
  const g = groupOfPP.get(v.pharmacyProduct?.id);
  if (!g) avoirsUnknown++;
  const paid = Math.max(0, v.initialQuantity ?? v.quantity ?? 0);
  const left = Math.max(0, v.quantity ?? 0);
  const client = (s && (creditClient.get(s.id) || patientName(s.patient))) || `Client du ticket ${ticket || num}`;
  return {
    'Numéro': num, 'Type': 'Avoir', 'Client': client, 'Téléphone': '', 'Date': dt(v.createdAt), 'Statut': left > 0 ? 'En attente' : 'Retiré',
    'Article': g?.label ?? clean(v.pharmacyProduct?.name), 'Dosage': '', 'Quantité': paid, 'Déjà remis': paid - left,
    'Prix unitaire': Math.round(v.price ?? 0), 'Estimation': Math.round((v.price ?? 0) * paid), 'Acompte': Math.round((v.price ?? 0) * paid),
    'Produits': '', 'Dispensation': s ? saleNumById.get(s.id) ?? '' : '', 'Client prévenu le': '', 'Annulation': '',
    'Note': s && saleNumById.has(s.id) ? '' : (ticket ? `ticket ${ticket} du ${day(v.createdAt)}` : ''),
  };
});
const olderOpen = allVouchers.filter((v) => v && v.createdAt < avoirsSince && (v.quantity ?? 0) > 0);
if (olderOpen.length) note(`${olderOpen.length} avoir(s) Meditect encore dus antérieurs au ${dt(avoirsSince).slice(0, 10)} : non repris (hors fenêtre)`);
if (avoirsUnknown) note(`${avoirsUnknown} avoir(s) sur un article absent du catalogue converti : repris avec leur libellé, sans lien à la fiche`);

// ------------------------------------------------------------------ caisses (sessions)

const movByRegister = new Map();
for (const m of D.movements ?? []) {
  if (!m.cashRegisterId) continue;
  if (!movByRegister.has(m.cashRegisterId)) movByRegister.set(m.cashRegisterId, []);
  movByRegister.get(m.cashRegisterId).push(m);
}
const regs = [...(D.cashRegisters ?? []), ...(D.cashRegistersOpened ?? [])].sort((a, b) => String(a.createdAt).localeCompare(String(b.createdAt)));
const perDay = {};
const caisseRows = regs.map((c) => {
  const d0 = day(c.createdAt).split('/').reverse().join('');
  perDay[d0] = (perDay[d0] ?? 0) + 1;
  const movs = movByRegister.get(c.id) ?? [];
  const mm = (op) => sum(movs.filter((m) => m.type === 'MOBILE_MONEY' && operator(m) === op), (m) => m.amount);
  const fund = Math.round(c.cashFund ?? 0);
  // Meditect : cashReceipt = espèces attendues des ventes, cashToReturn = espèces remises à la clôture, fond de caisse à part
  const expected = fund + Math.round((c.cashReceipt ?? 0) - (c.disbursementReceipt ?? 0));
  const counted = c.status === 'CLOSED' ? fund + Math.round(c.cashToReturn ?? 0) : expected;
  return {
    'Numéro': `C${d0}-${pad(perDay[d0])}`, 'Caissier': displayName(c.userId, person(c.user ?? c)), 'Ouverte le': dt(c.createdAt), 'Clôturée le': dt(c.closeDate),
    'Fond de caisse': fund, 'Espèces attendues': expected, 'Espèces comptées': counted, 'Wave attendu': mm('Wave'), 'Wave compté': mm('Wave'),
    'Orange Money attendu': mm('Orange Money'), 'Orange Money compté': mm('Orange Money'), 'Carte attendue': 0, 'Carte comptée': 0,
    'Écart total': counted - expected, 'Espèces gardées dans le tiroir': fund, 'Reporté attendu à l’ouverture': '', 'Écart à l’ouverture': '',
    'Note': c.disbursementReceipt ? `Décaissements ${Math.round(c.disbursementReceipt)}` : '',
    'Revue par': '', 'Commentaire': [clean(c.comment), `Ventes ${Math.round(c.spent ?? 0)} (${c.quantity ?? 0})`].filter(Boolean).join(' · '),
  };
});

// ------------------------------------------------------------------ clients, organismes, personnel, journal

const leftToPay = new Map((D.clients ?? []).map((c) => [c.id, c]));
const patientRows = (D.persons ?? []).map((p) => {
  const c = leftToPay.get(p.id);
  return {
    'Nom': patientName(p) || clean(c?.name) || 'Client', 'Téléphone': clean(p.contact?.phone ?? p.contact?.phoneNumber), 'Adresse': clean(p.contact?.address),
    'Note': [p.isArchived ? 'archivé dans l’ancien logiciel' : null, p.sex ? `sexe ${p.sex}` : null].filter(Boolean).join(' · '),
    'Organisme': clean(p.policies?.[0]?.organization?.name), 'N° d’adhérent': clean(p.policies?.[0]?.matricule ?? p.policies?.[0]?.number),
    'Plafond de crédit': '', 'Doit': c?.leftToPay ? Math.round(c.leftToPay) : '', 'Avoir (gardé pour lui)': '',
    'Membre du personnel': '', 'Créé le': dt(p.createdAt),
  };
});
const known = new Set(patientRows.map((r) => key(r['Nom'])));
for (const c of D.clients ?? []) {
  if (!known.has(key(c.name))) {
    patientRows.push({ 'Nom': clean(c.name), 'Téléphone': '', 'Adresse': '', 'Note': 'compte client de l’ancien logiciel', 'Organisme': '', 'N° d’adhérent': '',
      'Plafond de crédit': '', 'Doit': c.leftToPay ? Math.round(c.leftToPay) : '', 'Avoir (gardé pour lui)': '', 'Membre du personnel': '', 'Créé le': '' });
  }
}
const accountRows = [];
for (const b of D.billDetails ?? []) {
  if (!b) continue;
  for (const p of b.billPayments ?? []) {
    accountRows.push({ 'Date': dt(p.createdAt), 'Client': canonClient(b.clientId, b.clientName), 'Mouvement': 'Règlement de facture', 'Montant': Math.round(p.amount ?? 0),
      'Moyen': methodLabel(p) ?? clean(p.type), 'Opérateur': '', 'Dispensation, avoir ou commande': clean(b.title), 'Note': '', 'Par': '' });
  }
}
const orgRows = (D.organizations ?? []).map((o) => ({ 'Organisme': clean(o.name), 'Type': clean(o.type), 'Prise en charge %': '', 'Délai de paiement (jours)': '',
  'Téléphone': '', 'Actif': 'oui' }));
const staffRows = (D.users ?? []).filter((u) => !u.deletedAt).map((u) => ({ 'Nom': displayName(u.id, person(u)), 'E-mail': clean(u.email), 'Rôle': roleName(u),
  'Pharmacien qui encaisse aussi': '', 'Depuis le': day(u.createdAt) }));
const journalRows = (D.audit ?? []).map((a) => ({ 'Date': dt(a.createdAt), 'Par': clean(a.user), 'Action': clean(a.action),
  'Détail': clean([a.metadata ? JSON.stringify(a.metadata) : '', a.variations ?? ''].filter(Boolean).join(' ')).slice(0, 400) }));
const expenseRows = otherMov.filter((m) => m.amount).map((m) => ({ 'Date': dt(m.createdAt),
  'Sens': m.amount < 0 || /DISBURS|EXPENSE/.test(m.origin ?? '') ? 'Dépense' : 'Recette',
  'Catégorie': m.origin === 'DISBURSEMENT' ? 'Décaissements de caisse' : m.origin === 'BILL' ? 'Règlements de factures clients' : clean(m.origin) || 'Autre',
  'Libellé': clean(m.reference) || (m.origin === 'DISBURSEMENT' ? 'Décaissement' : clean([m.origin, m.type].join(' '))), 'Montant': Math.abs(Math.round(m.amount)),
  'dont TVA': 0, 'Référence': clean(m.reference), 'Mois (charge récurrente)': '', 'Compte': 'Caisse', 'Annulée (motif)': '' }));

// ------------------------------------------------------------------ écriture

const H = {
  catalogue: ['Médicament', 'Dosage', 'DCI', 'Forme', 'Catégorie', 'Code', 'Codes-barres', 'Rayon', 'Prix d’achat', 'Prix public', 'TVA %', 'Seuil minimum',
    'Stock maximum', 'Liste', 'Unité au détail', 'Unités par boîte', 'Prix à l’unité', 'Stock (boîtes)', 'Vrac (unités)', 'Statut', 'Prochaine péremption', 'Actif'],
  stock: ['Médicament', 'Dosage', 'Code', 'Catégorie', 'Rayon', 'Lot', 'Péremption', 'Boîtes', 'Vrac (unités)', 'Coût unitaire', 'Valeur (achat)', 'Prix public',
    'Reçu le', 'État'],
  rayons: ['Rayon', 'Type', 'Ordre', 'Médicaments'],
  fournisseurs: ['Nom', 'Contact', 'Téléphone', 'E-mail', 'Délai de paiement (jours)', 'Actif'],
  commandes: ['Numéro', 'Fournisseur', 'Statut', 'Créée le', 'Attendue le', 'Reçue le', 'Total', 'Notes', 'Annulation'],
  'commandes-lignes': ['Commande', 'Médicament', 'Dosage', 'Commandé', 'Reçu', 'Coût unitaire'],
  'mouvements-stock': ['Date', 'Médicament', 'Dosage', 'Lot', 'Péremption', 'Mouvement', 'Motif', 'Boîtes', 'Vrac (unités)', 'Note', 'Dispensation', 'Commande',
    'Inventaire', 'Par'],
  inventaires: ['Inventaire', 'Type', 'Périmètre', 'Statut', 'Créé par', 'Créé le', 'Démarré le', 'Validé le', 'Validé par'],
  'inventaires-comptages': ['Inventaire', 'Médicament', 'Dosage', 'Lot', 'Péremption', 'Zone', 'Boîtes', 'Vrac (unités)', 'Compté par', 'Début', 'Fin'],
  dispensations: ['Numéro', 'Date', 'Client', 'Préparée par', 'Encaissée par', 'Paiement', 'Opérateur', 'Articles', 'Total TTC', 'TVA', 'Coût d’achat', 'Remise',
    'Motif de la remise', 'À crédit', 'Payé avec l’avoir', 'Organisme', 'Part de l’organisme', 'Avoirs', 'Annulée', 'Importée de l’ancien logiciel'],
  'dispensations-lignes': ['Dispensation', 'Date', 'Médicament', 'Dosage', 'Quantité', 'Dispensé à', 'Prix unitaire', 'Remise', 'TVA %', 'Total TTC', 'Coût d’achat'],
  'dispensations-paiements': ['Dispensation', 'Date', 'Moyen', 'Opérateur', 'Référence', 'Montant'],
  caisses: ['Numéro', 'Caissier', 'Ouverte le', 'Clôturée le', 'Fond de caisse', 'Espèces attendues', 'Espèces comptées', 'Wave attendu', 'Wave compté',
    'Orange Money attendu', 'Orange Money compté', 'Carte attendue', 'Carte comptée', 'Écart total', 'Espèces gardées dans le tiroir',
    'Reporté attendu à l’ouverture', 'Écart à l’ouverture', 'Note', 'Revue par', 'Commentaire'],
  patients: ['Nom', 'Téléphone', 'Adresse', 'Note', 'Organisme', 'N° d’adhérent', 'Plafond de crédit', 'Doit', 'Avoir (gardé pour lui)', 'Membre du personnel', 'Créé le'],
  'comptes-clients': ['Date', 'Client', 'Mouvement', 'Montant', 'Moyen', 'Opérateur', 'Dispensation, avoir ou commande', 'Note', 'Par'],
  'tiers-payant-organismes': ['Organisme', 'Type', 'Prise en charge %', 'Délai de paiement (jours)', 'Téléphone', 'Actif'],
  personnel: ['Nom', 'E-mail', 'Rôle', 'Pharmacien qui encaisse aussi', 'Depuis le'],
  journal: ['Date', 'Par', 'Action', 'Détail'],
  ordonnancier: ['N° de registre', 'Date', 'Dispensation', 'Prescripteur', 'Date de l’ordonnance', 'Référence', 'Patient', 'Adresse'],
  prescripteurs: ['Nom', 'Détail', 'N° d’ordre', 'Téléphone'],
  'depenses-recettes': ['Date', 'Sens', 'Catégorie', 'Libellé', 'Montant', 'dont TVA', 'Référence', 'Mois (charge récurrente)', 'Compte', 'Annulée (motif)'],
  'commandes-clients': ['Numéro', 'Type', 'Client', 'Téléphone', 'Date', 'Statut', 'Article', 'Dosage', 'Quantité', 'Déjà remis', 'Prix unitaire', 'Estimation',
    'Acompte', 'Produits', 'Dispensation', 'Client prévenu le', 'Annulation', 'Note'],
};
const counts = {
  catalogue: csv('catalogue.csv', H.catalogue, catalogueRows),
  stock: csv('stock.csv', H.stock, stockRows),
  rayons: csv('rayons.csv', H.rayons, shelfRows),
  fournisseurs: csv('fournisseurs.csv', H.fournisseurs, [...suppliers.values()]),
  commandes: csv('commandes.csv', H.commandes, commandeRows),
  'commandes-lignes': csv('commandes-lignes.csv', H['commandes-lignes'], commandeLineRows),
  'mouvements-stock': csv('mouvements-stock.csv', H['mouvements-stock'], movementRows),
  inventaires: csv('inventaires.csv', H.inventaires, invRows),
  'inventaires-comptages': csv('inventaires-comptages.csv', H['inventaires-comptages'], countRows),
  dispensations: csv('dispensations.csv', H.dispensations, saleRows),
  'dispensations-lignes': csv('dispensations-lignes.csv', H['dispensations-lignes'], saleLineRows),
  'dispensations-paiements': csv('dispensations-paiements.csv', H['dispensations-paiements'], salePayRows),
  caisses: csv('caisses.csv', H.caisses, caisseRows),
  patients: csv('patients.csv', H.patients, patientRows),
  'comptes-clients': csv('comptes-clients.csv', H['comptes-clients'], accountRows),
  'tiers-payant-organismes': csv('tiers-payant-organismes.csv', H['tiers-payant-organismes'], orgRows),
  personnel: csv('personnel.csv', H.personnel, staffRows),
  journal: csv('journal.csv', H.journal, journalRows),
  ordonnancier: csv('ordonnancier.csv', H.ordonnancier, rxRows),
  prescripteurs: csv('prescripteurs.csv', H.prescripteurs, [...prescribers.values()]),
  'depenses-recettes': csv('depenses-recettes.csv', H['depenses-recettes'], expenseRows),
  'commandes-clients': csv('commandes-clients.csv', H['commandes-clients'], avoirRows),
};
const exportedAt = extractedAt;
if (movDates.length && movDates[0] > since) note(`Mouvements de caisse récupérés seulement depuis le ${dt(movDates[0])} : les ventes plus anciennes de la fenêtre ont un paiement déduit du type`);
const pharmacy = clean(D.pharmacy?.name) || 'Pharmacie';
files['LISEZ-MOI.txt'] = `Données de ${pharmacy} exportées de Meditect le ${dt(exportedAt)} (extraction de l'API Meditect, convertie au format `
  + `d'export PillTrack pour la reprise dans IGS Pharma).\r\nDONNÉES RÉELLES ET CONFIDENTIELLES : ni Git, ni staging, ni partage public.\r\n`;

const csvDir = path.join(outDir, 'csv-pilltrack');
fs.mkdirSync(csvDir, { recursive: true });
for (const [name, content] of Object.entries(files)) fs.writeFileSync(path.join(csvDir, name), content, 'utf8');

// archive ZIP (deflate), sans dépendance
function zip(entries) {
  const parts = [];
  const central = [];
  let offset = 0;
  for (const [name, content] of entries) {
    const data = Buffer.from(content, 'utf8');
    const comp = zlib.deflateRawSync(data, { level: 9 });
    const crc = zlib.crc32(data);
    const nameBuf = Buffer.from(name, 'utf8');
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(20, 4); local.writeUInt16LE(0x0800, 6); local.writeUInt16LE(8, 8);
    local.writeUInt32LE(0, 10); local.writeUInt32LE(crc >>> 0, 14); local.writeUInt32LE(comp.length, 18); local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26); local.writeUInt16LE(0, 28);
    parts.push(local, nameBuf, comp);
    const cen = Buffer.alloc(46);
    cen.writeUInt32LE(0x02014b50, 0); cen.writeUInt16LE(20, 4); cen.writeUInt16LE(20, 6); cen.writeUInt16LE(0x0800, 8); cen.writeUInt16LE(8, 10);
    cen.writeUInt32LE(0, 12); cen.writeUInt32LE(crc >>> 0, 16); cen.writeUInt32LE(comp.length, 20); cen.writeUInt32LE(data.length, 24);
    cen.writeUInt16LE(nameBuf.length, 28); cen.writeUInt32LE(offset, 42);
    central.push(cen, nameBuf);
    offset += 30 + nameBuf.length + comp.length;
  }
  const cd = Buffer.concat(central);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(entries.length, 8); end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(cd.length, 12); end.writeUInt32LE(offset, 16);
  return Buffer.concat([...parts, cd, end]);
}
const stamp = exportedAt.slice(0, 10);
const zipPath = path.join(outDir, `meditect-donnees-${stamp}.zip`);
fs.writeFileSync(zipPath, zip(Object.entries(files)));

const stockValue = sum(stockRows, (r) => r['Valeur (achat)']);
const report = {
  pharmacy, exportedAt, historySince: since, avoirsSince, outOfWindow: { ventes: all.sales.length - D.sales.length, bl: all.deliveries.length - D.deliveries.length,
    commandes: all.orders.length - D.orderDetails.length, caisses: all.registers.length - D.cashRegisters.length }, counts, zip: { path: zipPath, bytes: fs.statSync(zipPath).size,
    uncompressed: sum(Object.values(files), (c) => Buffer.byteLength(c, 'utf8')) },
  controls: {
    'Valeur du stock (achat) Meditect': Math.round(sum((D.products ?? []).flatMap((p) => p.stockItems ?? []).filter((s) => !s.isArchived), (s) => s.quantity * s.purchasePrice)),
    'Valeur du stock (achat) reprise': stockValue,
    'Boîtes en stock (produits Meditect)': sum(D.products ?? [], (p) => p.quantity),
    'Boîtes reprises': sum(stockRows, (r) => r['Boîtes']),
    'Unités au détail reprises': sum(stockRows, (r) => r['Vrac (unités)']),
    'Ventes Meditect': (D.sales ?? []).length, 'Ventes reprises': saleRows.length,
    'Ventes annulées': saleRows.filter((r) => r['Annulée']).length,
    'CA TTC des ventes non annulées': sum(saleRows.filter((r) => !r['Annulée']), (r) => r['Total TTC']),
    'Reste à payer (crédit) des ventes': creditTotal,
    'Ventes sans mouvement de caisse (paiement déduit du type)': noMovement,
    'Dettes clients (Meditect)': sum(D.clients ?? [], (c) => c.leftToPay),
    'Avoirs clients repris': avoirRows.length,
    'Avoirs : boîtes encore dues': sum(avoirRows, (r) => r['Quantité'] - r['Déjà remis']),
    'Avoirs : valeur payée encore due': sum(avoirRows, (r) => (r['Quantité'] - r['Déjà remis']) * r['Prix unitaire']),
    'Avoirs encore dus hors fenêtre (non repris)': olderOpen.length,
    'Sessions de caisse': caisseRows.length, 'BL': (D.deliveries ?? []).length, 'Inventaires': invRows.length,
    'Moyens de paiement Meditect (ventes)': payTypes,
    'Origines des mouvements hors ventes': Object.fromEntries(Object.entries(otherMov.reduce((a, m) => { const k = `${m.origin}/${m.type}`; a[k] = (a[k] ?? 0) + 1; return a; }, {}))),
  },
  notes: [...new Set(notes)].slice(0, 400),
  notesCount: notes.length,
};
fs.writeFileSync(path.join(outDir, 'conversion.json'), JSON.stringify(report, null, 2), 'utf8');


console.log(JSON.stringify({ ...report, notes: report.notes.slice(0, 40) }, null, 2));

fs.writeFileSync(fichePath, JSON.stringify(ficheOut(), null, 2), 'utf8');
