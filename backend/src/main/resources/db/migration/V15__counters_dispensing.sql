-- =====================================================================
-- V15 : comptoirs (le pharmacien prépare un panier au comptoir, le caissier l'encaisse) et file de dispensation
-- (tickets de préparation : en attente -> en préparation -> prêt -> servi).
-- =====================================================================
CREATE TABLE counters
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid        NOT NULL REFERENCES tenants (id),
    number          varchar(30) NOT NULL,
    area            varchar(60),
    capacity        integer     NOT NULL DEFAULT 1 CHECK (capacity >= 1),
    status          varchar(20) NOT NULL DEFAULT 'AVAILABLE' CHECK (status IN ('AVAILABLE', 'OCCUPIED', 'ON_HOLD', 'BILLING')),
    current_sale_id uuid REFERENCES sales (id) ON DELETE SET NULL,
    notes           varchar(300),
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
ALTER TABLE counters ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON counters
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE dispensing_tickets
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid        NOT NULL REFERENCES tenants (id),
    number         varchar(30) NOT NULL,
    sale_id        uuid REFERENCES sales (id) ON DELETE SET NULL,
    sale_number    varchar(30),
    counter_number varchar(30),
    lines          jsonb       NOT NULL DEFAULT '[]'::jsonb,
    status         varchar(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PREPARING', 'READY', 'SERVED', 'CANCELLED')),
    notes          varchar(500),
    created_at     timestamptz NOT NULL DEFAULT now(),
    created_by     varchar(160),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    updated_by     varchar(160),
    UNIQUE (tenant_id, number)
);
CREATE INDEX ix_dispensing_status ON dispensing_tickets (tenant_id, status, created_at DESC);
ALTER TABLE dispensing_tickets ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON dispensing_tickets
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
