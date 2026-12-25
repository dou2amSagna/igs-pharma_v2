-- ---------------------------------------------------------------------------------------------------------------------
-- Documents commerciaux de DIXIT Groupe (console › Commercial) : devis proforma pour les nouvelles pharmacies, factures
-- (adhésion, matériel, abonnement), factures de mensualité des pharmacies connectées, relances de paiement, mises en
-- demeure et contrats remplis par questionnaire. La pharmacie retrouve dans Administration › Abonnement IGS Pharma ses
-- factures, relances et mises en demeure (lecture seule, isolée par la RLS ; un prospect n'a pas encore de tenant_id).
-- ---------------------------------------------------------------------------------------------------------------------

-- Réglages (une seule ligne) : émetteur et moyens de paiement, tarifs de référence, délai avant relance.
CREATE TABLE commercial_settings
(
    id         smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    issuer     jsonb        NOT NULL DEFAULT '{}'::jsonb,
    prices     jsonb        NOT NULL DEFAULT '{}'::jsonb,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by varchar(160)
);
INSERT INTO commercial_settings (id) VALUES (1);

-- Numérotation par type et par année : PF (devis proforma), FA (facture), RL (relance), MD (mise en demeure), CT (contrat).
CREATE TABLE commercial_counters
(
    kind varchar(2) NOT NULL CHECK (kind IN ('PF', 'FA', 'RL', 'MD', 'CT')),
    year integer    NOT NULL,
    last integer    NOT NULL DEFAULT 0 CHECK (last >= 0),
    PRIMARY KEY (kind, year)
);

CREATE TABLE commercial_documents
(
    id            uuid PRIMARY KEY,
    -- pharmacie déjà connectée ; vide pour une nouvelle pharmacie (client décrit dans client)
    tenant_id     uuid REFERENCES tenants (id),
    kind          varchar(20)  NOT NULL CHECK (kind IN ('QUOTE', 'INVOICE', 'REMINDER', 'FORMAL_NOTICE', 'CONTRACT')),
    number        varchar(30)  NOT NULL UNIQUE,
    -- ISSUED : établi ; SENT : envoyé par e-mail ; ACCEPTED : devis transformé en facture ; PARTIAL / PAID : facture
    -- réglée en partie / entièrement ; CANCELLED : annulé (motif gardé)
    status        varchar(20)  NOT NULL DEFAULT 'ISSUED'
        CHECK (status IN ('ISSUED', 'SENT', 'ACCEPTED', 'PARTIAL', 'PAID', 'CANCELLED')),
    -- MANUAL : saisi ; QUOTE : facture issue d'un devis ; MONTHLY : mensualité ; PAYMENT : paiement d'abonnement encaissé
    origin        varchar(20)  NOT NULL DEFAULT 'MANUAL' CHECK (origin IN ('MANUAL', 'QUOTE', 'MONTHLY', 'PAYMENT')),
    issue_date    date         NOT NULL,
    due_date      date,
    -- période d'abonnement couverte par une facture
    period_start  date,
    period_end    date,
    -- facture -> devis d'origine ; relance / mise en demeure -> première facture visée ; mise en demeure -> relance
    ref_id        uuid REFERENCES commercial_documents (id),
    client        jsonb        NOT NULL DEFAULT '{}'::jsonb,
    -- saisie d'origine : offre (devis, facture), factures visées (lettres), réponses du questionnaire (contrat)
    content       jsonb        NOT NULL DEFAULT '{}'::jsonb,
    -- lignes figées au moment de l'émission : [{ group, items: [{ label, detail, q, unit, pu }] }]
    lines         jsonb        NOT NULL DEFAULT '[]'::jsonb,
    -- émetteur au moment de l'émission (un changement de coordonnées ne modifie pas les documents déjà faits)
    issuer        jsonb        NOT NULL DEFAULT '{}'::jsonb,
    object        varchar(300),
    subtotal      bigint       NOT NULL DEFAULT 0,
    discount      bigint       NOT NULL DEFAULT 0,
    vat_rate      numeric(5, 2) NOT NULL DEFAULT 0,
    vat           bigint       NOT NULL DEFAULT 0,
    total         bigint       NOT NULL DEFAULT 0,
    paid          bigint       NOT NULL DEFAULT 0,
    cancel_reason varchar(300),
    sent_at       timestamptz,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    created_by    varchar(160),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    updated_by    varchar(160)
);
CREATE INDEX idx_commercial_documents_tenant ON commercial_documents (tenant_id, kind, issue_date DESC);
CREATE INDEX idx_commercial_documents_kind ON commercial_documents (kind, status, issue_date DESC);
CREATE INDEX idx_commercial_documents_ref ON commercial_documents (ref_id) WHERE ref_id IS NOT NULL;
-- une seule mensualité par pharmacie et par mois
CREATE UNIQUE INDEX uq_commercial_monthly ON commercial_documents (tenant_id, period_start)
    WHERE origin = 'MONTHLY' AND status <> 'CANCELLED';
ALTER TABLE commercial_documents ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON commercial_documents
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE commercial_payments
(
    id          uuid PRIMARY KEY,
    document_id uuid         NOT NULL REFERENCES commercial_documents (id),
    tenant_id   uuid REFERENCES tenants (id),
    amount      bigint       NOT NULL CHECK (amount > 0),
    paid_on     date         NOT NULL,
    method      varchar(30)  NOT NULL,
    reference   varchar(120),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    created_by  varchar(160)
);
CREATE INDEX idx_commercial_payments_document ON commercial_payments (document_id);
ALTER TABLE commercial_payments ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON commercial_payments
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Envois par e-mail (le message lui-même est dans email_outbox) : documents joints, documents de la bibliothèque joints.
CREATE TABLE commercial_sends
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid REFERENCES tenants (id),
    document_ids uuid[]       NOT NULL DEFAULT '{}',
    library      text[]       NOT NULL DEFAULT '{}',
    to_address   varchar(300) NOT NULL,
    subject      varchar(300) NOT NULL,
    email_ids    uuid[]       NOT NULL DEFAULT '{}',
    sent_by      varchar(160),
    created_at   timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_commercial_sends_documents ON commercial_sends USING gin (document_ids);
ALTER TABLE commercial_sends ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON commercial_sends
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
