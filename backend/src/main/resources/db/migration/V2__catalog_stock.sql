-- =====================================================================
-- IGS Pharma v2 - V2 : référentiel global, catalogue pharmacie, stock par
-- lot (FEFO, boîte / détail CH), inventaires, imports
-- =====================================================================

-- ---------------------------------------------------------------------
-- Référentiel global (géré dans la console)
-- ---------------------------------------------------------------------
CREATE TABLE reference_values
(
    id         uuid PRIMARY KEY,
    list_type  varchar(40)  NOT NULL,
    code       varchar(60)  NOT NULL,
    label      varchar(150) NOT NULL,
    sort_order integer      NOT NULL DEFAULT 0,
    active     boolean      NOT NULL DEFAULT true,
    UNIQUE (list_type, code)
);

CREATE TABLE global_suppliers
(
    id           uuid PRIMARY KEY,
    code         varchar(30)  NOT NULL UNIQUE,
    name         varchar(150) NOT NULL,
    extranet_url varchar(300),
    phone        varchar(40),
    email        varchar(160),
    active       boolean      NOT NULL DEFAULT true,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    created_by          varchar(160),
    updated_by          varchar(160),
    version             bigint NOT NULL DEFAULT 0
);

CREATE TABLE global_categories
(
    id         uuid PRIMARY KEY,
    code       varchar(40)  NOT NULL UNIQUE,
    name       varchar(120) NOT NULL,
    parent_id  uuid REFERENCES global_categories (id),
    icon       varchar(40),
    sort_order integer      NOT NULL DEFAULT 0,
    active     boolean      NOT NULL DEFAULT true
);

CREATE TABLE global_products
(
    id                  uuid PRIMARY KEY,
    designation         varchar(250) NOT NULL,
    dci                 varchar(250),
    dosage              varchar(100),
    form                varchar(100),
    packaging           varchar(100),
    units_per_box       integer      NOT NULL DEFAULT 1 CHECK (units_per_box >= 1),
    retail_unit_label   varchar(40),
    laboratory          varchar(150),
    drug_schedule       varchar(10)  NOT NULL DEFAULT 'NONE' CHECK (drug_schedule IN ('NONE', 'A', 'B', 'C', 'ST')),
    rubric              varchar(20),
    therapeutic_class   varchar(150),
    category_id         uuid REFERENCES global_categories (id),
    public_price_box    bigint,
    public_price_retail bigint,
    vat_applicable      boolean      NOT NULL DEFAULT false,
    social_list         boolean      NOT NULL DEFAULT false,
    rx_required         boolean      NOT NULL DEFAULT false,
    status              varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'WITHDRAWN')),
    image_media_id      uuid,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    created_by          varchar(160),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    updated_by          varchar(160),
    version             bigint       NOT NULL DEFAULT 0
);
CREATE INDEX idx_gp_designation_trgm ON global_products USING gin (designation gin_trgm_ops);
CREATE INDEX idx_gp_dci_trgm ON global_products USING gin (dci gin_trgm_ops);

CREATE TABLE global_product_codes
(
    id                uuid PRIMARY KEY,
    global_product_id uuid        NOT NULL REFERENCES global_products (id) ON DELETE CASCADE,
    code_type         varchar(20) NOT NULL CHECK (code_type IN ('EAN', 'CIP', 'SUPPLIER', 'INTERNAL')),
    code              varchar(60) NOT NULL,
    supplier_id       uuid REFERENCES global_suppliers (id)
);
CREATE UNIQUE INDEX ux_gpc_code ON global_product_codes (code_type, code, coalesce(supplier_id, '00000000-0000-0000-0000-000000000000'::uuid));
CREATE INDEX idx_gpc_code ON global_product_codes (code);

-- ---------------------------------------------------------------------
-- Catalogue de la pharmacie
-- ---------------------------------------------------------------------
CREATE TABLE categories
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid         NOT NULL REFERENCES tenants (id),
    global_category_id uuid REFERENCES global_categories (id),
    name               varchar(120) NOT NULL,
    parent_id          uuid REFERENCES categories (id),
    icon               varchar(40),
    sort_order         integer      NOT NULL DEFAULT 0,
    active             boolean      NOT NULL DEFAULT true,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    version            bigint       NOT NULL DEFAULT 0,
    created_by          varchar(160),
    updated_by          varchar(160)
);
CREATE UNIQUE INDEX ux_categories_name ON categories (tenant_id, lower(name));

CREATE TABLE shelves
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    code       varchar(30) NOT NULL,
    name       varchar(100) NOT NULL,
    location   varchar(20) NOT NULL DEFAULT 'SALES_FLOOR' CHECK (location IN ('SALES_FLOOR', 'STOREROOM')),
    active     boolean     NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version    bigint      NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, code),
    created_by          varchar(160),
    updated_by          varchar(160)
);

CREATE TABLE products
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid         NOT NULL REFERENCES tenants (id),
    global_product_id  uuid REFERENCES global_products (id),
    internal_code      varchar(40),
    name               varchar(250) NOT NULL,
    dci                varchar(250),
    dosage             varchar(100),
    form               varchar(100),
    packaging          varchar(100),
    laboratory         varchar(150),
    category_id        uuid REFERENCES categories (id),
    shelf_id           uuid REFERENCES shelves (id),
    drug_schedule      varchar(10)  NOT NULL DEFAULT 'NONE' CHECK (drug_schedule IN ('NONE', 'A', 'B', 'C', 'ST')),
    rubric             varchar(20),
    social_list        boolean      NOT NULL DEFAULT false,
    rx_required        boolean      NOT NULL DEFAULT false,
    vat_rate           numeric(5, 2) NOT NULL DEFAULT 0,
    purchase_price_box bigint       NOT NULL DEFAULT 0 CHECK (purchase_price_box >= 0),
    sale_price_box     bigint       NOT NULL DEFAULT 0 CHECK (sale_price_box >= 0),
    retail_enabled     boolean      NOT NULL DEFAULT false,
    units_per_box      integer      NOT NULL DEFAULT 1 CHECK (units_per_box >= 1),
    retail_unit_label  varchar(40),
    retail_price       bigint CHECK (retail_price >= 0),
    reorder_min        integer      NOT NULL DEFAULT 0,
    reorder_max        integer      NOT NULL DEFAULT 0,
    track_stock        boolean      NOT NULL DEFAULT true,
    status             varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    attributes         jsonb        NOT NULL DEFAULT '{}'::jsonb,
    completeness       smallint     NOT NULL DEFAULT 0,
    image_media_id     uuid,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    created_by         varchar(160),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    updated_by         varchar(160),
    version            bigint       NOT NULL DEFAULT 0
);
CREATE INDEX idx_products_tenant ON products (tenant_id, status);
CREATE INDEX idx_products_name_trgm ON products USING gin (name gin_trgm_ops);
CREATE INDEX idx_products_dci_trgm ON products USING gin (dci gin_trgm_ops);
CREATE UNIQUE INDEX ux_products_global ON products (tenant_id, global_product_id) WHERE global_product_id IS NOT NULL;
CREATE UNIQUE INDEX ux_products_internal_code ON products (tenant_id, internal_code) WHERE internal_code IS NOT NULL;

CREATE TABLE product_barcodes
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    product_id uuid        NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    code_type  varchar(20) NOT NULL DEFAULT 'EAN' CHECK (code_type IN ('EAN', 'CIP', 'SUPPLIER', 'INTERNAL')),
    code       varchar(60) NOT NULL,
    UNIQUE (tenant_id, code)
);

CREATE TABLE price_history
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid        NOT NULL REFERENCES tenants (id),
    product_id         uuid        NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    purchase_price_box bigint      NOT NULL,
    sale_price_box     bigint      NOT NULL,
    retail_price       bigint,
    changed_at         timestamptz NOT NULL DEFAULT now(),
    changed_by         varchar(160)
);

-- Contributions des pharmacies au référentiel (articles absents du catalogue de référence)
CREATE TABLE catalog_contributions
(
    id                uuid PRIMARY KEY,
    tenant_id         uuid        NOT NULL REFERENCES tenants (id),
    product_id        uuid        NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    payload           jsonb       NOT NULL,
    status            varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    global_product_id uuid REFERENCES global_products (id),
    review_comment    varchar(500),
    reviewed_by       varchar(160),
    reviewed_at       timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------
-- Stock par lot : boîtes scellées + unités au détail (déconditionnement CH)
-- ---------------------------------------------------------------------
CREATE TABLE batches
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid        NOT NULL REFERENCES tenants (id),
    product_id         uuid        NOT NULL REFERENCES products (id),
    lot_number         varchar(60),
    expiry_date        date,
    sealed_boxes       integer     NOT NULL DEFAULT 0 CHECK (sealed_boxes >= 0),
    loose_units        integer     NOT NULL DEFAULT 0 CHECK (loose_units >= 0),
    purchase_price_box bigint      NOT NULL DEFAULT 0,
    supplier_name      varchar(150),
    received_at        timestamptz NOT NULL DEFAULT now(),
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),
    version            bigint      NOT NULL DEFAULT 0,
    created_by          varchar(160),
    updated_by          varchar(160)
);
CREATE INDEX idx_batches_product_expiry ON batches (product_id, expiry_date);
CREATE INDEX idx_batches_expiry ON batches (tenant_id, expiry_date);

CREATE TABLE stock_movements
(
    id             bigserial PRIMARY KEY,
    tenant_id      uuid        NOT NULL REFERENCES tenants (id),
    product_id     uuid        NOT NULL REFERENCES products (id),
    batch_id       uuid REFERENCES batches (id),
    movement_type  varchar(20) NOT NULL CHECK (movement_type IN
        ('OPENING', 'RECEIPT', 'ADJUSTMENT', 'DECONDITION', 'INVENTORY', 'SALE', 'RETURN', 'SUPPLIER_RETURN')),
    boxes_delta    integer     NOT NULL DEFAULT 0,
    units_delta    integer     NOT NULL DEFAULT 0,
    reason         varchar(60),
    comment        varchar(500),
    reference_type varchar(40),
    reference_id   varchar(60),
    user_id        uuid,
    user_name      varchar(160),
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_movements_product ON stock_movements (product_id, created_at DESC);

-- ---------------------------------------------------------------------
-- Inventaires
-- ---------------------------------------------------------------------
CREATE TABLE inventory_campaigns
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    name        varchar(150) NOT NULL,
    location    varchar(20)  NOT NULL CHECK (location IN ('SALES_FLOOR', 'STOREROOM', 'ALL')),
    scope       varchar(10)  NOT NULL DEFAULT 'PARTIAL' CHECK (scope IN ('FULL', 'PARTIAL')),
    status      varchar(20)  NOT NULL DEFAULT 'PLANNED' CHECK (status IN ('PLANNED', 'IN_PROGRESS', 'CLOSED', 'CANCELLED')),
    planned_for date,
    started_at  timestamptz,
    closed_at   timestamptz,
    closed_by   varchar(160),
    notes       varchar(1000),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    created_by  varchar(160),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    version     bigint       NOT NULL DEFAULT 0,
    updated_by          varchar(160)
);

CREATE TABLE inventory_counts
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid        NOT NULL REFERENCES tenants (id),
    campaign_id    uuid        NOT NULL REFERENCES inventory_campaigns (id) ON DELETE CASCADE,
    product_id     uuid        NOT NULL REFERENCES products (id),
    batch_id       uuid REFERENCES batches (id),
    shelf_id       uuid REFERENCES shelves (id),
    counted_boxes  integer     NOT NULL DEFAULT 0,
    counted_units  integer     NOT NULL DEFAULT 0,
    client_uuid    uuid        NOT NULL,
    device_id      uuid,
    counted_by     uuid,
    counted_by_name varchar(160),
    counted_at     timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, client_uuid)
);
CREATE INDEX idx_inventory_counts_campaign ON inventory_counts (campaign_id, product_id);

CREATE TABLE inventory_results
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid    NOT NULL REFERENCES tenants (id),
    campaign_id     uuid    NOT NULL REFERENCES inventory_campaigns (id) ON DELETE CASCADE,
    product_id      uuid    NOT NULL REFERENCES products (id),
    batch_id        uuid REFERENCES batches (id),
    expected_units  integer NOT NULL,
    counted_units   integer NOT NULL,
    diff_units      integer NOT NULL,
    unit_cost       bigint  NOT NULL DEFAULT 0,
    value_diff      bigint  NOT NULL DEFAULT 0,
    expiry_date     date
);
CREATE INDEX idx_inventory_results_campaign ON inventory_results (campaign_id);

-- ---------------------------------------------------------------------
-- Imports (tenant_id NULL = import du référentiel global par la console)
-- ---------------------------------------------------------------------
CREATE TABLE import_jobs
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid REFERENCES tenants (id),
    import_type varchar(30)  NOT NULL,
    status      varchar(20)  NOT NULL CHECK (status IN ('PENDING', 'RUNNING', 'VALIDATED', 'COMPLETED', 'FAILED')),
    dry_run     boolean      NOT NULL,
    file_name   varchar(255),
    total_rows  integer      NOT NULL DEFAULT 0,
    inserted    integer      NOT NULL DEFAULT 0,
    updated     integer      NOT NULL DEFAULT 0,
    skipped     integer      NOT NULL DEFAULT 0,
    error_count integer      NOT NULL DEFAULT 0,
    errors      jsonb        NOT NULL DEFAULT '[]'::jsonb,
    message     varchar(1000),
    created_by  varchar(160),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    finished_at timestamptz
);

-- ---------------------------------------------------------------------
-- Row Level Security
-- ---------------------------------------------------------------------
DO
$$
    DECLARE
        t text;
    BEGIN
        FOREACH t IN ARRAY ARRAY ['categories','shelves','products','product_barcodes','price_history',
            'catalog_contributions','batches','stock_movements','inventory_campaigns','inventory_counts',
            'inventory_results']
            LOOP
                EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
                EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id))', t);
            END LOOP;
    END
$$;

ALTER TABLE import_jobs ENABLE ROW LEVEL SECURITY;
CREATE POLICY import_isolation ON import_jobs
    USING (app_tenant_matches(tenant_id) OR (tenant_id IS NULL AND coalesce(current_setting('app.bypass_rls', true), '') = 'on'))
    WITH CHECK (app_tenant_matches(tenant_id) OR (tenant_id IS NULL AND coalesce(current_setting('app.bypass_rls', true), '') = 'on'));
