-- V19 : blocage des lots (pharmacovigilance, rappels) et préparation des reprises d'un autre logiciel
-- (PillTrack, IGS v1) : référence d'origine sur les tables reprises, pour un import rejouable (delta de bascule),
-- et archive des lignes d'origine sans équivalent natif (journal d'activité, détails de caisse...).

-- ------------------------------------------------------------------ lots bloqués
ALTER TABLE batches ADD COLUMN blocked boolean NOT NULL DEFAULT false;
ALTER TABLE batches ADD COLUMN blocked_reason varchar(300);
ALTER TABLE batches ADD COLUMN blocked_at timestamptz;
ALTER TABLE batches ADD COLUMN blocked_by varchar(160);
CREATE INDEX idx_batches_blocked ON batches (tenant_id) WHERE blocked;

-- ------------------------------------------------------------------ référence d'origine (reprise)
-- Format libre « source:identifiant » (ex. « pilltrack:DSP-2026-0001 »). Unique par pharmacie : relancer
-- l'import ne crée pas de doublon, il complète ce qui manque.
ALTER TABLE sales ADD COLUMN legacy_ref varchar(80);
ALTER TABLE credit_notes ADD COLUMN legacy_ref varchar(80);
ALTER TABLE cash_sessions ADD COLUMN legacy_ref varchar(80);
ALTER TABLE customers ADD COLUMN legacy_ref varchar(80);
ALTER TABLE suppliers ADD COLUMN legacy_ref varchar(80);
ALTER TABLE purchase_orders ADD COLUMN legacy_ref varchar(80);
ALTER TABLE deliveries ADD COLUMN legacy_ref varchar(80);
ALTER TABLE supplier_invoices ADD COLUMN legacy_ref varchar(80);
ALTER TABLE supplier_payments ADD COLUMN legacy_ref varchar(80);
ALTER TABLE expenses ADD COLUMN legacy_ref varchar(80);
ALTER TABLE inventory_campaigns ADD COLUMN legacy_ref varchar(80);
ALTER TABLE customer_orders ADD COLUMN legacy_ref varchar(80);
ALTER TABLE prescribers ADD COLUMN legacy_ref varchar(80);
ALTER TABLE rx_register_entries ADD COLUMN legacy_ref varchar(80);
ALTER TABLE account_movements ADD COLUMN legacy_ref varchar(80);
ALTER TABLE batches ADD COLUMN legacy_ref varchar(80);
ALTER TABLE third_party_payers ADD COLUMN legacy_ref varchar(80);

CREATE UNIQUE INDEX ux_sales_legacy ON sales (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_credit_notes_legacy ON credit_notes (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_cash_sessions_legacy ON cash_sessions (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_customers_legacy ON customers (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_suppliers_legacy ON suppliers (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_purchase_orders_legacy ON purchase_orders (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_deliveries_legacy ON deliveries (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_supplier_invoices_legacy ON supplier_invoices (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_supplier_payments_legacy ON supplier_payments (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_expenses_legacy ON expenses (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_inventory_campaigns_legacy ON inventory_campaigns (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_customer_orders_legacy ON customer_orders (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_prescribers_legacy ON prescribers (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_rx_register_entries_legacy ON rx_register_entries (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_account_movements_legacy ON account_movements (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_batches_legacy ON batches (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;
CREATE UNIQUE INDEX ux_third_party_payers_legacy ON third_party_payers (tenant_id, legacy_ref) WHERE legacy_ref IS NOT NULL;

-- ------------------------------------------------------------------ archive d'origine
-- Lignes de l'ancien logiciel conservées telles quelles quand IGS v2 n'a pas de table équivalente
-- (journal d'activité, contrôle de caisse par canal, etc.). Consultables, jamais modifiées.
CREATE TABLE legacy_records
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    source      varchar(30)  NOT NULL,
    kind        varchar(40)  NOT NULL,
    legacy_ref  varchar(80),
    occurred_at timestamptz,
    actor       varchar(160),
    summary     varchar(500),
    data        jsonb        NOT NULL DEFAULT '{}'::jsonb,
    imported_at timestamptz  NOT NULL DEFAULT now(),
    imported_by varchar(160) NOT NULL
);
CREATE INDEX idx_legacy_records_kind ON legacy_records (tenant_id, source, kind, occurred_at);
CREATE UNIQUE INDEX ux_legacy_records_ref ON legacy_records (tenant_id, source, kind, legacy_ref) WHERE legacy_ref IS NOT NULL;
ALTER TABLE legacy_records ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON legacy_records
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- ------------------------------------------------------------------ charges récurrentes
-- Loyer, salaires, abonnements : la dépense du mois est inscrite une seule fois (table des échéances inscrites).
CREATE TABLE recurring_charges
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    label           varchar(300) NOT NULL,
    category_id     uuid         NOT NULL REFERENCES expense_categories (id),
    beneficiary     varchar(150),
    amount          bigint       NOT NULL CHECK (amount > 0),
    vat_amount      bigint       NOT NULL DEFAULT 0 CHECK (vat_amount >= 0),
    day_of_month    smallint     NOT NULL CHECK (day_of_month BETWEEN 1 AND 28),
    start_month     date         NOT NULL,
    bank_account_id uuid REFERENCES bank_accounts (id),
    active          boolean      NOT NULL DEFAULT true,
    legacy_ref      varchar(80),
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      varchar(160) NOT NULL,
    updated_at      timestamptz,
    updated_by      varchar(160)
);
CREATE INDEX idx_recurring_charges_tenant ON recurring_charges (tenant_id, active);
ALTER TABLE recurring_charges ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON recurring_charges
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE recurring_charge_runs
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    charge_id  uuid        NOT NULL REFERENCES recurring_charges (id),
    period     varchar(7)  NOT NULL,
    expense_id uuid REFERENCES expenses (id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (charge_id, period)
);
CREATE INDEX idx_recurring_charge_runs_tenant ON recurring_charge_runs (tenant_id, charge_id);
ALTER TABLE recurring_charge_runs ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON recurring_charge_runs
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
