-- =====================================================================
-- IGS Pharma v2 - V1 : socle plateforme (tenants, devises, IAM, audit,
-- appareils, notifications, médias)
-- Isolation multi-tenant : Row Level Security PostgreSQL.
-- Le rôle applicatif ${appRole} n'est PAS propriétaire des tables : les
-- politiques RLS s'appliquent donc à toutes ses requêtes.
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS unaccent;

-- Droits par défaut pour le rôle applicatif
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ${appRole};
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO ${appRole};
GRANT USAGE ON SCHEMA public TO ${appRole};

-- Contexte de tenant positionné par l'application à chaque connexion :
--   app.tenant_id  : UUID de la pharmacie courante (ou vide)
--   app.bypass_rls : 'on' uniquement pour les opérations plateforme transverses
CREATE OR REPLACE FUNCTION app_tenant_matches(t uuid) RETURNS boolean
    LANGUAGE sql STABLE AS
$$
SELECT coalesce(current_setting('app.bypass_rls', true), '') = 'on'
    OR (t IS NOT NULL AND t = nullif(current_setting('app.tenant_id', true), '')::uuid)
$$;

-- ---------------------------------------------------------------------
-- Devises et coupures (référentiel global, géré par la console)
-- ---------------------------------------------------------------------
CREATE TABLE currencies
(
    code            varchar(3) PRIMARY KEY,
    name            varchar(80)  NOT NULL,
    symbol          varchar(10)  NOT NULL,
    decimals        smallint     NOT NULL DEFAULT 0,
    symbol_position varchar(10)  NOT NULL DEFAULT 'AFTER',
    active          boolean      NOT NULL DEFAULT true,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    updated_at      timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE currency_denominations
(
    id             uuid PRIMARY KEY,
    currency_code  varchar(3)   NOT NULL REFERENCES currencies (code),
    kind           varchar(10)  NOT NULL CHECK (kind IN ('BANKNOTE', 'COIN')),
    value          bigint       NOT NULL CHECK (value > 0),
    label          varchar(40)  NOT NULL,
    sort_order     integer      NOT NULL DEFAULT 0,
    in_circulation boolean      NOT NULL DEFAULT true,
    UNIQUE (currency_code, kind, value)
);

-- ---------------------------------------------------------------------
-- Pharmacies (tenants) - table globale, pas de RLS (gérée par la console)
-- ---------------------------------------------------------------------
CREATE TABLE tenants
(
    id                   uuid PRIMARY KEY,
    code                 varchar(30)  NOT NULL UNIQUE,
    name                 varchar(160) NOT NULL,
    legal_name           varchar(200),
    arrete_number        varchar(60),
    authorization_date   date,
    dpm_number           varchar(60),
    ninea                varchar(40),
    rc_number            varchar(60),
    address              varchar(300),
    city                 varchar(100),
    region               varchar(100),
    country              varchar(2)   NOT NULL DEFAULT 'SN',
    phone                varchar(40),
    phone2               varchar(40),
    email                varchar(160),
    website              varchar(160),
    latitude             double precision,
    longitude            double precision,
    status               varchar(20)  NOT NULL DEFAULT 'TRIAL'
        CHECK (status IN ('TRIAL', 'ACTIVE', 'INACTIVE', 'TERMINATED')),
    status_reason        varchar(300),
    default_language     varchar(5)   NOT NULL DEFAULT 'fr',
    allow_user_language  boolean      NOT NULL DEFAULT true,
    currency_code        varchar(3)   NOT NULL DEFAULT 'XOF' REFERENCES currencies (code),
    timezone             varchar(60)  NOT NULL DEFAULT 'Africa/Dakar',
    subscription_plan    varchar(60),
    subscription_start   date,
    subscription_end     date,
    subscription_amount  bigint,
    subscription_notes   varchar(1000),
    modules              jsonb        NOT NULL DEFAULT '[]'::jsonb,
    max_users            integer,
    max_devices          integer,
    attendance_radius_m  integer      NOT NULL DEFAULT 200,
    created_at           timestamptz  NOT NULL DEFAULT now(),
    created_by           varchar(160),
    updated_at           timestamptz  NOT NULL DEFAULT now(),
    updated_by           varchar(160),
    version              bigint       NOT NULL DEFAULT 0
);
CREATE INDEX idx_tenants_status ON tenants (status);
CREATE INDEX idx_tenants_subscription_end ON tenants (subscription_end);

-- Coupures activées par pharmacie
CREATE TABLE tenant_denominations
(
    tenant_id       uuid    NOT NULL REFERENCES tenants (id),
    denomination_id uuid    NOT NULL REFERENCES currency_denominations (id),
    enabled         boolean NOT NULL DEFAULT true,
    sort_order      integer NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, denomination_id)
);

-- Identité visuelle et coordonnées documentaires
CREATE TABLE tenant_branding
(
    tenant_id           uuid PRIMARY KEY REFERENCES tenants (id),
    primary_color       varchar(9),
    secondary_color     varchar(9),
    document_color      varchar(9),
    logo_media_id       uuid,
    logo_mono_media_id  uuid,
    legal_mentions      varchar(1000),
    footer_text         varchar(1000),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    updated_by          varchar(160)
);

-- ---------------------------------------------------------------------
-- Utilisateurs plateforme (console) - globaux
-- ---------------------------------------------------------------------
CREATE TABLE platform_users
(
    id              uuid PRIMARY KEY,
    email           varchar(160) NOT NULL UNIQUE,
    full_name       varchar(160) NOT NULL,
    password_hash   varchar(255) NOT NULL,
    role            varchar(20)  NOT NULL CHECK (role IN ('SUPER_ADMIN', 'CONFIGURATOR', 'SUPPORT', 'SALES')),
    totp_secret     varchar(64),
    totp_enabled    boolean      NOT NULL DEFAULT false,
    active          boolean      NOT NULL DEFAULT true,
    failed_attempts integer      NOT NULL DEFAULT 0,
    locked_until    timestamptz,
    last_login_at   timestamptz,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    version         bigint       NOT NULL DEFAULT 0,
    created_by          varchar(160),
    updated_by          varchar(160)
);

-- ---------------------------------------------------------------------
-- Habilitations : catalogue des droits, modèles de profils (plateforme),
-- profils par pharmacie (copiés des modèles)
-- ---------------------------------------------------------------------
CREATE TABLE permissions
(
    code           varchar(60) PRIMARY KEY,
    module         varchar(40)  NOT NULL,
    description    varchar(300) NOT NULL,
    mobile_allowed boolean      NOT NULL DEFAULT false,
    sort_order     integer      NOT NULL DEFAULT 0
);

CREATE TABLE role_templates
(
    code        varchar(40) PRIMARY KEY,
    name        varchar(100) NOT NULL,
    description varchar(300),
    sort_order  integer      NOT NULL DEFAULT 0
);

CREATE TABLE role_template_permissions
(
    template_code   varchar(40) NOT NULL REFERENCES role_templates (code) ON DELETE CASCADE,
    permission_code varchar(60) NOT NULL REFERENCES permissions (code) ON DELETE CASCADE,
    PRIMARY KEY (template_code, permission_code)
);

CREATE TABLE roles
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid         NOT NULL REFERENCES tenants (id),
    code               varchar(40)  NOT NULL,
    name               varchar(100) NOT NULL,
    template_code      varchar(40) REFERENCES role_templates (code),
    system_role        boolean      NOT NULL DEFAULT false,
    max_discount_pct   numeric(5, 2),
    max_credit_amount  bigint,
    max_offline_amount bigint,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    version            bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, code),
    created_by          varchar(160),
    updated_by          varchar(160)
);

CREATE TABLE role_permissions
(
    role_id         uuid        NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    permission_code varchar(60) NOT NULL REFERENCES permissions (code),
    tenant_id       uuid        NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid REFERENCES tenants (id),
    PRIMARY KEY (role_id, permission_code)
);

CREATE TABLE users
(
    id                       uuid PRIMARY KEY,
    tenant_id                uuid         NOT NULL REFERENCES tenants (id),
    username                 varchar(60)  NOT NULL,
    first_name               varchar(80)  NOT NULL,
    last_name                varchar(80)  NOT NULL,
    email                    varchar(160),
    phone                    varchar(40),
    whatsapp                 varchar(40),
    matricule                varchar(40),
    job_title                varchar(80),
    team                     varchar(20),
    language                 varchar(5),
    status                   varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    password_hash            varchar(255) NOT NULL,
    must_change_password     boolean      NOT NULL DEFAULT true,
    temp_password_expires_at timestamptz,
    pin_hash                 varchar(255),
    failed_attempts          integer      NOT NULL DEFAULT 0,
    locked_until             timestamptz,
    last_login_at            timestamptz,
    avatar_media_id          uuid,
    created_at               timestamptz  NOT NULL DEFAULT now(),
    created_by               varchar(160),
    updated_at               timestamptz  NOT NULL DEFAULT now(),
    updated_by               varchar(160),
    version                  bigint       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_users_tenant_username ON users (tenant_id, lower(username));

CREATE TABLE user_roles
(
    user_id   uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role_id   uuid NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    tenant_id uuid        NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid REFERENCES tenants (id),
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE user_permission_overrides
(
    id              uuid PRIMARY KEY,
    user_id         uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    permission_code varchar(60) NOT NULL REFERENCES permissions (code),
    granted         boolean     NOT NULL,
    expires_at      timestamptz,
    tenant_id       uuid        NOT NULL REFERENCES tenants (id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    created_by      varchar(160),
    UNIQUE (user_id, permission_code)
);

-- Jetons de renouvellement (rotation + détection de réutilisation).
-- Table globale : la recherche se fait par empreinte avant de connaître le tenant.
CREATE TABLE refresh_tokens
(
    id               uuid PRIMARY KEY,
    realm            varchar(10)  NOT NULL CHECK (realm IN ('TENANT', 'PLATFORM')),
    tenant_id        uuid REFERENCES tenants (id),
    subject_id       uuid         NOT NULL,
    family_id        uuid         NOT NULL,
    token_hash       varchar(64)  NOT NULL UNIQUE,
    channel          varchar(10)  NOT NULL DEFAULT 'WEB',
    device_id        uuid,
    user_agent       varchar(300),
    ip_address       varchar(64),
    created_at       timestamptz  NOT NULL DEFAULT now(),
    last_activity_at timestamptz  NOT NULL DEFAULT now(),
    expires_at       timestamptz  NOT NULL,
    revoked_at       timestamptz,
    revoked_reason   varchar(60),
    replaced_by      uuid
);
CREATE INDEX idx_refresh_family ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_subject ON refresh_tokens (realm, subject_id);

-- ---------------------------------------------------------------------
-- Appareils (dont l'appareil de référence pour le pointage)
-- ---------------------------------------------------------------------
CREATE TABLE devices
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    name         varchar(100) NOT NULL,
    kind         varchar(20)  NOT NULL CHECK (kind IN ('POS', 'MOBILE', 'OTHER')),
    reference    boolean      NOT NULL DEFAULT false,
    latitude     double precision,
    longitude    double precision,
    approved     boolean      NOT NULL DEFAULT true,
    user_agent   varchar(300),
    last_seen_at timestamptz,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    version      bigint       NOT NULL DEFAULT 0,
    created_by          varchar(160),
    updated_by          varchar(160)
);
CREATE UNIQUE INDEX ux_devices_reference ON devices (tenant_id) WHERE reference;

-- Jetons d'enregistrement (QR) : recherche globale par empreinte
CREATE TABLE device_enrollments
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL REFERENCES tenants (id),
    token_hash  varchar(64) NOT NULL UNIQUE,
    kind        varchar(20) NOT NULL DEFAULT 'MOBILE',
    expires_at  timestamptz NOT NULL,
    used_at     timestamptz,
    device_id   uuid,
    created_by  varchar(160),
    created_at  timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------
-- Journal d'audit : ajout seul, chaîné par empreinte (SHA-256)
-- ---------------------------------------------------------------------
CREATE TABLE audit_log
(
    id          bigserial PRIMARY KEY,
    tenant_id   uuid REFERENCES tenants (id),
    actor_type  varchar(20)  NOT NULL,
    actor_id    uuid,
    actor_name  varchar(160),
    action      varchar(80)  NOT NULL,
    entity_type varchar(60),
    entity_id   varchar(60),
    details     jsonb,
    ip_address  varchar(64),
    user_agent  varchar(300),
    request_id  varchar(64),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    prev_hash   varchar(64),
    hash        varchar(64)  NOT NULL
);
CREATE INDEX idx_audit_tenant_date ON audit_log (tenant_id, created_at DESC);
CREATE INDEX idx_audit_action ON audit_log (action);

CREATE OR REPLACE FUNCTION audit_log_immutable() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'audit_log est en ajout seul (% interdit)', TG_OP;
END;
$$;
CREATE TRIGGER trg_audit_log_immutable
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_immutable();

-- ---------------------------------------------------------------------
-- Messages : types, file d'envoi email, notifications dans l'application
-- ---------------------------------------------------------------------
CREATE TABLE message_types
(
    code        varchar(60) PRIMARY KEY,
    description varchar(300) NOT NULL,
    channels    jsonb        NOT NULL DEFAULT '["IN_APP"]'::jsonb,
    mandatory   boolean      NOT NULL DEFAULT false
);

CREATE TABLE email_outbox
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid REFERENCES tenants (id),
    message_type varchar(60),
    to_address   varchar(160) NOT NULL,
    subject      varchar(300) NOT NULL,
    body_html    text         NOT NULL,
    status       varchar(20)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempts     integer      NOT NULL DEFAULT 0,
    last_error   varchar(1000),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    sent_at      timestamptz
);
CREATE INDEX idx_email_outbox_pending ON email_outbox (status, created_at);

CREATE TABLE notifications
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    user_id      uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    message_type varchar(60),
    priority     varchar(10)  NOT NULL DEFAULT 'NORMAL',
    title        varchar(200) NOT NULL,
    body         varchar(2000),
    link         varchar(300),
    read_at      timestamptz,
    created_at   timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_notifications_user ON notifications (user_id, read_at, created_at DESC);

-- ---------------------------------------------------------------------
-- Médias (logos, photos produits, avatars, pièces jointes)
-- tenant_id NULL = média global (catalogue de référence)
-- ---------------------------------------------------------------------
CREATE TABLE media
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid REFERENCES tenants (id),
    owner_type    varchar(40),
    owner_id      varchar(60),
    object_key    varchar(400) NOT NULL,
    content_type  varchar(100) NOT NULL,
    size_bytes    bigint       NOT NULL,
    original_name varchar(255),
    created_at    timestamptz  NOT NULL DEFAULT now(),
    created_by    varchar(160)
);

-- ---------------------------------------------------------------------
-- Row Level Security
-- ---------------------------------------------------------------------
DO
$$
    DECLARE
        t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY ['tenant_denominations','tenant_branding','roles','role_permissions','users',
            'user_roles','user_permission_overrides','devices','notifications']
            LOOP
                EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id))', t);
            END LOOP;
    END
$$;

-- Audit : lecture de son tenant ; écriture des événements plateforme (tenant NULL) autorisée
ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
CREATE POLICY audit_read ON audit_log FOR SELECT USING (app_tenant_matches(tenant_id));
CREATE POLICY audit_insert ON audit_log FOR INSERT WITH CHECK (tenant_id IS NULL OR app_tenant_matches(tenant_id));

-- Médias : globaux lisibles par tous, médias de pharmacie isolés
ALTER TABLE media ENABLE ROW LEVEL SECURITY;
CREATE POLICY media_isolation ON media
    USING (tenant_id IS NULL OR app_tenant_matches(tenant_id))
    WITH CHECK (tenant_id IS NULL OR app_tenant_matches(tenant_id));

-- Le journal d'audit ne peut être ni modifié ni supprimé par l'application
REVOKE UPDATE, DELETE ON audit_log FROM ${appRole};

-- Ajout d'une entrée d'audit avec chaînage (une chaîne par tenant, une chaîne plateforme).
-- SECURITY DEFINER : lit la dernière empreinte quel que soit le contexte RLS.
CREATE OR REPLACE FUNCTION audit_canonical(p_prev varchar, p_tenant uuid, p_actor_type varchar, p_actor_id uuid,
                                           p_actor_name varchar, p_action varchar, p_entity_type varchar,
                                           p_entity_id varchar, p_details jsonb, p_created_at timestamptz)
    RETURNS varchar
    LANGUAGE sql IMMUTABLE AS
$$
SELECT encode(sha256(convert_to(
        coalesce(p_prev, '') || '|' || coalesce(p_tenant::text, '-') || '|' || p_actor_type || '|' ||
        coalesce(p_actor_id::text, '-') || '|' || coalesce(p_actor_name, '') || '|' || p_action || '|' ||
        coalesce(p_entity_type, '') || '|' || coalesce(p_entity_id, '') || '|' || coalesce(p_details::text, '') || '|' ||
        to_char(p_created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US'), 'UTF8')), 'hex')
$$;

CREATE OR REPLACE FUNCTION audit_append(p_tenant uuid, p_actor_type varchar, p_actor_id uuid, p_actor_name varchar,
                                        p_action varchar, p_entity_type varchar, p_entity_id varchar,
                                        p_details jsonb, p_ip varchar, p_user_agent varchar, p_request_id varchar)
    RETURNS bigint
    LANGUAGE plpgsql
    SECURITY DEFINER SET search_path = public AS
$$
DECLARE
    v_prev    varchar(64);
    v_created timestamptz := date_trunc('microseconds', clock_timestamp());
    v_hash    varchar(64);
    v_id      bigint;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('audit:' || coalesce(p_tenant::text, 'platform')));
    SELECT hash INTO v_prev FROM audit_log
    WHERE tenant_id IS NOT DISTINCT FROM p_tenant
    ORDER BY id DESC LIMIT 1;
    v_hash := audit_canonical(v_prev, p_tenant, p_actor_type, p_actor_id, p_actor_name, p_action, p_entity_type,
                              p_entity_id, p_details, v_created);
    INSERT INTO audit_log (tenant_id, actor_type, actor_id, actor_name, action, entity_type, entity_id, details,
                           ip_address, user_agent, request_id, created_at, prev_hash, hash)
    VALUES (p_tenant, p_actor_type, p_actor_id, p_actor_name, p_action, p_entity_type, p_entity_id, p_details,
            p_ip, p_user_agent, p_request_id, v_created, v_prev, v_hash)
    RETURNING id INTO v_id;
    RETURN v_id;
END;
$$;

-- Vérification de l'intégrité d'une chaîne : renvoie les identifiants des entrées altérées
CREATE OR REPLACE FUNCTION audit_verify(p_tenant uuid)
    RETURNS TABLE (broken_id bigint)
    LANGUAGE plpgsql
    SECURITY DEFINER SET search_path = public AS
$$
DECLARE
    r      record;
    v_prev varchar(64) := NULL;
BEGIN
    FOR r IN SELECT * FROM audit_log WHERE tenant_id IS NOT DISTINCT FROM p_tenant ORDER BY id
        LOOP
            IF r.prev_hash IS DISTINCT FROM v_prev OR r.hash <> audit_canonical(r.prev_hash, r.tenant_id, r.actor_type,
                    r.actor_id, r.actor_name, r.action, r.entity_type, r.entity_id, r.details, r.created_at) THEN
                broken_id := r.id;
                RETURN NEXT;
            END IF;
            v_prev := r.hash;
        END LOOP;
END;
$$;

GRANT EXECUTE ON FUNCTION audit_append(uuid, varchar, uuid, varchar, varchar, varchar, varchar, jsonb, varchar, varchar, varchar) TO ${appRole};
GRANT EXECUTE ON FUNCTION audit_verify(uuid) TO ${appRole};
