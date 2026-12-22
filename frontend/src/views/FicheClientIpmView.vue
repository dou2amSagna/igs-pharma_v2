<template>
  <PageHead title="Fiche Client & IPM" sub="Pour chaque client et chaque organisme : prestations, versements, solde, factures payées et impayées, relevé imprimable ou envoyé par WhatsApp." />
  <div class="cpWrap">
    <div class="card cpList"><div class="cardBody">
      <div class="tabs" style="margin-bottom:8px"><button :class="{ on: tab === 'cli' }" @click="tab = 'cli'; sel = null; F = null">Clients</button><button v-if="canPayers" :class="{ on: tab === 'ipm' }" @click="tab = 'ipm'; sel = null; F = null">IPM et assurances</button></div>
      <input v-model="q" type="search" class="slQ" style="width:100%;margin-bottom:8px" :placeholder="tab === 'cli' ? 'Rechercher un client (nom, téléphone)' : 'Rechercher un organisme'">
      <button v-for="a in list" :key="a.id" class="cpItem" :class="{ on: sel && sel.id === a.id }" @click="open(a)"><span><b>{{ a.name }}</b><small>{{ a.sub }}</small></span><b :style="{ color: a.solde > 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(a.solde) }}</b></button>
      <p v-if="!list.length" class="fHint">{{ tab === 'cli' && q.trim().length < 2 ? 'Aucun client à crédit ou avec un solde. Cherchez un client par son nom.' : 'Aucun compte.' }}</p>
    </div></div>
    <div v-if="!F" class="card"><div class="cardBody empty">Choisissez un {{ tab === 'cli' ? 'client' : 'organisme' }} pour voir sa fiche.</div></div>
    <div v-else class="cpFiche">
      <div class="card mb14"><div class="cardBody cpHead">
        <div><h3 style="margin:0">{{ F.title }}</h3><small style="color:var(--muted)">{{ F.type === 'ipm' ? 'Organisme de tiers payant' : 'Client' }}{{ F.phone ? ' · ' + F.phone : '' }}{{ F.limit ? ' · crédit accordé ' + m(F.limit) : '' }}{{ F.insurer ? ' · ' + F.insurer : '' }}</small></div>
        <div class="cpActs"><label>Du <input v-model="from" type="date" class="acMonth"></label><label>Au <input v-model="to" type="date" class="acMonth"></label>
          <button v-if="F.type === 'cli' && canWrite" class="btn primary sm" @click="versement"><AppIcon name="plus" :size="14" />Versement</button>
          <button class="btn secondary sm" @click="printStmt"><AppIcon name="print" :size="14" />Relevé</button>
          <a v-if="F.phone" class="btn secondary sm" :href="waLink(F.phone, stmtText())" target="_blank" rel="noopener"><AppIcon name="whatsapp" :size="14" />WhatsApp</a></div>
      </div></div>
      <div class="kpiGrid">
        <div class="kpi" style="--kc:var(--brand)"><div class="kLabel">Prestations</div><div class="kVal">{{ m(V.pPrest) }}</div><div class="kSub">{{ V.facs.length }} facture(s) sur la période</div></div>
        <div class="kpi" style="--kc:var(--price)"><div class="kLabel">Versements</div><div class="kVal">{{ m(V.pVers) }}</div><div class="kSub">reçus {{ F.type === 'ipm' ? 'de l\'organisme' : 'du client' }}</div></div>
        <div class="kpi" :style="{ '--kc': F.solde > 0 ? 'var(--danger)' : 'var(--price)' }"><div class="kLabel">Solde</div><div class="kVal" :style="{ color: F.solde > 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(Math.abs(F.solde)) }}</div><div class="kSub">{{ F.solde > 0 ? 'reste à régler' : F.solde < 0 ? 'avance (avoir) du client' : 'compte soldé' }}</div></div>
        <div class="kpi" style="--kc:var(--warnc)"><div class="kLabel">Factures impayées</div><div class="kVal">{{ V.facs.filter((x) => x.rest > 0).length }}</div><div class="kSub">{{ V.facs.filter((x) => x.rest <= 0).length }} payée(s)</div></div>
      </div>
      <div class="card mb14"><div class="cardHead"><h3>Relevé : prestations et versements</h3></div><div class="tScroll"><table class="dt"><thead><tr><th>Date</th><th>Libellé</th><th class="num">Prestation</th><th class="num">Versement</th><th class="num">Solde</th></tr></thead>
        <tbody><tr v-if="V.open"><td></td><td><i>Solde antérieur</i></td><td></td><td></td><td class="num"><b>{{ m(V.open) }}</b></td></tr>
          <tr v-for="(r, i) in V.rows" :key="i"><td style="white-space:nowrap">{{ fd(r.date) }}</td><td>{{ r.lab }}<small v-if="r.by" style="color:var(--muted)"> · {{ r.by }}</small><button v-if="r.c > 0 && r.kind === 'PAYMENT'" class="rcptBtn" title="Reçu de ce versement" @click="receipt(r)"><AppIcon name="bill" :size="12" />Reçu</button></td><td class="num">{{ r.d ? m(r.d) : '' }}</td><td class="num" style="color:var(--price)">{{ r.c ? m(r.c) : '' }}</td><td class="num"><b>{{ m(r.bal) }}</b></td></tr>
          <tr v-if="!V.rows.length"><td colspan="5" class="empty">Aucun mouvement sur la période.</td></tr>
          <tr style="border-top:2px solid var(--ink)"><td></td><td><b>Totaux de la période</b></td><td class="num"><b>{{ m(V.pPrest) }}</b></td><td class="num"><b>{{ m(V.pVers) }}</b></td><td class="num"><b>{{ m(V.open + V.pPrest - V.pVers) }}</b></td></tr></tbody></table></div></div>
      <div class="card"><div class="cardHead"><h3>Factures</h3><div><button v-for="(l, k) in { all: 'Toutes', unpaid: 'Impayées', paid: 'Payées' }" :key="k" class="btn sm" :class="show === k ? 'primary' : 'secondary'" @click="show = k">{{ l }}</button></div></div><div class="tScroll"><table class="dt"><thead><tr><th>N°</th><th>Date</th><th>Détail</th><th class="num">Montant</th><th class="num">Payé</th><th class="num">Reste</th><th>Statut</th><th></th></tr></thead>
        <tbody><tr v-for="x in V.facs.filter((x) => show === 'all' || (show === 'paid' ? x.rest <= 0 : x.rest > 0))" :key="x.key"><td><b>{{ x.ref }}</b></td><td>{{ fd(x.date) }}</td><td>{{ x.lab }}</td><td class="num">{{ m(x.amount) }}</td><td class="num">{{ m(x.paid) }}</td><td class="num"><b :style="{ color: x.rest > 0 ? 'var(--danger)' : '' }">{{ m(x.rest) }}</b></td>
          <td><span class="pill" :class="x.rest <= 0 ? 'ok' : x.paid ? 'warn' : 'bad'">{{ x.st }}</span></td><td><button v-if="x.saleId" class="rowBtn" title="Voir la facture" @click="viewId = x.saleId"><AppIcon name="eye" :size="14" /></button></td></tr>
          <tr v-if="!V.facs.length"><td colspan="8" class="empty">Aucune facture sur la période.</td></tr></tbody></table></div></div>
      <p class="fHint">{{ F.type === 'cli' ? 'Les versements soldent d\'abord les factures les plus anciennes.' : 'Une facture d\'organisme est la part prise en charge d\'une vente ; elle est réglée par le bordereau ou le règlement direct (Tiers payant).' }}</p>
    </div>
  </div>
  <BillViewModal v-if="viewId" :bill-id="viewId" @close="viewId = ''" />
</template>

<script setup>
import { ref, computed, watch, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import BillViewModal from '../components/BillViewModal.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { java } from '../api.js';
import { money as fmtMoney, num, todayStr, CASH_MODE } from '../utils/format.js';
import { payMethod, PAY_FROM_JAVA } from '../backend/mappers.js';
import { printA4, numberToWords } from '../utils/print.js';
import { qrSvg } from '../utils/invoiceDoc.js';

const session = useSession();
const ui = useUi();
const m = (v) => fmtMoney(v, session.settings);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const fd = (iso) => (iso ? new Date(iso).toLocaleDateString('fr-FR') : '');
const day = (iso) => { const d = new Date(iso); return todayStr(d); };
const waLink = (p, t) => { let d = String(p || '').replace(/\D/g, ''); if (d.length === 9) d = '221' + d; return 'https://wa.me/' + d + '?text=' + encodeURIComponent(t); };
const canWrite = computed(() => session.canWrite('clientfile'));
const canPayers = computed(() => (session.permissions.javaPermissions || []).includes('credit:manage') || session.permissions.admin);
const KIND = { CHARGE: 'Vente à crédit', PAYMENT: 'Versement', CREDIT: 'Avoir', ADJUSTMENT: 'Ajustement' };

const tab = ref('cli');
const q = ref('');
const credits = ref([]);
const found = ref([]);
const payers = ref([]);
const sel = ref(null);
const F = ref(null);
const from = ref('');
const to = ref('');
const show = ref('all');
const viewId = ref('');

/* ---------------------------------------------------------------- listes */
const list = computed(() => {
  const t = q.value.trim().toLowerCase();
  if (tab.value === 'ipm') {
    return payers.value.filter((p) => !t || (p.name + ' ' + (p.shortName || '')).toLowerCase().includes(t))
      .map((p) => ({ id: p.id, type: 'ipm', name: p.name, sub: (p.kind || '') + (p.defaultCoveragePct ? ' · ' + num(p.defaultCoveragePct) + ' %' : ''), solde: p.balance, phone: p.phone || '' }));
  }
  const rows = credits.value.filter((c) => !t || (c.name + ' ' + (c.phone || '') + ' ' + (c.whatsapp || '')).toLowerCase().includes(t))
    .map((c) => ({ id: c.customerId, type: 'cli', name: c.name, sub: c.debt > 0 ? 'doit ' + m(c.debt) + (c.overdue > 0 ? ' · échu ' + m(c.overdue) : '') : c.avoir > 0 ? 'avoir ' + m(c.avoir) : c.creditLimit ? 'crédit accordé ' + m(c.creditLimit) : 'compte soldé', solde: c.balance, phone: c.whatsapp || c.phone || '' }));
  const have = new Set(rows.map((r) => r.id));
  found.value.filter((c) => !have.has(c.id)).forEach((c) => rows.push({ id: c.id, type: 'cli', name: c.name, sub: c.whatsapp || c.phone || 'client', solde: c.balance, phone: c.whatsapp || c.phone || '' }));
  return rows.slice(0, 300);
});
let st = null;
watch(q, (v) => {
  clearTimeout(st);
  if (tab.value !== 'cli' || v.trim().length < 2) { found.value = []; return; }
  st = setTimeout(() => java.get('/customers', { q: v.trim(), active: true, size: 30 }).then((r) => { found.value = r.content || []; }).catch(() => {}), 300);
});
async function load() {
  const r = await ui.run('Chargement...', () => Promise.all([java.get('/customer-credits'), canPayers.value ? java.get('/third-party-payers').catch(() => []) : []]));
  if (!r) return;
  credits.value = r[0].rows || [];
  payers.value = r[1] || [];
}

/* ---------------------------------------------------------------- fiche */
async function open(a) {
  sel.value = a;
  const r = await ui.run('Chargement...', async () => {
    if (a.type === 'cli') {
      const d = await java.get('/customers/' + a.id + '/credit');
      return { type: 'cli', id: a.id, title: d.customer.name, phone: d.customer.whatsapp || d.customer.phone || '', limit: d.customer.creditLimit, insurer: d.insurer || '', solde: d.statement.balance, lines: d.statement.lines, open: d.openCredits || [] };
    }
    const s = await java.get('/third-party-payers/' + a.id + '/statement');
    return { type: 'ipm', id: a.id, title: s.name, phone: a.phone, limit: 0, insurer: '', solde: s.balance, lines: s.lines, open: [], recv: [] };
  });
  if (!r) return;
  F.value = r;
  if (r.type === 'ipm') loadRecv();
}
async function loadRecv() {
  if (!F.value || F.value.type !== 'ipm') return;
  const f0 = from.value || '2000-01-01';
  const t0 = to.value || todayStr();
  const id = F.value.id;
  const rows = await java.get('/finance/payer-receivables', { from: f0, to: t0, payerId: id }).catch(() => []);
  if (F.value && F.value.id === id) F.value.recv = rows;
}
watch([from, to], () => loadRecv());

const signed = (l) => (l.type === 'CHARGE' || l.type === 'ADJUSTMENT' ? l.amount : -l.amount);
/** Ventes à crédit (prestations) soldées dans l'ordre : versements et avoirs paient les plus anciennes d'abord. */
function fifo(lines, openCredits) {
  const charges = lines.filter((l) => l.type === 'CHARGE').map((l) => ({ ...l, paid: 0 }));
  let pot = lines.reduce((s, l) => s + (l.type === 'CHARGE' ? 0 : -signed(l)), 0);
  charges.forEach((c) => { const p = Math.max(0, Math.min(c.amount, pot)); c.paid = p; pot -= p; });
  const byOpen = new Map((openCredits || []).map((o) => [o.saleId, o]));
  return charges.map((c, i) => {
    const o = c.saleId ? byOpen.get(c.saleId) : null;
    const rest = o ? o.remaining : c.amount - c.paid;
    const paid = c.amount - rest;
    return { key: (c.saleId || '') + i, saleId: c.saleId, ref: (o && o.saleNumber) || c.reference || (c.comment || '').match(/[A-Z]{1,4}-[\w-]+/)?.[0] || 'Vente', date: c.date, lab: c.comment || KIND.CHARGE, amount: c.amount, paid, rest, st: rest <= 0 ? 'Payée' : paid > 0 ? 'Payée en partie' : 'Impayée' };
  });
}
const inPeriod = (iso) => { const d = day(iso); return (!from.value || d >= from.value) && (!to.value || d <= to.value); };
const V = computed(() => {
  const x = F.value;
  if (!x) return { open: 0, rows: [], pPrest: 0, pVers: 0, facs: [] };
  let open = 0;
  const rows = [];
  x.lines.forEach((l) => {
    if (from.value && day(l.date) < from.value) { open = l.runningBalance; return; }
    if (to.value && day(l.date) > to.value) return;
    const s = signed(l);
    const method = l.method ? PAY_FROM_JAVA[l.method] || l.method : '';
    rows.push({ date: l.date, kind: l.type, lab: (KIND[l.type] || l.type) + (method && l.type !== 'CHARGE' ? ' (' + method + ')' : '') + (l.comment ? ' · ' + l.comment : '') + (l.reference ? ' · réf. ' + l.reference : ''),
      d: s > 0 ? s : 0, c: s < 0 ? -s : 0, bal: l.runningBalance, by: l.userName, method, reference: l.reference, comment: l.comment });
  });
  const pPrest = rows.reduce((a, r) => a + r.d, 0);
  const pVers = rows.reduce((a, r) => a + r.c, 0);
  let facs;
  if (x.type === 'cli') facs = fifo(x.lines, x.open).filter((f) => inPeriod(f.date));
  else facs = (x.recv || []).map((r) => ({ key: r.saleId, saleId: r.saleId, ref: r.saleNumber, date: r.date, lab: [r.memberName, r.memberNumber].filter(Boolean).join(' · ') + (r.invoiceNumber ? ' · ' + r.invoiceNumber : ''), amount: r.payerAmount, paid: r.paid, rest: r.remaining,
    st: { UNBILLED: 'À facturer', BILLED: 'Sur bordereau', PAID: 'Payée', REJECTED: 'Rejetée' }[r.state] || r.state }));
  return { open, rows, pPrest, pVers, facs };
});

/* ---------------------------------------------------------------- versement et reçus */
const modes = computed(() => session.listOpts('Payment Mode', [CASH_MODE, 'Wave', 'Orange Money']).filter((x) => x !== 'Autre' && !/cr[ée]dit|avoir|tiers/i.test(x)));
async function versement() {
  const x = F.value;
  const ff = await ui.form({ title: 'Versement de ' + esc(x.title), icon: 'wallet', okLabel: 'Enregistrer', message: x.solde > 0 ? 'Reste dû : <b>' + m(x.solde) + '</b>. Le versement entre dans votre caisse ouverte et solde d\'abord les factures les plus anciennes.' : 'Le compte est soldé : le versement sera gardé en avoir au nom du client.',
    fields: [{ key: 'amount', label: 'Montant', type: 'number', value: x.solde > 0 ? x.solde : '' }, { key: 'mode', label: 'Mode', type: 'select', options: modes.value, value: modes.value[0] }, { key: 'ref', label: 'Référence (Wave, OM, chèque…)', type: 'text', value: '' }, { key: 'note', label: 'Objet', type: 'text', value: '' }] });
  if (!ff) return;
  const amount = Math.round(num(ff.amount));
  if (!(amount > 0)) { ui.toast('Montant invalide.', true); return; }
  const before = x.solde;
  const s = await ui.run('Enregistrement...', () => java.post('/customers/' + x.id + '/payments', { amount, method: payMethod(ff.mode), reference: ff.ref || null, comment: ff.note || 'Versement sur compte client' }));
  if (!s) return;
  await open(sel.value);
  load();
  receipt({ date: new Date().toISOString(), c: amount, method: ff.mode, reference: ff.ref, comment: ff.note || 'Versement sur compte client', bal: before - amount, by: session.user && session.user.name });
}
/** Reçu A4 en deux exemplaires (client, pharmacie) : RV versement, RB règlement de bon, RI tiers payant. */
function receipt(r) {
  const x = F.value;
  const s = session.settings;
  const kind = x.type === 'ipm' ? 'RI' : /bon|BON-/.test(r.comment || '') ? 'RB' : 'RV';
  const title = { RV: 'Reçu de versement', RB: 'Reçu de règlement de bon', RI: 'Reçu de règlement tiers payant' }[kind];
  const dt = new Date(r.date);
  const no = kind + '-' + dt.getFullYear() + String(dt.getMonth() + 1).padStart(2, '0') + String(dt.getDate()).padStart(2, '0') + '-' + String(dt.getHours()).padStart(2, '0') + String(dt.getMinutes()).padStart(2, '0') + String(dt.getSeconds()).padStart(2, '0');
  const row = (l, v) => (v ? `<tr><td style="padding:5px 0;color:#555;width:42%">${l}</td><td style="padding:5px 0"><b>${v}</b></td></tr>` : '');
  const one = (copy) => '<div style="font-family:Arial,sans-serif;max-width:640px;margin:0 auto;border:2px solid #1B475D;border-radius:10px;padding:18px 22px;color:#16203A">' +
    `<div style="display:flex;justify-content:space-between;align-items:flex-start;border-bottom:2px solid #1B475D;padding-bottom:10px;margin-bottom:12px"><div><b style="font-size:15px;color:#1B475D">${esc(s.BusinessName || '')}</b><br><span style="font-size:11px">${esc(s.Address || '')}${s.Phone ? ' · ' + esc(s.Phone) : ''}</span></div>` +
    `<div style="text-align:right"><div style="font-size:18px;font-weight:800;color:#1B475D">${esc(title).toUpperCase()}</div><div>N° <b>${no}</b></div><div style="font-size:12px">Le ${fd(r.date)}</div></div></div>` +
    `<div style="text-align:center;margin:6px 0 14px"><div style="display:inline-block;border:2px dashed #17784A;border-radius:10px;padding:8px 22px;font-size:22px;font-weight:800;color:#17784A">${m(r.c)}</div><div style="font-size:12px;margin-top:6px"><i>${esc(numberToWords(r.c))} francs CFA</i></div></div>` +
    '<table style="width:100%;border-collapse:collapse;font-size:13px">' + row('Reçu de', esc(x.title)) + row('Téléphone', esc(x.phone)) + row('Objet', esc(r.comment || 'Versement sur compte')) + row('Mode de paiement', esc(r.method || '')) + row('Référence', esc(r.reference || '')) +
    row('Solde restant', r.bal > 0 ? '<span style="color:#B3261E">' + m(r.bal) + '</span>' : m(Math.max(0, r.bal)) + ' (soldé)') + row('Encaissé par', esc(r.by || '')) + '</table>' +
    '<div style="display:flex;justify-content:space-between;align-items:flex-end;margin-top:22px;gap:12px"><div style="font-size:11px;text-align:center;width:38%"><div style="height:46px"></div><div style="border-top:1px solid #999;padding-top:4px">Signature du client</div></div>' +
    `<div style="text-align:center">${qrSvg([s.BusinessName, no, x.title, m(r.c), fd(r.date)].join(' | '), 74)}<div style="font-size:9px;color:#777">Vérification</div></div>` +
    '<div style="font-size:11px;text-align:center;width:38%"><div style="height:46px"></div><div style="border-top:1px solid #999;padding-top:4px">Cachet et signature de la pharmacie</div></div></div>' +
    `<div style="font-size:10px;color:#777;text-align:center;margin-top:10px">${copy ? 'Copie pharmacie' : 'Exemplaire client'}</div></div>`;
  printA4(s, title, '', one(false) + '<div style="border-top:1px dashed #aaa;margin:18px 0"></div>' + one(true), '', { noHead: true, kind: 'invoice' });
  if (x.phone) {
    const text = ['*' + (s.BusinessName || '') + '*', '🧾 ' + title + ' n° *' + no + '*', 'Date : ' + fd(r.date), 'Reçu de : ' + x.title, 'Objet : ' + (r.comment || 'Versement'), 'Montant : *' + m(r.c) + '* (' + (r.method || '') + ')', 'Solde restant : ' + m(Math.max(0, r.bal)), '', 'Merci.'].join('\n');
    ui.ask({ title: 'Reçu ' + no, icon: 'whatsapp', message: 'Envoyer aussi le reçu au ' + (x.type === 'ipm' ? 'correspondant' : 'client') + ' sur WhatsApp ?', buttons: [{ label: 'Non', value: null, cls: 'secondary' }, { label: 'Envoyer sur WhatsApp', value: 'wa', cls: 'primary' }] })
      .then((v) => { if (v === 'wa') window.open(waLink(x.phone, text), '_blank', 'noopener'); });
  }
}

/* ---------------------------------------------------------------- relevé */
const period = () => (from.value || to.value ? 'Période : ' + (from.value ? fd(from.value) : 'début') + ' au ' + (to.value ? fd(to.value) : 'aujourd\'hui') : 'Au ' + fd(new Date().toISOString()));
function stmtText() {
  const x = F.value;
  const v = V.value;
  const L = ['*' + (session.settings.BusinessName || '') + '*', 'Relevé de compte : ' + x.title, period(), ''];
  if (v.open) L.push('Solde antérieur : ' + m(v.open));
  v.rows.slice(-40).forEach((r) => L.push(fd(r.date) + ' · ' + r.lab + ' : ' + (r.d ? '+' + m(r.d) : '-' + m(r.c))));
  L.push('', 'Prestations : ' + m(v.pPrest), 'Versements : ' + m(v.pVers), '*Solde à régler : ' + m(Math.max(0, x.solde)) + '*');
  const imp = v.facs.filter((f) => f.rest > 0);
  if (imp.length) L.push('', 'Factures impayées :', ...imp.slice(0, 30).map((f) => '- ' + f.ref + ' du ' + fd(f.date) + ' : ' + m(f.rest)));
  L.push('', 'Merci.');
  return L.join('\n');
}
function printStmt() {
  const x = F.value;
  const v = V.value;
  let h = `<p><b>${esc(x.title)}</b> · ${x.type === 'ipm' ? 'Organisme de tiers payant' : 'Client'}${x.phone ? ' · ' + esc(x.phone) : ''}</p><p>${esc(period())}</p>` +
    '<table><thead><tr><th>Date</th><th>Libellé</th><th class="num">Prestation</th><th class="num">Versement</th><th class="num">Solde</th></tr></thead><tbody>';
  if (v.open) h += `<tr><td></td><td><i>Solde antérieur</i></td><td></td><td></td><td class="num">${m(v.open)}</td></tr>`;
  v.rows.forEach((r) => { h += `<tr><td>${fd(r.date)}</td><td>${esc(r.lab)}</td><td class="num">${r.d ? m(r.d) : ''}</td><td class="num">${r.c ? m(r.c) : ''}</td><td class="num">${m(r.bal)}</td></tr>`; });
  h += `<tr class="grand"><td></td><td>Totaux de la période</td><td class="num">${m(v.pPrest)}</td><td class="num">${m(v.pVers)}</td><td class="num">${m(v.open + v.pPrest - v.pVers)}</td></tr></tbody></table>`;
  if (v.facs.length) {
    h += '<h3 style="margin-top:16px">Factures</h3><table><thead><tr><th>N°</th><th>Date</th><th class="num">Montant</th><th class="num">Payé</th><th class="num">Reste</th><th>Statut</th></tr></thead><tbody>' +
      v.facs.map((f) => `<tr><td>${esc(f.ref)}</td><td>${fd(f.date)}</td><td class="num">${m(f.amount)}</td><td class="num">${m(f.paid)}</td><td class="num">${m(f.rest)}</td><td>${esc(f.st)}</td></tr>`).join('') + '</tbody></table>';
  }
  h += `<p class="note">Solde ${x.solde >= 0 ? 'à régler' : 'en faveur du client'} : <b>${m(Math.abs(x.solde))}</b> (${esc(numberToWords(Math.abs(x.solde)))} francs CFA).</p>`;
  printA4(session.settings, 'RELEVÉ DE COMPTE', `<p>${esc(x.title)}</p><p>${esc(fd(new Date().toISOString()))}</p>`, h);
}

onMounted(load);
</script>
