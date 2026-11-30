-- =====================================================================
-- V16 : espace RH (socle) — dossiers du personnel, jours fériés, planning (horaires, besoins, publications,
-- demandes de changement), réglages RH, et préférences de notification (mail, WhatsApp).
-- =====================================================================

-- Dossier du personnel. Un salarié n'a pas forcément de compte (gardien, ménage) : user_id facultatif.
CREATE TABLE employees
(
    id                  uuid PRIMARY KEY,
    tenant_id           uuid           NOT NULL REFERENCES tenants (id),
    matricule           varchar(30),
    first_name          varchar(80)    NOT NULL DEFAULT '',
    last_name           varchar(80)    NOT NULL DEFAULT '',
    gender              varchar(10),
    birth_date          date,
    birth_place         varchar(100),
    nationality         varchar(60)             DEFAULT 'Sénégalaise',
    id_number           varchar(40),
    phone               varchar(40),
    email               varchar(160),
    address             varchar(300),
    emergency_contact   varchar(200),
    position            varchar(100),
    department          varchar(100),
    category            varchar(60),
    emp_category        varchar(30)             DEFAULT 'Employé',
    qualification       varchar(150),
    ordre_no            varchar(40),
    is_pharmacist       boolean        NOT NULL DEFAULT false,
    hire_date           date,
    trial_end           date,
    contract_type       varchar(20)    NOT NULL DEFAULT 'CDI',
    contract_end        date,
    status              varchar(20)    NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'EXITED', 'DELETED')),
    exit_date           date,
    exit_reason         varchar(300),
    base_salary         bigint         NOT NULL DEFAULT 0 CHECK (base_salary >= 0),
    sursalaire          bigint         NOT NULL DEFAULT 0,
    transport_allowance bigint         NOT NULL DEFAULT 0,
    housing_allowance   bigint         NOT NULL DEFAULT 0,
    other_allowances    jsonb          NOT NULL DEFAULT '[]'::jsonb,
    min_category_salary bigint         NOT NULL DEFAULT 0,
    marital_status      varchar(30)             DEFAULT 'Célibataire',
    children            integer        NOT NULL DEFAULT 0,
    spouse_works        boolean        NOT NULL DEFAULT false,
    parts               numeric(4, 1)  NOT NULL DEFAULT 0,
    is_cadre            boolean        NOT NULL DEFAULT false,
    is_foreign          boolean        NOT NULL DEFAULT false,
    ipm_member          boolean        NOT NULL DEFAULT true,
    ipres_no            varchar(40),
    css_no              varchar(40),
    payment_method      varchar(30)             DEFAULT 'Virement',
    payment_account     varchar(100),
    savings_monthly     bigint         NOT NULL DEFAULT 0,
    work_hours_week     numeric(5, 2)  NOT NULL DEFAULT 40,
    planning_posts      jsonb          NOT NULL DEFAULT '["Officine"]'::jsonb,
    week_template       jsonb          NOT NULL DEFAULT '{}'::jsonb,
    availability        jsonb          NOT NULL DEFAULT '{}'::jsonb,
    documents           jsonb          NOT NULL DEFAULT '[]'::jsonb,
    leave_days_taken0   numeric(6, 2)  NOT NULL DEFAULT 0,
    user_id             uuid REFERENCES users (id),
    notify_email        boolean        NOT NULL DEFAULT true,
    notify_whatsapp     boolean        NOT NULL DEFAULT true,
    notes               varchar(1000),
    created_at          timestamptz    NOT NULL DEFAULT now(),
    updated_at          timestamptz    NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_employees_user ON employees (tenant_id, user_id) WHERE user_id IS NOT NULL;
CREATE INDEX ix_employees_status ON employees (tenant_id, status);
ALTER TABLE employees ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON employees
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Jours fériés : légaux calculés par l'application ; fêtes annoncées / confirmées enregistrées ici
CREATE TABLE holidays
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id),
    date       date         NOT NULL,
    name       varchar(120) NOT NULL,
    kind       varchar(20)  NOT NULL DEFAULT 'ANNOUNCED' CHECK (kind IN ('LEGAL', 'ANNOUNCED', 'REMOVED')),
    created_by varchar(160),
    created_at timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, date, name)
);
ALTER TABLE holidays ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON holidays
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Horaires du planning (brouillon de travail ; la version vue par le personnel est la dernière publication)
CREATE TABLE schedules
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL REFERENCES tenants (id),
    employee_id uuid        NOT NULL REFERENCES employees (id),
    date        date        NOT NULL,
    start_time  time        NOT NULL,
    end_time    time        NOT NULL,
    guard       boolean     NOT NULL DEFAULT false,
    post        varchar(30) NOT NULL DEFAULT 'Officine'
);
CREATE INDEX ix_schedules_date ON schedules (tenant_id, date);
CREATE INDEX ix_schedules_employee ON schedules (employee_id, date);
ALTER TABLE schedules ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON schedules
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Publications du planning : instantané de la période, envoyé au personnel (mail, WhatsApp, notification)
CREATE TABLE planning_publications
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid        NOT NULL REFERENCES tenants (id),
    period_from  date        NOT NULL,
    period_to    date        NOT NULL,
    version      integer     NOT NULL,
    rows         jsonb       NOT NULL DEFAULT '[]'::jsonb,
    message      varchar(1000),
    changed      jsonb       NOT NULL DEFAULT '[]'::jsonb,
    emails_sent  integer     NOT NULL DEFAULT 0,
    published_at timestamptz NOT NULL DEFAULT now(),
    published_by varchar(160)
);
CREATE INDEX ix_planning_publications_period ON planning_publications (tenant_id, period_from, period_to);
ALTER TABLE planning_publications ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON planning_publications
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Demandes de changement du personnel (échange, absence, préférence) sur le planning publié
CREATE TABLE planning_requests
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    employee_id   uuid         NOT NULL REFERENCES employees (id),
    date          date,
    kind          varchar(20)  NOT NULL DEFAULT 'CHANGE' CHECK (kind IN ('CHANGE', 'SWAP', 'OFF', 'PREFERENCE')),
    message       varchar(500) NOT NULL,
    status        varchar(20)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACCEPTED', 'REFUSED')),
    answer        varchar(500),
    decided_by    varchar(160),
    decided_at    timestamptz,
    created_at    timestamptz  NOT NULL DEFAULT now()
);
ALTER TABLE planning_requests ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON planning_requests
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Réglages RH de la pharmacie (besoins du planning, heures d'ouverture, notifications, paie…)
CREATE TABLE hr_settings
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL UNIQUE REFERENCES tenants (id),
    planning_needs jsonb       NOT NULL DEFAULT '[]'::jsonb,
    opening_hours jsonb        NOT NULL DEFAULT '{}'::jsonb,
    notify_email  boolean      NOT NULL DEFAULT true,
    notify_whatsapp boolean    NOT NULL DEFAULT true,
    leave_alert_threshold integer NOT NULL DEFAULT 30,
    payroll_params jsonb       NOT NULL DEFAULT '{}'::jsonb,
    updated_at    timestamptz  NOT NULL DEFAULT now()
);
ALTER TABLE hr_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON hr_settings
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
