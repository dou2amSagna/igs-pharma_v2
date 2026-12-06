-- Comptabilité SYSCOHADA : plan comptable de la pharmacie, écritures manuelles (opérations diverses, à-nouveaux,
-- inventaire, amortissements), réglages (comptes des écritures automatiques, verrouillage) et documents officiels.
-- Les écritures automatiques (ventes, achats, caisse, banque, paie) sont calculées à la demande depuis les opérations.

CREATE TABLE chart_accounts
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id),
    code       varchar(10)  NOT NULL CHECK (code ~ '^[1-9][0-9]{2,9}$'),
    label      varchar(150) NOT NULL,
    active     boolean      NOT NULL DEFAULT true,
    created_at timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, code)
);
ALTER TABLE chart_accounts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON chart_accounts
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE accounting_settings
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL UNIQUE REFERENCES tenants (id),
    lock_date  date,
    plan       jsonb       NOT NULL DEFAULT '{}'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE accounting_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON accounting_settings
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE journal_entries
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    number        varchar(30)  NOT NULL,
    entry_date    date         NOT NULL,
    journal       varchar(4)   NOT NULL CHECK (journal IN ('VT', 'AC', 'CA', 'BQ', 'TR', 'OD', 'AN')),
    piece         varchar(60),
    total         bigint       NOT NULL CHECK (total > 0),
    cancelled     boolean      NOT NULL DEFAULT false,
    cancel_reason varchar(300),
    created_by    varchar(160) NOT NULL,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_journal_entries_date ON journal_entries (tenant_id, entry_date);
ALTER TABLE journal_entries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON journal_entries
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE journal_lines
(
    id        uuid PRIMARY KEY,
    tenant_id uuid         NOT NULL REFERENCES tenants (id),
    entry_id  uuid         NOT NULL REFERENCES journal_entries (id) ON DELETE CASCADE,
    line_no   integer      NOT NULL,
    account   varchar(10)  NOT NULL,
    label     varchar(300) NOT NULL,
    debit     bigint       NOT NULL DEFAULT 0 CHECK (debit >= 0),
    credit    bigint       NOT NULL DEFAULT 0 CHECK (credit >= 0),
    CHECK ((debit = 0) <> (credit = 0))
);
CREATE INDEX idx_journal_lines_entry ON journal_lines (tenant_id, entry_id);
ALTER TABLE journal_lines ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON journal_lines
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- une écriture enregistrée ne se modifie pas : elle s'annule (trace conservée)
CREATE FUNCTION journal_lines_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'Les lignes d''une écriture comptable ne se modifient pas : annulez l''écriture';
END;
$$;
CREATE TRIGGER journal_lines_immutable
    BEFORE UPDATE OR DELETE ON journal_lines
    FOR EACH ROW EXECUTE FUNCTION journal_lines_guard();

CREATE TABLE official_documents
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    name        varchar(150) NOT NULL,
    kind        varchar(100),
    valid_until date,
    file_url    varchar(500),
    notes       varchar(500),
    created_by  varchar(160) NOT NULL,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now()
);
ALTER TABLE official_documents ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON official_documents
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
