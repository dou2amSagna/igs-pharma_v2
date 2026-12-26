-- Règlement groupé d'un fournisseur : la facture récapitulative du fournisseur (quinzaine, mois ou période choisie)
-- payée en une fois. Un seul mouvement de trésorerie (chèque ou virement) pour le total, réparti en paiements sur les
-- factures et BL couverts, du plus ancien au plus récent. La facture du fournisseur (PDF ou photo) est jointe.
CREATE TABLE supplier_settlements
(
    id                      uuid PRIMARY KEY,
    tenant_id               uuid         NOT NULL REFERENCES tenants (id),
    number                  varchar(30)  NOT NULL,
    supplier_id             uuid         NOT NULL REFERENCES suppliers (id),
    -- facture récapitulative du fournisseur (n°, date, période couverte, fichier joint)
    supplier_invoice_number varchar(60),
    invoice_date            date,
    period_from             date,
    period_to               date,
    attachment_media_id     uuid REFERENCES media (id),
    -- factures et BL couverts (sélection), et leurs totaux
    invoice_ids             jsonb        NOT NULL DEFAULT '[]'::jsonb,
    total_ht                bigint       NOT NULL DEFAULT 0,
    total_vat               bigint       NOT NULL DEFAULT 0,
    total_ttc               bigint       NOT NULL DEFAULT 0,
    -- règlement : montant (tout ou partie du reste dû de la sélection), moyen, compte, chèque, référence
    amount                  bigint       NOT NULL CHECK (amount > 0),
    payment_date            date         NOT NULL,
    method                  varchar(20)  NOT NULL CHECK (method IN ('CASH', 'CHEQUE', 'TRANSFER', 'WAVE', 'ORANGE_MONEY', 'FREE_MONEY')),
    bank_account_id         uuid,
    cheque_id               uuid,
    reference               varchar(60),
    notes                   varchar(1000),
    status                  varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'CANCELLED')),
    cancel_reason           varchar(300),
    cancelled_at            timestamptz,
    cancelled_by            varchar(160),
    created_at              timestamptz  NOT NULL DEFAULT now(),
    created_by              varchar(160),
    updated_at              timestamptz  NOT NULL DEFAULT now(),
    updated_by              varchar(160),
    version                 bigint       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_supplier_settlements_number ON supplier_settlements (tenant_id, number);
CREATE INDEX idx_supplier_settlements_supplier ON supplier_settlements (tenant_id, supplier_id, payment_date DESC);
ALTER TABLE supplier_settlements ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON supplier_settlements
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- part d'un règlement groupé sur une facture
ALTER TABLE supplier_payments ADD COLUMN settlement_id uuid REFERENCES supplier_settlements (id);
CREATE INDEX idx_supplier_payments_settlement ON supplier_payments (settlement_id) WHERE settlement_id IS NOT NULL;
