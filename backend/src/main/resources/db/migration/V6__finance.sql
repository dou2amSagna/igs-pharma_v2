-- =====================================================================
-- IGS Pharma v2 - V6 : finance et trésorerie (phase 3)
-- dépenses (dont petites dépenses prises en caisse), comptes bancaires et
-- versements, chéquiers, factures et règlements fournisseurs, facturation
-- des tiers payants (bordereaux IPM) avec rejets, rapprochement des
-- encaissements, historique mensuel des ventes (graphiques)
-- =====================================================================

CREATE TABLE expense_categories
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id),
    code       varchar(30)  NOT NULL,
    label      varchar(100) NOT NULL,
    kind       varchar(20)  NOT NULL DEFAULT 'OPERATING'
        CHECK (kind IN ('OPERATING', 'PETTY', 'ENERGY', 'SALARY', 'TAX', 'BANK', 'OTHER')),
    active     boolean      NOT NULL DEFAULT true,
    sort_order integer      NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL DEFAULT now(),
    created_by varchar(160),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by varchar(160),
    version    bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, code)
);

CREATE TABLE bank_accounts
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    name            varchar(100) NOT NULL,
    bank_name       varchar(100) NOT NULL,
    account_number  varchar(60),
    opening_balance bigint       NOT NULL DEFAULT 0,
    opening_date    date         NOT NULL DEFAULT current_date,
    active          boolean      NOT NULL DEFAULT true,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      varchar(160),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      varchar(160),
    version         bigint       NOT NULL DEFAULT 0
);

CREATE TABLE cheque_books
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    bank_account_id uuid         NOT NULL REFERENCES bank_accounts (id),
    first_number    integer      NOT NULL,
    last_number     integer      NOT NULL CHECK (last_number >= first_number),
    received_on     date         NOT NULL DEFAULT current_date,
    active          boolean      NOT NULL DEFAULT true,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      varchar(160),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      varchar(160),
    version         bigint       NOT NULL DEFAULT 0
);

CREATE TABLE cheques
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    cheque_book_id  uuid         NOT NULL REFERENCES cheque_books (id),
    bank_account_id uuid         NOT NULL REFERENCES bank_accounts (id),
    number          integer      NOT NULL,
    issued_on       date         NOT NULL,
    beneficiary     varchar(150) NOT NULL,
    amount          bigint       NOT NULL CHECK (amount > 0),
    status          varchar(20)  NOT NULL CHECK (status IN ('ISSUED', 'CASHED', 'CANCELLED')),
    cashed_on       date,
    reason          varchar(300),
    ref_type        varchar(30),
    ref_id          uuid,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      varchar(160),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      varchar(160),
    version         bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, bank_account_id, number)
);

-- Mouvements bancaires : montant signé (+ entrée, - sortie)
CREATE TABLE bank_transactions
(
    id                  uuid PRIMARY KEY,
    tenant_id           uuid         NOT NULL REFERENCES tenants (id),
    bank_account_id     uuid         NOT NULL REFERENCES bank_accounts (id),
    operation_date      date         NOT NULL,
    type                varchar(30)  NOT NULL CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'FEE', 'TRANSFER_IN', 'TRANSFER_OUT',
        'SUPPLIER_PAYMENT', 'EXPENSE', 'PAYER_PAYMENT', 'CHEQUE')),
    deposit_kind        varchar(30) CHECK (deposit_kind IN ('RECETTE', 'RISTOURNE', 'REMBOURSEMENT_PRET', 'MISE_EN_PLACE',
        'GROUPE', 'AUTRE')),
    business_date       date,
    amount              bigint       NOT NULL,
    label               varchar(300) NOT NULL,
    receipt_number      varchar(60),
    attachment_media_id uuid REFERENCES media (id),
    cheque_id           uuid REFERENCES cheques (id),
    ref_type            varchar(30),
    ref_id              uuid,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    created_by          varchar(160)
);
CREATE INDEX idx_bank_tx_account ON bank_transactions (tenant_id, bank_account_id, operation_date);
CREATE INDEX idx_bank_tx_business ON bank_transactions (tenant_id, business_date) WHERE deposit_kind = 'RECETTE';

CREATE TABLE expenses
(
    id                  uuid PRIMARY KEY,
    tenant_id           uuid         NOT NULL REFERENCES tenants (id),
    number              varchar(30)  NOT NULL,
    expense_date        date         NOT NULL,
    category_id         uuid         NOT NULL REFERENCES expense_categories (id),
    label               varchar(300) NOT NULL,
    beneficiary         varchar(150),
    amount              bigint       NOT NULL CHECK (amount > 0),
    vat_amount          bigint       NOT NULL DEFAULT 0,
    payment_method      varchar(20)  NOT NULL CHECK (payment_method IN ('CASH', 'WAVE', 'ORANGE_MONEY', 'FREE_MONEY',
        'CARD', 'CHEQUE', 'TRANSFER')),
    paid_from           varchar(20)  NOT NULL CHECK (paid_from IN ('CASH_REGISTER', 'BANK', 'OTHER')),
    session_id          uuid REFERENCES cash_sessions (id),
    bank_account_id     uuid REFERENCES bank_accounts (id),
    cheque_id           uuid REFERENCES cheques (id),
    reference           varchar(60),
    energy_kwh          numeric(10, 2),
    attachment_media_id uuid REFERENCES media (id),
    status              varchar(20)  NOT NULL DEFAULT 'RECORDED' CHECK (status IN ('RECORDED', 'CANCELLED')),
    cancel_reason       varchar(300),
    created_at          timestamptz  NOT NULL DEFAULT now(),
    created_by          varchar(160),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    updated_by          varchar(160),
    version             bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_expenses_date ON expenses (tenant_id, expense_date);

CREATE TABLE supplier_invoices
(
    id                      uuid PRIMARY KEY,
    tenant_id               uuid         NOT NULL REFERENCES tenants (id),
    number                  varchar(30)  NOT NULL,
    supplier_id             uuid         NOT NULL REFERENCES suppliers (id),
    supplier_invoice_number varchar(60)  NOT NULL,
    invoice_date            date         NOT NULL,
    due_date                date,
    period_from             date,
    period_to               date,
    total_ht                bigint       NOT NULL DEFAULT 0,
    total_vat               bigint       NOT NULL DEFAULT 0,
    total_ttc               bigint       NOT NULL CHECK (total_ttc >= 0),
    paid_amount             bigint       NOT NULL DEFAULT 0,
    status                  varchar(20)  NOT NULL CHECK (status IN ('UNPAID', 'PARTIAL', 'PAID', 'CANCELLED')),
    delivery_ids            jsonb        NOT NULL DEFAULT '[]'::jsonb,
    deliveries_total        bigint       NOT NULL DEFAULT 0,
    opening_balance         boolean      NOT NULL DEFAULT false,
    attachment_media_id     uuid REFERENCES media (id),
    notes                   varchar(1000),
    created_at              timestamptz  NOT NULL DEFAULT now(),
    created_by              varchar(160),
    updated_at              timestamptz  NOT NULL DEFAULT now(),
    updated_by              varchar(160),
    version                 bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, number)
);
CREATE UNIQUE INDEX ux_supplier_invoice_ref ON supplier_invoices (tenant_id, supplier_id, supplier_invoice_number)
    WHERE status <> 'CANCELLED';

CREATE TABLE supplier_payments
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    supplier_id     uuid         NOT NULL REFERENCES suppliers (id),
    invoice_id      uuid REFERENCES supplier_invoices (id),
    payment_date    date         NOT NULL,
    amount          bigint       NOT NULL CHECK (amount > 0),
    method          varchar(20)  NOT NULL CHECK (method IN ('CASH', 'CHEQUE', 'TRANSFER', 'WAVE', 'ORANGE_MONEY', 'FREE_MONEY')),
    bank_account_id uuid REFERENCES bank_accounts (id),
    cheque_id       uuid REFERENCES cheques (id),
    reference       varchar(60),
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      varchar(160)
);

-- Bordereaux de facturation des tiers payants (IPM, assurances, mutuelles)
CREATE TABLE payer_invoices
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    number          varchar(30)  NOT NULL,
    payer_id        uuid         NOT NULL REFERENCES third_party_payers (id),
    period_from     date         NOT NULL,
    period_to       date         NOT NULL,
    total           bigint       NOT NULL DEFAULT 0,
    rejected_amount bigint       NOT NULL DEFAULT 0,
    paid_amount     bigint       NOT NULL DEFAULT 0,
    status          varchar(20)  NOT NULL CHECK (status IN ('DRAFT', 'SENT', 'PARTIAL', 'PAID', 'CANCELLED')),
    sent_at         timestamptz,
    notes           varchar(1000),
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      varchar(160),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      varchar(160),
    version         bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, number)
);

CREATE TABLE payer_invoice_lines
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    invoice_id      uuid         NOT NULL REFERENCES payer_invoices (id) ON DELETE CASCADE,
    sale_id         uuid         NOT NULL REFERENCES sales (id),
    sale_number     varchar(30)  NOT NULL,
    sale_date       timestamptz  NOT NULL,
    member_name     varchar(160),
    member_number   varchar(60),
    sale_total      bigint       NOT NULL,
    amount          bigint       NOT NULL,
    rejected_amount bigint       NOT NULL DEFAULT 0,
    reject_reason   varchar(300)
);
CREATE UNIQUE INDEX ux_payer_invoice_sale ON payer_invoice_lines (sale_id);

-- Rapprochement des encaissements par mode de paiement (relevés Wave, Orange Money, banque…)
CREATE TABLE payment_reconciliations
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    business_date date         NOT NULL,
    method        varchar(20)  NOT NULL,
    expected      bigint       NOT NULL,
    declared      bigint       NOT NULL,
    note          varchar(300),
    reconciled_by varchar(160),
    reconciled_at timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, business_date, method)
);

-- Historique mensuel des ventes importé (graphiques avant la mise en service)
CREATE TABLE sales_history_months
(
    tenant_id   uuid    NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid REFERENCES tenants (id),
    month       date    NOT NULL,
    revenue     bigint  NOT NULL,
    sales_count integer NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, month)
);

-- ---------------------------------------------------------------------
-- Row Level Security
-- ---------------------------------------------------------------------
DO
$$
    DECLARE
        t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY ['expense_categories','bank_accounts','cheque_books','cheques','bank_transactions',
            'expenses','supplier_invoices','supplier_payments','payer_invoices','payer_invoice_lines',
            'payment_reconciliations','sales_history_months']
            LOOP
                EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id))', t);
            END LOOP;
    END
$$;

-- Catégories de dépenses par défaut pour les pharmacies existantes
INSERT INTO expense_categories (id, tenant_id, code, label, kind, sort_order)
SELECT gen_random_uuid(), t.id, v.code, v.label, v.kind, v.sort_order
FROM tenants t
         CROSS JOIN (VALUES ('LOYER', 'Loyer', 'OPERATING', 1),
                            ('WOYOFAL', 'Électricité (recharge Woyofal)', 'ENERGY', 2),
                            ('EAU', 'Eau', 'OPERATING', 3),
                            ('TELEPHONE', 'Téléphone / internet', 'OPERATING', 4),
                            ('TRANSPORT', 'Transport / coursier', 'PETTY', 5),
                            ('FOURNITURES', 'Fournitures de bureau', 'OPERATING', 6),
                            ('ENTRETIEN', 'Entretien / nettoyage', 'OPERATING', 7),
                            ('PETITES_DEPENSES', 'Petites dépenses', 'PETTY', 8),
                            ('SALAIRES', 'Salaires et primes', 'SALARY', 9),
                            ('IMPOTS', 'Impôts et taxes', 'TAX', 10),
                            ('FRAIS_BANCAIRES', 'Frais bancaires', 'BANK', 11),
                            ('AUTRE', 'Autre', 'OTHER', 99))
    AS v(code, label, kind, sort_order);
