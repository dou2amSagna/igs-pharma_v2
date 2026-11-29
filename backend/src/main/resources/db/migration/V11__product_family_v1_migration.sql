-- =====================================================================
-- V11 : famille de produit (colonne « categorie » d'IGS v1) et reprise des données IGS v1.
-- =====================================================================
ALTER TABLE global_products ADD COLUMN product_family varchar(30);
ALTER TABLE products
    ADD COLUMN product_family varchar(30),
    ADD COLUMN legacy_ref     varchar(60);

-- Identifiant de l'article dans IGS v1 : rend la reprise rejouable sans doublon
CREATE UNIQUE INDEX ux_products_legacy_ref ON products (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE INDEX idx_products_family ON products (tenant_id, product_family);

-- Familles de produit (table « categorie » d'IGS v1, identifiants 1 à 9)
INSERT INTO reference_values (id, list_type, code, label, sort_order)
VALUES (gen_random_uuid(), 'PRODUCT_FAMILY', 'MEDICAMENT', 'Médicament', 1),
       (gen_random_uuid(), 'PRODUCT_FAMILY', 'PARAPHARMACIE', 'Cosmétique / parapharmacie', 2),
       (gen_random_uuid(), 'PRODUCT_FAMILY', 'PANSEMENT', 'Pansement', 3),
       (gen_random_uuid(), 'PRODUCT_FAMILY', 'ACCESSOIRE', 'Accessoire', 4),
       (gen_random_uuid(), 'PRODUCT_FAMILY', 'ORTHOPEDIE', 'Orthopédie', 5),
       (gen_random_uuid(), 'PRODUCT_FAMILY', 'DENTAIRE', 'Dentaire', 6),
       (gen_random_uuid(), 'PRODUCT_FAMILY', 'VETERINAIRE', 'Vétérinaire', 7),
       (gen_random_uuid(), 'PRODUCT_FAMILY', 'NUTRITION', 'Nutrition', 8),
       (gen_random_uuid(), 'PRODUCT_FAMILY', 'EDULCORANT', 'Édulcorant (sucre)', 9)
ON CONFLICT (list_type, code) DO NOTHING;
