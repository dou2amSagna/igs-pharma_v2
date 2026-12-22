-- ---------------------------------------------------------------------------------------------------------------------
-- Boutique en ligne : une pharmacie peut ouvrir plusieurs boutiques (parapharmacie, bébé, beauté...).
--  * shop_settings : une ligne par boutique (id), au lieu d'une par pharmacie ; l'adresse du lien reste unique partout.
--  * shop_items    : produits proposés par chaque boutique, avec leur prix promo et leur description courte.
--  * shop_orders.shop_id : boutique où la commande a été passée ; les numéros BTQ-0001 se suivent sur toute la pharmacie.
-- Les colonnes products.shop_* sont reprises dans shop_items et ne sont plus lues.
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE shop_settings ADD COLUMN id uuid NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE shop_settings ADD COLUMN created_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE shop_settings DROP CONSTRAINT shop_settings_pkey;
ALTER TABLE shop_settings ADD PRIMARY KEY (id);
CREATE INDEX idx_shop_settings_tenant ON shop_settings (tenant_id, created_at);

-- produits mis en ligne sans que les réglages aient jamais été enregistrés : boutique fermée, réglages par défaut
INSERT INTO shop_settings (tenant_id, slug, open)
SELECT t.id, 'boutique-' || left(replace(t.id::text, '-', ''), 12), false
FROM tenants t
WHERE EXISTS (SELECT 1 FROM products p WHERE p.tenant_id = t.id AND p.shop_published)
  AND NOT EXISTS (SELECT 1 FROM shop_settings s WHERE s.tenant_id = t.id);

CREATE TABLE shop_items
(
    shop_id     uuid        NOT NULL REFERENCES shop_settings (id) ON DELETE CASCADE,
    product_id  uuid        NOT NULL REFERENCES products (id),
    tenant_id   uuid        NOT NULL REFERENCES tenants (id),
    promo_price bigint CHECK (promo_price IS NULL OR promo_price > 0),
    description varchar(120),
    added_at    timestamptz NOT NULL DEFAULT now(),
    added_by    varchar(160),
    PRIMARY KEY (shop_id, product_id)
);
CREATE INDEX idx_shop_items_product ON shop_items (product_id);
ALTER TABLE shop_items ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON shop_items USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

INSERT INTO shop_items (shop_id, product_id, tenant_id, promo_price, description, added_by)
SELECT s.id, p.id, p.tenant_id, p.shop_promo_price, p.shop_description, 'reprise'
FROM products p JOIN shop_settings s ON s.tenant_id = p.tenant_id
WHERE p.shop_published;

ALTER TABLE shop_orders ADD COLUMN shop_id uuid REFERENCES shop_settings (id);
UPDATE shop_orders o SET shop_id = s.id FROM shop_settings s WHERE s.tenant_id = o.tenant_id;
CREATE INDEX idx_shop_orders_shop ON shop_orders (shop_id);
