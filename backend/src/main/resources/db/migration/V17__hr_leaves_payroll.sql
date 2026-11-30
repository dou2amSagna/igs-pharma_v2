-- Espace RH, lots 3 et 4 : congés et absences, avances et épargne, corrections de pointage, contrats de travail,
-- paie (bulletins, validation, paiements, déclarations). Montants en FCFA entiers.

-- types de contrat du Code du travail (libellés plus longs)
ALTER TABLE employees ALTER COLUMN contract_type TYPE varchar(40);

-- ------------------------------------------------------------------ congés et absences
CREATE TABLE hr_leaves
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid          NOT NULL REFERENCES tenants (id),
    number        varchar(30)   NOT NULL,
    employee_id   uuid          NOT NULL REFERENCES employees (id),
    type          varchar(60)   NOT NULL,
    date_from     date          NOT NULL,
    date_to       date          NOT NULL CHECK (date_to >= date_from),
    days          numeric(6, 2) NOT NULL DEFAULT 0,
    paid          boolean       NOT NULL DEFAULT true,
    status        varchar(20)   NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REFUSED', 'CANCELLED')),
    reason        varchar(500),
    self_request  boolean       NOT NULL DEFAULT false,
    decided_by    varchar(160),
    decided_at    timestamptz,
    decision_note varchar(500),
    removed_schedules integer   NOT NULL DEFAULT 0,
    created_by    varchar(160)  NOT NULL,
    created_at    timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_hr_leaves_emp ON hr_leaves (tenant_id, employee_id, date_from);
ALTER TABLE hr_leaves ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON hr_leaves
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- ------------------------------------------------------------------ paie
CREATE TABLE pay_runs
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    period         varchar(7)   NOT NULL,
    status         varchar(20)  NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'VALIDATED', 'PAID')),
    total_gross    bigint       NOT NULL DEFAULT 0,
    total_net      bigint       NOT NULL DEFAULT 0,
    total_employer bigint       NOT NULL DEFAULT 0,
    expense_id     uuid,
    pay_date       date,
    created_by     varchar(160) NOT NULL,
    created_at     timestamptz  NOT NULL DEFAULT now(),
    validated_by   varchar(160),
    validated_at   timestamptz,
    paid_at        timestamptz,
    reopen_reason  varchar(500),
    UNIQUE (tenant_id, period)
);
ALTER TABLE pay_runs ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON pay_runs
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE payslips
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    number         varchar(30)  NOT NULL,
    run_id         uuid         NOT NULL REFERENCES pay_runs (id) ON DELETE CASCADE,
    period         varchar(7)   NOT NULL,
    employee_id    uuid         NOT NULL REFERENCES employees (id),
    employee_name  varchar(170) NOT NULL,
    vars           jsonb        NOT NULL DEFAULT '{}'::jsonb,
    result         jsonb        NOT NULL DEFAULT '{}'::jsonb,
    gross          bigint       NOT NULL DEFAULT 0,
    net            bigint       NOT NULL DEFAULT 0,
    net_to_pay     bigint       NOT NULL DEFAULT 0,
    employer_cost  bigint       NOT NULL DEFAULT 0,
    note           varchar(500),
    updated_at     timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number),
    UNIQUE (run_id, employee_id)
);
CREATE INDEX idx_payslips_emp ON payslips (tenant_id, employee_id, period);
ALTER TABLE payslips ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payslips
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- argent qui sort pour le personnel : caisse ouverte (espèces), compte de trésorerie, ou hors caisse (Wave, OM…)
CREATE TABLE pay_payments
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    run_id          uuid         NOT NULL REFERENCES pay_runs (id),
    kind            varchar(20)  NOT NULL CHECK (kind IN ('SALARY', 'ORGANISM')),
    slip_id         uuid REFERENCES payslips (id),
    organism        varchar(10) CHECK (organism IN ('IPRES', 'CSS', 'IPM', 'DGID')),
    amount          bigint       NOT NULL CHECK (amount > 0),
    pay_date        date         NOT NULL,
    reference       varchar(100),
    source          varchar(20)  NOT NULL CHECK (source IN ('CASH_REGISTER', 'BANK', 'OTHER')),
    bank_account_id uuid,
    session_id      uuid,
    cancelled       boolean      NOT NULL DEFAULT false,
    cancel_reason   varchar(500),
    created_by      varchar(160) NOT NULL,
    created_at      timestamptz  NOT NULL DEFAULT now()
);
ALTER TABLE pay_payments ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON pay_payments
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- ------------------------------------------------------------------ avances et épargne
CREATE TABLE hr_advances
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    number          varchar(30)  NOT NULL,
    employee_id     uuid         NOT NULL REFERENCES employees (id),
    amount          bigint       NOT NULL CHECK (amount > 0),
    reason          varchar(500),
    status          varchar(20)  NOT NULL DEFAULT 'REQUESTED' CHECK (status IN ('REQUESTED', 'PAID', 'REFUSED', 'CANCELLED')),
    self_request    boolean      NOT NULL DEFAULT false,
    paid_date       date,
    source          varchar(20) CHECK (source IN ('CASH_REGISTER', 'BANK', 'OTHER')),
    bank_account_id uuid,
    session_id      uuid,
    slip_id         uuid REFERENCES payslips (id) ON DELETE SET NULL,
    decided_by      varchar(160),
    note            varchar(500),
    created_by      varchar(160) NOT NULL,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
ALTER TABLE hr_advances ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON hr_advances
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE hr_savings
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    employee_id     uuid         NOT NULL REFERENCES employees (id),
    move_date       date         NOT NULL,
    kind            varchar(10)  NOT NULL CHECK (kind IN ('DEPOSIT', 'WITHDRAW')),
    amount          bigint       NOT NULL CHECK (amount > 0),
    slip_id         uuid REFERENCES payslips (id) ON DELETE SET NULL,
    source          varchar(20) CHECK (source IN ('CASH_REGISTER', 'BANK', 'OTHER')),
    bank_account_id uuid,
    session_id      uuid,
    cancelled       boolean      NOT NULL DEFAULT false,
    cancel_reason   varchar(500),
    created_by      varchar(160) NOT NULL,
    created_at      timestamptz  NOT NULL DEFAULT now()
);
ALTER TABLE hr_savings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON hr_savings
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- ------------------------------------------------------------------ pointages vus par la RH
-- Les pointages QR (attendance_records) ne sont jamais modifiés : la RH ajoute, corrige, écarte ou vérifie ici.
CREATE TABLE hr_punch_marks
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    employee_id uuid         NOT NULL REFERENCES employees (id),
    action      varchar(10)  NOT NULL CHECK (action IN ('ADD', 'EDIT', 'VOID', 'VERIFY')),
    target_id   uuid,
    kind        varchar(3) CHECK (kind IN ('IN', 'OUT')),
    recorded_at timestamptz,
    reason      varchar(500),
    created_by  varchar(160) NOT NULL,
    created_at  timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_hr_punch_marks ON hr_punch_marks (tenant_id, employee_id, created_at);
ALTER TABLE hr_punch_marks ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON hr_punch_marks
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- ------------------------------------------------------------------ contrats de travail
CREATE TABLE employee_contracts
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    number      varchar(30)  NOT NULL,
    employee_id uuid         NOT NULL REFERENCES employees (id),
    kind        varchar(20)  NOT NULL DEFAULT 'initial' CHECK (kind IN ('initial', 'renewal', 'prolongation', 'amendment')),
    parent_id   uuid REFERENCES employee_contracts (id),
    type        varchar(40)  NOT NULL,
    start_date  date         NOT NULL,
    end_date    date,
    status      varchar(20)  NOT NULL DEFAULT 'Brouillon' CHECK (status IN ('Brouillon', 'Signé', 'Déposé', 'Visé', 'Terminé', 'Annulé')),
    data        jsonb        NOT NULL DEFAULT '{}'::jsonb,
    created_by  varchar(160) NOT NULL,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_employee_contracts ON employee_contracts (tenant_id, employee_id, start_date);
ALTER TABLE employee_contracts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON employee_contracts
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
