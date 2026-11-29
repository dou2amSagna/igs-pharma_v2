-- =====================================================================
-- IGS Pharma v2 - V5 : approvisionnement (phase 3)
-- profils d'échange fournisseurs (format CSV des BC, lecture des BL CSV / PDF)
-- versionnés dans la console, fournisseurs de la pharmacie, commandes (BC),
-- bons de livraison (BL), retours fournisseurs
-- =====================================================================

-- ---------------------------------------------------------------------
-- Profils d'échange (globaux, gérés par l'équipe backoffice, versionnés)
-- ---------------------------------------------------------------------
CREATE TABLE supplier_exchange_profiles
(
    id           uuid PRIMARY KEY,
    supplier_id  uuid         NOT NULL REFERENCES global_suppliers (id),
    version      integer      NOT NULL,
    active       boolean      NOT NULL DEFAULT true,
    config       jsonb        NOT NULL,
    notes        varchar(500),
    published_at timestamptz  NOT NULL DEFAULT now(),
    published_by varchar(160),
    UNIQUE (supplier_id, version)
);

-- ---------------------------------------------------------------------
-- Fournisseurs de la pharmacie (liés au référentiel ou propres)
-- ---------------------------------------------------------------------
CREATE TABLE suppliers
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid         NOT NULL REFERENCES tenants (id),
    global_supplier_id uuid REFERENCES global_suppliers (id),
    code               varchar(30)  NOT NULL,
    name               varchar(150) NOT NULL,
    customer_account   varchar(60),
    extranet_url       varchar(300),
    phone              varchar(40),
    email              varchar(160),
    address            varchar(300),
    lead_time_days     integer      NOT NULL DEFAULT 1,
    payment_terms_days integer      NOT NULL DEFAULT 30,
    min_order_amount   bigint       NOT NULL DEFAULT 0,
    active             boolean      NOT NULL DEFAULT true,
    notes              varchar(1000),
    created_at         timestamptz  NOT NULL DEFAULT now(),
    created_by         varchar(160),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    updated_by         varchar(160),
    version            bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, code)
);

-- ---------------------------------------------------------------------
-- Commandes fournisseurs (BC)
-- ---------------------------------------------------------------------
CREATE TABLE purchase_orders
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    number          varchar(30)  NOT NULL,
    supplier_id     uuid         NOT NULL REFERENCES suppliers (id),
    status          varchar(20)  NOT NULL CHECK (status IN ('DRAFT', 'SENT', 'PARTIAL', 'RECEIVED', 'CANCELLED')),
    origin          varchar(20)  NOT NULL DEFAULT 'MANUAL' CHECK (origin IN ('MANUAL', 'SUGGESTION')),
    expected_at     date,
    total_ht        bigint       NOT NULL DEFAULT 0,
    total_vat       bigint       NOT NULL DEFAULT 0,
    total_ttc       bigint       NOT NULL DEFAULT 0,
    notes           varchar(1000),
    sent_at         timestamptz,
    sent_by         varchar(160),
    profile_version integer,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      varchar(160),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    updated_by      varchar(160),
    version         bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_po_supplier ON purchase_orders (tenant_id, supplier_id, status);

CREATE TABLE purchase_order_lines
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    order_id       uuid         NOT NULL REFERENCES purchase_orders (id) ON DELETE CASCADE,
    line_no        integer      NOT NULL,
    product_id     uuid         NOT NULL REFERENCES products (id),
    label          varchar(250) NOT NULL,
    quantity       integer      NOT NULL CHECK (quantity > 0),
    unit_price     bigint       NOT NULL DEFAULT 0,
    vat_rate       numeric(5, 2) NOT NULL DEFAULT 0,
    line_total     bigint       NOT NULL DEFAULT 0,
    received_qty   integer      NOT NULL DEFAULT 0,
    suggested_qty  integer,
    UNIQUE (order_id, product_id)
);

-- ---------------------------------------------------------------------
-- Bons de livraison (BL) : saisie manuelle ou import CSV / PDF
-- ---------------------------------------------------------------------
CREATE TABLE deliveries
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid         NOT NULL REFERENCES tenants (id),
    number             varchar(30)  NOT NULL,
    supplier_id        uuid         NOT NULL REFERENCES suppliers (id),
    order_id           uuid REFERENCES purchase_orders (id),
    supplier_reference varchar(60),
    delivered_on       date         NOT NULL,
    status             varchar(20)  NOT NULL CHECK (status IN ('DRAFT', 'VALIDATED', 'CANCELLED')),
    source             varchar(10)  NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MANUAL', 'CSV', 'PDF')),
    source_media_id    uuid REFERENCES media (id),
    profile_version    integer,
    total_ht           bigint       NOT NULL DEFAULT 0,
    total_vat          bigint       NOT NULL DEFAULT 0,
    total_ttc          bigint       NOT NULL DEFAULT 0,
    validated_at       timestamptz,
    validated_by       varchar(160),
    notes              varchar(1000),
    created_at         timestamptz  NOT NULL DEFAULT now(),
    created_by         varchar(160),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    updated_by         varchar(160),
    version            bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_deliveries_supplier ON deliveries (tenant_id, supplier_id, delivered_on DESC);
CREATE UNIQUE INDEX ux_deliveries_supplier_ref ON deliveries (tenant_id, supplier_id, supplier_reference)
    WHERE supplier_reference IS NOT NULL AND status <> 'CANCELLED';

CREATE TABLE delivery_lines
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    delivery_id    uuid         NOT NULL REFERENCES deliveries (id) ON DELETE CASCADE,
    line_no        integer      NOT NULL,
    product_id     uuid REFERENCES products (id),
    raw_code       varchar(60),
    raw_label      varchar(250),
    match_method   varchar(20)  NOT NULL DEFAULT 'NONE'
        CHECK (match_method IN ('NONE', 'CIP', 'EAN', 'SUPPLIER', 'INTERNAL', 'LABEL', 'MANUAL', 'CREATED')),
    quantity       integer      NOT NULL DEFAULT 0 CHECK (quantity >= 0),
    free_quantity  integer      NOT NULL DEFAULT 0 CHECK (free_quantity >= 0),
    lot_number     varchar(60),
    expiry_date    date,
    unit_price     bigint       NOT NULL DEFAULT 0,
    vat_rate       numeric(5, 2) NOT NULL DEFAULT 0,
    ordered_qty    integer,
    order_line_id  uuid REFERENCES purchase_order_lines (id),
    for_retail     boolean      NOT NULL DEFAULT false,
    retail_price   bigint,
    ignored        boolean      NOT NULL DEFAULT false,
    batch_id       uuid REFERENCES batches (id)
);
CREATE INDEX idx_delivery_lines_product ON delivery_lines (tenant_id, product_id);

-- ---------------------------------------------------------------------
-- Retours fournisseurs (périmés, casse, erreur de livraison…) jusqu'à l'avoir
-- ---------------------------------------------------------------------
CREATE TABLE supplier_returns
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid         NOT NULL REFERENCES tenants (id),
    number             varchar(30)  NOT NULL,
    supplier_id        uuid         NOT NULL REFERENCES suppliers (id),
    delivery_id        uuid REFERENCES deliveries (id),
    status             varchar(20)  NOT NULL CHECK (status IN ('DRAFT', 'SHIPPED', 'CREDITED', 'CANCELLED')),
    reason             varchar(30)  NOT NULL,
    total              bigint       NOT NULL DEFAULT 0,
    shipped_at         timestamptz,
    credit_reference   varchar(60),
    credited_amount    bigint,
    credited_at        timestamptz,
    notes              varchar(1000),
    created_at         timestamptz  NOT NULL DEFAULT now(),
    created_by         varchar(160),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    updated_by         varchar(160),
    version            bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, number)
);

CREATE TABLE supplier_return_lines
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    return_id   uuid         NOT NULL REFERENCES supplier_returns (id) ON DELETE CASCADE,
    product_id  uuid         NOT NULL REFERENCES products (id),
    batch_id    uuid         NOT NULL REFERENCES batches (id),
    label       varchar(250) NOT NULL,
    lot_number  varchar(60),
    expiry_date date,
    boxes       integer      NOT NULL DEFAULT 0 CHECK (boxes >= 0),
    units       integer      NOT NULL DEFAULT 0 CHECK (units >= 0),
    unit_cost   bigint       NOT NULL DEFAULT 0,
    amount      bigint       NOT NULL DEFAULT 0
);

-- ---------------------------------------------------------------------
-- Row Level Security
-- ---------------------------------------------------------------------
DO
$$
    DECLARE
        t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY ['suppliers','purchase_orders','purchase_order_lines','deliveries','delivery_lines',
            'supplier_returns','supplier_return_lines']
            LOOP
                EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id))', t);
            END LOOP;
    END
$$;

-- ---------------------------------------------------------------------
-- Profil d'échange générique (version 1) pour chaque fournisseur du référentiel.
-- Le format réel de chaque extranet sera publié en version 2 depuis la console.
-- ---------------------------------------------------------------------
INSERT INTO supplier_exchange_profiles (id, supplier_id, version, active, config, notes, published_by)
SELECT gen_random_uuid(), s.id, 1, true, '{
  "order": {"separator": ";", "encoding": "WINDOWS-1252", "header": true, "codeType": "CIP", "decimalComma": true,
            "columns": [{"header": "CODE", "field": "CODE"}, {"header": "DESIGNATION", "field": "LABEL"},
                        {"header": "QUANTITE", "field": "QUANTITY"}]},
  "deliveryCsv": {"columns": {"code": "CODE", "label": "DESIGNATION", "quantity": "QUANTITE", "freeQuantity": "UG",
                              "lot": "LOT", "expiry": "PEREMPTION", "unitPrice": "PU", "vatRate": "TVA"},
                  "dateFormat": "dd/MM/yyyy"},
  "deliveryPdf": {"referencePattern": "(?i)BL\\s*(?:N[°o]\\s*)?:?\\s*(?<ref>[A-Z0-9-]+)",
                  "linePattern": "^(?<code>\\d{6,14})\\s+(?<label>.+?)\\s+(?<lot>[A-Z0-9-]+)\\s+(?<expiry>\\d{2}/\\d{2}/\\d{4})\\s+(?<quantity>\\d+)\\s+(?<free>\\d+)\\s+(?<price>[\\d ]+)$",
                  "dateFormat": "dd/MM/yyyy"}
}'::jsonb, 'Format générique à confirmer avec le fournisseur', 'migration'
FROM global_suppliers s;

-- Fournisseurs du référentiel proposés aux pharmacies existantes
INSERT INTO suppliers (id, tenant_id, global_supplier_id, code, name, extranet_url, phone, email)
SELECT gen_random_uuid(), t.id, s.id, s.code, s.name, s.extranet_url, s.phone, s.email
FROM tenants t
         CROSS JOIN global_suppliers s
WHERE s.active;

INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('DELIVERY_PRICE_CHANGE', 'Prix d''achat modifié à la réception d''un BL', '["IN_APP"]', false)
ON CONFLICT DO NOTHING;

-- Motifs de retour fournisseur
INSERT INTO reference_values (id, list_type, code, label, sort_order)
VALUES (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'EXPIRED', 'Périmé', 1),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'SHORT_EXPIRY', 'Péremption trop courte', 2),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'DAMAGED', 'Abîmé / cassé à la livraison', 3),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'DELIVERY_ERROR', 'Erreur de livraison', 4),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'NOT_ORDERED', 'Article non commandé', 5),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'RECALL', 'Rappel de lot', 6),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'OTHER', 'Autre', 99)
ON CONFLICT DO NOTHING;
