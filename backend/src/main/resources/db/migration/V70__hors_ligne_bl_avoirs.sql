-- Hors ligne, suite de V59 : BL saisi à la main ou chargé (CSV, Excel) et avoirs clients faits pendant une coupure
-- partent dans le journal du poste et sont rejoués au retour du réseau, dans l'ordre, avec les ventes et la caisse.
--   PURCHASE_ENTRY : BL (entrée en stock, facture et paiement éventuels)
--   AVOIR_CREATE   : avoir client (produits dus, paiement d'avance)
--   AVOIR_MONEY    : avoir en argent (argent reçu ou accordé)
--   AVOIR_ACTION   : paiement, contact, retrait ou livraison, annulation d'un avoir

ALTER TABLE sync_operations DROP CONSTRAINT IF EXISTS sync_operations_op_type_check;
ALTER TABLE sync_operations ADD CONSTRAINT sync_operations_op_type_check
    CHECK (op_type IN ('SALE', 'INVENTORY_COUNTS', 'CASH_SESSION_OPEN', 'CASH_SESSION_CLOSE',
                       'PURCHASE_ENTRY', 'AVOIR_CREATE', 'AVOIR_MONEY', 'AVOIR_ACTION'));
