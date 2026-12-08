-- Achats : une ligne de BL enregistrée sans date de péremption valide (absente ou déjà passée) reste « en attente de
-- complétion » : le BL est enregistré (facture, dette fournisseur), mais la ligne n'entre en stock qu'une fois complétée.
ALTER TABLE delivery_lines ADD COLUMN awaiting_completion boolean NOT NULL DEFAULT false;
CREATE INDEX idx_delivery_lines_awaiting ON delivery_lines (tenant_id, delivery_id) WHERE awaiting_completion;
