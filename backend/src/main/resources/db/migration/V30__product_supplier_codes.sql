-- =====================================================================
-- IGS Pharma v2 - V30 : codes article de chaque grossiste (« CIP fournisseur »)
-- =====================================================================
-- Chaque grossiste (Laborex, Ubipharm, Sodipharm, Duopharm…) a son propre code pour un même article, le plus
-- souvent à 7 chiffres. Le référentiel en connaît une partie (global_product_codes, type SUPPLIER) ; la pharmacie
-- saisit ici les siens dans la fiche produit, un code par fournisseur. Ils servent au bon de commande envoyé au
-- grossiste et au rapprochement de ses bons de livraison. Ce ne sont pas des codes-barres : deux grossistes
-- peuvent donner le même numéro à deux articles différents, l'unicité est donc par fournisseur.

CREATE TABLE product_supplier_codes
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    product_id  uuid         NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    supplier_id uuid         NOT NULL REFERENCES suppliers (id) ON DELETE CASCADE,
    code        varchar(60)  NOT NULL,
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    updated_by  varchar(160),
    UNIQUE (product_id, supplier_id),
    UNIQUE (tenant_id, supplier_id, code)
);
CREATE INDEX idx_product_supplier_codes_supplier ON product_supplier_codes (supplier_id, code);
ALTER TABLE product_supplier_codes ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON product_supplier_codes
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
