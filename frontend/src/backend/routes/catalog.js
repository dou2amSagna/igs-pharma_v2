// Catalogue : produits, catégories, rayons (zones), catalogue de référence.
import { route, onMutation } from '../registry.js';
import { java, call } from '../http.js';
import { productFromJava, productToJava, dt } from '../mappers.js';
import { returnFlags } from './productAlerts.js';

/* --------- référentiels du catalogue (catégories, rayons) gardés quelques secondes --------- */
let refs = null;
let refsAt = 0;
export async function catalogRefs(force = false) {
  if (!refs || force || Date.now() - refsAt > 30000) {
    const [cats, shelves] = await Promise.all([
      java.get('/catalog/categories').catch(() => []),
      java.get('/catalog/shelves').catch(() => [])
    ]);
    const byId = Object.fromEntries(cats.map((c) => [c.id, c]));
    const byName = Object.fromEntries(cats.map((c) => [String(c.name).toLowerCase(), c]));
    const shelvesById = Object.fromEntries(shelves.map((s) => [s.id, s]));
    const shelvesByName = Object.fromEntries(shelves.map((s) => [String(s.name).toLowerCase(), s]));
    refs = { cats, byId, byName, shelves, shelvesById, shelvesByName };
    refsAt = Date.now();
  }
  return refs;
}

/*
 * Catalogue complet du poste avec ses lots (même source que la caisse hors ligne : /sync/catalog).
 * Le serveur sert 500 articles par page : la première page donne le nombre de pages, les suivantes partent en parallèle
 * (4 à la fois) au lieu d'être demandées l'une après l'autre (7 000 articles : 0,5 s au lieu de 1,5 s mesurées).
 * Plusieurs écrans qui demandent le catalogue au même moment partagent le même chargement.
 */
const PAGE_SIZE = 500;
const PARALLEL = 4;
let catalogLoading = null;
// catalogue gardé 30 s : passer d'un écran à l'autre (produits, stock, achats, caisse) ne recharge pas 7 000 articles ;
// vidé à chaque écriture faite depuis ce poste (vente, BL, fiche…) et rechargé sur « Actualiser »
const CATALOG_TTL = 30000;
let catalogCache = null;
export function invalidateCatalog() { catalogCache = null; }
onMutation(invalidateCatalog);

async function fetchCatalog() {
  const r = await catalogRefs();
  const first = await java.get('/sync/catalog', { page: 0, size: PAGE_SIZE });
  const pages = [first];
  if (first.hasMore) {
    // ancien serveur sans totalPages : on continue tant qu'il reste des pages
    const total = Number(first.totalPages) > 1 ? Number(first.totalPages) : null;
    let next = 1;
    let more = true;
    while (more && (total === null || next < total)) {
      const batch = [];
      for (let k = 0; k < PARALLEL && (total === null || next < total); k++, next++) {
        batch.push(java.get('/sync/catalog', { page: next, size: PAGE_SIZE }));
      }
      const got = await Promise.all(batch);
      pages.push(...got);
      more = got.length > 0 && got[got.length - 1].hasMore;
    }
  }
  // un article créé pendant le chargement peut décaler les pages : pas de doublon
  const seen = new Set();
  const out = [];
  pages.forEach((res) => res.items.forEach((it) => {
    if (seen.has(it.product.id)) return;
    seen.add(it.product.id);
    const p = productFromJava(it.product, it.batches, r.byId, r.shelvesById);
    // stock rayon / réserve : boîtes fermées rangées en réserve, le reste est au rayon
    const rv = it.reserve || null;
    const reserve = rv ? Math.max(0, Math.min(Number(rv.boxes) || 0, Math.floor(p.CurrentStock + 1e-6))) : 0;
    p.Reserve = reserve;
    p.ShelfStock = Math.round((p.CurrentStock - reserve) * 10000) / 10000;
    p.ReserveLocation = rv && rv.location ? rv.location : '';
    p.ShelfMin = rv && rv.shelfMin != null ? Number(rv.shelfMin) : Math.max(2, Number(p.ReorderLevel) || 0);
    out.push(p);
  }));
  const coll = new Intl.Collator('fr');
  return out.sort((a, b) => coll.compare(a.ProductName, b.ProductName));
}

export async function loadCatalog(opts = {}) {
  // chaque écran reçoit sa propre liste et ses propres fiches (il peut les trier, filtrer ou modifier sans gêner les autres)
  if (!opts.fresh && catalogCache && Date.now() - catalogCache.at < CATALOG_TTL) return catalogCache.rows.map((p) => ({ ...p }));
  if (!catalogLoading) {
    const started = Date.now();
    catalogLoading = fetchCatalog().then((rows) => { catalogCache = { at: started, rows }; return rows; }).finally(() => { catalogLoading = null; });
  }
  return (await catalogLoading).map((p) => ({ ...p }));
}

export const categoryFromJava = (c) => ({ CategoryID: c.id, CategoryName: c.name, ParentID: c.parentId || '', Icon: c.icon || '', SortOrder: c.sortOrder, Status: c.active ? 'Active' : 'Inactive' });

// pastille « à retourner » (signalement ouvert : péremption trop proche à la réception, produit dormant commandé)
route('GET', '/modules/products', async ({ query }) => {
  const [rows, flags] = await Promise.all([loadCatalog({ fresh: query.fresh === '1' }), returnFlags()]);
  rows.forEach((p) => { p.ReturnFlag = flags[p.ProductID] || ''; });
  return { rows };
});

route('GET', '/products/:id', async ({ params }) => {
  const r = await catalogRefs();
  const [p, st] = await Promise.all([java.get('/catalog/products/' + params.id), java.get('/stock/products/' + params.id).catch(() => null)]);
  const batches = st && st.batches ? st.batches.map((b) => ({ id: b.id, lotNumber: b.lotNumber, expiryDate: b.expiryDate, sealedBoxes: b.sealedBoxes, looseUnits: b.looseUnits })) : null;
  return { product: productFromJava(p, batches, r.byId, r.shelvesById) };
});

route('POST', '/modules/products', async ({ body }) => {
  const r = await catalogRefs();
  // un seul niveau de détail côté serveur (unités par boîte, libellé, prix) : le premier niveau du formulaire
  const rec = { ...body };
  const packs = Array.isArray(body.Packaging) ? body.Packaging : [];
  if (packs.length) { rec.UnitsPerBox = packs[0].per; rec.UnitName = packs[0].name; rec.UnitPrice = packs[0].price; rec.RetailEnabled = 'YES'; } else if (body.Packaging !== undefined) { rec.RetailEnabled = 'NO'; rec.UnitsPerBox = 1; }
  if (body.RackLocation !== undefined) {
    const sh = r.shelvesByName[String(body.RackLocation || '').toLowerCase()];
    rec.ShelfID = sh ? sh.id : '';
  }
  if (rec.Category && !r.byName[String(rec.Category).toLowerCase()]) {
    // catégorie tapée dans le formulaire : créée à la volée comme dans l'ancienne version
    const c = await java.post('/catalog/categories', { name: String(rec.Category).trim() });
    r.byName[c.name.toLowerCase()] = c;
  }
  let saved;
  let mode;
  let warning = '';
  // codes article de chaque grossiste (une ligne par fournisseur, code vide = supprimé)
  const codes = Array.isArray(body.SupplierCodes)
    ? { codes: body.SupplierCodes.filter((x) => x.SupplierID).map((x) => ({ supplierId: x.SupplierID, code: String(x.Code || '').trim() })) } : null;
  if (body.ProductID) {
    // d'abord les codes : un code déjà pris par un autre article arrête l'enregistrement avant toute modification
    if (codes && codes.codes.length) await java.put('/catalog/products/' + body.ProductID + '/supplier-codes', codes);
    const existing = await java.get('/catalog/products/' + body.ProductID);
    saved = await java.put('/catalog/products/' + body.ProductID, productToJava(rec, existing, r.byName));
    if (body.Status && (body.Status === 'Inactive') !== (saved.status === 'INACTIVE')) {
      saved = await java.put('/catalog/products/' + body.ProductID + '/status', { status: body.Status === 'Inactive' ? 'INACTIVE' : 'ACTIVE' });
    }
    mode = 'updated';
  } else {
    saved = await java.post('/catalog/products', productToJava(rec, null, r.byName));
    mode = 'created';
    // stock d'ouverture saisi à la création : entrée en stock (lot et péremption du formulaire)
    const opening = Number(body.OpeningStock) || 0;
    if (opening > 0) {
      await java.post('/stock/receipts', { productId: saved.id, lotNumber: body.BatchNo || null, expiryDate: body.ExpiryDate || null,
        boxes: Math.floor(opening), units: 0, purchasePriceBox: Math.round(Number(body.PurchasePrice) || 0), type: 'OPENING', comment: 'Stock d\'ouverture (fiche produit)' });
    }
    if (codes && codes.codes.some((x) => x.code)) {
      try { await java.put('/catalog/products/' + saved.id + '/supplier-codes', codes); }
      catch (e) { warning = 'Produit créé, mais codes fournisseurs non enregistrés : ' + e.message + '. Corrigez-les en rouvrant la fiche.'; }
    }
  }
  // produit suivi (titulaire prévenu à chaque vente) : choisi sur la fiche, sinon la règle du serveur (> 5 000 F)
  if ((body.Watched === 'YES' || body.Watched === 'NO') && (body.Watched === 'YES') !== !!saved.watched) {
    saved = await java.put('/catalog/products/' + saved.id + '/watched', { watched: body.Watched === 'YES' });
  }
  return { id: saved.id, mode, warning, product: productFromJava(saved, null, r.byId, r.shelvesById) };
});

// produit suivi ou non (Gestion des stocks › Produits suivis)
route('POST', '/products/:id/watched', async ({ params, body }) => {
  const saved = await java.put('/catalog/products/' + encodeURIComponent(params.id) + '/watched', { watched: !!body.watched });
  return { watched: !!saved.watched };
});

// « Supprimer » un produit : désactivation (l'historique des ventes et du stock est conservé)
route('DELETE', '/modules/products/:id', async ({ params }) => {
  await java.put('/catalog/products/' + params.id + '/status', { status: 'INACTIVE' });
  return { message: 'Produit désactivé (son historique est conservé).' };
});

route('POST', '/products/:id/image', async ({ params, body }) => {
  const bin = atob(String(body.base64 || '').replace(/^data:[^,]*,/, ''));
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  const form = new FormData();
  form.append('file', new Blob([bytes], { type: body.type || 'image/jpeg' }), body.name || 'image.jpg');
  const p = await call('POST', '/catalog/products/' + params.id + '/image', undefined, { form });
  return { url: p && p.imageMediaId ? '/api/v1/media/' + p.imageMediaId + '/content' : '' };
});

route('GET', '/products/:id/price-history', async ({ params }) => ({
  rows: (await java.get('/catalog/products/' + params.id + '/price-history')).map((h) => ({ PurchasePrice: h.purchasePriceBox, SellingPrice: h.salePriceBox, UnitPrice: h.retailPrice, ChangedAt: dt(h.changedAt), ChangedBy: h.changedBy }))
}));

/* ------------------------------------------------------------------ catégories */
route('GET', '/modules/categories', async () => ({ rows: (await catalogRefs(true)).cats.map(categoryFromJava) }));
route('POST', '/modules/categories', async ({ body }) => {
  const req = { name: String(body.CategoryName || '').trim(), icon: body.Icon || null, sortOrder: Number(body.SortOrder) || 0, active: body.Status !== 'Inactive' };
  const c = body.CategoryID ? await java.put('/catalog/categories/' + body.CategoryID, req) : await java.post('/catalog/categories', req);
  await catalogRefs(true);
  return { id: c.id, mode: body.CategoryID ? 'updated' : 'created' };
});
route('DELETE', '/modules/categories/:id', async ({ params }) => {
  const c = (await catalogRefs(true)).byId[params.id];
  if (c) await java.put('/catalog/categories/' + params.id, { name: c.name, sortOrder: c.sortOrder, active: false });
  return {};
});

/* -------------------------------------------------------- rayons (zones de rangement) */
const KIND = { SALES_FLOOR: 'Salle de vente', STOREROOM: 'Réserve' };
const KIND_BACK = { 'Salle de vente': 'SALES_FLOOR', 'Réserve': 'STOREROOM', Magasin: 'STOREROOM' };
route('GET', '/zones', async () => {
  const r = await catalogRefs(true);
  return { rows: r.shelves.filter((s) => s.active).map((s, i) => ({ ZoneID: s.id, Name: s.name, Code: s.code, Kind: KIND[s.location] || s.location, SortOrder: i })) };
});
route('POST', '/zones', async ({ body }) => {
  const name = String(body.name || '').trim();
  const location = KIND_BACK[body.kind] || 'SALES_FLOOR';
  const code = name.toUpperCase().replace(/[^A-Z0-9]+/g, '-').slice(0, 30) || 'RAYON';
  if (body.zoneId) await java.put('/catalog/shelves/' + body.zoneId, { code, name, location, active: true });
  else await java.post('/catalog/shelves', { code, name, location, active: true });
  await catalogRefs(true);
  return {};
});
route('DELETE', '/zones/:name', async ({ params }) => {
  const r = await catalogRefs(true);
  const s = r.shelvesByName[String(params.name).toLowerCase()];
  if (s) await java.put('/catalog/shelves/' + s.id, { code: s.code, name: s.name, location: s.location, active: false });
  await catalogRefs(true);
  return {};
});

/* ----------------------------------------- codes article des grossistes (« CIP fournisseur ») */
// une ligne par fournisseur actif : code saisi par la pharmacie, code du référentiel (fiche liée ou choisie) en indication
route('GET', '/products/supplier-codes', async ({ query }) => {
  const list = await java.get('/catalog/supplier-codes', { productId: query.productId || undefined, globalProductId: query.globalProductId || undefined });
  return { rows: list.map((x) => ({ SupplierID: x.supplierId, Supplier: x.supplier, Code: x.code || '', RefCode: x.referenceCode || '' })) };
});

/* --------------------------------------------------- catalogue de référence commun */
const SCHED = { A: 'I', C: 'II', B: 'Stupéfiant' };
route('GET', '/refcatalog', async ({ query }) => {
  const list = await java.get('/catalog/prefill/suggestions', { q: query.q, code: /^\d{7,14}$/.test(String(query.q || '')) ? query.q : undefined });
  return {
    rows: list.map((s) => {
      const f = s.fields || {};
      const codes = f.barcodes || [];
      const ean = codes.find((c) => c.codeType === 'EAN');
      const cip = codes.find((c) => c.codeType === 'CIP');
      return { RefID: s.globalProductId, Name: f.name || s.designation, Dosage: f.dosage || '', Form: f.form || '', Code: cip ? cip.code : '',
        Barcode: ean ? ean.code : '', Category: '', List: SCHED[f.drugSchedule] || '', Tva: null, Price: f.salePriceBox || 0, Lab: f.laboratory || '',
        Dci: f.dci || '', UnitsPerBox: f.unitsPerBox || 0, UnitName: f.retailUnitLabel || '', UnitPrice: f.retailPrice || 0, GlobalProductID: s.globalProductId };
    })
  };
});

/**
 * Nouveau prix de vente de l'article depuis la caisse (droit « Modifier les prix ») : boîte ou détail (plaquette...).
 * Le serveur garde l'historique des prix et trace le changement (source « caisse », motif).
 */
route('PUT', '/products/:id/sale-price', async ({ params, body }) => {
  const box = !body.unit || body.unit === 'box';
  const price = Math.round(Number(body.price));
  if (!(price >= 0)) throw new Error('Prix invalide.');
  const p = await java.put('/catalog/products/' + params.id + '/price', { salePriceBox: box ? price : null, retailPrice: box ? null : price, reason: String(body.reason || '').trim().slice(0, 200) || null });
  return { product: { ProductID: p.id, SellingPrice: p.salePriceBox, UnitPrice: p.retailPrice || 0 } };
});
