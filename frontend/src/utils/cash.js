// Comptage de caisse : coupures FCFA, total d'une grille et montant en lettres (ouverture et clôture).
import { num, money } from './format.js';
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
