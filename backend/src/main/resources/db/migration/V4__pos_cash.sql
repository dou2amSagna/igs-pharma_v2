-- =====================================================================
-- IGS Pharma v2 - V4 : caisse (phase 2)
-- sessions de caisse par équipe, comptage billets / pièces, relevés, clients
-- et comptes (bons / moratoires), tiers payant (IPM, assurances, mutuelles),
-- ventes (normales, hors visa, proformas, en attente), paiements multiples,
-- avoirs, articles demandés, numérotation des documents
-- =====================================================================

-- Numérotation des documents par pharmacie, type et année
CREATE TABLE document_sequences
(
    tenant_id  uuid        NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid REFERENCES tenants (id),
    doc_type   varchar(10) NOT NULL,
    year       integer     NOT NULL,
    last_value bigint      NOT NULL,
    PRIMARY KEY (tenant_id, doc_type, year)
);

-- ---------------------------------------------------------------------
-- Relevés (températures, humidité, compteur Woyofal…)
-- ---------------------------------------------------------------------
CREATE TABLE reading_types
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid         NOT NULL REFERENCES tenants (id),
    code               varchar(30)  NOT NULL,
    label              varchar(100) NOT NULL,
    unit               varchar(20)  NOT NULL,
    min_value          numeric(10, 2),
    max_value          numeric(10, 2),
    required_at_close  boolean      NOT NULL DEFAULT false,
    active             boolean      NOT NULL DEFAULT true,
    sort_order         integer      NOT NULL DEFAULT 0,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    created_by         varchar(160),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    updated_by         varchar(160),
    version            bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, code)
);

-- ---------------------------------------------------------------------
-- Sessions de caisse
-- ---------------------------------------------------------------------
CREATE TABLE cash_sessions
(
    id                uuid PRIMARY KEY,
    tenant_id         uuid         NOT NULL REFERENCES tenants (id),
    number            varchar(30)  NOT NULL,
    team              varchar(20),
    cashier_id        uuid         NOT NULL REFERENCES users (id),
    cashier_name      varchar(160) NOT NULL,
    device_id         uuid,
    status            varchar(20)  NOT NULL CHECK (status IN ('OPEN', 'CLOSED', 'VALIDATED')),
    opened_at         timestamptz  NOT NULL,
    closed_at         timestamptz,
    validated_at      timestamptz,
    validated_by      varchar(160),
    opening_float     bigint       NOT NULL DEFAULT 0,
    expected_cash     bigint,
    counted_cash      bigint,
    cash_difference   bigint,
    difference_reason varchar(500),
    notes             varchar(1000),
    summary           jsonb,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    created_by        varchar(160),
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    updated_by        varchar(160),
    version           bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, number)
);
CREATE UNIQUE INDEX ux_cash_session_open_per_cashier ON cash_sessions (tenant_id, cashier_id) WHERE status = 'OPEN';
CREATE INDEX idx_cash_sessions_dates ON cash_sessions (tenant_id, opened_at DESC);

CREATE TABLE cash_counts
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id),
    session_id uuid         NOT NULL REFERENCES cash_sessions (id) ON DELETE CASCADE,
    kind       varchar(10)  NOT NULL CHECK (kind IN ('OPENING', 'CLOSING')),
    total      bigint       NOT NULL,
    lines      jsonb        NOT NULL,
    counted_by varchar(160),
    counted_at timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (session_id, kind)
);

CREATE TABLE cash_movements
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    session_id  uuid         NOT NULL REFERENCES cash_sessions (id),
    type        varchar(20)  NOT NULL CHECK (type IN ('CASH_IN', 'CASH_OUT')),
    amount      bigint       NOT NULL CHECK (amount > 0),
    reason      varchar(300) NOT NULL,
    user_name   varchar(160),
    created_at  timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE readings
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid          NOT NULL REFERENCES tenants (id),
    type_id      uuid          NOT NULL REFERENCES reading_types (id),
    value        numeric(12, 2) NOT NULL,
    out_of_range boolean       NOT NULL DEFAULT false,
    session_id   uuid REFERENCES cash_sessions (id),
    comment      varchar(300),
    recorded_by  varchar(160),
    recorded_at  timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX idx_readings_type_date ON readings (tenant_id, type_id, recorded_at DESC);

-- ---------------------------------------------------------------------
-- Clients, tiers payant, comptes
-- ---------------------------------------------------------------------
CREATE TABLE customers
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    code         varchar(30),
    name         varchar(160) NOT NULL,
    phone        varchar(40),
    whatsapp     varchar(40),
    email        varchar(160),
    address      varchar(300),
    kind         varchar(20)  NOT NULL DEFAULT 'INDIVIDUAL' CHECK (kind IN ('INDIVIDUAL', 'COMPANY')),
    credit_limit bigint       NOT NULL DEFAULT 0,
    active       boolean      NOT NULL DEFAULT true,
    notes        varchar(1000),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    created_by   varchar(160),
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    updated_by   varchar(160),
    version      bigint       NOT NULL DEFAULT 0
);
CREATE INDEX idx_customers_name_trgm ON customers USING gin (name gin_trgm_ops);
CREATE INDEX idx_customers_phone ON customers (tenant_id, phone);

CREATE TABLE third_party_payers
(
    id                   uuid PRIMARY KEY,
    tenant_id            uuid         NOT NULL REFERENCES tenants (id),
    name                 varchar(160) NOT NULL,
    short_name           varchar(40),
    kind                 varchar(20)  NOT NULL CHECK (kind IN ('IPM', 'ASSURANCE', 'MUTUELLE', 'ENTREPRISE')),
    default_coverage_pct numeric(5, 2) NOT NULL DEFAULT 80 CHECK (default_coverage_pct BETWEEN 0 AND 100),
    phone                varchar(40),
    email                varchar(160),
    address              varchar(300),
    active               boolean      NOT NULL DEFAULT true,
    created_at           timestamptz  NOT NULL DEFAULT now(),
    created_by           varchar(160),
    updated_at           timestamptz  NOT NULL DEFAULT now(),
    updated_by           varchar(160),
    version              bigint       NOT NULL DEFAULT 0
);

CREATE TABLE payer_members
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    payer_id      uuid         NOT NULL REFERENCES third_party_payers (id),
    customer_id   uuid REFERENCES customers (id),
    name          varchar(160) NOT NULL,
    member_number varchar(60)  NOT NULL,
    family_code   varchar(60),
    coverage_pct  numeric(5, 2) CHECK (coverage_pct BETWEEN 0 AND 100),
    valid_until   date,
    active        boolean      NOT NULL DEFAULT true,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    created_by    varchar(160),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    updated_by    varchar(160),
    version       bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, payer_id, member_number)
);

-- Mouvements de compte : CHARGE (dû augmente), PAYMENT (règlement), CREDIT (avoir), ADJUSTMENT
CREATE TABLE account_movements
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    account_type   varchar(20)  NOT NULL CHECK (account_type IN ('CUSTOMER', 'PAYER')),
    account_id     uuid         NOT NULL,
    type           varchar(20)  NOT NULL CHECK (type IN ('CHARGE', 'PAYMENT', 'CREDIT', 'ADJUSTMENT')),
    amount         bigint       NOT NULL,
    method         varchar(20),
    reference      varchar(100),
    sale_id        uuid,
    session_id     uuid,
    comment        varchar(300),
    user_name      varchar(160),
    created_at     timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_account_movements_account ON account_movements (tenant_id, account_type, account_id, created_at);

-- ---------------------------------------------------------------------
-- Ventes
-- ---------------------------------------------------------------------
CREATE TABLE sales
(
    id                      uuid PRIMARY KEY,
    tenant_id               uuid         NOT NULL REFERENCES tenants (id),
    number                  varchar(30),
    kind                    varchar(10)  NOT NULL CHECK (kind IN ('SALE', 'VISA', 'QUOTE')),
    status                  varchar(20)  NOT NULL CHECK (status IN ('HELD', 'COMPLETED', 'VOIDED', 'QUOTE', 'CONVERTED')),
    order_type              varchar(20)  NOT NULL DEFAULT 'DIRECT',
    session_id              uuid REFERENCES cash_sessions (id),
    team                    varchar(20),
    cashier_id              uuid,
    cashier_name            varchar(160),
    customer_id             uuid REFERENCES customers (id),
    customer_name           varchar(160),
    customer_phone          varchar(40),
    payer_id                uuid REFERENCES third_party_payers (id),
    member_id               uuid REFERENCES payer_members (id),
    coverage_pct            numeric(5, 2),
    subtotal                bigint       NOT NULL DEFAULT 0,
    discount_total          bigint       NOT NULL DEFAULT 0,
    total                   bigint       NOT NULL DEFAULT 0,
    payer_amount            bigint       NOT NULL DEFAULT 0,
    patient_amount          bigint       NOT NULL DEFAULT 0,
    paid_amount             bigint       NOT NULL DEFAULT 0,
    cash_tendered           bigint,
    change_amount           bigint       NOT NULL DEFAULT 0,
    cost_total              bigint       NOT NULL DEFAULT 0,
    rx_required             boolean      NOT NULL DEFAULT false,
    prescription_number     varchar(60),
    prescriber              varchar(160),
    prescription_checked_by varchar(160),
    discount_approved_by    varchar(160),
    notes                   varchar(1000),
    quote_id                uuid,
    void_reason             varchar(300),
    voided_by               varchar(160),
    voided_at               timestamptz,
    client_uuid             uuid,
    device_id               uuid,
    completed_at            timestamptz,
    valid_until             date,
    created_at              timestamptz  NOT NULL DEFAULT now(),
    created_by              varchar(160),
    updated_at              timestamptz  NOT NULL DEFAULT now(),
    updated_by              varchar(160),
    version                 bigint       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_sales_number ON sales (tenant_id, number) WHERE number IS NOT NULL;
CREATE UNIQUE INDEX ux_sales_client_uuid ON sales (tenant_id, client_uuid) WHERE client_uuid IS NOT NULL;
CREATE INDEX idx_sales_session ON sales (session_id);
CREATE INDEX idx_sales_completed ON sales (tenant_id, completed_at DESC);
CREATE INDEX idx_sales_status ON sales (tenant_id, status);

CREATE TABLE sale_lines
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid          NOT NULL REFERENCES tenants (id),
    sale_id         uuid          NOT NULL REFERENCES sales (id) ON DELETE CASCADE,
    line_no         integer       NOT NULL,
    product_id      uuid REFERENCES products (id),
    label           varchar(250)  NOT NULL,
    mode            varchar(10)   NOT NULL CHECK (mode IN ('BOX', 'UNIT')),
    quantity        integer       NOT NULL CHECK (quantity > 0),
    unit_price      bigint        NOT NULL CHECK (unit_price >= 0),
    discount_amount bigint        NOT NULL DEFAULT 0,
    line_total      bigint        NOT NULL,
    vat_rate        numeric(5, 2) NOT NULL DEFAULT 0,
    unit_cost       bigint        NOT NULL DEFAULT 0,
    rx_required     boolean       NOT NULL DEFAULT false,
    returned_qty    integer       NOT NULL DEFAULT 0,
    allocations     jsonb         NOT NULL DEFAULT '[]'::jsonb
);
CREATE INDEX idx_sale_lines_sale ON sale_lines (sale_id);
CREATE INDEX idx_sale_lines_product ON sale_lines (tenant_id, product_id);

CREATE TABLE sale_payments
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL REFERENCES tenants (id),
    sale_id     uuid        NOT NULL REFERENCES sales (id) ON DELETE CASCADE,
    method      varchar(20) NOT NULL CHECK (method IN
        ('CASH', 'WAVE', 'ORANGE_MONEY', 'FREE_MONEY', 'CARD', 'CHEQUE', 'TRANSFER', 'CREDIT', 'THIRD_PARTY')),
    amount      bigint      NOT NULL CHECK (amount > 0),
    reference   varchar(100),
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_sale_payments_sale ON sale_payments (sale_id);

-- Avoirs (retours clients)
CREATE TABLE credit_notes
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    number        varchar(30)  NOT NULL,
    sale_id       uuid         NOT NULL REFERENCES sales (id),
    session_id    uuid REFERENCES cash_sessions (id),
    reason        varchar(300) NOT NULL,
    total         bigint       NOT NULL,
    refund_method varchar(20)  NOT NULL,
    restocked     boolean      NOT NULL,
    lines         jsonb        NOT NULL,
    created_by    varchar(160),
    created_at    timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);

-- Articles demandés non disponibles (conseil / ordonnance)
CREATE TABLE demand_items
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    product_id     uuid REFERENCES products (id),
    label          varchar(250) NOT NULL,
    origin         varchar(20)  NOT NULL CHECK (origin IN ('CONSEIL', 'ORDONNANCE')),
    quantity       integer      NOT NULL DEFAULT 1,
    customer_phone varchar(40),
    created_by     varchar(160),
    created_at     timestamptz  NOT NULL DEFAULT now(),
    fulfilled_at   timestamptz
);

-- ---------------------------------------------------------------------
-- Row Level Security
-- ---------------------------------------------------------------------
DO
$$
    DECLARE
        t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY ['document_sequences','reading_types','cash_sessions','cash_counts','cash_movements',
            'readings','customers','third_party_payers','payer_members','account_movements','sales','sale_lines',
            'sale_payments','credit_notes','demand_items']
            LOOP
                EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id))', t);
            END LOOP;
    END
$$;

-- Types de relevés par défaut pour les pharmacies existantes
INSERT INTO reading_types (id, tenant_id, code, label, unit, min_value, max_value, required_at_close, sort_order)
SELECT gen_random_uuid(), t.id, v.code, v.label, v.unit, v.min_value, v.max_value, v.required, v.sort_order
FROM tenants t
         CROSS JOIN (VALUES ('TEMP_SALLE', 'Température salle de vente', '°C', 15.00, 25.00, true, 1),
                            ('TEMP_FRIGO', 'Température frigo', '°C', 2.00, 8.00, true, 2),
                            ('HUMIDITE', 'Humidité', '%', 30.00, 65.00, false, 3),
                            ('WOYOFAL', 'Compteur Woyofal (kWh restants)', 'kWh', NULL, NULL, true, 4))
    AS v(code, label, unit, min_value, max_value, required, sort_order);

-- Nouveaux types de messages
INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('READING_OUT_OF_RANGE', 'Relevé hors plage (température, humidité)', '["IN_APP","PUSH"]', false),
       ('CREDIT_LIMIT_EXCEEDED', 'Plafond de crédit client dépassé', '["IN_APP"]', false)
ON CONFLICT DO NOTHING;
