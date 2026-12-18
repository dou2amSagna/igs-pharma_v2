-- ---------------------------------------------------------------------------------------------------------------------
-- V49 : alertes produits. Produits à zéro non commandés depuis plus de 24 h, produits dormants (non vendus depuis une
-- durée réglable, 6 mois par défaut), produits à retourner (BL reçu avec une péremption trop proche, produit dormant
-- commandé) : une pastille reste sur le produit tant que le signalement n'est pas traité.
-- ---------------------------------------------------------------------------------------------------------------------

-- 1. Réglages de la pharmacie (Administration › Paramètres)
ALTER TABLE tenants
    ADD COLUMN dormant_months       int NOT NULL DEFAULT 6 CHECK (dormant_months BETWEEN 1 AND 36),
    ADD COLUMN return_expiry_months int NOT NULL DEFAULT 6 CHECK (return_expiry_months BETWEEN 1 AND 24);

-- 2. Produits à retourner : un signalement ouvert par produit, motif et pièce (BL ou BC) ; traité = pastille retirée
CREATE TABLE product_flags
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    product_id  uuid         NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    kind        varchar(30)  NOT NULL CHECK (kind IN ('RETURN_SHORT_EXPIRY', 'RETURN_DORMANT_ORDERED')),
    detail      varchar(500),
    ref_type    varchar(30),
    ref_id      uuid,
    ref_number  varchar(40),
    supplier    varchar(200),
    lot_number  varchar(60),
    expiry_date date,
    quantity    int,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    created_by  varchar(160),
    resolved_at timestamptz,
    resolved_by varchar(160),
    resolution  varchar(300)
);
CREATE INDEX idx_product_flags_open ON product_flags (tenant_id, product_id) WHERE resolved_at IS NULL;
CREATE UNIQUE INDEX ux_product_flags_open_ref ON product_flags (tenant_id, product_id, kind, ref_id) WHERE resolved_at IS NULL;
ALTER TABLE product_flags ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON product_flags
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- 3. Alertes déjà envoyées (rupture non commandée, dormant) : une seule par épisode (date de la rupture, de la dernière
--    vente), pour ne pas répéter le même message à chaque passage
CREATE TABLE product_alert_log
(
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    product_id uuid        NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    kind       varchar(20) NOT NULL CHECK (kind IN ('ZERO_NOT_ORDERED', 'DORMANT')),
    episode_at timestamptz,
    sent_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, product_id, kind)
);
ALTER TABLE product_alert_log ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON product_alert_log
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
