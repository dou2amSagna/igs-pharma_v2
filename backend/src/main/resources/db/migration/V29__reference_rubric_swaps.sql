-- =====================================================================
-- IGS Pharma v2 - V29 : rubriques inversées du catalogue de base IGS v1
-- =====================================================================
-- Dans l'export IGS v1 qui a servi au catalogue de base, les articles des rubriques 11 et 12 et des rubriques
-- 14 et 15 sont rangés à l'envers de leurs libellés : les collyres (« CY ») sous R14 « CRÈMES ET POMMADES
-- DERMIQUES », les crèmes (« DERM ») sous R15 « COLLYRES ET POMMADES OPHTALMIQUES », les gouttes buvables sous
-- R11 « GOUTTES AURICULAIRES » et les gouttes auriculaires sous R12 « GOUTTES BUVABLES ».
-- Une fiche ne change de rubrique que si son nom le dit clairement (un nom ambigu garde la sienne) : même règle
-- que scripts/v1/rubric-fixes.mjs, appliquée au fichier du catalogue de base pour les nouvelles installations.
-- Seul le référentiel global change : les articles des pharmacies gardent leur classement.
WITH fiche AS (
    SELECT gp.id, c.code AS old_code, upper(unaccent(gp.designation)) AS n
    FROM global_products gp
             JOIN global_categories c ON c.id = gp.category_id
    WHERE c.code IN ('R11', 'R12', 'R14', 'R15')
), move AS (
    SELECT id, old_code,
           CASE
               WHEN old_code = 'R14' AND n ~ '\m(CY|COLLYRE|COLLY|COLL|OPHT|OPH|OPHTALMIQUE)\M'
                   AND n !~ '\m(DERM|DERMIQUE|CR|CREME|POM|POMMADE)\M' THEN 'R15'
               WHEN old_code = 'R15' AND n ~ '\m(DERM|DERMIQUE|CR|CREME|POM|POMMADE)\M'
                   AND n !~ '\m(CY|COLLYRE|COLLY|COLL|OPHT|OPH|OPHTALMIQUE)\M' THEN 'R14'
               WHEN old_code = 'R11' AND n ~ '\m(BUV|BUVABLE|BUVABLES)\M'
                   AND n !~ '\m(AUR|AURC|AURIC|AURICULAIRE|OTIQUE)\M' THEN 'R12'
               WHEN old_code = 'R12' AND n ~ '\m(AUR|AURC|AURIC|AURICULAIRE|OTIQUE)\M'
                   AND n !~ '\m(BUV|BUVABLE|BUVABLES)\M' THEN 'R11'
           END AS new_code
    FROM fiche
)
UPDATE global_products gp
SET category_id = (SELECT c.id FROM global_categories c WHERE c.code = m.new_code ORDER BY c.active DESC LIMIT 1),
    rubric      = CASE WHEN gp.rubric IS NULL OR gp.rubric = m.old_code THEN m.new_code ELSE gp.rubric END,
    updated_at  = now(),
    updated_by  = 'V29 rubriques inversées',
    version     = gp.version + 1
FROM move m
WHERE gp.id = m.id
  AND m.new_code IS NOT NULL;
