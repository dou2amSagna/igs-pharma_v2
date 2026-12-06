// Ordonnancier (registre des médicaments sur liste), prescripteurs et gardes de la pharmacie.
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt, day } from '../mappers.js';

/* ------------------------------------------------------------------ ordonnancier */
const LIST_FR = { A: 'I', C: 'II', B: 'Stupéfiant' };
const LIST_BACK = { I: 'A', II: 'C', 'Stupéfiant': 'B' };

route('GET', '/rx-register', async ({ query }) => {
  const rows = await java.all('/rx-register', { from: query.from || undefined, to: query.to || undefined, q: query.q || undefined, schedule: LIST_BACK[query.list] }, 500, 20);
  return {
    rows: rows.map((e) => ({
      EntryID: e.id, RegisterNo: e.registerNumber, DateTime: dt(e.dispensedAt), BillID: e.saleId, BillNo: e.saleNumber,
      PatientName: e.patientName, PatientAddress: e.patientAddress || '', PrescriberID: e.prescriberId || '', PrescriberName: e.prescriberName || '',
      Specialty: e.prescriberSpecialty || '', RxDate: day(e.rxDate), RxRef: e.rxReference || '', ProductID: e.productId,
      ProductName: e.productName + (e.mode === 'UNIT' ? ' (détail)' : ''), Qty: e.quantity, DrugList: LIST_FR[e.drugSchedule] || e.drugSchedule,
      LotNo: e.lotNumbers || '', DispensedBy: e.dispensedBy, Imported: 'NO', Voided: e.voided ? 'YES' : 'NO', VoidReason: e.voidReason || ''
    }))
  };
});

export const prescriberFromJava = (p) => ({ PrescriberID: p.id, Name: p.name, Specialty: p.specialty || '', OrderNo: p.orderNumber || '', Phone: p.phone || '', Facility: p.facility || '', Status: p.active ? 'Active' : 'Inactive' });

route('GET', '/modules/prescribers', async () => ({ rows: (await java.get('/prescribers')).map(prescriberFromJava) }));
route('POST', '/modules/prescribers', async ({ body }) => {
  const req = { name: String(body.Name || '').trim(), specialty: body.Specialty || null, orderNumber: body.OrderNo || null, phone: body.Phone || null, facility: body.Facility || null, active: body.Status !== 'Inactive' };
  const p = body.PrescriberID ? await java.put('/prescribers/' + body.PrescriberID, req) : await java.post('/prescribers', req);
  return { id: p.id, mode: body.PrescriberID ? 'updated' : 'created', prescriber: prescriberFromJava(p) };
});

/* ------------------------------------------------------------------ gardes */
const KIND_FR = { DAY: 'Garde de jour', NIGHT: 'Garde de nuit', SUNDAY: 'Garde du dimanche', FULL_DAY: 'Garde 24 h / 24', WEEK: 'Garde de la semaine' };
const KIND_BACK = Object.fromEntries(Object.entries(KIND_FR).map(([k, v]) => [v, k]));
const HOURS = { 'Garde de jour': ['08:00', '20:00'], 'Garde de nuit': ['20:00', '08:00'], 'Garde du dimanche': ['08:00', '20:00'], 'Garde 24 h / 24': ['00:00', '00:00'], 'Garde de la semaine': ['20:00', '08:00'] };
const hm = (t) => (t ? String(t).slice(0, 5) : '');

const dutyFromJava = (d) => ({
  DutyID: d.id, Kind: KIND_FR[d.kind] || d.kind, DateFrom: day(d.dateFrom), DateTo: day(d.dateTo), StartTime: hm(d.startTime), EndTime: hm(d.endTime),
  Team: JSON.stringify(d.team || []), Notes: d.notes || '', Phone: d.phone || '', SharedAt: dt(d.sharedAt), SharedBy: d.sharedBy || '',
  CreatedBy: d.createdBy || '', CreatedAt: dt(d.createdAt), daysLeft: d.daysLeft
});

route('GET', '/duties', async ({ query }) => {
  const from = query.from || (query.year ? query.year + '-01-01' : undefined);
  const to = query.to || (query.year ? query.year + '-12-31' : undefined);
  const [rows, up] = await Promise.all([java.get('/duties', { from, to }), java.get('/duties/upcoming').catch(() => ({ alertDays: 2 }))]);
  return { rows: rows.map(dutyFromJava), kinds: Object.values(KIND_FR), hours: HOURS, alertDays: up.alertDays };
});

route('GET', '/duties/upcoming', async () => {
  const r = await java.get('/duties/upcoming');
  return { alertDays: r.alertDays, soon: r.soon.map(dutyFromJava), current: r.current.map(dutyFromJava) };
});

route('POST', '/duties', async ({ body }) => {
  let team = body.Team;
  if (typeof team === 'string') { try { team = JSON.parse(team); } catch (e) { team = team.split(',').map((x) => x.trim()); } }
  const req = {
    kind: KIND_BACK[body.Kind] || 'NIGHT', dateFrom: body.DateFrom, dateTo: body.DateTo || body.DateFrom,
    startTime: /^\d{2}:\d{2}$/.test(body.StartTime || '') ? body.StartTime : null, endTime: /^\d{2}:\d{2}$/.test(body.EndTime || '') ? body.EndTime : null,
    team: Array.isArray(team) ? team.filter(Boolean) : [], phone: body.Phone || null, notes: body.Notes || null
  };
  const d = body.DutyID ? await java.put('/duties/' + body.DutyID, req) : await java.post('/duties', req);
  return { id: d.id, duty: dutyFromJava(d) };
});

route('DELETE', '/duties/:id', async ({ params }) => { await java.del('/duties/' + params.id); return {}; });
route('POST', '/duties/:id/shared', async ({ params, body }) => { await java.post('/duties/' + params.id + '/shared', { channel: body.channel || null }); return {}; });
