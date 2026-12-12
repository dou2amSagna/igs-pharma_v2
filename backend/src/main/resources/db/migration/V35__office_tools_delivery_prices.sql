-- 1. BL saisi à la main (terminologie d'IGS en ligne) : prix public de la ligne (prix de vente de la fiche, mis à jour
--    à l'entrée en stock) et ligne facturée mais non livrée (hors stock, comptée dans la facture : avoir à réclamer).
ALTER TABLE delivery_lines ADD COLUMN sale_price bigint CHECK (sale_price IS NULL OR sale_price >= 0);
ALTER TABLE delivery_lines ADD COLUMN not_delivered boolean NOT NULL DEFAULT false;

-- 2. Outils de l'officine : un document JSON par sujet et par pharmacie (position et itinéraires, papier à en-tête,
--    modèles et historique des lettres, signature, paramètres et suivi Pharma ML ; secrets Pharma ML chiffrés).
--    version : compteur d'enregistrements, pour refuser l'écrasement d'une modification faite entre-temps.
CREATE TABLE office_documents
(
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    kind       varchar(32) NOT NULL,
    data       jsonb       NOT NULL DEFAULT '{}'::jsonb,
    version    integer     NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by varchar(160),
    PRIMARY KEY (tenant_id, kind)
);
ALTER TABLE office_documents ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON office_documents
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
