-- ---------------------------------------------------------------------------------------------------------------------
-- Contrôle de stock après vente : caisse dont on recompte les produits vendus (caisse en cours, ou dernière caisse
-- fermée : l'équipe du matin vérifie, avant d'ouvrir, ce qu'a vendu l'équipe du soir, et inversement). session_id reste
-- la caisse ouverte au moment du comptage (éventuellement aucune).
-- ---------------------------------------------------------------------------------------------------------------------

ALTER TABLE stock_controls
    ADD COLUMN reference_session_id uuid REFERENCES cash_sessions (id) ON DELETE SET NULL;

CREATE INDEX idx_stock_controls_reference_session ON stock_controls (reference_session_id)
    WHERE reference_session_id IS NOT NULL;
