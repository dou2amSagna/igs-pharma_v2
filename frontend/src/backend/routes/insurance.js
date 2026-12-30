// Tiers payant (IPM, assurances, mutuelles) : créances par facture, bordereaux (factures tiers payant), règlements.
import { route } from '../registry.js';
import { java } from '../http.js';
import { saleFromJava, dt, day, alias } from '../mappers.js';
import { knownProducts, payersAndMembers } from './pos.js';

const CLAIM_FR = { DRAFT: 'Brouillon', SENT: 'Envoyé', PARTIAL: 'Payé en partie', PAID: 'Payé', CANCELLED: 'Annulé' };
const today = () => new Date().toISOString().slice(0, 10);

async function claimsByLine() {
  const invs = await java.all('/finance/payer-invoices', {}, 100, 10).catch(() => []);
  const bySale = {};
  invs.filter((i) => i.status !== 'CANCELLED').forEach((i) => (i.lines || []).forEach((l) => { bySale[l.saleId] = { inv: i, line: l }; }));
  return { invs, bySale };
}

route('GET', '/insurance/receivables', async ({ query }) => {
  const [sales, { bySale }, pm] = await Promise.all([java.all('/sales', { status: 'COMPLETED', thirdParty: true }, 100, 100), claimsByLine(), payersAndMembers()]);
  const names = Object.fromEntries(pm.payers.map((p) => [p.id, p.name]));
  const members = Object.fromEntries(pm.members.map((m) => [m.id, m]));
  // ventes à la charge d'un tiers payant, toutes périodes (et non plus les 2 000 dernières ventes de la pharmacie)
  let rows = sales.filter((s) => s.payerId && s.payerAmount > 0).map((s) => {
    const b = saleFromJava(s, knownProducts()).bill;
    const c = bySale[s.id];
    const paidShare = c && c.inv.total > 0 ? Math.round(c.line.amount * c.inv.paidAmount / c.inv.total) : 0;
    const status = !c ? 'Pending' : c.inv.status === 'PAID' ? 'Paid' : c.inv.status === 'PARTIAL' ? 'Partial' : 'Billed';
    return { ...b, InsurerName: names[s.payerId] || '', MemberNo: (members[s.memberId] || {}).memberNumber || '', CoverageRef: s.prescriptionNumber || '', InsurerShare: s.payerAmount, InsurerPaid: paidShare, InsurerStatus: status, ClaimID: c ? alias(c.inv.number, c.inv.id) : '' };
  });
  if (query.status === 'open') rows = rows.filter((r) => r.InsurerStatus !== 'Paid');
  else if (query.status) rows = rows.filter((r) => r.InsurerStatus === query.status);
  if (query.insurerId) rows = rows.filter((r) => r.InsurerID === query.insurerId);
  if (query.fromDate) rows = rows.filter((r) => r.DateTime.slice(0, 10) >= query.fromDate);
  if (query.toDate) rows = rows.filter((r) => r.DateTime.slice(0, 10) <= query.toDate);
  const sum = {};
  rows.forEach((r) => {
    const x = sum[r.InsurerID] = sum[r.InsurerID] || { InsurerID: r.InsurerID, InsurerName: r.InsurerName, OpenBills: 0, Pending: 0, Billed: 0, Paid: 0, Balance: 0 };
    if (r.InsurerStatus !== 'Paid') x.OpenBills++;
    if (r.InsurerStatus === 'Pending') x.Pending += r.InsurerShare; else x.Billed += r.InsurerShare;
    x.Paid += r.InsurerPaid;
    x.Balance += r.InsurerShare - r.InsurerPaid;
  });
  return { rows, summary: Object.values(sum) };
});

function claimRow(i) {
  return {
    ClaimID: alias(i.number, i.id), ClaimUUID: i.id, InsurerID: i.payerId, InsurerName: i.payerName, FromDate: day(i.periodFrom), ToDate: day(i.periodTo),
    BillCount: (i.lines || []).length, Amount: i.total - i.rejectedAmount, Rejected: i.rejectedAmount, PaidAmount: i.paidAmount, Balance: i.remaining,
    Status: CLAIM_FR[i.status] || i.status, CreatedAt: dt(i.createdAt), SentAt: dt(i.sentAt), Notes: i.notes || '', PaymentRefs: ''
  };
}
function claimDetail(i) {
  return {
    claim: claimRow(i),
    bills: (i.lines || []).map((l) => ({ BillID: l.saleId, LineID: l.id, BillNo: l.saleNumber, DateTime: dt(l.saleDate), CustomerName: l.memberName, MemberNo: l.memberNumber, GrandTotal: l.saleTotal, InsurerShare: l.amount, Rejected: l.rejectedAmount, RejectReason: l.rejectReason || '', InsurerPaid: 0, CoverageRef: '' }))
  };
}

route('GET', '/insurance/claims', async () => ({ rows: (await java.all('/finance/payer-invoices', {}, 100, 10)).map(claimRow) }));
route('GET', '/insurance/claims/:id', async ({ params }) => claimDetail(await java.get('/finance/payer-invoices/' + params.id)));

route('POST', '/insurance/claims', async ({ body }) => {
  const i = await java.post('/finance/payer-invoices', { payerId: body.insurerId, periodFrom: body.fromDate || '2000-01-01', periodTo: body.toDate || today(), notes: body.notes || null });
  return { claimId: alias(i.number, i.id), count: (i.lines || []).length, amount: i.total };
});

route('POST', '/insurance/claims/:id/payment', async ({ params, body }) => {
  let i = await java.get('/finance/payer-invoices/' + params.id);
  const writeOff = Math.round(Number(body.writeOff) || 0);
  if (writeOff > 0) {
    // rejet de l'assureur : réparti sur les lignes, des plus récentes aux plus anciennes
    let rest = writeOff;
    for (const l of (i.lines || []).slice().reverse()) {
      if (rest <= 0) break;
      const x = Math.min(rest, l.amount - l.rejectedAmount);
      if (x > 0) { await java.post('/finance/payer-invoices/' + i.id + '/lines/' + l.id + '/reject', { amount: x, reason: 'Rejet de l\'assureur', chargeCustomer: false }); rest -= x; }
    }
  }
  const amount = Math.round(Number(body.amount) || 0);
  if (amount > 0) await java.post('/finance/payer-invoices/' + i.id + '/payments', { amount, method: 'TRANSFER', reference: body.reference || null, paymentDate: today() });
  i = await java.get('/finance/payer-invoices/' + i.id);
  return claimDetail(i);
});

route('POST', '/insurance/claims/:id/send', async ({ params }) => { await java.post('/finance/payer-invoices/' + params.id + '/send', {}); return {}; });
/** Documents transmis par e-mail à l'organisme (PDF joints) : bordereau, récapitulatif mensuel ou annuel, factures des patients. */
route('POST', '/insurance/payers/:id/email', async ({ params, body }) => java.post('/third-party-payers/' + params.id + '/email', {
  to: String(body.to || '').trim(), kind: body.kind, claimId: body.claimId || null, period: body.period || null,
  includeBills: !!body.includeBills, message: body.message || null
}));
route('GET', '/insurance/mail-history', async ({ query }) => ({ rows: await java.get('/documents/email-history', { refType: query.refType, refId: query.refId }) }));
route('POST', '/insurance/claims/:id/cancel', async ({ params }) => { await java.post('/finance/payer-invoices/' + params.id + '/cancel', {}); return {}; });
