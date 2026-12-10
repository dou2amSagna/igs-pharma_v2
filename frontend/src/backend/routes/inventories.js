// Inventaires : campagne (créée -> comptage -> comptée -> validée), comptages par lot, écarts, validation.
// Cycle Java : PLANNED -> IN_PROGRESS -> CLOSED (ou CANCELLED). L'étape « comptée » (fin du comptage avant
// validation) n'existe pas côté serveur : elle est gardée sur le poste.
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, day, alias } from '../mappers.js';
import { loadCatalog } from './catalog.js';
import { settingsCache } from '../settings.js';

const uuid = () => (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random().toString(16).slice(2));
const FINISHED = 'igs-inv-finished';
const finished = () => { try { return JSON.parse(localStorage.getItem(FINISHED) || '[]'); } catch (e) { return []; } };
const setFinished = (id, on) => { try { const s = new Set(finished()); if (on) s.add(id); else s.delete(id); localStorage.setItem(FINISHED, JSON.stringify([...s])); } catch (e) { /* stockage indisponible */ } };

const STATUS = { PLANNED: 'Created', IN_PROGRESS: 'Counting', CLOSED: 'Validated', CANCELLED: 'Cancelled' };
const status = (c) => (c.status === 'IN_PROGRESS' && finished().includes(c.id) ? 'Counted' : STATUS[c.status] || c.status);
const SCOPE = { FULL: 'global', PARTIAL: 'zones' };

function campaignRow(c) {
  return {
    InvID: alias('INV-' + String(c.id).slice(0, 8).toUpperCase(), c.id), InvUUID: c.id, Title: c.name, Kind: 'stock', KindLabel: 'Inventaire du stock', Mode: 'count', Scope: SCOPE[c.scope] || 'global',
    Location: c.location, Status: status(c), CreatedAt: dt(c.createdAt), CreatedBy: c.createdBy || '', StartedAt: dt(c.startedAt),
    ValidatedAt: dt(c.closedAt), ValidatedBy: c.closedBy || '', Notes: c.notes || '', Items: 0, Counted: Number(c.countLines) || 0,
    Counters: 0, ZonesJSON: '[]', PeriodFrom: day(c.plannedFor), PeriodTo: day(c.plannedFor), qrActive: false
  };
}
const threshold = () => Number(settingsCache.get().InventoryAlertThreshold) || 5;

route('GET', '/inventories', async () => ({ rows: (await java.all('/inventories', {}, 100, 5)).map(campaignRow), threshold: threshold() }));

route('POST', '/inventories', async ({ body }) => {
  const title = String(body.title || '').trim() || 'Inventaire du ' + new Date().toLocaleDateString('fr-FR');
  const location = body.location || 'ALL';
  const c = await java.post('/inventories', { name: title.slice(0, 150), location, scope: body.scope === 'global' ? 'FULL' : 'PARTIAL', plannedFor: body.periodFrom || null, notes: body.notes || null });
  const catalog = await loadCatalog();
  const preview = catalog.filter((p) => p.StockTracking === 'YES' && p.Status === 'Active' && (body.scope === 'global' || !body.zones || !body.zones.length || body.zones.includes(p.RackLocation) || (body.includeNoZone && !p.RackLocation))).length;
  return { invId: alias('INV-' + String(c.id).slice(0, 8).toUpperCase(), c.id), preview };
});

route('POST', '/inventories/:id/start', async ({ params }) => { await java.post('/inventories/' + params.id + '/start', {}); return {}; });
route('POST', '/inventories/:id/cancel', async ({ params }) => { await java.post('/inventories/' + params.id + '/cancel', {}); setFinished(params.id, false); return {}; });
route('POST', '/inventories/:id/finish', async ({ params }) => { setFinished(params.id, true); return {}; });
route('POST', '/inventories/:id/reopen', async ({ params }) => { setFinished(params.id, false); return {}; });

/** Détail : un élément par lot (ou par article sans lot), stock attendu, comptages et écart. */
const DECLARED = 'igs-inv-declared-';
const declared = (id) => { try { return JSON.parse(localStorage.getItem(DECLARED + id) || '[]'); } catch (e) { return []; } };
const addDeclared = (id, pid) => { try { const s = new Set(declared(id)); s.add(pid); localStorage.setItem(DECLARED + id, JSON.stringify([...s])); } catch (e) { /* stockage indisponible */ } };

async function detail(id) {
  const [c, counts, catalog, phones] = await Promise.all([
    java.get('/inventories/' + id),
    java.all('/inventories/' + id + '/counts', {}, 500, 40).catch(() => []),
    loadCatalog(),
    java.get('/inventories/' + id + '/phones').catch(() => ({ qrActive: false, counters: [], unknowns: [] }))
  ]);
  const byKey = {};
  counts.forEach((x) => { const k = x.productId + '|' + (x.batchId || ''); (byKey[k] = byKey[k] || []).push(x); });
  const items = [];
  const seen = new Set();
  const perBox = (p) => (Number(p.UnitsPerBox) > 1 ? Number(p.UnitsPerBox) : 1);
  const entriesOf = (k, p) => (byKey[k] || []).map((x) => ({
    EntryID: x.id, Qty: Math.round((x.boxes + x.units / perBox(p)) * 10000) / 10000, Zone: p.RackLocation || '', CounterName: x.countedBy || '', CountedAt: dt(x.countedAt), History: ''
  }));
  // lot déclaré (boîte dont le lot n'est pas dans la liste) : compté sans n° de lot
  const extra = new Set(declared(id));
  catalog.filter((p) => p.StockTracking === 'YES').forEach((p) => {
    const lots = p.Lots.length ? p.Lots : [{ LotID: '', LotNo: '', ExpiryDate: '', Qty: p.CurrentStock }];
    if (p.Lots.length && (extra.has(p.ProductID) || byKey[p.ProductID + '|'])) lots.push({ LotID: '', LotNo: '(lot déclaré)', ExpiryDate: '', Qty: 0 });
    lots.forEach((l) => {
      const k = p.ProductID + '|' + (l.LotID || '');
      seen.add(k);
      const entries = entriesOf(k, p);
      if (p.Status !== 'Active' && !entries.length) return;
      const counted = entries.length ? Math.round(entries.reduce((a, e) => a + e.Qty, 0) * 10000) / 10000 : null;
      items.push({ ItemID: k, ProductID: p.ProductID, ProductName: p.ProductName, LotNo: l.LotNo, ExpiryDate: l.ExpiryDate, Zone: p.RackLocation || '', StartQty: l.Qty,
        Declared: 'YES', counted, expected: l.Qty, gap: counted === null ? null : Math.round((counted - l.Qty) * 10000) / 10000, constat: '', pendingSales: [], entries });
    });
  });
  // comptages sur un lot qui n'apparaît plus (épuisé depuis) : gardés pour ne rien perdre
  Object.keys(byKey).filter((k) => !seen.has(k)).forEach((k) => {
    const x = byKey[k][0];
    const p = catalog.find((q) => q.ProductID === x.productId) || { ProductName: x.productName, UnitsPerBox: 0 };
    const entries = entriesOf(k, p);
    const counted = entries.reduce((a, e) => a + e.Qty, 0);
    items.push({ ItemID: k, ProductID: x.productId, ProductName: x.productName, LotNo: '', ExpiryDate: '', Zone: '', StartQty: 0, Declared: 'YES', counted, expected: 0, gap: counted, constat: '', pendingSales: [], entries });
  });
  items.sort((a, b) => a.ProductName.localeCompare(b.ProductName, 'fr') || (a.ExpiryDate || '').localeCompare(b.ExpiryDate || ''));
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
  const counters = (phones.counters || []).map((ctr) => {
    const scoped = (ctr.zones || []).length || ctr.RangeFrom || ctr.RangeTo;
    const part = scoped ? items.filter((it) => inPart(ctr, it)) : [];
    return { ...ctr, partTotal: part.length, partCounted: part.filter((it) => it.counted !== null).length };
  });
  return {
    inventory: { ...campaignRow(c), KindLabel: 'Inventaire du stock', qrActive: !!phones.qrActive },
    items,
    counters,
    unknowns: phones.unknowns || [],
    owner: true,
    results,
    summary: {
      lots: items.length, counted: done.length, toCount: items.length - done.length, threshold: th,
      overThreshold: done.filter((x) => Math.abs(x.gap) > th).length, pendingDecisions: 0,
      gapValue: results ? results.totalValueDiff : Math.round(done.reduce((a, x) => a + x.gap * (price[x.ProductID] || 0), 0)),
      rackChanges: []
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
  await java.post('/inventories/' + params.id + '/counts', { counts: [{ clientUuid: uuid(), productId, batchId: batchId || null, shelfId: p.ShelfID || null, boxes: Math.floor(total / upb), units: total % upb }] });
  return {};
});

// correction (erreur de saisie, heure gardée) ou recomptage (remplace, heure du nouveau comptage)
route('PUT', '/inventories/:id/entries/:entryId', async ({ params, body }) => {
  await java.put('/inventories/' + params.id + '/counts/' + params.entryId, { qty: Number(body.qty), mode: body.mode === 'recount' ? 'recount' : 'correct' });
  return {};
});

route('POST', '/inventories/:id/validate', async ({ params, body }) => {
  const d = await detail(params.id);
  if (d.summary.overThreshold && !body.confirmGaps) throw new Error(d.summary.overThreshold + ' écart(s) au-delà du seuil : confirmez-les avant la validation.');
  await java.post('/inventories/' + params.id + '/close', {});
  setFinished(params.id, false);
  const r = await java.get('/inventories/' + params.id + '/results').catch(() => null);
  return { corrected: r ? r.linesWithGap : 0 };
});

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
route('POST', '/inventories/:id/join-self', async ({ params }) => java.post('/inventories/' + params.id + '/counters/self', {}));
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
