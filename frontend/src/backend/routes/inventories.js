// Inventaires : campagne (créée -> comptage -> comptée -> validée), comptages par lot, écarts, validation.
// Cycle Java : PLANNED -> IN_PROGRESS -> CLOSED (ou CANCELLED). L'étape « comptée » (fin du comptage avant
// validation) n'existe pas côté serveur : elle est gardée sur le poste.
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, day, alias } from '../mappers.js';
import { loadCatalog } from './catalog.js';
import { stockLabel } from '../../utils/packaging.js';
import { settingsCache } from '../settings.js';

const uuid = () => (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random().toString(16).slice(2));
const FINISHED = 'igs-inv-finished';
const finished = () => { try { return JSON.parse(localStorage.getItem(FINISHED) || '[]'); } catch (e) { return []; } };
const setFinished = (id, on) => { try { const s = new Set(finished()); if (on) s.add(id); else s.delete(id); localStorage.setItem(FINISHED, JSON.stringify([...s])); } catch (e) { /* stockage indisponible */ } };

// états de l'écran : brouillon -> comptage -> à valider (fin du comptage, gardée sur le poste) -> validé / annulé
const STATUS = { PLANNED: 'Draft', IN_PROGRESS: 'Counting', CLOSED: 'Validated', CANCELLED: 'Cancelled' };
const status = (c) => (c.status === 'IN_PROGRESS' && finished().includes(c.id) ? 'ToValidate' : STATUS[c.status] || c.status);
const KIND = { STOCK: 'stock', DISPENSATION: 'dispensation', OPENING: 'opening' };
const KIND_LABEL = { stock: 'Inventaire de stock', dispensation: 'Inventaire de dispensation', opening: 'Inventaire de démarrage' };

function campaignRow(c) {
  const kind = KIND[c.kind] || 'stock';
  const zones = c.zones || [];
  return {
    InvID: alias('INV-' + String(c.id).slice(0, 8).toUpperCase(), c.id), InvUUID: c.id, Title: c.name, Kind: kind, KindLabel: KIND_LABEL[kind], Mode: 'count',
    Scope: zones.length || c.includeNoZone ? 'zones' : 'global', ZonesJSON: JSON.stringify(zones), IncludeNoZone: c.includeNoZone ? 'YES' : 'NO',
    // périmètre « FULL » (anciens inventaires globaux, inventaire de démarrage) : un lot non compté passe à zéro à la validation
    ZeroUncounted: c.scope === 'FULL',
    Location: c.location, Status: status(c), CreatedAt: dt(c.createdAt), CreatedBy: c.createdBy || '', StartedAt: dt(c.startedAt),
    ValidatedAt: dt(c.closedAt), ValidatedBy: c.closedBy || '', Notes: c.notes || '', Counted: Number(c.countLines) || 0,
    PeriodFrom: day(c.periodFrom || c.plannedFor), PeriodTo: day(c.periodTo || c.plannedFor), qrActive: false,
    // péremption proposée aux compteurs quand le lot n'a pas de date connue
    DefaultExpiry: c.defaultExpiry || '',
    // reprise d'un inventaire validé (comptages ajoutés après la validation) ; inventaire repris de l'ancien logiciel
    Resuming: c.status === 'IN_PROGRESS' && !!c.reopenedAt, ReopenedAt: dt(c.reopenedAt), ReopenCount: Number(c.reopenCount) || 0,
    CompletedAt: dt(c.completedAt), CompletedBy: c.completedBy || '', Imported: !!c.imported
  };
}
/** Articles du périmètre (null : tout le catalogue suivi en stock). */
async function scopeOf(id) {
  const r = await java.get('/inventories/' + id + '/scope').catch(() => ({ all: true }));
  return r.all ? null : new Set(r.productIds || []);
}
const threshold = () => Number(settingsCache.get().InventoryAlertThreshold) || 5;
/** Péremption saisie au mois (AAAA-MM : fin du mois) ou au jour (AAAA-MM-JJ) ; vide ou illisible : null. */
export function expiryOf(v) {
  const s = String(v || '').trim();
  const m = s.match(/^(\d{4})-(\d{2})$/);
  if (m) return new Date(Date.UTC(Number(m[1]), Number(m[2]), 0)).toISOString().slice(0, 10);
  return /^\d{4}-\d{2}-\d{2}$/.test(s) ? s : null;
}

route('GET', '/inventories', async () => ({ rows: (await java.all('/inventories', {}, 100, 5)).map(campaignRow), threshold: threshold() }));

route('POST', '/inventories', async ({ body }) => {
  const kind = ['stock', 'dispensation', 'opening'].includes(body.kind) ? body.kind : 'stock';
  const title = String(body.title || '').trim() || KIND_LABEL[kind] + ' du ' + new Date().toLocaleDateString('fr-FR');
  const zoned = body.scope === 'zones' && kind !== 'dispensation';
  if (zoned && !(body.zones || []).length && !body.includeNoZone) throw new Error('Choisissez au moins un rayon (ou « sans rayon »).');
  // seul l'inventaire de démarrage met à zéro ce qui n'est pas compté ; sinon, les lots non comptés restent inchangés
  const c = await java.post('/inventories', {
    name: title.slice(0, 150), location: body.location || 'ALL', scope: kind === 'opening' ? 'FULL' : 'PARTIAL', notes: body.notes || null,
    kind: kind.toUpperCase(), zones: zoned ? body.zones : [], includeNoZone: zoned && !!body.includeNoZone,
    periodFrom: kind === 'dispensation' ? body.periodFrom || null : null, periodTo: kind === 'dispensation' ? body.periodTo || null : null,
    plannedFor: kind === 'dispensation' ? body.periodFrom || null : null, defaultExpiry: expiryOf(body.defaultExpiry)
  });
  const [catalog, scope] = await Promise.all([loadCatalog(), scopeOf(c.id)]);
  const preview = catalog.filter((p) => p.StockTracking === 'YES' && p.Status === 'Active' && (!scope || scope.has(p.ProductID))).length;
  return { invId: alias('INV-' + String(c.id).slice(0, 8).toUpperCase(), c.id), preview };
});

route('POST', '/inventories/:id/start', async ({ params }) => { await java.post('/inventories/' + params.id + '/start', {}); return {}; });
route('POST', '/inventories/:id/cancel', async ({ params }) => { await java.post('/inventories/' + params.id + '/cancel', {}); setFinished(params.id, false); return {}; });
route('POST', '/inventories/:id/finish', async ({ params }) => { setFinished(params.id, true); return {}; });
route('POST', '/inventories/:id/reopen', async ({ params }) => { setFinished(params.id, false); return {}; });
// reprise d'un inventaire validé : il repasse en comptage, seuls les nouveaux comptages seront appliqués
route('POST', '/inventories/:id/resume', async ({ params }) => { await java.post('/inventories/' + params.id + '/reopen', {}); setFinished(params.id, false); return {}; });
route('PUT', '/inventories/:id/default-expiry', async ({ params, body }) => {
  const d = expiryOf(body.defaultExpiry);
  if (!d) throw new Error('Choisissez le mois et l\'année.');
  await java.put('/inventories/' + params.id + '/default-expiry', { defaultExpiry: d });
  return {};
});

/** Détail : un élément par lot (ou par article sans lot), stock attendu, comptages et écart. */
const DECLARED = 'igs-inv-declared-';
const declared = (id) => { try { return JSON.parse(localStorage.getItem(DECLARED + id) || '[]'); } catch (e) { return []; } };
const addDeclared = (id, pid) => { try { const s = new Set(declared(id)); s.add(pid); localStorage.setItem(DECLARED + id, JSON.stringify([...s])); } catch (e) { /* stockage indisponible */ } };

async function detail(id) {
  const [c, counts, catalog, phones, scope, dupGroups] = await Promise.all([
    java.get('/inventories/' + id),
    java.all('/inventories/' + id + '/counts', {}, 500, 40).catch(() => []),
    loadCatalog(),
    java.get('/inventories/' + id + '/phones').catch(() => ({ qrActive: false, counters: [], unknowns: [] })),
    scopeOf(id),
    java.get('/inventories/' + id + '/duplicates').catch(() => [])
  ]);
  const byKey = {};
  counts.forEach((x) => { const k = x.productId + '|' + (x.batchId || ''); (byKey[k] = byKey[k] || []).push(x); });
  // reprise : comptages déjà validés (verrouillés) ; pour un article déjà validé, les boîtes de la reprise s'ajoutent à son stock
  const since = c.status === 'IN_PROGRESS' && c.reopenedAt ? Date.parse(c.reopenedAt) : null;
  const locked = (x) => since !== null && Date.parse(x.countedAt) <= since;
  const validatedProducts = new Set(counts.filter(locked).map((x) => x.productId));
  const items = [];
  const seen = new Set();
  const perBox = (p) => (Number(p.UnitsPerBox) > 1 ? Number(p.UnitsPerBox) : 1);
  const entriesOf = (k, p) => (byKey[k] || []).map((x) => ({
    EntryID: x.id, Qty: Math.round((x.boxes + x.units / perBox(p)) * 10000) / 10000, Zone: p.RackLocation || '', CounterName: x.countedBy || '', CountedAt: dt(x.countedAt), History: '',
    ExpiryDate: x.expiryDate || '', Locked: locked(x) ? 'YES' : 'NO'
  }));
  const r4 = (v) => Math.round(v * 10000) / 10000;
  // écart d'un lot ; reprise d'un article déjà validé : stock du moment + boîtes de la reprise (compté), écart = ces boîtes
  const tally = (p, entries, expected) => {
    if (!entries.length) return { counted: null, gap: null };
    if (validatedProducts.has(p.ProductID || p.productId)) {
      const added = r4(entries.filter((x) => x.Locked !== 'YES').reduce((a, x) => a + x.Qty, 0));
      return { counted: r4(Number(expected) + added), gap: added };
    }
    const counted = r4(entries.reduce((a, x) => a + x.Qty, 0));
    return { counted, gap: r4(counted - expected) };
  };
  // lot déclaré (boîte dont le lot n'est pas dans la liste) : compté sans n° de lot
  const extra = new Set(declared(id));
  catalog.filter((p) => p.StockTracking === 'YES' && (!scope || scope.has(p.ProductID) || byKey[p.ProductID + '|'])).forEach((p) => {
    const lots = p.Lots.length ? p.Lots : [{ LotID: '', LotNo: '', ExpiryDate: '', Qty: p.CurrentStock }];
    if (p.Lots.length && (extra.has(p.ProductID) || byKey[p.ProductID + '|'])) lots.push({ LotID: '', LotNo: '(lot déclaré)', ExpiryDate: '', Qty: 0 });
    lots.forEach((l) => {
      const k = p.ProductID + '|' + (l.LotID || '');
      seen.add(k);
      const entries = entriesOf(k, p);
      if (p.Status !== 'Active' && !entries.length) return;
      const { counted, gap } = tally(p, entries, l.Qty);
      items.push({ ItemID: k, ProductID: p.ProductID, ProductName: p.ProductName, UnitsPerBox: p.UnitsPerBox, UnitName: p.UnitName, LotNo: l.LotNo, ExpiryDate: l.ExpiryDate, Zone: p.RackLocation || '', StartQty: l.Qty,
        Declared: l.LotNo === '(lot déclaré)' ? 'YES' : 'NO', counted, expected: l.Qty, gap, constat: '', pendingSales: [], entries,
        countedBy: [...new Set(entries.map((e) => e.CounterName).filter(Boolean))], before: null, during: null, after: null });
    });
  });
  // comptages sur un lot qui n'apparaît plus (épuisé depuis) : gardés pour ne rien perdre
  Object.keys(byKey).filter((k) => !seen.has(k)).forEach((k) => {
    const x = byKey[k][0];
    const p = catalog.find((q) => q.ProductID === x.productId) || { ProductName: x.productName, UnitsPerBox: 0 };
    const entries = entriesOf(k, p);
    const { counted, gap } = tally({ productId: x.productId }, entries, 0);
    items.push({ ItemID: k, ProductID: x.productId, ProductName: x.productName, UnitsPerBox: p.UnitsPerBox, UnitName: p.UnitName, LotNo: '', ExpiryDate: '', Zone: '', StartQty: 0, Declared: 'YES', counted, expected: 0, gap, constat: '', pendingSales: [], entries,
      countedBy: [...new Set(entries.map((e) => e.CounterName).filter(Boolean))], before: null, during: null, after: null });
  });
  items.sort((a, b) => a.ProductName.localeCompare(b.ProductName, 'fr') || (a.ExpiryDate || '').localeCompare(b.ExpiryDate || ''));
  // inventaire validé : le stock des lots a déjà pris les quantités comptées ; seuls les lots comptés restent à voir
  if (c.status === 'CLOSED') {
    const keep = items.filter((x) => x.counted !== null);
    items.length = 0;
    items.push(...keep);
  }
  const done = items.filter((x) => x.counted !== null);
  const th = threshold();
  const price = Object.fromEntries(catalog.map((p) => [p.ProductID, p.PurchasePrice]));
  let results = null;
  if (c.status === 'CLOSED') results = await java.get('/inventories/' + id + '/results').catch(() => null);
  // compteurs : part (rayons, lettres) et avancement de chacun
  const inPart = (ctr, it) => {
    const z = ctr.zones || [];
    if (z.length && !z.includes(it.Zone)) return false;
    const first = (it.ProductName || '').charAt(0).toUpperCase();
    if (ctr.RangeFrom && first < ctr.RangeFrom.charAt(0)) return false;
    if (ctr.RangeTo && first > ctr.RangeTo.charAt(0)) return false;
    return true;
  };
  // articles comptés sur une partie de leurs lots : leurs autres lots en stock n'ont pas de comptage (un comptage
  // sans lot, « lot déclaré », couvre déjà les autres lots et n'est pas concerné) ; sans objet en inventaire de démarrage
  const partlyCounted = [];
  if (c.scope !== 'FULL') {
    const byProduct = {};
    items.forEach((x) => { (byProduct[x.ProductID] = byProduct[x.ProductID] || []).push(x); });
    Object.values(byProduct).forEach((its) => {
      const counted = its.filter((x) => x.counted !== null);
      if (!counted.length || counted.some((x) => x.ItemID.endsWith('|'))) return;
      const rest = its.filter((x) => x.counted === null && Number(x.expected) > 0);
      if (!rest.length) return;
      const lot = (x) => (x.LotNo || 'sans n°') + (x.ExpiryDate ? ' · ' + String(x.ExpiryDate).slice(0, 7) : ' · sans date');
      const q = (v) => stockLabel(its[0], v);
      partlyCounted.push({
        productId: its[0].ProductID, name: its[0].ProductName,
        counted: counted.map((x) => lot(x) + ' : ' + q(x.counted)).join(' ; '),
        rest: rest.map((x) => lot(x) + ' : ' + q(x.expected)).join(' ; '),
        restLots: rest.length
      });
    });
  }
  // garde-fou : articles comptés plusieurs fois (même lot, même date, même quantité ; ou même compteur au même rayon)
  const byPid = Object.fromEntries(catalog.map((p) => [p.ProductID, p]));
  // résultat de la validation, en boîtes : attendu (stock au moment de la validation), compté, écart et valeur
  const resultRows = ((results && results.results) || []).map((l, i) => {
    const p = byPid[l.productId] || {};
    const u = perBox(p);
    return { key: i, ProductID: l.productId, ProductName: l.productName || p.ProductName || '', UnitsPerBox: p.UnitsPerBox, UnitName: p.UnitName,
      LotNo: l.lotNumber || '', ExpiryDate: l.expiryDate || '', expected: Number(l.expectedUnits) / u, counted: Number(l.countedUnits) / u,
      gap: Number(l.diffUnits) / u, value: Number(l.valueDiff) || 0 };
  });
  const duplicates = (dupGroups || []).map((g) => {
    const p = byPid[g.productId] || {};
    return {
      kind: g.kind, productId: g.productId, name: g.productName, UnitsPerBox: p.UnitsPerBox, UnitName: p.UnitName, lotNo: g.lotNumber || '', expiryDate: g.expiryDate || '',
      itemId: g.productId + '|' + (g.batchId || ''),
      counts: g.counts.map((x) => ({ id: x.id, qty: Math.round((x.boxes + x.units / perBox(p)) * 10000) / 10000, by: x.countedBy || '', at: dt(x.countedAt), zone: x.shelf || '' }))
    };
  });
  const counters = (phones.counters || []).map((ctr) => {
    const scoped = (ctr.zones || []).length || ctr.RangeFrom || ctr.RangeTo;
    const part = scoped ? items.filter((it) => inPart(ctr, it)) : [];
    return { ...ctr, partTotal: part.length, partCounted: part.filter((it) => it.counted !== null).length };
  });
  return {
    inventory: { ...campaignRow(c), qrActive: !!phones.qrActive, qrExpiresAt: phones.qrExpiresAt || null },
    items,
    counters,
    unknowns: phones.unknowns || [],
    duplicates,
    owner: true,
    results,
    resultRows,
    summary: {
      lots: items.length, counted: done.length, toCount: items.length - done.length, threshold: th, zeroUncounted: c.scope === 'FULL',
      overThreshold: done.filter((x) => Math.abs(x.gap) > th).length, pendingDecisions: 0,
      gapValue: results ? results.totalValueDiff : Math.round(done.reduce((a, x) => a + x.gap * (price[x.ProductID] || 0), 0)),
      rackChanges: [],
      partlyCounted
    }
  };
}
route('GET', '/inventories/:id', async ({ params }) => detail(params.id));

route('POST', '/inventories/:id/entries', async ({ params, body }) => {
  const [productId, batchId] = String(body.itemId).split('|');
  const catalog = await loadCatalog();
  const p = catalog.find((x) => x.ProductID === productId) || {};
  const upb = Number(p.UnitsPerBox) > 1 ? Number(p.UnitsPerBox) : 1;
  const total = Math.round(Number(body.qty) * upb);
  if (!(total >= 0)) throw new Error('Quantité invalide.');
  await java.post('/inventories/' + params.id + '/counts', { counts: [{ clientUuid: uuid(), productId, batchId: batchId || null, shelfId: p.ShelfID || null, boxes: Math.floor(total / upb), units: total % upb, expiryDate: expiryOf(body.expiryDate) }] });
  return {};
});

// saisie en double retirée (garde-fou avant la validation)
route('DELETE', '/inventories/:id/entries/:entryId', async ({ params }) => {
  await java.del('/inventories/' + params.id + '/counts/' + params.entryId);
  return {};
});

// correction (erreur de saisie, heure gardée) ou recomptage (remplace, heure du nouveau comptage)
route('PUT', '/inventories/:id/entries/:entryId', async ({ params, body }) => {
  await java.put('/inventories/' + params.id + '/counts/' + params.entryId, { qty: Number(body.qty), mode: body.mode === 'recount' ? 'recount' : 'correct',
    // péremption : absente = inchangée, vide = retirée
    expiryDate: body.expiryDate === undefined ? null : expiryOf(body.expiryDate) || '' });
  return {};
});

route('POST', '/inventories/:id/validate', async ({ params, body }) => {
  const d = await detail(params.id);
  if (d.summary.overThreshold && !body.confirmGaps) throw new Error(d.summary.overThreshold + ' écart(s) au-delà du seuil : confirmez-les avant la validation.');
  // un article compté prend la quantité comptée (ses lots non comptés passent à zéro) ; les doublons restants doivent être confirmés ;
  // premier inventaire global : chiffres de l'ancien logiciel pour le rapport (facultatifs)
  await java.post('/inventories/' + params.id + '/close', { confirmDuplicates: !!body.confirmDuplicates, legacy: legacyOf(body.legacy) });
  setFinished(params.id, false);
  const r = await java.get('/inventories/' + params.id + '/results').catch(() => null);
  return { corrected: r ? r.linesWithGap : 0 };
});

// ---------------------------------------------------------------- rapport d'inventaire (PDF pour le comptable)
/** Chiffres de l'ancien logiciel saisis (« 1 250 000 », « 12,5 ») ; rien de saisi : null. */
function legacyOf(b) {
  if (!b) return null;
  const n = (v) => { const s = String(v ?? '').replace(/[\s\u00a0\u202f]/g, '').replace(',', '.'); return s === '' || Number.isNaN(Number(s)) ? null : Number(s); };
  const round = (v) => (v === null ? null : Math.round(v));
  const out = { software: String(b.software || '').trim() || null, varieties: round(n(b.varieties)), quantity: n(b.quantity),
    publicValue: round(n(b.publicValue)), costValue: round(n(b.costValue)), note: String(b.note || '').trim() || null };
  return Object.values(out).some((v) => v !== null) ? out : null;
}
// avant la validation : inventaire global ou partiel, inventaire de comparaison, chiffres de l'ancien logiciel à noter
route('GET', '/inventories/:id/report-base', async ({ params }) => java.get('/inventories/' + params.id + '/report/base'));
// inventaire validé : chiffres (figés à la validation), comparaison ; le PDF est lu directement (/inventories/{id}/report/pdf)
route('GET', '/inventories/:id/report', async ({ params }) => java.get('/inventories/' + params.id + '/report'));
route('PUT', '/inventories/:id/legacy-figures', async ({ params, body }) => java.put('/inventories/' + params.id + '/legacy-figures', legacyOf(body)));
route('POST', '/inventories/:id/report-email', async ({ params, body }) => java.post('/inventories/' + params.id + '/report/email',
  { to: String(body.to || '').trim(), message: String(body.message || '').trim() || null }));

// ---------------------------------------------------------------- téléphones compteurs (QR commun de l'équipe)
route('POST', '/inventories/:id/qr', async ({ params }) => {
  const r = await java.post('/inventories/' + params.id + '/phone-session', {});
  return { token: r.token, expiresAt: r.expiresAt, lanUrls: r.lanUrls || [] };
});
route('DELETE', '/inventories/:id/qr', async ({ params }) => { await java.del('/inventories/' + params.id + '/phone-session'); return {}; });
route('GET', '/inventories/:id/phones', async ({ params }) => {
  const r = await java.get('/inventories/' + params.id + '/phones');
  return { rows: (r.counters || []).filter((c) => c.Via === 'phone' && c.Disconnected !== 'YES'), qrActive: !!r.qrActive };
});
route('POST', '/inventories/:id/phones/disconnect', async ({ params }) => { await java.post('/inventories/' + params.id + '/phones/disconnect', {}); return {}; });
route('POST', '/inventories/:id/join-self', async ({ params, body }) => java.post('/inventories/' + params.id + '/counters/self', { previousToken: (body && body.previousToken) || null }));
route('POST', '/inventories/:id/counters/:cid/part', async ({ params, body }) => {
  await java.post('/inventories/' + params.id + '/counters/' + params.cid + '/part', { zones: body.zones || [], rangeFrom: body.rangeFrom || null, rangeTo: body.rangeTo || null });
  return {};
});
route('DELETE', '/inventories/:id/counters/:cid', async ({ params }) => { await java.del('/inventories/' + params.id + '/counters/' + params.cid); return {}; });
route('POST', '/inventories/:id/unknowns', async ({ params, body }) => {
  await java.post('/inventories/' + params.id + '/unknowns', { name: body.name || null, barcode: body.barcode || null, lotNo: body.lotNo || null, expiryDate: body.expiryDate || null, qty: Number(body.qty) || 0, zone: body.zone || null });
  return {};
});
route('POST', '/inventories/:id/unknowns/:uid', async ({ params, body }) => {
  await java.post('/inventories/' + params.id + '/unknowns/' + params.uid, { action: body.action, productId: body.productId || null, price: body.price == null ? null : Number(body.price) });
  return {};
});
// lot trouvé absent de la liste (depuis l'ordinateur) : il est compté sans n° de lot, l'écart se répartit à la validation
route('POST', '/inventories/:id/lots', async ({ params, body }) => {
  if (!body.productId) throw new Error('Choisissez le médicament.');
  addDeclared(params.id, body.productId);
  return { itemId: body.productId + '|' };
});
// ventes pendant le comptage : non suivies en v2 (le stock attendu est lu à la validation)
route('POST', '/inventories/:id/decision', async () => ({}));
