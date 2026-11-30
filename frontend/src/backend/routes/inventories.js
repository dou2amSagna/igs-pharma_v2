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
async function detail(id) {
  const [c, counts, catalog] = await Promise.all([
    java.get('/inventories/' + id),
    java.all('/inventories/' + id + '/counts', {}, 500, 40).catch(() => []),
    loadCatalog()
  ]);
  const byKey = {};
  counts.forEach((x) => { const k = x.productId + '|' + (x.batchId || ''); (byKey[k] = byKey[k] || []).push(x); });
  const items = [];
  const seen = new Set();
  const perBox = (p) => (Number(p.UnitsPerBox) > 1 ? Number(p.UnitsPerBox) : 1);
  const entriesOf = (k, p) => (byKey[k] || []).map((x) => ({
    EntryID: x.id, Qty: Math.round((x.boxes + x.units / perBox(p)) * 10000) / 10000, Zone: p.RackLocation || '', CounterName: x.countedBy || '', CountedAt: dt(x.countedAt), History: ''
  }));
  catalog.filter((p) => p.StockTracking === 'YES').forEach((p) => {
    const lots = p.Lots.length ? p.Lots : [{ LotID: '', LotNo: '', ExpiryDate: '', Qty: p.CurrentStock }];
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
  return {
    inventory: { ...campaignRow(c), KindLabel: 'Inventaire du stock', qrActive: false },
    items,
    counters: [],
    unknowns: [],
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

route('PUT', '/inventories/:id/entries/:entryId', async () => {
  throw new Error('Un comptage enregistré ne se modifie pas sur IGS Pharma v2 : ajoutez un comptage complémentaire pour le lot.');
});

route('POST', '/inventories/:id/validate', async ({ params, body }) => {
  const d = await detail(params.id);
  if (d.summary.overThreshold && !body.confirmGaps) throw new Error(d.summary.overThreshold + ' écart(s) au-delà du seuil : confirmez-les avant la validation.');
  await java.post('/inventories/' + params.id + '/close', {});
  setFinished(params.id, false);
  const r = await java.get('/inventories/' + params.id + '/results').catch(() => null);
  return { corrected: r ? r.linesWithGap : 0 };
});

// téléphones des compteurs (QR commun de l'équipe) : non porté en v2, le comptage se fait depuis les postes connectés
route('GET', '/inventories/:id/phones', async () => ({ rows: [] }));
