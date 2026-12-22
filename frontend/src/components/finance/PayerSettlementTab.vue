<template>
  <div class="card mb14"><div class="cardHead"><h3><AppIcon name="calendar" :size="16" /> Relevé et règlements entre deux dates</h3></div><div class="cardBody">
    <div class="pfBar" style="padding:0 0 10px;flex-wrap:wrap;display:flex;gap:8px;align-items:center"><label class="dFld">Du <input v-model="f.from" type="date"></label><label class="dFld">Au <input v-model="f.to" type="date"></label>
      <select v-model="f.payer" style="width:auto"><option value="">Tous les organismes</option><option v-for="p in payers" :key="p.id" :value="p.id">{{ p.name }}</option></select>
      <select v-model="f.st" style="width:auto"><option value="all">Toutes les ventes</option><option value="due">Non réglées</option><option value="unbilled">À facturer (ni bordereau ni règlement)</option><option value="paid">Réglées</option></select>
      <input v-model="f.q" type="search" placeholder="Patient, matricule, n° vente" style="flex:1;min-width:160px"></div>
    <div class="slSum" style="margin-bottom:10px"><span class="sumChip">Ventes<b>{{ shown.length }}</b></span><span class="sumChip">Total des ventes<b>{{ m(tot.total) }}</b></span><span class="sumChip">Part patients<b>{{ m(tot.patient) }}</b></span><span class="sumChip">Part organisme<b>{{ m(tot.payer) }}</b></span><span class="sumChip">Réglé<b style="color:var(--price)">{{ m(tot.paid) }}</b></span><span class="sumChip">Reste à recevoir<b style="color:var(--danger)">{{ m(tot.due) }}</b></span></div>
    <div style="display:flex;gap:8px;flex-wrap:wrap;margin-bottom:10px"><button v-if="canWrite" class="btn primary" :disabled="!selList.length" @click="validate"><AppIcon name="check" :size="15" />Valider le règlement ({{ selList.length }} · {{ m(selList.reduce((a, b) => a + b.remaining, 0)) }})</button>
      <button class="btn secondary" :disabled="!shown.length" @click="printInvoice"><AppIcon name="print" :size="15" />Imprimer la facture</button>
      <button class="btn waBtn" :disabled="!shown.length" @click="waveOpen"><AppIcon name="phone" :size="15" />Envoyer par Wave</button></div>
    <div class="tScroll"><table class="dt"><thead><tr><th><input type="checkbox" :checked="selectable.length && selectable.every((b) => sel[b.saleId])" title="Tout sélectionner (à facturer)" @change="selectable.forEach((b) => { sel[b.saleId] = $event.target.checked; })"></th><th>Date</th><th>Vente</th><th>Patient</th><th>Organisme</th><th>Matricule</th><th class="num">Total</th><th class="num">Part patient</th><th class="num">Part organisme</th><th>État</th></tr></thead>
      <tbody><tr v-if="!rows" ><td colspan="10" class="empty">Chargement...</td></tr>
        <tr v-for="b in shown" :key="b.saleId" :class="{ rowSel: sel[b.saleId] }"><td><input v-if="b.state === 'UNBILLED' && canWrite" v-model="sel[b.saleId]" type="checkbox"></td><td>{{ fd(b.date) }}</td><td><b>{{ b.saleNumber }}</b></td><td>{{ b.customerName || b.memberName || '—' }}</td><td>{{ b.payerName }}</td><td>{{ b.memberNumber || '—' }}<br><small v-if="b.memberName && b.memberName !== b.customerName" style="color:var(--muted)">{{ b.memberName }}</small></td>
          <td class="num">{{ m(b.total) }}</td><td class="num">{{ m(b.patientAmount) }}</td><td class="num"><b>{{ m(b.payerAmount) }}</b><small v-if="b.rejected" style="display:block;color:var(--danger)">rejet {{ m(b.rejected) }}</small></td>
          <td><span class="pill" :class="STC[b.state]">{{ stLabel(b) }}</span></td></tr>
        <tr v-if="rows && !shown.length"><td colspan="10" class="empty">Aucune vente en tiers payant sur cette période.</td></tr></tbody></table></div>
    <div class="pfSec" style="margin-top:16px;font-weight:800">Règlements reçus des organismes sur la période</div>
    <div class="tScroll"><table class="dt"><thead><tr><th>N°</th><th>Date</th><th>Organisme</th><th class="num">Ventes</th><th class="num">Attendu</th><th class="num">Reçu</th><th class="num">Écart</th><th>Mode · référence</th><th>Validé par</th><th></th></tr></thead>
      <tbody><tr v-for="r in settlements" :key="r.id"><td><b>{{ r.number }}</b></td><td>{{ fd(r.settleDate || r.createdAt) }}</td><td>{{ r.payerName }}</td><td class="num">{{ r.lines.length }}</td><td class="num">{{ m(r.settleExpected) }}</td><td class="num"><b style="color:var(--price)">{{ m(r.settleAmount) }}</b></td>
          <td class="num"><span :style="{ color: num(r.settleAmount) - num(r.settleExpected) < 0 ? 'var(--danger)' : '' }">{{ num(r.settleAmount) - num(r.settleExpected) ? m(num(r.settleAmount) - num(r.settleExpected)) : '—' }}</span></td>
          <td>{{ PAY_FROM_JAVA[r.settleMethod] || r.settleMethod }}<small v-if="r.settleReference" style="display:block;color:var(--muted)">{{ r.settleReference }}</small></td><td>{{ r.settledBy }}<br><small style="color:var(--muted)">{{ fdt(r.settledAt) }}</small></td>
          <td style="white-space:nowrap"><button class="rowBtn" title="Reçu" @click="receipt(r)"><AppIcon name="bill" :size="13" /></button><button v-if="canWrite && r.status !== 'CANCELLED'" class="rowBtn del" title="Annuler ce règlement" @click="revert(r)"><AppIcon name="x" :size="13" /></button></td></tr>
        <tr v-if="!settlements.length"><td colspan="10" class="empty">Aucun règlement direct validé sur cette période.</td></tr></tbody></table></div>
    <p class="fHint" style="margin:8px 0 0">Règlement direct : cochez les ventes d'un organisme encore « à facturer », puis « Valider le règlement » avec le montant reçu. Une facture réglée (FT-…) est créée sans passer par un bordereau. Les ventes déjà sur un bordereau se règlent dans l'onglet Bordereaux.</p>
  </div></div>

  <AppModal v-if="wv" title="Demande de règlement par Wave" icon="phone" @close="wv = null">
    <div class="fGrid"><div class="field"><label>Organisme</label><select v-model="wv.payer" @change="waveSync"><option v-for="g in groups" :key="g.id" :value="g.id">{{ g.name }}</option></select></div>
      <div class="field"><label>Montant</label><input v-model.number="wv.amount" type="number" min="0"></div>
      <div class="field" style="grid-column:1/-1"><label>WhatsApp du correspondant</label><input v-model="wv.phone" type="tel" placeholder="77 123 45 67"></div></div>
    <div v-if="waveUrl" class="tpWaveBox" style="display:flex;gap:12px;align-items:center;margin-top:8px"><div v-html="qrSvg(waveUrl, 120)"></div><div><b>Lien Wave</b><br><small style="word-break:break-all">{{ waveUrl }}</small></div></div>
    <p v-else class="fHint">Aucun lien de paiement Wave : renseignez-le dans Boutique en ligne › Paiements (lien Wave marchand). Le message demandera un paiement Wave sans lien.</p>
    <div class="mgPrev" style="margin-top:8px"><small>Message</small><div style="white-space:pre-line">{{ waveText }}</div></div>
    <template #footer><button class="btn secondary" @click="copyWave">Copier le message</button><a class="btn waBtn" :class="{ disabled: !wv.phone }" :href="wv.phone ? waLink(wv.phone, waveText) : undefined" target="_blank" rel="noopener"><AppIcon name="whatsapp" :size="15" />Envoyer sur WhatsApp</a></template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted } from 'vue';
import AppIcon from '../AppIcon.vue';
import AppModal from '../AppModal.vue';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { java } from '../../api.js';
import { money as fmtMoney, num, todayStr } from '../../utils/format.js';
import { payMethod, PAY_FROM_JAVA } from '../../backend/mappers.js';
import { printA4, numberToWords } from '../../utils/print.js';
import { designOf, docHead } from '../../utils/docDesign.js';
import { qrSvg } from '../../utils/invoiceDoc.js';

const session = useSession();
const ui = useUi();
const m = (v) => fmtMoney(v, session.settings);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const fd = (iso) => (iso ? new Date(String(iso).length === 10 ? iso + 'T12:00' : iso).toLocaleDateString('fr-FR') : '');
const fdt = (iso) => (iso ? new Date(iso).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' }) : '');
const waLink = (p, t) => { let d = String(p || '').replace(/\D/g, ''); if (d.length === 9) d = '221' + d; return 'https://wa.me/' + d + '?text=' + encodeURIComponent(t); };
const canWrite = computed(() => session.canWrite('insurance'));
const STC = { UNBILLED: 'warn', BILLED: 'info', PAID: 'ok', REJECTED: 'bad' };
const stLabel = (b) => (b.state === 'PAID' ? 'Réglée' + (b.invoiceNumber ? ' · ' + b.invoiceNumber : '') : b.state === 'BILLED' ? 'Bordereau ' + (b.invoiceNumber || '') : b.state === 'REJECTED' ? 'Rejetée' : 'À facturer');

const now = new Date();
const f = reactive({ from: todayStr(new Date(now.getFullYear(), now.getMonth(), 1)), to: todayStr(), payer: '', st: 'all', q: '' });
const payers = ref([]);
const rows = ref(null);
const sel = ref({});
const invoices = ref({});
const waveLink = ref('');
const wv = ref(null);

async function load() {
  if (!f.from || !f.to || f.to < f.from) return;
  const r = await java.get('/finance/payer-receivables', { from: f.from, to: f.to, payerId: f.payer || undefined }).catch((e) => { ui.error(e); return null; });
  if (!r) return;
  rows.value = r;
  sel.value = {};
  // règlements directs de la période : détail (date, mode, référence, validé par)
  const ids = [...new Set(r.filter((x) => x.settlement && x.invoiceId).map((x) => x.invoiceId))].filter((id) => !invoices.value[id]);
  const got = await Promise.all(ids.map((id) => java.get('/finance/payer-invoices/' + id).catch(() => null)));
  got.filter(Boolean).forEach((inv) => { invoices.value[inv.id] = inv; });
}
watch(() => [f.from, f.to, f.payer], load);

const shown = computed(() => {
  const t = f.q.trim().toLowerCase();
  return (rows.value || []).filter((b) => (f.st === 'all' || (f.st === 'due' && b.remaining > 0 && b.state !== 'REJECTED') || (f.st === 'unbilled' && b.state === 'UNBILLED') || (f.st === 'paid' && b.state === 'PAID'))
    && (!t || [b.saleNumber, b.customerName, b.memberName, b.memberNumber].some((v) => v && String(v).toLowerCase().includes(t))));
});
const tot = computed(() => shown.value.reduce((a, b) => ({ total: a.total + b.total, patient: a.patient + b.patientAmount, payer: a.payer + b.payerAmount, paid: a.paid + b.paid, due: a.due + (b.state === 'REJECTED' ? 0 : b.remaining) }), { total: 0, patient: 0, payer: 0, paid: 0, due: 0 }));
const selectable = computed(() => shown.value.filter((b) => b.state === 'UNBILLED'));
const selList = computed(() => (rows.value || []).filter((b) => sel.value[b.saleId] && b.state === 'UNBILLED'));
const settlements = computed(() => Object.values(invoices.value).filter((i) => i.settlement && (rows.value || []).some((r) => r.invoiceId === i.id) && i.status !== 'CANCELLED')
  .sort((a, b) => String(b.settleDate || '').localeCompare(String(a.settleDate || ''))));
/** Ventes par organisme (facture imprimée, demande Wave). */
const groups = computed(() => {
  const g = {};
  shown.value.filter((b) => b.state !== 'REJECTED').forEach((b) => { const x = g[b.payerId] = g[b.payerId] || { id: b.payerId, name: b.payerName, bills: [], total: 0, due: 0 }; x.bills.push(b); x.total += b.payerAmount; x.due += b.remaining; });
  return Object.values(g).sort((a, b) => a.name.localeCompare(b.name, 'fr'));
});
const invNo = (g) => 'FTP-' + f.to.replace(/-/g, '').slice(2, 8) + '-' + String(g.name).replace(/[^A-Za-z0-9]/g, '').slice(0, 6).toUpperCase();

/* ---------------------------------------------------------------- règlement direct */
async function validate() {
  const L = selList.value;
  if (!L.length) return;
  if (new Set(L.map((b) => b.payerId)).size > 1) { ui.toast('Sélectionnez les ventes d\'un seul organisme par règlement.', true); return; }
  const exp = L.reduce((a, b) => a + b.remaining, 0);
  const dates = L.map((b) => b.date).sort();
  const ff = await ui.form({ title: 'Valider le règlement · ' + esc(L[0].payerName), icon: 'check', okLabel: 'Valider',
    message: L.length + ' vente(s) du ' + fd(dates[0]) + ' au ' + fd(dates[dates.length - 1]) + ' · attendu <b>' + m(exp) + '</b>. Les ventes passent « Réglée » (facture FT réglée, sans bordereau).',
    fields: [{ key: 'amount', label: 'Montant reçu (FCFA)', type: 'number', value: exp }, { key: 'mode', label: 'Mode', type: 'select', options: ['Virement', 'Wave', 'Orange Money', 'Chèque', 'Espèces'], value: 'Virement' },
      { key: 'date', label: 'Date du règlement', type: 'date', value: todayStr() }, { key: 'ref', label: 'Référence (n° virement, chèque, Wave…)', type: 'text', value: '' },
      { key: 'gap', label: 'Si le montant reçu est inférieur', type: 'select', options: [{ value: 'keep', label: 'Laisser l\'écart en reste à recevoir' }, { value: 'write', label: 'Passer l\'écart en rejet (perte)' }], value: 'keep' }] });
  if (!ff) return;
  const amount = Math.round(num(ff.amount));
  if (!(amount >= 0)) { ui.toast('Montant invalide.', true); return; }
  if (amount === 0 && !(await ui.confirm('Montant nul', 'Aucun montant reçu : les ventes seront marquées comme traitées' + (ff.gap === 'write' ? ' et rejetées.' : ' et resteront à recevoir.'), 'Continuer'))) return;
  const inv = await ui.run('Enregistrement...', () => java.post('/finance/payer-settlements', { payerId: L[0].payerId, saleIds: L.map((b) => b.saleId), amount, method: payMethod(ff.mode),
    reference: ff.ref || null, paymentDate: ff.date || null, writeOffGap: ff.gap === 'write', notes: null }));
  if (!inv) return;
  invoices.value[inv.id] = inv;
  ui.toast('Règlement ' + inv.number + ' validé : ' + L.length + ' vente(s).' + (amount !== exp ? ' Écart de ' + m(amount - exp) + '.' : ''));
  await load();
  receipt(inv);
}
async function revert(r) {
  const why = await ui.prompt('Annuler le règlement ' + r.number, 'Motif de l\'annulation', '', { required: true, okLabel: 'Annuler le règlement' });
  if (why === null) return;
  const ok = await ui.run('Annulation...', () => java.post('/finance/payer-settlements/' + r.id + '/revert', { reason: why || null }).then(() => true));
  if (!ok) return;
  delete invoices.value[r.id];
  ui.toast('Règlement ' + r.number + ' annulé : les ventes redeviennent « à facturer ».');
  load();
}
/** Reçu RI (règlement tiers payant), deux exemplaires. */
function receipt(r) {
  const s = session.settings;
  const p = payers.value.find((x) => x.id === r.payerId) || {};
  const row = (l, v) => (v ? `<tr><td style="padding:5px 0;color:#555;width:42%">${l}</td><td style="padding:5px 0"><b>${v}</b></td></tr>` : '');
  const amount = num(r.settleAmount);
  const one = (copy) => '<div style="font-family:Arial,sans-serif;max-width:640px;margin:0 auto;border:2px solid #1B475D;border-radius:10px;padding:18px 22px;color:#16203A">' +
    `<div style="display:flex;justify-content:space-between;border-bottom:2px solid #1B475D;padding-bottom:10px;margin-bottom:12px"><div><b style="font-size:15px;color:#1B475D">${esc(s.BusinessName || '')}</b><br><span style="font-size:11px">${esc(s.Address || '')}</span></div>` +
    `<div style="text-align:right"><div style="font-size:18px;font-weight:800;color:#1B475D">REÇU DE RÈGLEMENT TIERS PAYANT</div><div>N° <b>RI-${esc(r.number)}</b></div><div style="font-size:12px">Le ${fd(r.settleDate || r.createdAt)}</div></div></div>` +
    `<div style="text-align:center;margin:6px 0 14px"><div style="display:inline-block;border:2px dashed #17784A;border-radius:10px;padding:8px 22px;font-size:22px;font-weight:800;color:#17784A">${m(amount)}</div><div style="font-size:12px;margin-top:6px"><i>${esc(numberToWords(amount))} francs CFA</i></div></div>` +
    '<table style="width:100%;border-collapse:collapse;font-size:13px">' + row('Reçu de', esc(r.payerName)) + row('Téléphone', esc(p.phone || '')) + row('Objet', 'Règlement tiers payant : ' + r.lines.length + ' vente(s), facture ' + esc(r.number)) +
    row('Montant attendu', m(r.settleExpected)) + row('Mode de paiement', esc(PAY_FROM_JAVA[r.settleMethod] || r.settleMethod || '')) + row('Référence', esc(r.settleReference || '')) + row('Validé par', esc(r.settledBy || '')) + '</table>' +
    `<div style="display:flex;justify-content:space-between;align-items:flex-end;margin-top:22px"><div style="text-align:center">${qrSvg([s.BusinessName, r.number, r.payerName, m(amount)].join(' | '), 74)}</div><div style="font-size:11px;text-align:center;width:45%"><div style="height:46px"></div><div style="border-top:1px solid #999;padding-top:4px">Cachet et signature de la pharmacie</div></div></div>` +
    `<div style="font-size:10px;color:#777;text-align:center;margin-top:10px">${copy ? 'Copie pharmacie' : 'Exemplaire organisme'}</div></div>`;
  printA4(s, 'Reçu ' + r.number, '', one(false) + '<div style="border-top:1px dashed #aaa;margin:18px 0"></div>' + one(true), '', { noHead: true, kind: 'invoice' });
}

/* ---------------------------------------------------------------- facture imprimée */
const waveFor = (amount) => { const L = String(waveLink.value || '').trim(); if (!L) return ''; try { const u = new URL(L); u.searchParams.set('amount', Math.round(amount)); return u.toString(); } catch (e) { return L; } };
function printInvoice() {
  const s = session.settings;
  const G = f.payer ? groups.value.filter((g) => g.id === f.payer) : groups.value;
  if (!G.length) return;
  const th = 'style="background:#1B475D;color:#fff;padding:6px;font-size:11px"';
  const td = 'style="padding:5px 6px;border-bottom:1px solid #dde5e3;font-size:11.5px"';
  const html = G.map((g, gi) => {
    const no = invNo(g);
    const wave = waveFor(g.due || g.total);
    const right = `<div>N° <b>${no}</b> · ${fd(todayStr())}</div><div style="font-size:12px">Période du ${fd(f.from)} au ${fd(f.to)}</div><div style="margin-top:6px"><b>${esc(g.name)}</b></div>`;
    const head = designOf(s, 'invoice').custom ? docHead(s, 'invoice', 'FACTURE TIERS PAYANT', right) : `<div style="display:flex;justify-content:space-between;align-items:flex-start;border-bottom:3px solid #1B475D;padding-bottom:8px;margin-bottom:12px"><div><b style="font-size:16px;color:#1B475D">${esc(s.BusinessName || '')}</b><br><span style="font-size:11px">${esc(s.Address || '')}${s.Phone ? ' · ' + esc(s.Phone) : ''}</span></div>` +
      `<div style="text-align:right"><div style="font-size:20px;font-weight:800;color:#1B475D">FACTURE TIERS PAYANT</div>${right}</div></div>`;
    return (gi ? '<div style="page-break-before:always"></div>' : '') + head + '<h3 style="margin-top:0">Récapitulatif par vente</h3><table style="width:100%;border-collapse:collapse">' +
      `<tr><th ${th} align="left">Date</th><th ${th} align="left">N° vente</th><th ${th} align="left">Patient</th><th ${th} align="left">Matricule</th><th ${th} align="right">Montant</th><th ${th} align="right">Part patient</th><th ${th} align="right">Part organisme</th></tr>` +
      g.bills.map((b) => `<tr><td ${td}>${fd(b.date)}</td><td ${td}>${esc(b.saleNumber)}</td><td ${td}>${esc(b.customerName || b.memberName || '')}</td><td ${td}>${esc(b.memberNumber || '')}</td><td ${td} align="right">${m(b.total)}</td><td ${td} align="right">${m(b.patientAmount)}</td><td ${td} align="right"><b>${m(b.payerAmount)}</b>${b.state === 'PAID' ? '<br><small style="color:#17784A">réglée</small>' : ''}</td></tr>`).join('') +
      `<tr><td colspan="4" ${td}><b>${g.bills.length} vente(s)</b></td><td ${td} align="right"><b>${m(g.bills.reduce((a, b) => a + b.total, 0))}</b></td><td ${td} align="right"><b>${m(g.bills.reduce((a, b) => a + b.patientAmount, 0))}</b></td><td ${td} align="right" style="font-size:13px"><b>${m(g.total)}</b></td></tr></table>` +
      `<div style="display:flex;justify-content:space-between;gap:16px;margin-top:14px"><div style="flex:1"><div>Déjà réglé : <b>${m(g.total - g.due)}</b></div><div style="font-size:15px;margin-top:4px">Net à payer : <b style="color:#B3261E">${m(g.due)}</b></div>` +
      `<div style="font-size:11px;margin-top:6px">Arrêtée la présente facture à la somme de : <i>${esc(numberToWords(g.due))} francs CFA</i>.</div><div style="margin-top:28px;font-size:11px">Cachet et signature de la pharmacie</div></div>` +
      (wave ? `<div style="text-align:center;border:2px solid #1DC3FF;border-radius:10px;padding:8px;width:150px">${qrSvg(wave, 120)}<div style="font-weight:800;color:#0a8bc0">Payer par Wave</div><div style="font-size:9.5px">Scannez avec l'application Wave</div></div>` : '') + '</div>';
  }).join('');
  printA4(s, 'Facture tiers payant', '', html, '', { noHead: true, kind: 'invoice' });
}

/* ---------------------------------------------------------------- demande Wave */
function waveOpen() {
  const G = groups.value;
  if (!G.length) return;
  const g = G.find((x) => x.id === f.payer) || G[0];
  wv.value = { payer: g.id, amount: g.due || g.total, phone: (payers.value.find((p) => p.id === g.id) || {}).phone || '' };
}
function waveSync() { const g = groups.value.find((x) => x.id === wv.value.payer); if (g) Object.assign(wv.value, { amount: g.due || g.total, phone: (payers.value.find((p) => p.id === g.id) || {}).phone || '' }); }
const waveUrl = computed(() => (wv.value ? waveFor(wv.value.amount) : ''));
const waveText = computed(() => {
  if (!wv.value) return '';
  const g = groups.value.find((x) => x.id === wv.value.payer) || { name: '', bills: [] };
  return ['*' + (session.settings.BusinessName || '') + '*', 'Facture tiers payant ' + invNo(g) + ' · ' + g.name, 'Période du ' + fd(f.from) + ' au ' + fd(f.to) + ' · ' + g.bills.length + ' vente(s)', 'Montant à régler : *' + m(wv.value.amount) + '*',
    waveUrl.value ? '👉 Payer par Wave : ' + waveUrl.value : 'Paiement possible par Wave.', 'Merci de nous indiquer la référence du paiement.'].join('\n');
});
async function copyWave() { try { await navigator.clipboard.writeText(waveText.value); ui.toast('Message copié.'); } catch (e) { ui.toast('Copie impossible.', true); } }

onMounted(() => {
  java.get('/third-party-payers').then((p) => { payers.value = (p || []).filter((x) => x.active).sort((a, b) => a.name.localeCompare(b.name, 'fr')); }).catch(() => {});
  java.get('/shop/settings').then((x) => { waveLink.value = x && x.config ? x.config.waveLink || '' : ''; }).catch(() => {});
  load();
});
defineExpose({ load });
</script>
