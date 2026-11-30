// Comptabilité (SYSCOHADA) : plan, journal, grand livre, balance, états, écritures diverses, verrouillage, documents
// officiels ; export des écritures, plan des comptes automatiques et déclaration de TVA (écran Finances).
import { route } from '../registry.js';
import { java } from '../http.js';
import { day } from '../mappers.js';

const row = (r) => ({ Date: day(r.date), Journal: r.journal, Piece: r.piece, Compte: r.account, CompteLibelle: r.accountLabel || '', Tiers: r.tiers || '',
  Libelle: r.label, Debit: r.debit, Credit: r.credit, Source: r.source, EntryID: r.entryId || '', ...(r.balance !== null && r.balance !== undefined ? { Solde: r.balance } : {}) });
const period = (q) => ({ from: q.from || undefined, to: q.to || undefined });

route('GET', '/accounting/chart', async () => {
  const c = await java.get('/accounting/chart');
  return { rows: c.rows.map((a) => ({ Code: a.code, Label: a.label, Class: a.accountClass, Status: a.active ? 'Active' : 'Inactive', UsedByAuto: a.usedByAuto })), plan: c.plan };
});
route('POST', '/accounting/chart', async ({ body }) => { await java.post('/accounting/chart', { code: body.code, label: body.label, active: body.status !== 'Inactive' }); return { ok: true }; });

route('GET', '/accounting/journal', async ({ query }) => {
  const j = await java.get('/accounting/journal', { ...period(query), journal: query.journal || undefined, account: query.account || undefined, q: query.q || undefined });
  return { from: day(j.from), to: day(j.to), rows: j.rows.map(row), totals: j.totals, journals: j.journals, lockDate: day(j.lockDate) };
});
route('GET', '/accounting/ledger', async ({ query }) => {
  const g = await java.get('/accounting/ledger', { ...period(query), account: query.account });
  return { from: day(g.from), to: day(g.to), account: g.account, label: g.label, opening: g.opening, closing: g.closing, rows: g.rows.map(row) };
});
route('GET', '/accounting/balance', async ({ query }) => {
  const b = await java.get('/accounting/balance', period(query));
  return { from: day(b.from), to: day(b.to),
    rows: b.rows.map((r) => ({ Compte: r.account, Classe: r.accountClass, Libelle: r.label, SoldeOuvertureDebit: r.openingDebit, SoldeOuvertureCredit: r.openingCredit,
      MouvementDebit: r.movementDebit, MouvementCredit: r.movementCredit, SoldeDebit: r.closingDebit, SoldeCredit: r.closingCredit })),
    totals: { MouvementDebit: b.totals.movementDebit, MouvementCredit: b.totals.movementCredit, SoldeDebit: b.totals.closingDebit, SoldeCredit: b.totals.closingCredit } };
});
route('GET', '/accounting/statements', async ({ query }) => {
  const s = await java.get('/accounting/statements', period(query));
  const amt = (x) => ({ Compte: x.account, Libelle: x.label, Montant: x.amount });
  const post = (x) => ({ Poste: x.label, Montant: x.amount });
  return { from: day(s.from), to: day(s.to),
    income: { charges: s.charges.map(amt), produits: s.produits.map(amt), totalCharges: s.totalCharges, totalProduits: s.totalProduits, result: s.result },
    balanceSheet: { actif: s.actif.map(post), passif: s.passif.map(post), totalActif: s.totalActif, totalPassif: s.totalPassif, balanced: s.balanced } };
});
route('POST', '/accounting/entries', async ({ body }) => ({ id: (await java.post('/accounting/entries', {
  date: body.date, journal: body.journal, piece: body.piece || null,
  lines: (body.lines || []).map((l) => ({ account: String(l.account || '').trim(), label: l.label || '', debit: Math.round(Number(l.debit) || 0), credit: Math.round(Number(l.credit) || 0) }))
})).id }));
route('POST', '/accounting/entries/:id/cancel', async ({ params, body }) => { await java.post('/accounting/entries/' + params.id + '/cancel', { reason: (body && body.reason) || null }); return { ok: true }; });
route('POST', '/accounting/lock', async ({ body }) => { const r = await java.put('/accounting/lock', { date: body.date || null }); return { lockDate: day(r.lockDate) }; });
route('PUT', '/accounting/plan', async ({ body }) => ({ plan: await java.put('/accounting/plan', body) }));

/* documents officiels */
route('GET', '/accounting/docs', async () => ({ rows: (await java.get('/accounting/documents')).map((d) => ({ DocID: d.id, Name: d.name, Kind: d.kind || '',
  ValidUntil: day(d.validUntil), State: d.state, FileURL: d.fileUrl || '', Notes: d.notes || '' })) }));
route('POST', '/accounting/docs', async ({ body }) => ({ id: (await java.post('/accounting/documents', { id: body.DocID || null, name: body.Name, kind: body.Kind || null,
  validUntil: body.ValidUntil || null, fileUrl: body.FileURL || null, notes: body.Notes || null })).id }));
route('DELETE', '/accounting/docs/:id', async ({ params }) => { await java.del('/accounting/documents/' + params.id); return { ok: true }; });

/* écran Finances : export des écritures, plan des comptes automatiques, déclaration de TVA */
route('GET', '/finance/accounting', async ({ query }) => {
  const j = await java.get('/accounting/journal', { ...period(query), perSale: query.detail === 'sale' });
  return { from: day(j.from), to: day(j.to), detail: query.detail === 'sale' ? 'sale' : 'day', rows: j.rows.map(row), totals: j.totals, byJournal: j.byJournal, plan: j.plan,
    pendingGaps: { count: 0, amount: 0, rows: [] } };
});
route('GET', '/finance/vat-declaration', async ({ query }) => java.get('/accounting/vat-declaration', {
  month: query.month || undefined, previousCredit: query.previousCredit === '' || query.previousCredit === undefined || query.previousCredit === null ? undefined : Math.round(Number(query.previousCredit) || 0)
}));
