// « RÉSUMÉ FINANCIER » du mois ou de l'année, en PDF A4 (2 pages) : CA global, marges, modes de règlement,
// règlements différés, décaissements, encaissements, réceptions, trésorerie, puis les courbes du CA.
import { money } from './format.js';
import { signPdf } from './brand.js';
import { designOf, designSettings } from './docDesign.js';
import { pdfHead, pdfTheme, imgData } from './pdf.js';

const t = (v) => String(v ?? '').replace(/[  ]/g, ' ').replace(/[^\x20-\xff€\n]/g, '');
const MONTHS = ['janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre', 'novembre', 'décembre'];
const d = (v) => String(v || '').split('-').reverse().join('/');

export function periodLabel(st) {
  if (st.period === 'YEAR') return 'Année ' + st.label;
  const [y, mo] = st.label.split('-');
  return 'Mois de ' + MONTHS[Number(mo) - 1] + ' ' + y;
}

export async function makeStatementPdf(st, s0, by) {
  // présentation des rapports choisie par la pharmacie (Administration › Format des documents)
  const des = designOf(s0, 'report');
  const s = designSettings(s0, 'report');
  const logo = des.custom ? await imgData(s.LogoImageURL) : null;
  const { jsPDF } = await import('jspdf');
  const m = (v) => t(money(v, s));
  const pc = (v) => (v === null || v === undefined ? '-' : (v > 0 ? '+' : '') + String(v).replace('.', ',') + ' %');
  const doc = new jsPDF({ unit: 'mm', format: 'a4' });
  const L = 14, R = 196, W = R - L;
  const { C1: BRAND, bandsBottom, bar } = pdfTheme(doc, des.custom ? des : { ...des, model: 'classique' });
  let y = 16;

  function header() {
    if (des.custom) {
      y = pdfHead(doc, des, s, { logo }, 'RÉSUMÉ FINANCIER');
      doc.setFont('helvetica', 'normal').setFontSize(9).setTextColor(60);
      doc.text(t(periodLabel(st) + ' · du ' + d(st.from) + ' au ' + d(st.to)), R, y, { align: 'right' });
      doc.text(t([s.Address, s.Phone].filter(Boolean).join(' · ')), L, y);
      y += 8;
      return;
    }
    doc.setFont('helvetica', 'bold').setFontSize(14).setTextColor(...BRAND).text(t(s.BusinessName || 'Pharmacie'), L, y);
    doc.setFont('helvetica', 'normal').setFontSize(8.5).setTextColor(90);
    [s.Address, [s.Phone, s.Email].filter(Boolean).join(' | ')].filter(Boolean).forEach((l, i) => doc.text(t(l), L, y + 5 + i * 4));
    doc.setFont('helvetica', 'bold').setFontSize(15).setTextColor(20).text('RÉSUMÉ FINANCIER', R, y, { align: 'right' });
    doc.setFont('helvetica', 'normal').setFontSize(9).setTextColor(60);
    doc.text(t(periodLabel(st)), R, y + 5, { align: 'right' });
    doc.text(t('Du ' + d(st.from) + ' au ' + d(st.to)), R, y + 9.5, { align: 'right' });
    y += 16;
    doc.setDrawColor(...BRAND).setLineWidth(0.6).line(L, y, R, y);
    y += 6;
  }
  function title(txt) {
    if (y > 272) { doc.addPage(); y = 16; }
    const ink = bar(L, y - 4.2, W, 6);
    doc.setFont('helvetica', 'bold').setFontSize(9).setTextColor(...ink).text(t(txt), L + 2, y);
    y += 5.5;
    doc.setTextColor(30);
  }
  /** Lignes « libellé ........ montant » sur deux colonnes. */
  function rows(list, cols = 2) {
    const cw = W / cols;
    list.forEach((r, i) => {
      const c = i % cols;
      const x = L + c * cw;
      if (c === 0 && i > 0) y += 5;
      if (y > 285) { doc.addPage(); y = 16; }
      doc.setFont('helvetica', r.bold ? 'bold' : 'normal').setFontSize(8.6).setTextColor(r.muted ? 110 : 30);
      doc.text(t(r.l), x + 2, y);
      doc.setFont('helvetica', 'bold').text(t(r.v), x + cw - 3, y, { align: 'right' });
      doc.setDrawColor(225).setLineWidth(0.2).line(x + 2, y + 1.3, x + cw - 3, y + 1.3);
    });
    y += 8;
  }

  header();
  const ca = st.ca;
  title('CA GLOBAL');
  rows([
    { l: 'CA total HT', v: m(ca.totalHt) }, { l: 'CA total TTC', v: m(ca.totalTtc), bold: true },
    { l: 'CA exonéré', v: m(ca.exempt) }, { l: 'CA comptant', v: m(ca.cash) },
    { l: 'CA taxable HT', v: m(ca.taxableHt) }, { l: 'CA différé (crédit, assurance)', v: m(ca.deferred) },
    { l: 'TVA', v: m(ca.vat) }, { l: 'Avoirs clients', v: m(ca.creditNotes), muted: true }
  ]);
  const mg = st.margins;
  const dp = st.dispensations;
  title('MARGES ET DISPENSATIONS');
  rows([
    { l: 'Valeur achat des dispensations', v: m(mg.purchaseValue) }, { l: 'Nombre de dispensations', v: String(dp.count) },
    { l: 'Marge brute (' + String(mg.grossPct).replace('.', ',') + ' %)', v: m(mg.gross), bold: true }, { l: 'Dispensations comptant', v: String(dp.cash) },
    { l: 'Marge nette (' + String(mg.netPct).replace('.', ',') + ' %)', v: m(mg.net), bold: true }, { l: 'Dispensations assurance', v: String(dp.insurance) },
    { l: 'Panier moyen', v: m(dp.averageBasket) }, { l: 'Dispensations à crédit', v: String(dp.credit) },
    { l: 'Total des remises', v: m(dp.discounts) }, { l: '', v: '' }
  ]);
  const ev = st.evolution;
  title('ÉVOLUTION DU CA TTC');
  rows([
    { l: st.period === 'YEAR' ? 'Année précédente' : 'Mois précédent', v: m(ev.previous) + '  (' + pc(ev.previousPct) + ')' },
    { l: st.period === 'YEAR' ? '' : 'Même mois de l\'année précédente', v: st.period === 'YEAR' ? '' : m(ev.lastYear) + '  (' + pc(ev.lastYearPct) + ')' }
  ]);
  title('CA PAR MODE DE RÈGLEMENT');
  rows(st.byMode.map((x) => ({ l: x.label, v: m(x.amount) })));
  title('RÈGLEMENTS DIFFÉRÉS (crédits clients et organismes payés)');
  rows([...st.deferredPayments.byMode.map((x) => ({ l: x.label, v: m(x.amount) })), { l: 'Organismes (tiers payant)', v: m(st.deferredPayments.payers) },
    { l: 'Total des règlements', v: m(st.deferredPayments.total), bold: true }]);
  title('DÉCAISSEMENTS');
  const top = st.expenses.byCategory.slice(0, 4).map((x) => x.label + ' ' + m(x.amount)).join(', ');
  rows([...st.expenses.byMode.map((x) => ({ l: x.label, v: m(x.amount) })), { l: 'Total des décaissements', v: m(st.expenses.total), bold: true }]);
  if (top) { doc.setFont('helvetica', 'italic').setFontSize(8).setTextColor(90).text(t('dont ' + top), L + 2, y - 4, { maxWidth: W - 4 }); y += 2; }
  title('ENCAISSEMENTS (hors dispensations)');
  rows([...st.otherReceipts.lines.slice(0, 6).map((x) => ({ l: x.label, v: m(x.amount) })), { l: 'Total des encaissements', v: m(st.otherReceipts.total), bold: true }]);
  title('RÉCEPTIONS DE COMMANDE');
  const rc = st.receptions;
  if (y > 255) { doc.addPage(); y = 16; }
  const cx = [L + 2, L + 70, L + 110, L + 150, R - 2];
  doc.setFont('helvetica', 'bold').setFontSize(8.4).setTextColor(60);
  ['', 'HT', 'TVA', 'TTC'].forEach((h, i) => { if (h) doc.text(h, cx[i + 1] + 30, y, { align: 'right' }); });
  y += 4.5;
  doc.setFont('helvetica', 'normal').setTextColor(30);
  [['Réceptions', m(rc.ht), m(rc.vat), m(rc.ttc)], ['Réclamations (retours fournisseurs)', '', '', '-' + m(rc.claims)], ['Total BL', '', '', m(rc.totalTtc)]].forEach((r) => {
    doc.text(t(r[0]), cx[0], y);
    r.slice(1).forEach((v, i) => doc.text(v, cx[i + 1] + 30, y, { align: 'right' }));
    y += 4.6;
  });
  y += 2;
  rows([{ l: 'Nombre de réceptions', v: String(rc.count) }, { l: 'Réglé aux fournisseurs', v: m(rc.paidToSuppliers) }]);
  title('TRÉSORERIE');
  doc.setFont('helvetica', 'normal').setFontSize(8).setTextColor(90)
    .text(t('CA comptant + règlements différés + autres encaissements - décaissements - fournisseurs payés'), L + 2, y);
  doc.setFont('helvetica', 'bold').setFontSize(12).setTextColor(...(st.treasury < 0 ? [190, 40, 40] : BRAND)).text(m(st.treasury), R - 3, y + 1, { align: 'right' });
  y += 12;
  if (y > 262) { doc.addPage(); y = 20; }
  doc.setFont('helvetica', 'normal').setFontSize(9).setTextColor(40);
  doc.text(t('Arrêté par : ' + (by || '')), L + 2, y);
  doc.text('Signature et cachet', R - 50, y);
  doc.setDrawColor(180).rect(R - 52, y + 2, 50, 22);
  doc.setFontSize(7.5).setTextColor(120).text(t('Édité le ' + new Date().toLocaleString('fr-FR')), L + 2, des.custom ? 286.5 : 290);

  // ---------------------------------------------------------------- page 2 : courbes
  doc.addPage();
  y = 16;
  header();
  const cv = st.curves;
  const lbl = cv.unit === 'day' ? (i) => String(i + 1) : (i) => MONTHS[i].slice(0, 3);
  title(cv.unit === 'day' ? 'COURBES DU MOIS : CA TTC JOUR PAR JOUR' : 'COURBES DE L\'ANNÉE : CA TTC MOIS PAR MOIS');
  const series = cv.unit === 'day'
    ? [{ v: cv.current, c: BRAND, n: periodLabel(st) }, { v: cv.previous, c: [217, 138, 0], n: 'Mois précédent' }, { v: cv.lastYear, c: [150, 150, 150], n: 'Même mois, année précédente' }]
    : [{ v: cv.current, c: BRAND, n: 'Année ' + st.label }, { v: cv.previous, c: [217, 138, 0], n: 'Année précédente' }];
  chart(doc, L, y + 2, W, 95, series, lbl, m);
  y += 112;
  const cum = (a) => a.reduce((acc, x, i) => { acc.push((acc[i - 1] || 0) + x); return acc; }, []);
  title('CA TTC CUMULÉ');
  chart(doc, L, y + 2, W, 95, series.map((x) => ({ ...x, v: cum(x.v) })), lbl, m);
  doc.setFont('helvetica', 'normal').setFontSize(7.5).setTextColor(120).text(t('Édité le ' + new Date().toLocaleString('fr-FR')), L + 2, des.custom ? 286.5 : 290);

  if (des.custom) {
    for (let i = 1; i <= doc.getNumberOfPages(); i++) {
      doc.setPage(i); bandsBottom();
      if (des.footer) doc.setFont('helvetica', 'normal').setFontSize(7.5).setTextColor(120).text(t(des.footer), 105, 287, { align: 'center', maxWidth: 120 });
    }
  }
  signPdf(doc);
  const blob = doc.output('blob');
  const name = 'Resume_financier_' + st.label + '.pdf';
  return { blob, name };
}

/** Courbes simples : axes, quadrillage, une ligne par série, légende. */
function chart(doc, x, y, w, h, series, lbl, m) {
  const n = Math.max(...series.map((s) => s.v.length));
  const max = Math.max(1, ...series.flatMap((s) => s.v));
  const step = niceStep(max);
  const top = Math.ceil(max / step) * step;
  const left = x + 22, bottom = y + h - 12, right = x + w - 2, ht = h - 22;
  doc.setDrawColor(225).setLineWidth(0.2);
  doc.setFont('helvetica', 'normal').setFontSize(6.8).setTextColor(110);
  for (let v = 0; v <= top + 1e-6; v += step) {
    const yy = bottom - (v / top) * ht;
    doc.line(left, yy, right, yy);
    doc.text(t(m(v)).replace(/ ?F(CFA)?$/, ''), left - 1.5, yy + 1, { align: 'right' });
  }
  const xs = (i) => left + (n <= 1 ? 0 : (i / (n - 1)) * (right - left));
  for (let i = 0; i < n; i++) if (n <= 12 || i % 2 === 0 || i === n - 1) doc.text(lbl(i), xs(i), bottom + 4, { align: 'center' });
  series.forEach((s) => {
    doc.setDrawColor(...s.c).setLineWidth(s === series[0] ? 0.8 : 0.5);
    for (let i = 1; i < s.v.length; i++) doc.line(xs(i - 1), bottom - (s.v[i - 1] / top) * ht, xs(i), bottom - (s.v[i] / top) * ht);
  });
  let lx = left;
  series.forEach((s) => {
    doc.setDrawColor(...s.c).setLineWidth(1.2).line(lx, y + h - 2, lx + 6, y + h - 2);
    doc.setTextColor(60).text(t(s.n), lx + 8, y + h - 1.2);
    lx += 10 + doc.getTextWidth(t(s.n)) + 8;
  });
}

function niceStep(max) {
  const raw = max / 5;
  const p = 10 ** Math.floor(Math.log10(raw));
  const f = raw / p;
  return (f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10) * p;
}
