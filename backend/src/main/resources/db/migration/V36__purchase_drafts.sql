-- Brouillons de BL saisi à la main (écran Achat - BL) : la saisie en cours est mise de côté (retour à la caisse,
-- autre tâche) puis reprise, sur ce poste ou un autre. Rien n'entre en stock tant que le BL n'est pas enregistré.
-- payload : formulaire tel qu'à l'écran (fournisseur, n° de facture, lignes avec lot, péremption, prix...).
CREATE TABLE purchase_drafts
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    supplier_id   uuid,
    supplier_name varchar(200),
    reference     varchar(80),
    lines_count   integer      NOT NULL DEFAULT 0,
    total_ttc     bigint       NOT NULL DEFAULT 0,
    payload       jsonb        NOT NULL,
    version       integer      NOT NULL DEFAULT 0,
    created_by    varchar(160),
    created_at    timestamptz  NOT NULL DEFAULT now(),
    updated_by    varchar(160),
    updated_at    timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX idx_purchase_drafts_tenant ON purchase_drafts (tenant_id, updated_at DESC);
ALTER TABLE purchase_drafts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON purchase_drafts
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
