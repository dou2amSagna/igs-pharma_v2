-- 1. Stock négatif : une vente au-delà du stock (livraison rangée mais pas encore saisie) est permise, avec alerte à
--    la caisse. Le manque est porté par un lot « à régulariser » de l'article (quantités négatives, un seul par article),
--    soldé automatiquement par la prochaine entrée en stock de l'article (BL, entrée manuelle, inventaire).
ALTER TABLE batches ADD COLUMN deficit boolean NOT NULL DEFAULT false;
ALTER TABLE batches DROP CONSTRAINT batches_sealed_boxes_check;
ALTER TABLE batches DROP CONSTRAINT batches_loose_units_check;
ALTER TABLE batches ADD CONSTRAINT batches_quantities_check CHECK (
    (deficit AND sealed_boxes <= 0 AND loose_units <= 0) OR (NOT deficit AND sealed_boxes >= 0 AND loose_units >= 0));
CREATE UNIQUE INDEX ux_batches_deficit ON batches (tenant_id, product_id) WHERE deficit;

-- Régularisation : quantités passées d'un lot reçu au lot « à régulariser » (mouvement interne, total inchangé)
ALTER TABLE stock_movements DROP CONSTRAINT stock_movements_movement_type_check;
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_movement_type_check CHECK (movement_type IN
    ('OPENING', 'RECEIPT', 'ADJUSTMENT', 'DECONDITION', 'INVENTORY', 'SALE', 'RETURN', 'SUPPLIER_RETURN', 'REGULARIZATION'));

-- 2. Suppression d'un achat enregistré (BL saisi deux fois…) : droit dédié, donné par défaut au seul titulaire.
--    L'achat est retiré (statut CANCELLED, motif et auteur gardés), son stock est sorti, sa facture et ses paiements annulés.
INSERT INTO permissions (code, module, description, mobile_allowed, sort_order)
VALUES ('purchase:delete', 'ACHATS', 'Supprimer un achat enregistré (BL) : stock retiré, facture et paiements annulés', false, 41);
INSERT INTO role_template_permissions (template_code, permission_code)
SELECT code, 'purchase:delete' FROM role_templates WHERE code = 'TITULAIRE';
INSERT INTO role_permissions (role_id, permission_code, tenant_id)
SELECT id, 'purchase:delete', tenant_id FROM roles WHERE code = 'TITULAIRE'
ON CONFLICT DO NOTHING;

ALTER TABLE deliveries ADD COLUMN deleted_at timestamptz;
ALTER TABLE deliveries ADD COLUMN deleted_by varchar(160);
ALTER TABLE deliveries ADD COLUMN delete_reason varchar(300);
