-- Inventaire à plusieurs téléphones : un QR code commun (12 h) permet à chaque membre de l'équipe de compter avec son
-- téléphone, sans compte ; chaque téléphone reçoit son propre jeton de compteur. Les comptages rejoignent
-- inventory_counts (device_id = compteur) ; les produits inconnus du logiciel sont signalés au responsable.

CREATE TABLE inventory_phone_sessions
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    campaign_id uuid         NOT NULL REFERENCES inventory_campaigns (id) ON DELETE CASCADE,
    token_hash  varchar(64)  NOT NULL UNIQUE,
    created_by  varchar(160),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    expires_at  timestamptz  NOT NULL,
    active      boolean      NOT NULL DEFAULT true
);
CREATE INDEX idx_inventory_phone_sessions_campaign ON inventory_phone_sessions (campaign_id);
ALTER TABLE inventory_phone_sessions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inventory_phone_sessions
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE inventory_counters
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    campaign_id  uuid         NOT NULL REFERENCES inventory_campaigns (id) ON DELETE CASCADE,
    session_id   uuid REFERENCES inventory_phone_sessions (id) ON DELETE SET NULL,
    via          varchar(10)  NOT NULL DEFAULT 'phone' CHECK (via IN ('phone', 'pc')),
    user_id      uuid,
    name         varchar(120) NOT NULL,
    token_hash   varchar(64)  NOT NULL UNIQUE,
    zones        varchar(1000),
    range_from   varchar(10),
    range_to     varchar(10),
    finished     boolean      NOT NULL DEFAULT false,
    disconnected boolean      NOT NULL DEFAULT false,
    current_item varchar(250),
    last_seen    timestamptz,
    created_at   timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_inventory_counters_campaign ON inventory_counters (campaign_id);
ALTER TABLE inventory_counters ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inventory_counters
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE inventory_unknowns
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    campaign_id  uuid         NOT NULL REFERENCES inventory_campaigns (id) ON DELETE CASCADE,
    counter_name varchar(160),
    name         varchar(250),
    barcode      varchar(60),
    lot_number   varchar(60),
    expiry_date  date,
    qty          numeric(12, 2) NOT NULL DEFAULT 0,
    zone         varchar(120),
    status       varchar(12)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'LINKED', 'DISMISSED')),
    product_id   uuid,
    resolved_by  varchar(160),
    resolved_at  timestamptz,
    created_at   timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_inventory_unknowns_campaign ON inventory_unknowns (campaign_id);
ALTER TABLE inventory_unknowns ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inventory_unknowns
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
