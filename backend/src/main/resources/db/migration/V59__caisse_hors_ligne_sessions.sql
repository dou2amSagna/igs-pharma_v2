-- Caisse hors ligne : l'ouverture et la clôture d'une session de caisse faites pendant une coupure
-- partent dans le journal du poste et sont rejouées au retour du réseau, dans l'ordre, avec les ventes.

ALTER TABLE sync_operations DROP CONSTRAINT IF EXISTS sync_operations_op_type_check;
ALTER TABLE sync_operations ADD CONSTRAINT sync_operations_op_type_check
    CHECK (op_type IN ('SALE', 'INVENTORY_COUNTS', 'CASH_SESSION_OPEN', 'CASH_SESSION_CLOSE'));

-- numéro provisoire (HL-…) d'une caisse ouverte pendant une coupure ; null pour une ouverture en ligne
ALTER TABLE cash_sessions ADD COLUMN IF NOT EXISTS offline_number varchar(40);
