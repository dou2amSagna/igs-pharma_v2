-- Produits demandés (suivi des articles demandés), cartes de visite de l'équipe, registre du courrier.

-- « + Demandé » sur une carte produit épuisée : la table des articles demandés (V4, demand_items) reçoit un suivi
-- (à commander, commandé, servi, abandonné), le nom du client et une note, pour la liste « Produits demandés ».
ALTER TABLE demand_items
    ADD COLUMN status     varchar(10) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'ORDERED', 'DONE', 'DROPPED')),
    ADD COLUMN customer   varchar(160),
    ADD COLUMN note       varchar(300),
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN updated_by varchar(160);
UPDATE demand_items SET status = 'DONE' WHERE fulfilled_at IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_demand_items_status ON demand_items (tenant_id, status, created_at DESC);

-- Carte de visite de chaque membre (thème, coordonnées affichées, QR code)
CREATE TABLE business_cards
(
    user_id    uuid PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    data       jsonb       NOT NULL DEFAULT '{}'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE business_cards ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON business_cards
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Registre du courrier (arrivée / départ) : attribution, échéance de réponse, pièce jointe
CREATE TABLE mail_register
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    number         varchar(20)  NOT NULL,
    direction      varchar(3)   NOT NULL CHECK (direction IN ('IN', 'OUT')),
    mail_date      date         NOT NULL,
    correspondent  varchar(200) NOT NULL,
    subject        varchar(300) NOT NULL,
    reference      varchar(120),
    category       varchar(60),
    channel        varchar(30),
    assigned_to    uuid,
    assigned_name  varchar(160),
    due_date       date,
    status         varchar(12)  NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'IN_PROGRESS', 'DONE', 'ARCHIVED')),
    media_id       uuid,
    notes          varchar(2000),
    created_by     varchar(160),
    created_at     timestamptz  NOT NULL DEFAULT now(),
    updated_at     timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_mail_register_tenant ON mail_register (tenant_id, mail_date DESC);
ALTER TABLE mail_register ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON mail_register
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Mon espace : demandes du personnel à la direction (attestation, réclamation sur la paie, changement d'informations...)
CREATE TABLE staff_requests
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid          NOT NULL REFERENCES tenants (id),
    user_id     uuid REFERENCES users (id) ON DELETE SET NULL,
    employee_id uuid REFERENCES employees (id) ON DELETE SET NULL,
    author_name varchar(160)  NOT NULL,
    type        varchar(60)   NOT NULL,
    body        varchar(2000) NOT NULL,
    status      varchar(12)   NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'DONE', 'REFUSED')),
    reply       varchar(2000),
    replied_by  varchar(160),
    replied_at  timestamptz,
    seen_at     timestamptz,
    created_at  timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX idx_staff_requests_tenant ON staff_requests (tenant_id, status, created_at DESC);
CREATE INDEX idx_staff_requests_user ON staff_requests (user_id, created_at DESC);
ALTER TABLE staff_requests ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON staff_requests
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Notes de service et annonces de la direction, affichées dans « Mon espace » pendant leur période
CREATE TABLE service_notes
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid          NOT NULL REFERENCES tenants (id),
    title      varchar(160)  NOT NULL,
    body       varchar(3000) NOT NULL,
    level      varchar(10)   NOT NULL DEFAULT 'info' CHECK (level IN ('info', 'warning', 'danger')),
    starts_on  date          NOT NULL DEFAULT current_date,
    ends_on    date,
    created_by varchar(160),
    created_at timestamptz   NOT NULL DEFAULT now(),
    updated_at timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX idx_service_notes_tenant ON service_notes (tenant_id, starts_on DESC);
ALTER TABLE service_notes ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON service_notes
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('STAFF_REQUEST', 'Demande d''un membre du personnel à la direction', '["IN_APP"]', false),
       ('STAFF_REQUEST_REPLY', 'Réponse de la direction à une demande du personnel', '["IN_APP"]', false),
       ('SERVICE_NOTE', 'Nouvelle note de service', '["IN_APP"]', false)
ON CONFLICT (code) DO NOTHING;

-- Audit financier : contrôles du mois marqués « vérifiés » (qui, quand, commentaire)
CREATE TABLE financial_audit_reviews
(
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    month       char(7)      NOT NULL,
    check_id    varchar(30)  NOT NULL,
    note        varchar(500),
    reviewed_by varchar(160) NOT NULL,
    reviewed_at timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, month, check_id)
);
ALTER TABLE financial_audit_reviews ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON financial_audit_reviews
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
