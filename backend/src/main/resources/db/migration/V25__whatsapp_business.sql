-- WhatsApp Business (Cloud API Meta) : envoi automatique, en arrière-plan, des alertes au titulaire (ouverture et
-- clôture de caisse, écarts, prix modifiés…) sans ouvrir WhatsApp sur le poste. Le lien wa.me reste la solution de
-- repli quand la pharmacie n'a pas configuré de numéro WhatsApp Business.

CREATE TABLE whatsapp_settings
(
    tenant_id        uuid PRIMARY KEY REFERENCES tenants (id),
    enabled          boolean      NOT NULL DEFAULT false,
    phone_number_id  varchar(30),
    api_version      varchar(10)  NOT NULL DEFAULT 'v21.0',
    access_token_enc varchar(2000),
    -- modèle approuvé par Meta pour écrire hors de la fenêtre de 24 h (corps avec une variable {{1}})
    alert_template   varchar(120),
    document_template varchar(120),
    template_lang    varchar(10)  NOT NULL DEFAULT 'fr',
    -- numéros supplémentaires prévenus (en plus des titulaires), séparés par des virgules
    extra_numbers    varchar(500),
    alerts           jsonb        NOT NULL DEFAULT '{}'::jsonb,
    last_test        jsonb,
    updated_at       timestamptz  NOT NULL DEFAULT now(),
    updated_by       varchar(160)
);
ALTER TABLE whatsapp_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON whatsapp_settings
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- File d'envoi (nouvelles tentatives, journal visible par le titulaire)
CREATE TABLE whatsapp_outbox
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    alert_type  varchar(60),
    to_number   varchar(20)  NOT NULL,
    to_name     varchar(160),
    body        varchar(4000) NOT NULL,
    status      varchar(12)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED')),
    via         varchar(12),
    attempts    integer      NOT NULL DEFAULT 0,
    last_error  varchar(1000),
    message_id  varchar(120),
    ref_type    varchar(40),
    ref_id      varchar(60),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    sent_at     timestamptz
);
CREATE INDEX idx_whatsapp_outbox_pending ON whatsapp_outbox (status, created_at);
CREATE INDEX idx_whatsapp_outbox_tenant ON whatsapp_outbox (tenant_id, created_at DESC);
ALTER TABLE whatsapp_outbox ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON whatsapp_outbox
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('CASH_SESSION_OPENED', 'Ouverture d''une caisse (au titulaire)', '["IN_APP","WHATSAPP"]', false),
       ('CASH_SESSION_CLOSED', 'Clôture d''une caisse (au titulaire)', '["IN_APP","WHATSAPP"]', false),
       ('PRICE_OVERRIDE', 'Prix modifié à la caisse (au titulaire)', '["IN_APP","WHATSAPP"]', false)
ON CONFLICT (code) DO NOTHING;
