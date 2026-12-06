-- =====================================================================
-- V12 : moyens de paiement (actifs, frais de transfert) et compléments issus du recoupement IGS v1.
-- =====================================================================

-- Moyens de paiement de la pharmacie : actif ou non, frais retenus par l'opérateur (% du montant).
-- En IGS v1, 1 % des paiements Wave / Orange Money, à la charge de la pharmacie.
CREATE TABLE payment_method_settings
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid          NOT NULL REFERENCES tenants (id),
    method     varchar(20)   NOT NULL CHECK (method IN ('CASH', 'WAVE', 'ORANGE_MONEY', 'FREE_MONEY', 'CARD', 'CHEQUE',
                                                        'TRANSFER', 'CREDIT')),
    active     boolean       NOT NULL DEFAULT true,
    fee_pct    numeric(5, 2) NOT NULL DEFAULT 0 CHECK (fee_pct >= 0 AND fee_pct <= 20),
    updated_at timestamptz   NOT NULL DEFAULT now(),
    updated_by varchar(160),
    UNIQUE (tenant_id, method)
);
ALTER TABLE payment_method_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payment_method_settings
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Frais retenus sur chaque paiement (Wave, Orange Money, carte…)
ALTER TABLE sale_payments ADD COLUMN fee_amount bigint NOT NULL DEFAULT 0 CHECK (fee_amount >= 0);

-- Motifs de retour fournisseur repris d'IGS v1
INSERT INTO reference_values (id, list_type, code, label, sort_order)
VALUES (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'OVER_DELIVERED', 'Quantité livrée supérieure à la facture', 7),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'UNDER_DELIVERED', 'Quantité livrée inférieure à la facture', 8),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'INVOICED_NOT_DELIVERED', 'Facturé non livré', 9),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'TOO_EXPENSIVE', 'Produit trop cher', 10),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'GOOD_CONDITION', 'Retour en bon état', 11),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'DUPLICATE_ORDER', 'Double commande', 12),
       (gen_random_uuid(), 'SUPPLIER_RETURN_REASON', 'LEAKING', 'Fuite du produit', 13),
       (gen_random_uuid(), 'ADJUSTMENT_REASON', 'DONATION', 'Don', 8)
ON CONFLICT (list_type, code) DO NOTHING;

-- Relevés complémentaires d'IGS v1 (facultatifs à la clôture) pour les pharmacies existantes
INSERT INTO reading_types (id, tenant_id, code, label, unit, min_value, max_value, required_at_close, sort_order)
SELECT gen_random_uuid(), t.id, v.code, v.label, v.unit, NULL, NULL, false, v.sort_order
FROM tenants t
         CROSS JOIN (VALUES ('LUMINOSITE', 'Luminosité', '%', 5),
                            ('INDEX_COMPTEUR', 'Index du compteur électrique', 'kWh', 6))
    AS v(code, label, unit, sort_order)
WHERE EXISTS (SELECT 1 FROM reading_types r WHERE r.tenant_id = t.id)
  AND NOT EXISTS (SELECT 1 FROM reading_types r WHERE r.tenant_id = t.id AND r.code = v.code);

-- Catégories de charges d'IGS v1 manquantes, pour les pharmacies existantes
INSERT INTO expense_categories (id, tenant_id, code, label, kind, sort_order)
SELECT gen_random_uuid(), t.id, v.code, v.label, v.kind, v.sort_order
FROM tenants t
         CROSS JOIN (VALUES ('ASSURANCE', 'Assurances', 'OPERATING', 12),
                            ('SECURITE_SOCIALE', 'Sécurité sociale (CSS, IPRES)', 'SALARY', 13),
                            ('ORDRE', 'Cotisation à l''Ordre des pharmaciens', 'TAX', 14),
                            ('PRESTATIONS', 'Prestations de services', 'OPERATING', 15),
                            ('FRAIS_VERSEMENT', 'Frais de versement bancaire', 'BANK', 16))
    AS v(code, label, kind, sort_order)
WHERE EXISTS (SELECT 1 FROM expense_categories c WHERE c.tenant_id = t.id)
  AND NOT EXISTS (SELECT 1 FROM expense_categories c WHERE c.tenant_id = t.id AND c.code = v.code);

-- Seuils de la pharmacie (en IGS v1 : table parametrage), utilisés quand l'appel ne les précise pas
ALTER TABLE tenants
    ADD COLUMN expiry_warning_days integer NOT NULL DEFAULT 90 CHECK (expiry_warning_days BETWEEN 7 AND 730),
    ADD COLUMN expiry_risk_days    integer NOT NULL DEFAULT 60 CHECK (expiry_risk_days BETWEEN 7 AND 730),
    ADD COLUMN order_cover_days    integer NOT NULL DEFAULT 15 CHECK (order_cover_days BETWEEN 1 AND 120),
    ADD COLUMN order_history_days  integer NOT NULL DEFAULT 30 CHECK (order_history_days BETWEEN 7 AND 365);
