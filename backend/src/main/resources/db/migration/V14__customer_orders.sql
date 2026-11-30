-- =====================================================================
-- V14 : commandes clients (produits à faire venir pour un patient) avec acompte ; l'acompte est versé sur le
-- compte du client (avoir), utilisé au retrait ou rendu en espèces.
-- =====================================================================
CREATE TABLE customer_orders
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    number        varchar(30)  NOT NULL,
    customer_id   uuid         NOT NULL REFERENCES customers (id),
    customer_name varchar(160) NOT NULL,
    phone         varchar(40),
    lines         jsonb        NOT NULL DEFAULT '[]'::jsonb,
    total         bigint       NOT NULL DEFAULT 0 CHECK (total >= 0),
    deposit       bigint       NOT NULL DEFAULT 0 CHECK (deposit >= 0),
    status        varchar(20)  NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'AVAILABLE', 'NOTIFIED', 'COLLECTED', 'CANCELLED')),
    sale_id       uuid REFERENCES sales (id),
    notified_at   timestamptz,
    notes         varchar(500),
    cancel_reason varchar(300),
    created_at    timestamptz  NOT NULL DEFAULT now(),
    created_by    varchar(160),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
CREATE INDEX ix_customer_orders_status ON customer_orders (tenant_id, status, created_at DESC);
CREATE INDEX ix_customer_orders_customer ON customer_orders (customer_id);
ALTER TABLE customer_orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON customer_orders
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
