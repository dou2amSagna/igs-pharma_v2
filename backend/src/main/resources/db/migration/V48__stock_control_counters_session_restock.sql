-- ---------------------------------------------------------------------------------------------------------------------
-- Contrôle de stock après caisse à plusieurs : le contrôle reste ouvert (OPEN) tant que l'équipe compte. On ajoute des
-- compteurs par QR code (téléphone, sans compte) ou depuis un autre poste ; chacun voit ce qui est déjà compté, et un
-- second comptage du même produit doit être confirmé (remplacer, ou boîtes rangées ailleurs). La validation crée les
-- lignes du contrôle (stock du logiciel à ce moment-là) comme un contrôle fait seul.
-- ---------------------------------------------------------------------------------------------------------------------

ALTER TABLE stock_controls DROP CONSTRAINT IF EXISTS stock_controls_status_check;
ALTER TABLE stock_controls
    ADD CONSTRAINT stock_controls_status_check CHECK (status IN ('OPEN', 'OK', 'GAP', 'DONE', 'CANCELLED'));
ALTER TABLE stock_controls
    ADD COLUMN qr_token_hash varchar(64) UNIQUE,
    ADD COLUMN qr_expires_at timestamptz,
    ADD COLUMN closed_at     timestamptz,
    ADD COLUMN closed_by     varchar(160);
-- un seul contrôle à plusieurs ouvert par pharmacie, garanti aussi quand deux postes l'ouvrent au même instant
CREATE UNIQUE INDEX idx_stock_controls_open ON stock_controls (tenant_id) WHERE status = 'OPEN';

-- Produits à compter (liste commune à tous les compteurs)
CREATE TABLE stock_control_items
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    control_id   uuid         NOT NULL REFERENCES stock_controls (id) ON DELETE CASCADE,
    product_id   uuid         NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    product_name varchar(250) NOT NULL,
    added_by     varchar(160),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (control_id, product_id)
);
CREATE INDEX idx_stock_control_items_control ON stock_control_items (control_id);
ALTER TABLE stock_control_items ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_control_items
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Compteurs : téléphone (QR code, nom tapé) ou poste (utilisateur connecté). Même nom = même compteur (reconnexion).
CREATE TABLE stock_control_counters
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    control_id   uuid         NOT NULL REFERENCES stock_controls (id) ON DELETE CASCADE,
    via          varchar(10)  NOT NULL DEFAULT 'phone' CHECK (via IN ('phone', 'pc')),
    user_id      uuid,
    name         varchar(120) NOT NULL,
    token_hash   varchar(64) UNIQUE,
    finished     boolean      NOT NULL DEFAULT false,
    disconnected boolean      NOT NULL DEFAULT false,
    last_seen    timestamptz,
    created_at   timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_stock_control_counters_control ON stock_control_counters (control_id);
ALTER TABLE stock_control_counters ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_control_counters
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Comptages : un par compteur et par produit (le recompter remplace le sien). elsewhere = boîtes rangées à un autre
-- endroit que celles d'un autre compteur (les deux s'additionnent, choix confirmé par le compteur).
CREATE TABLE stock_control_counts
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    control_id    uuid         NOT NULL REFERENCES stock_controls (id) ON DELETE CASCADE,
    product_id    uuid         NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    counter_id    uuid         NOT NULL REFERENCES stock_control_counters (id) ON DELETE CASCADE,
    counter_name  varchar(160) NOT NULL,
    counted_boxes integer      NOT NULL CHECK (counted_boxes >= 0),
    counted_units integer      NOT NULL DEFAULT 0 CHECK (counted_units >= 0),
    elsewhere     boolean      NOT NULL DEFAULT false,
    counted_at    timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (control_id, product_id, counter_id)
);
CREATE INDEX idx_stock_control_counts_control ON stock_control_counts (control_id, product_id);
ALTER TABLE stock_control_counts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stock_control_counts
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- ---------------------------------------------------------------------------------------------------------------------
-- Commande de fin de caisse : bon de commande préparé à partir des produits vendus pendant une caisse (réassort).
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE purchase_orders DROP CONSTRAINT IF EXISTS purchase_orders_origin_check;
ALTER TABLE purchase_orders
    ADD CONSTRAINT purchase_orders_origin_check CHECK (origin IN ('MANUAL', 'SUGGESTION', 'SESSION'));
ALTER TABLE purchase_orders
    ADD COLUMN source_session_id uuid REFERENCES cash_sessions (id) ON DELETE SET NULL;
CREATE INDEX idx_purchase_orders_source_session ON purchase_orders (source_session_id) WHERE source_session_id IS NOT NULL;
