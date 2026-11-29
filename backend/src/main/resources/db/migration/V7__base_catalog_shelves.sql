-- =====================================================================
-- IGS Pharma v2 - V7 : rayons de base (rubriques IGS v1) et catalogue de base
-- =====================================================================
-- Dans IGS v1, le « rayon » (ou rubrique) classe chaque article : R1 = Tableau A solides, R4 = Sirops…
-- Ces 22 rayons deviennent les catégories du référentiel global ; chaque pharmacie les reçoit au
-- chargement du catalogue et peut en créer d'autres. Les catégories génériques de V3 sont désactivées.
-- Le catalogue de base (export IGS v1, ~6 400 fiches) est chargé au démarrage par ReferenceCatalogSeeder.

-- Prix d'achat indicatif (prix de cession grossiste) repris de la v1
ALTER TABLE global_products ADD COLUMN purchase_price_box bigint CHECK (purchase_price_box >= 0);
CREATE INDEX idx_gp_designation_lower ON global_products (lower(designation));

UPDATE global_categories SET active = false;

INSERT INTO global_categories (id, code, name, icon, sort_order)
VALUES (gen_random_uuid(), 'R1', 'TABLEAU A : SOLIDES (LISTE I)', 'pill', 1),
       (gen_random_uuid(), 'R2', 'TABLEAU C : SOLIDES (LISTE II)', 'pill', 2),
       (gen_random_uuid(), 'R3', 'TABLEAU CONSEIL (SANS TABLEAU)', 'pill', 3),
       (gen_random_uuid(), 'R4', 'SIROPS', 'bottle', 4),
       (gen_random_uuid(), 'R5', 'FORMES BUVABLES', 'bottle', 5),
       (gen_random_uuid(), 'R6', 'FORMES INJECTABLES', 'syringe', 6),
       (gen_random_uuid(), 'R7', 'ARTICLES DE L''INITIATIVE DE BAMAKO (IB OU CH)', 'package', 7),
       (gen_random_uuid(), 'R8', 'SACHETS', 'package', 8),
       (gen_random_uuid(), 'R9', 'CEREALES, LAITS ET PETITS POTS', 'baby', 9),
       (gen_random_uuid(), 'R10', 'BAIN DE BOUCHE', 'droplet', 10),
       (gen_random_uuid(), 'R11', 'GOUTTES AURICULAIRES', 'droplet', 11),
       (gen_random_uuid(), 'R12', 'GOUTTES BUVABLES', 'droplet', 12),
       (gen_random_uuid(), 'R13', 'GOUTTES NASALES', 'droplet', 13),
       (gen_random_uuid(), 'R14', 'CREMES ET POMMADES DERMIQUES', 'droplet', 14),
       (gen_random_uuid(), 'R15', 'COLLYRES ET POMMADES OPHTALMIQUES', 'eye', 15),
       (gen_random_uuid(), 'R16', 'OVULES ET COMPRIMES VAGINAUX', 'pill', 16),
       (gen_random_uuid(), 'R17', 'SUPPOSITOIRES', 'pill', 17),
       (gen_random_uuid(), 'R18', 'PRODUITS THERMOSENSIBLES : FRIGO', 'snowflake', 18),
       (gen_random_uuid(), 'R19', 'PARAPHARMACIE ET PARFUMERIE', 'sparkles', 19),
       (gen_random_uuid(), 'R20', 'POUDRES', 'package', 20),
       (gen_random_uuid(), 'R21', 'SOLUTIONS EXTERNES', 'droplet', 21),
       (gen_random_uuid(), 'R22', 'PANSEMENTS ET ACCESSOIRES', 'first-aid', 22);

-- Liste « RUBRIC » : mêmes codes que les rayons (R1… R22)
DELETE FROM reference_values WHERE list_type = 'RUBRIC';
INSERT INTO reference_values (id, list_type, code, label, sort_order)
SELECT gen_random_uuid(), 'RUBRIC', code, name, sort_order
FROM global_categories
WHERE code ~ '^R[0-9]+$';

-- Formes : compléments issus des listes IGS v1
INSERT INTO reference_values (id, list_type, code, label, sort_order)
VALUES (gen_random_uuid(), 'FORM', 'COMPRIME_SECABLE', 'Comprimé sécable', 21),
       (gen_random_uuid(), 'FORM', 'COMPRIME_ENROBE', 'Comprimé enrobé', 22),
       (gen_random_uuid(), 'FORM', 'COMPRIME_VAGINAL', 'Comprimé vaginal', 23),
       (gen_random_uuid(), 'FORM', 'COMPRIME_A_CROQUER', 'Comprimé à croquer', 24),
       (gen_random_uuid(), 'FORM', 'COMPRIME_A_SUCER', 'Comprimé à sucer', 25),
       (gen_random_uuid(), 'FORM', 'CAPSULE', 'Capsule', 26),
       (gen_random_uuid(), 'FORM', 'AMPOULE_BUVABLE', 'Ampoule buvable', 27),
       (gen_random_uuid(), 'FORM', 'GOUTTES_BUVABLES', 'Gouttes buvables', 28),
       (gen_random_uuid(), 'FORM', 'GOUTTES_AURICULAIRES', 'Gouttes auriculaires', 29),
       (gen_random_uuid(), 'FORM', 'GOUTTES_NASALES', 'Gouttes nasales', 30),
       (gen_random_uuid(), 'FORM', 'POMMADE_OPHTALMIQUE', 'Pommade ophtalmique', 31),
       (gen_random_uuid(), 'FORM', 'SOLUTION_EXTERNE', 'Solution externe', 32),
       (gen_random_uuid(), 'FORM', 'POUDRE', 'Poudre', 33),
       (gen_random_uuid(), 'FORM', 'LOTION', 'Lotion', 34),
       (gen_random_uuid(), 'FORM', 'BAIN_DE_BOUCHE', 'Bain de bouche', 35),
       (gen_random_uuid(), 'FORM', 'PANSEMENT', 'Pansement', 36),
       (gen_random_uuid(), 'FORM', 'PASTILLE', 'Pastille', 37),
       (gen_random_uuid(), 'FORM', 'SAVON', 'Savon', 38),
       (gen_random_uuid(), 'FORM', 'SHAMPOOING', 'Shampooing', 39),
       (gen_random_uuid(), 'FORM', 'LAIT', 'Lait', 40),
       (gen_random_uuid(), 'FORM', 'ACCESSOIRE', 'Accessoire', 41)
ON CONFLICT (list_type, code) DO NOTHING;

-- Unités de détail (CH)
INSERT INTO reference_values (id, list_type, code, label, sort_order)
VALUES (gen_random_uuid(), 'RETAIL_UNIT', 'UNITE_CH', 'Unité CH', 7)
ON CONFLICT (list_type, code) DO NOTHING;
