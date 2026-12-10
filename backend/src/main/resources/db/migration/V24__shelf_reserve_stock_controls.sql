-- Stock rayon et réserve, transferts entre les deux, contrôles de stock de la caisse (écarts).
--
-- La réserve compte des boîtes fermées rangées hors du rayon. Le stock total de l'article (somme des lots) ne change
-- jamais lors d'un transfert : seule la répartition bouge. Au rayon = stock total - réserve. La réserve ne dépasse jamais
-- le nombre de boîtes fermées en stock (elle est ramenée à ce plafond quand une vente ou une sortie le fait baisser).
-- Table séparée de products : les ventes concurrentes ne touchent pas la fiche (pas de conflit de version).

CREATE TABLE product_reserves
(
    product_id    uuid PRIMARY KEY REFERENCES products (id) ON DELETE CASCADE,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    reserve_boxes integer      NOT NULL DEFAULT 0 CHECK (reserve_boxes >= 0),
    location      varchar(120),
    shelf_min     integer CHECK (shelf_min >= 0),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    updated_by    varchar(160)
);
CREATE INDEX idx_product_reserves_tenant ON product_reserves (tenant_id);
ALTER TABLE product_reserves ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON product_reserves
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Historique des transferts rayon <-> réserve (et rangement à la réception)
CREATE TABLE reserve_transfers
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid        NOT NULL REFERENCES tenants (id),
    product_id    uuid        NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    product_name  varchar(250) NOT NULL,
    direction     varchar(20) NOT NULL CHECK (direction IN ('TO_SHELF', 'TO_RESERVE')),
    boxes         integer     NOT NULL CHECK (boxes > 0),
    shelf_after   numeric(12, 2),
    reserve_after integer,
    source        varchar(40),
    comment       varchar(300),
    user_id       uuid,
    user_name     varchar(160),
    created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_reserve_transfers_date ON reserve_transfers (tenant_id, created_at DESC);
CREATE INDEX idx_reserve_transfers_product ON reserve_transfers (product_id, created_at DESC);
ALTER TABLE reserve_transfers ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON reserve_transfers
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Contrôle de stock fait à la caisse : produits comptés au rayon (ou au total), écart avec le logiciel
CREATE TABLE stock_controls
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    number     varchar(20) NOT NULL,
    scope      varchar(10) NOT NULL CHECK (scope IN ('SHELF', 'ALL')),
    status     varchar(12) NOT NULL CHECK (status IN ('OK', 'GAP', 'DONE')),
    session_id uuid,
    user_id    uuid,
    user_name  varchar(160),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_stock_controls_date ON stock_controls (tenant_id, created_at DESC);
ALTER TABLE stock_controls ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_controls
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE stock_control_lines
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid           NOT NULL REFERENCES tenants (id),
    control_id   uuid           NOT NULL REFERENCES stock_controls (id) ON DELETE CASCADE,
    product_id   uuid           NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    product_name varchar(250)   NOT NULL,
    system_qty   numeric(12, 2) NOT NULL,
    counted_qty  numeric(12, 2) NOT NULL CHECK (counted_qty >= 0),
    diff         numeric(12, 2) NOT NULL,
    gap_value    bigint         NOT NULL DEFAULT 0,
    resolution   varchar(20) CHECK (resolution IN ('ADJUSTED', 'KEPT')),
    resolution_note varchar(300),
    resolved_by  varchar(160),
    resolved_at  timestamptz
);
CREATE INDEX idx_stock_control_lines_control ON stock_control_lines (control_id);
ALTER TABLE stock_control_lines ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_control_lines
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Mouvement interne : régularisation d'un écart constaté à la caisse (le motif garde le n° du contrôle)
INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('STOCK_CONTROL_GAP', 'Écart de stock constaté à la caisse (au titulaire)', '["IN_APP","WHATSAPP"]', false)
ON CONFLICT (code) DO NOTHING;
