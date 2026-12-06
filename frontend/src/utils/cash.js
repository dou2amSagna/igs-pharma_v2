// Comptage de caisse : coupures FCFA, total d'une grille et montant en lettres (ouverture et clôture).
import { num } from './format.js';
import { numberToWords } from './print.js';

export const DENOMS = [10000, 5000, 2000, 1000, 500, 250, 200, 100, 50, 25, 10, 5];

/** Grille { 10000: 3, 500: 2 } -> montant total. */
export const denomTotal = (d) => DENOMS.reduce((a, k) => a + k * num((d || {})[k]), 0);

/** Montant en lettres sous le total compté. */
export const cashWords = (v) => (num(v) > 0 ? numberToWords(v) + ' francs CFA' : '');
