-- =====================================================================
-- IGS Pharma v2 - V38 : dépôts (points de vente rattachés à l'officine)
-- =====================================================================
-- Un dépôt a son propre stock (par lot), sa caisse, ses ventes, ses dépenses et ses versements au titulaire. Son stock
-- vient de l'officine par transferts (envoi -> réception par le gérant), il peut demander du stock ou en renvoyer
-- (retour -> réception par l'officine). Le « Gérant de dépôt » ne voit que son dépôt.

-- 1. Droits et profil
INSERT INTO permissions (code, module, description, mobile_allowed, sort_order)
VALUES ('depot:manage', 'DEPOTS', 'Dépôts : créer, envoyer du stock, réceptionner les retours, confirmer les versements, bilans', false, 120),
       ('depot:operate', 'DEPOTS', 'Dépôt : vendre, caisse, dépenses, versements, réception et demandes de stock (son dépôt)', false, 121);

INSERT INTO role_template_permissions (template_code, permission_code)
SELECT code, p FROM role_templates, (VALUES ('depot:manage'), ('depot:operate')) v(p) WHERE code = 'TITULAIRE';
INSERT INTO role_permissions (role_id, permission_code, tenant_id)
SELECT r.id, p, r.tenant_id FROM roles r, (VALUES ('depot:manage'), ('depot:operate')) v(p) WHERE r.code = 'TITULAIRE'
ON CONFLICT DO NOTHING;

INSERT INTO role_templates (code, name, description, sort_order)
VALUES ('GERANT_DEPOT', 'Gérant de dépôt', 'Vente, caisse et stock de son dépôt ; réception, demandes et retours de stock', 8)
ON CONFLICT (code) DO NOTHING;
INSERT INTO role_template_permissions (template_code, permission_code)
VALUES ('GERANT_DEPOT', 'depot:operate'), ('GERANT_DEPOT', 'attendance:self')
ON CONFLICT DO NOTHING;
-- profil créé dans chaque pharmacie existante (les nouvelles le reçoivent avec les autres modèles)
INSERT INTO roles (id, tenant_id, code, name, template_code, system_role)
SELECT gen_random_uuid(), t.id, 'GERANT_DEPOT', 'Gérant de dépôt', 'GERANT_DEPOT', true FROM tenants t
WHERE NOT EXISTS (SELECT 1 FROM roles r WHERE r.tenant_id = t.id AND r.code = 'GERANT_DEPOT');
INSERT INTO role_permissions (role_id, permission_code, tenant_id)
SELECT r.id, tp.permission_code, r.tenant_id FROM roles r JOIN role_template_permissions tp ON tp.template_code = 'GERANT_DEPOT'
WHERE r.code = 'GERANT_DEPOT'
ON CONFLICT DO NOTHING;

-- 2. Mouvements de stock de l'officine liés aux dépôts
ALTER TABLE stock_movements DROP CONSTRAINT stock_movements_movement_type_check;
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_movement_type_check CHECK (movement_type IN
    ('OPENING', 'RECEIPT', 'ADJUSTMENT', 'DECONDITION', 'INVENTORY', 'SALE', 'RETURN', 'SUPPLIER_RETURN', 'REGULARIZATION',
     'TRANSFER_OUT', 'TRANSFER_IN'));

-- 3. Dépôts et gérants
CREATE TABLE depots
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    code         varchar(12)  NOT NULL,
    name         varchar(120) NOT NULL,
    address      varchar(250),
    phone        varchar(30),
    manager_name varchar(160),
    notes        varchar(500),
    active       boolean      NOT NULL DEFAULT true,
    seq_sale     integer      NOT NULL DEFAULT 0,
    seq_transfer integer      NOT NULL DEFAULT 0,
    seq_session  integer      NOT NULL DEFAULT 0,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    created_by   varchar(160),
    UNIQUE (tenant_id, code)
);

CREATE TABLE depot_users
(
    depot_id  uuid NOT NULL REFERENCES depots (id) ON DELETE CASCADE,
    user_id   uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    tenant_id uuid NOT NULL REFERENCES tenants (id),
    PRIMARY KEY (depot_id, user_id),
    -- un gérant ne travaille que dans un dépôt
    UNIQUE (user_id)
);

-- 4. Stock du dépôt, par lot (boîtes entières)
CREATE TABLE depot_stock
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid        NOT NULL REFERENCES tenants (id),
    depot_id     uuid        NOT NULL REFERENCES depots (id),
    product_id   uuid        NOT NULL REFERENCES products (id),
    lot_number   varchar(60),
    expiry_date  date,
    quantity     integer     NOT NULL DEFAULT 0 CHECK (quantity >= 0),
    unit_cost    bigint      NOT NULL DEFAULT 0,
    updated_at   timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_depot_stock_lot ON depot_stock (depot_id, product_id, coalesce(lot_number, ''), coalesce(expiry_date, DATE '1900-01-01'));
CREATE INDEX idx_depot_stock_product ON depot_stock (depot_id, product_id);

-- 5. Transferts : SEND (officine -> dépôt), RETURN (dépôt -> officine), REQUEST (demande du dépôt)
CREATE TABLE depot_transfers
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    depot_id     uuid         NOT NULL REFERENCES depots (id),
    number       varchar(30)  NOT NULL,
    kind         varchar(10)  NOT NULL CHECK (kind IN ('SEND', 'RETURN', 'REQUEST')),
    status       varchar(14)  NOT NULL CHECK (status IN ('SENT', 'RECEIVED', 'RECEIVED_GAP', 'REQUESTED', 'SERVED', 'CANCELLED')),
    note         varchar(500),
    request_id   uuid,
    served_by    uuid,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    created_by   varchar(160),
    received_at  timestamptz,
    received_by  varchar(160),
    receive_note varchar(500),
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_depot_transfers ON depot_transfers (depot_id, created_at DESC);

CREATE TABLE depot_transfer_lines
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    transfer_id  uuid         NOT NULL REFERENCES depot_transfers (id) ON DELETE CASCADE,
    product_id   uuid         NOT NULL REFERENCES products (id),
    product_name varchar(250) NOT NULL,
    quantity     integer      NOT NULL CHECK (quantity >= 0),
    received_qty integer,
    -- lots pris au départ : [{"lot": "...", "expiry": "2027-05-31", "qty": 3, "cost": 1200}]
    lots         jsonb        NOT NULL DEFAULT '[]'::jsonb
);

-- 6. Caisse du dépôt : sessions, ventes, dépenses, versements au titulaire
CREATE TABLE depot_sessions
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    depot_id      uuid         NOT NULL REFERENCES depots (id),
    number        varchar(30)  NOT NULL,
    opened_at     timestamptz  NOT NULL DEFAULT now(),
    opened_by     varchar(160),
    opening_float bigint       NOT NULL DEFAULT 0,
    closed_at     timestamptz,
    closed_by     varchar(160),
    expected_cash bigint,
    counted_cash  bigint,
    totals        jsonb
);
-- une seule caisse ouverte par dépôt
CREATE UNIQUE INDEX uq_depot_session_open ON depot_sessions (depot_id) WHERE closed_at IS NULL;

CREATE TABLE depot_sales
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    depot_id      uuid         NOT NULL REFERENCES depots (id),
    session_id    uuid         NOT NULL REFERENCES depot_sessions (id),
    number        varchar(30)  NOT NULL,
    sold_at       timestamptz  NOT NULL DEFAULT now(),
    sold_by       varchar(160),
    customer_name varchar(160),
    payment_mode  varchar(20)  NOT NULL CHECK (payment_mode IN ('CASH', 'WAVE', 'ORANGE_MONEY', 'CARD', 'CREDIT')),
    total         bigint       NOT NULL,
    cost_total    bigint       NOT NULL DEFAULT 0,
    paid          bigint       NOT NULL DEFAULT 0,
    status        varchar(6)   NOT NULL DEFAULT 'DONE' CHECK (status IN ('DONE', 'VOID')),
    void_reason   varchar(300),
    voided_at     timestamptz,
    voided_by     varchar(160),
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_depot_sales ON depot_sales (depot_id, sold_at DESC);

CREATE TABLE depot_sale_lines
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    sale_id      uuid         NOT NULL REFERENCES depot_sales (id) ON DELETE CASCADE,
    product_id   uuid         NOT NULL REFERENCES products (id),
    product_name varchar(250) NOT NULL,
    quantity     integer      NOT NULL CHECK (quantity > 0),
    unit_price   bigint       NOT NULL,
    lots         jsonb        NOT NULL DEFAULT '[]'::jsonb
);

CREATE TABLE depot_expenses
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id),
    depot_id   uuid         NOT NULL REFERENCES depots (id),
    session_id uuid REFERENCES depot_sessions (id),
    label      varchar(200) NOT NULL,
    amount     bigint       NOT NULL CHECK (amount > 0),
    created_at timestamptz  NOT NULL DEFAULT now(),
    created_by varchar(160)
);

CREATE TABLE depot_remittances
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    depot_id     uuid         NOT NULL REFERENCES depots (id),
    session_id   uuid REFERENCES depot_sessions (id),
    amount       bigint       NOT NULL CHECK (amount > 0),
    method       varchar(30)  NOT NULL,
    reference    varchar(120),
    declared_at  timestamptz  NOT NULL DEFAULT now(),
    declared_by  varchar(160),
    confirmed_at timestamptz,
    confirmed_by varchar(160)
);

-- 7. Journal du dépôt (ouvertures, corrections de stock, annulations, transferts...)
CREATE TABLE depot_journal
(
    id        uuid PRIMARY KEY,
    tenant_id uuid         NOT NULL REFERENCES tenants (id),
    depot_id  uuid         NOT NULL REFERENCES depots (id),
    at        timestamptz  NOT NULL DEFAULT now(),
    actor     varchar(160),
    action    varchar(40)  NOT NULL,
    message   varchar(1000) NOT NULL
);
CREATE INDEX idx_depot_journal ON depot_journal (depot_id, at DESC);

ALTER TABLE depots ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_users ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_stock ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_transfers ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_transfer_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_sales ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_sale_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_expenses ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_remittances ENABLE ROW LEVEL SECURITY;
ALTER TABLE depot_journal ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON depots USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_users USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_stock USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_transfers USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_transfer_lines USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_sessions USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_sales USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_sale_lines USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_expenses USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_remittances USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON depot_journal USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
