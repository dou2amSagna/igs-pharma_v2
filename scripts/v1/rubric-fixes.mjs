// Correction des rubriques inversées du catalogue de base IGS v1 (article.csv) : dans ce fichier, les articles des
// rubriques 11 et 12 et des rubriques 14 et 15 sont rangés à l'envers de leurs libellés (les collyres « CY » sous
// R14 « CRÈMES ET POMMADES DERMIQUES », les crèmes « DERM » sous R15 « COLLYRES… », les gouttes buvables sous R11
// « GOUTTES AURICULAIRES », les gouttes auriculaires sous R12 « GOUTTES BUVABLES »).
// Un article ne change de rubrique que si son nom le dit clairement ; un nom ambigu garde sa rubrique.
// Même règle que la migration V29 (bases existantes).
const norm = (s) => String(s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toUpperCase();
const OPHT = /\b(CY|COLLYRE|COLLY|COLL|OPHT|OPH|OPHTALMIQUE)\b/;
const DERM = /\b(DERM|DERMIQUE|CR|CREME|POM|POMMADE)\b/;
const AUR = /\b(AUR|AURC|AURIC|AURICULAIRE|OTIQUE)\b/;
const BUV = /\b(BUV|BUVABLE|BUVABLES)\b/;

/** Rubrique corrigée (ou la même) d'après le nom de l'article. */
export function fixRubric(designation, rubric) {
  const d = norm(designation);
  if (rubric === 'R14' && OPHT.test(d) && !DERM.test(d)) return 'R15';
  if (rubric === 'R15' && DERM.test(d) && !OPHT.test(d)) return 'R14';
  if (rubric === 'R11' && BUV.test(d) && !AUR.test(d)) return 'R12';
  if (rubric === 'R12' && AUR.test(d) && !BUV.test(d)) return 'R11';
  return rubric;
}
