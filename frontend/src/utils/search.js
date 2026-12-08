// Recherche rapide dans les listes (articles, factures, clients...) : texte en minuscules et sans accents, calculé une fois
// par élément, puis chaque mot saisi doit s'y trouver, dans n'importe quel ordre (« aclav 1g » trouve « ACLAV SACHET 1G »).

const ACCENTS = /[̀-ͯ]/g;

/** Minuscules sans accents : « Paracétamol » → « paracetamol ». */
export const fold = (v) => String(v ?? '').toLowerCase().normalize('NFD').replace(ACCENTS, '');

/** Mots de la recherche, repliés (vide = pas de filtre). */
export const searchWords = (q) => fold(q).split(/\s+/).filter(Boolean);

/** Vrai si chaque mot est dans le texte (déjà replié). */
export const matchesAll = (hay, words) => {
  for (let i = 0; i < words.length; i++) if (!hay.includes(words[i])) return false;
  return true;
};

/** Comparaison française, chiffres dans l'ordre naturel (« 2 » avant « 10 ») : un seul comparateur, réutilisé. */
export const collator = new Intl.Collator('fr', { numeric: true, sensitivity: 'base' });
