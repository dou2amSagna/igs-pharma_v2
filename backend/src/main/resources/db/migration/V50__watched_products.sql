-- ---------------------------------------------------------------------------------------------------------------------
-- V50 : produit suivi (fiche produit). Le titulaire est prévenu à chaque vente d'un produit suivi ; un produit à plus de
-- 5 000 F la boîte est suivi par défaut. Les produits déjà surveillés (Administration › WhatsApp) deviennent suivis.
-- ---------------------------------------------------------------------------------------------------------------------

ALTER TABLE products ADD COLUMN watched boolean NOT NULL DEFAULT false;

UPDATE products SET watched = true
WHERE sale_price_box > 5000 AND merged_into_id IS NULL;

UPDATE products p SET watched = true
FROM whatsapp_settings w, jsonb_array_elements(coalesce(w.watched_products -> 'items', '[]'::jsonb)) i
WHERE p.tenant_id = w.tenant_id AND p.id::text = i ->> 'productId' AND p.merged_into_id IS NULL;

CREATE INDEX idx_products_watched ON products (tenant_id) WHERE watched;
