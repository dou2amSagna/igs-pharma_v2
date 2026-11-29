-- =====================================================================
-- V10 : phase 4 — pointage géolocalisé (QR tournant + GPS) et synchronisation hors ligne.
-- =====================================================================

-- Pointages : position relevée uniquement au moment du pointage (purge des coordonnées après
-- igs.attendance.location-retention-days ; la distance et le statut sont conservés).
CREATE TABLE attendance_records
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid             NOT NULL REFERENCES tenants (id),
    user_id         uuid             NOT NULL REFERENCES users (id),
    user_name       varchar(160)     NOT NULL,
    kind            varchar(10)      NOT NULL CHECK (kind IN ('IN', 'OUT')),
    recorded_at     timestamptz      NOT NULL DEFAULT now(),
    client_uuid     uuid,
    device_id       uuid,
    channel         varchar(10),
    latitude        double precision,
    longitude       double precision,
    accuracy_m      double precision,
    distance_m      integer,
    radius_m        integer          NOT NULL,
    location_status varchar(20)      NOT NULL
        CHECK (location_status IN ('IN_ZONE', 'OUT_OF_ZONE', 'NO_POSITION', 'NO_REFERENCE')),
    qr_verified     boolean          NOT NULL,
    note            varchar(300),
    created_at      timestamptz      NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, client_uuid)
);
CREATE INDEX idx_attendance_user ON attendance_records (tenant_id, user_id, recorded_at DESC);
CREATE INDEX idx_attendance_day ON attendance_records (tenant_id, recorded_at DESC);

-- Journal des opérations envoyées par les postes revenus en ligne (idempotent par client_uuid)
CREATE TABLE sync_operations
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid          NOT NULL REFERENCES tenants (id),
    client_uuid     uuid          NOT NULL,
    op_type         varchar(30)   NOT NULL CHECK (op_type IN ('SALE', 'INVENTORY_COUNTS')),
    device_id       uuid,
    user_id         uuid          NOT NULL REFERENCES users (id),
    user_name       varchar(160)  NOT NULL,
    offline_number  varchar(40),
    offline_at      timestamptz,
    payload         jsonb         NOT NULL,
    status          varchar(20)   NOT NULL CHECK (status IN ('APPLIED', 'CONFLICT', 'REJECTED', 'DISCARDED')),
    error_code      varchar(60),
    error_message   varchar(1000),
    result_id       uuid,
    result_number   varchar(40),
    attempts        integer       NOT NULL DEFAULT 1,
    received_at     timestamptz   NOT NULL DEFAULT now(),
    updated_at      timestamptz   NOT NULL DEFAULT now(),
    resolved_at     timestamptz,
    resolved_by     varchar(160),
    resolution_note varchar(500),
    UNIQUE (tenant_id, client_uuid)
);
CREATE INDEX idx_sync_status ON sync_operations (tenant_id, status, received_at DESC);

DO
$$
    DECLARE
        t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY ['attendance_records', 'sync_operations']
            LOOP
                EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id))', t);
            END LOOP;
    END
$$;

-- Numéro provisoire attribué hors ligne (OFF-<poste>-0001) conservé sur la vente définitive
ALTER TABLE sales
    ADD COLUMN offline_number varchar(40),
    ADD COLUMN offline_at     timestamptz;

-- Durée maximale hors ligne : au-delà, l'opération est mise en conflit (validation d'un responsable)
ALTER TABLE tenants
    ADD COLUMN offline_max_hours integer NOT NULL DEFAULT 72 CHECK (offline_max_hours BETWEEN 1 AND 720);

INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('SYNC_CONFLICT', 'Opération hors ligne en conflit (au titulaire)', '["IN_APP"]', false)
ON CONFLICT (code) DO NOTHING;
