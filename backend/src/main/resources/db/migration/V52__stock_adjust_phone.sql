-- ---------------------------------------------------------------------------------------------------------------------
-- Ajustement du stock par téléphone (Gestion des stocks › Ajuster le stock) : un responsable affiche un QR code ; le
-- téléphone qui le scanne cherche un produit, saisit ce qu'il compte au rayon et valide : le stock devient ce compte.
-- Le QR code vaut 4 h au plus et se ferme depuis le poste ; chaque ajustement est gardé (avant, après, qui, quand).
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE stock_adjust_links
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    token_hash     varchar(64)  NOT NULL UNIQUE,
    opened_by_id   uuid,
    opened_by_name varchar(160) NOT NULL,
    expires_at     timestamptz  NOT NULL,
    closed_at      timestamptz,
    closed_by      varchar(160),
    created_at     timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_stock_adjust_links_open ON stock_adjust_links (tenant_id, created_at DESC);
ALTER TABLE stock_adjust_links ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_adjust_links
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE stock_adjust_entries
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    link_id        uuid         NOT NULL REFERENCES stock_adjust_links (id) ON DELETE CASCADE,
    product_id     uuid         NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    product_name   varchar(255) NOT NULL,
    phone_name     varchar(120) NOT NULL,
    units_per_box  integer      NOT NULL DEFAULT 1,
    before_units   integer      NOT NULL,
    after_units    integer      NOT NULL CHECK (after_units >= 0),
    delta_units    integer      NOT NULL,
    reason         varchar(160) NOT NULL,
    created_at     timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_stock_adjust_entries_link ON stock_adjust_entries (link_id, created_at DESC);
ALTER TABLE stock_adjust_entries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_adjust_entries
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
