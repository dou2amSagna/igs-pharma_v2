-- V20 : article dont le conditionnement est à vérifier (reprise d'un autre logiciel : prix d'achat de la boîte, mais
-- vendu à l'unité). Tant que la fiche n'a pas été revue et enregistrée, l'article ne peut pas être vendu.
ALTER TABLE products ADD COLUMN unit_setup_required boolean NOT NULL DEFAULT false;
ALTER TABLE products ADD COLUMN unit_setup_note varchar(300);
CREATE INDEX idx_products_unit_setup ON products (tenant_id) WHERE unit_setup_required;
