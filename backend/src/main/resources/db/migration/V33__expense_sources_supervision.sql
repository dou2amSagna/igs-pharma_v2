-- =====================================================================
-- IGS Pharma v2 - V33 : origine de l'argent des dépenses, supervision des postes et des caméras
-- =====================================================================

-- 1. Dépenses : d'où vient l'argent dépensé. CASH_REGISTER (recettes de la caisse) et CASH_FLOAT (fond de caisse)
--    sortent du tiroir de la session ouverte ; BANK d'un compte bancaire ; MOBILE_MONEY du compte Wave / Orange Money
--    de la pharmacie ; WORKING_CAPITAL (fond de roulement) ; DEPOSITS (versements remis au titulaire) ; OTHER.
ALTER TABLE expenses DROP CONSTRAINT expenses_paid_from_check;
ALTER TABLE expenses ADD CONSTRAINT expenses_paid_from_check CHECK (paid_from IN
    ('CASH_REGISTER', 'CASH_FLOAT', 'BANK', 'MOBILE_MONEY', 'WORKING_CAPITAL', 'DEPOSITS', 'OTHER'));

-- 2. Supervision : droit dédié, donné par défaut au seul titulaire (il peut l'attribuer à un autre profil).
INSERT INTO permissions (code, module, description, mobile_allowed, sort_order)
VALUES ('supervision:access', 'ADMIN', 'Supervision des postes (état, prise en main) et des caméras', false, 106);
INSERT INTO role_template_permissions (template_code, permission_code)
SELECT code, 'supervision:access' FROM role_templates WHERE code = 'TITULAIRE';
INSERT INTO role_permissions (role_id, permission_code, tenant_id)
SELECT id, 'supervision:access', tenant_id FROM roles WHERE code = 'TITULAIRE'
ON CONFLICT DO NOTHING;

-- 3. Postes de la pharmacie : chaque navigateur connecté envoie son état toutes les 20 s (utilisateur, écran
--    ouvert, caisse, imprimante, tiroir). pending_command : message, fermeture de session ou verrouillage demandé
--    depuis la supervision, remis au poste à son prochain signal puis effacé.
CREATE TABLE workstations
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    station_key     varchar(64)  NOT NULL,
    name            varchar(80)  NOT NULL,
    last_seen_at    timestamptz  NOT NULL DEFAULT now(),
    last_user_id    uuid,
    last_user_name  varchar(160),
    last_page       varchar(120),
    ip              varchar(64),
    user_agent      varchar(300),
    app_version     varchar(40),
    printer         varchar(120),
    drawer          varchar(120),
    cash_label      varchar(120),
    remote_url      varchar(500),
    pending_command jsonb,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      varchar(160),
    UNIQUE (tenant_id, station_key)
);
ALTER TABLE workstations ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON workstations
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- 4. Caméras : flux de la caméra IP ou de l'enregistreur (NVR/DVR), affichés en mosaïque dans la supervision.
--    DEMO : image simulée ; MJPEG / SNAPSHOT / HLS : adresse web du flux ; LINK : page de l'enregistreur.
CREATE TABLE supervision_cameras
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id),
    name       varchar(80)  NOT NULL,
    location   varchar(120),
    kind       varchar(12)  NOT NULL CHECK (kind IN ('DEMO', 'MJPEG', 'SNAPSHOT', 'HLS', 'LINK')),
    url        varchar(500),
    channel    integer,
    sort_order integer      NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL DEFAULT now(),
    created_by varchar(160),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by varchar(160)
);
CREATE INDEX idx_supervision_cameras_tenant ON supervision_cameras (tenant_id, sort_order);
ALTER TABLE supervision_cameras ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON supervision_cameras
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
