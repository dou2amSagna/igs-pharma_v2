// Comptage de caisse : coupures FCFA, total d'une grille et montant en lettres (ouverture et clôture).
import { num, money, fmtDate, fmtNum } from './format.js';
import { numberToWords } from './print.js';

export const DENOMS = [10000, 5000, 2000, 1000, 500, 250, 200, 100, 50, 25, 10, 5];

/** Grille { 10000: 3, 500: 2 } -> montant total. */
export const denomTotal = (d) => DENOMS.reduce((a, k) => a + k * num((d || {})[k]), 0);

/** Montant en lettres sous le total compté. */
export const cashWords = (v) => (num(v) > 0 ? numberToWords(v) + ' francs CFA' : '');

/**
 * Chiffres de clôture d'une session (réponse de /shifts/:id/summary) : fond de départ, fond de clôture (espèces en
 * caisse, fond compris), recette nette des ventes en espèces (retraits rajoutés, apports retirés) et écart.
 */
export function closeFigures(r) {
  const sh = (r && r.shift) || {}, sm = (r && r.summary) || {};
  const closed = sh.ActualCash !== null && sh.ActualCash !== undefined && sh.ActualCash !== '';
  const opening = num(sh.OpeningCash), closing = closed ? num(sh.ActualCash) : null;
  const moves = num(sm.cashOut) - num(sm.cashIn);
  const expected = sm.expectedCash === null || sm.expectedCash === undefined || sm.expectedCash === '' ? null : num(sm.expectedCash);
  return {
    closed, blind: !!sm.blind, opening, closing, included: sm.floatIncluded !== false, setAside: num(sm.floatSetAside),
    drawer: sm.drawerCount === null || sm.drawerCount === undefined ? closing : num(sm.drawerCount),
    net: closed ? closing - opening + moves : null,
    expectedNet: expected === null ? null : expected - opening + moves,
    difference: sh.Difference === '' || sh.Difference === null || sh.Difference === undefined ? null : num(sh.Difference)
  };
}

const fmtMoney = (v, s = {}) => money(v, s);
const signed = (v, s) => (num(v) > 0 ? '+' : '') + fmtMoney(v, s);

/** Ticket de clôture en texte (WhatsApp au pharmacien titulaire). */
export function closeText(r, s = {}) {
  const sh = (r && r.shift) || {}, sm = (r && r.summary) || {}, f = closeFigures(r), mo = (v) => fmtMoney(v, s);
  const L = [`*${s.BusinessName || 'Pharmacie'}* · clôture de caisse ${sh.ShiftID || ''}`, `Caissier : ${sh.Username || ''}`];
  if (sh.OpeningTime) L.push(`Ouverture : ${new Date(sh.OpeningTime).toLocaleString('fr-FR')}`);
  if (sh.ClosingTime) L.push(`Clôture : ${new Date(sh.ClosingTime).toLocaleString('fr-FR')}`);
  L.push(`Factures : ${sm.billCount || 0}`);
  if (!f.blind) {
    (sm.byMode || []).forEach((b) => L.push(`${b.mode} : ${mo(b.net ?? b.total)}${b.refunded ? ` (dont ${mo(b.refunded)} remboursé)` : ''}`));
    L.push(`Total ventes : ${mo(sm.totalSales)}`);
  }
  L.push('', `Fond de caisse de départ : ${mo(f.opening)}`);
  if (f.closed) {
    L.push(`Fond de caisse de clôture : ${mo(f.closing)}` + (f.included ? ' (fond compris)' : ` (recette comptée ${mo(f.drawer)} + fond mis de côté ${mo(f.setAside)})`));
    if (num(sm.cashOut) || num(sm.cashIn)) L.push(`Retraits ${mo(sm.cashOut)} · apports ${mo(sm.cashIn)}`);
    L.push(`Recette nette des ventes (espèces) : ${mo(f.net)}`);
    if (!f.blind && f.expectedNet !== null) L.push(`Recette attendue (espèces) : ${mo(f.expectedNet)}`);
    if (!f.blind && f.difference !== null) L.push(`Écart : ${f.difference ? signed(f.difference, s) : 'aucun'}` + (sh.DifferenceReason ? ` (${sh.DifferenceReason})` : ''));
  } else L.push('Caisse encore ouverte.');
  return L.join('\n');
}

/**
 * Lignes « libellé / valeur » du résumé d'une session (réponse de /shifts/:id/summary), affichées à l'écran, imprimées
 * et mises dans le PDF du ticket de clôture. Clôture à l'aveugle : ni ventes par mode, ni attendu, ni écart.
 */
export function shiftSummaryRows(r, settings = {}) {
  const m = (v) => fmtMoney(v, settings);
  const s = r.shift, x = r.summary, f = closeFigures(r);
  const out = [['Ouverture', fmtDate(s.OpeningTime) + ' par ' + s.Username], ['Clôture', fmtDate(s.ClosingTime) || '-'], ['Fond de caisse de départ', m(s.OpeningCash)], ['Factures', x.billCount]];
  if (!x.blind) {
    out.push(...(x.byMode || []).map((b) => ['Ventes ' + b.mode, b.refunded ? m(b.total) + ' − ' + m(b.refunded) + ' remboursé = ' + m(b.net) : m(b.total)]), ['Total ventes', m(x.totalSales)],
      // caisse commune : ventes de chaque vendeur
      ...((x.bySeller || []).length > 1 ? x.bySeller.map((v) => ['Vendu par ' + v.name, v.sales + ' vente(s) · ' + m(v.revenue)]) : []),
      ['Remboursements', m(x.refunds) + ((x.refundsByMode || []).length > 1 ? ' (' + x.refundsByMode.map((y) => y.mode + ' ' + m(y.total)).join(' + ') + ')' : (x.refundsByMode || []).length ? ' (' + x.refundsByMode[0].mode + ')' : '')], ['Acomptes / crédits (espèces)', m(x.cashOther)],
      ['Apports', m(x.cashIn)], ['Retraits vers le coffre', m(x.cashOut)], ['Dépenses espèces', m(x.cashExpenses)], ...(x.supplierCash ? [['Fournisseurs payés du tiroir', m(x.supplierCash)]] : []), ['Espèces attendues', m(x.expectedCash)]);
  }
  (r.movements || []).forEach((mv) => out.push([mv.Type + ' · ' + mv.Reason, m(mv.Amount)]));
  if (s.Status === 'Closed') {
    out.push(['Comptage', f.included ? 'tout le tiroir, fond compris' : 'recette ' + m(f.drawer) + ' + fond mis de côté ' + m(f.setAside)]);
    out.push(['Fond de caisse de clôture', m(s.ActualCash)], ['En lettres', cashWords(s.ActualCash)]);
    if (s.OriginalClosing) out.push(['Comptage du caissier', m(s.OriginalClosing)]);
    out.push(['Recette nette des ventes (espèces)', m(f.net)]);
    if (!x.blind) {
      if (f.expectedNet !== null) out.push(['Recette attendue (espèces)', m(f.expectedNet)]);
      out.push(['Écart', m(s.Difference)]);
      if (s.DifferenceReason) out.push(['Justification de l\'écart', s.DifferenceReason]);
      if (num(s.OpeningGap)) out.push(['Écart à l\'ouverture', m(s.OpeningGap)]);
    }
    out.push(['Espèces', s.KeepInDrawer === 'YES' ? 'gardées dans le tiroir' : 'au coffre : ' + m(num(s.ActualCash) - num(s.OpeningCash))]);
  }
  // relevés de conservation saisis à la clôture
  (r.readings || []).forEach((rd) => out.push([rd.label || rd.typeCode, fmtNum(rd.value) + ' ' + (rd.unit || '') + (rd.outOfRange ? ' (hors plage)' : '')]));
  return { id: s.ShiftID, user: s.Username, rows: out, closed: s.Status === 'Closed' };
}

/** Courte légende du message WhatsApp qui porte le PDF du ticket de clôture. */
export function closeCaption(sum, s = {}) {
  return (sum.closed ? 'Clôture de caisse ' : 'Résumé de caisse ') + sum.id + ' · ' + sum.user + ' · ' + (s.BusinessName || 'Pharmacie');
}
