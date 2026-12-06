-- =====================================================================
-- V9 : champs personnalisés par pharmacie (fin de la phase 1).
-- Les valeurs sont stockées dans products.attributes (jsonb), sous la clé « code » de la définition ;
-- l'index GIN permet les filtres et la recherche.
-- =====================================================================
CREATE TABLE custom_field_definitions
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    entity_type varchar(30)  NOT NULL DEFAULT 'PRODUCT' CHECK (entity_type IN ('PRODUCT')),
    code        varchar(40)  NOT NULL CHECK (code ~ '^[a-z][a-z0-9_]{0,39}$'),
    label       varchar(100) NOT NULL,
    field_type  varchar(20)  NOT NULL CHECK (field_type IN ('TEXT', 'NUMBER', 'DATE', 'BOOLEAN', 'LIST')),
    options     jsonb        NOT NULL DEFAULT '[]'::jsonb,
    required    boolean      NOT NULL DEFAULT false,
    searchable  boolean      NOT NULL DEFAULT false,
    show_in_list boolean     NOT NULL DEFAULT false,
    sort_order  integer      NOT NULL DEFAULT 0,
    active      boolean      NOT NULL DEFAULT true,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    created_by  varchar(160),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    updated_by  varchar(160),
    version     bigint       NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, entity_type, code)
);

ALTER TABLE custom_field_definitions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON custom_field_definitions
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE INDEX idx_products_attributes ON products USING gin (attributes jsonb_path_ops);

-- Filtre exact sur les champs personnalisés : filter = objet JSON {"code": valeur, ...}
CREATE OR REPLACE FUNCTION igs_attrs_match(attrs jsonb, filter text) RETURNS boolean
    LANGUAGE sql IMMUTABLE AS
$$
SELECT attrs @> filter::jsonb
$$;

-- Recherche libre dans les champs personnalisés « recherchables » : keys = codes séparés par des virgules
CREATE OR REPLACE FUNCTION igs_attrs_search(attrs jsonb, keys text, q text) RETURNS boolean
    LANGUAGE sql IMMUTABLE AS
$$
SELECT EXISTS (SELECT 1 FROM unnest(string_to_array(keys, ',')) k
               WHERE attrs ->> k ILIKE '%' || q || '%')
$$;
