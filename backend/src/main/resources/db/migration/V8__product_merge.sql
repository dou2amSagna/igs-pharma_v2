-- =====================================================================
-- V8 : fusion d'articles (doublons). L'article fusionné est désactivé et pointe vers l'article
-- conservé ; lots, mouvements, ventes, achats, inventaires et codes-barres sont rattachés à ce dernier.
-- =====================================================================
ALTER TABLE products
    ADD COLUMN merged_into_id uuid REFERENCES products (id),
    ADD COLUMN merged_at      timestamptz,
    ADD CONSTRAINT products_merge_not_self CHECK (merged_into_id IS NULL OR merged_into_id <> id);

CREATE INDEX idx_products_merged_into ON products (merged_into_id) WHERE merged_into_id IS NOT NULL;
