-- ---------------------------------------------------------------------------------------------------------------------
-- Contrôle de stock après caisse : il ne modifie jamais le stock. À la validation, la caisse voit la liste des écarts,
-- corrige ses ventes mal saisies puis revérifie ; un écart qui disparaît est classé « corrigé à la caisse » (CORRECTED).
-- Les écarts restants ne passent au titulaire (alerte, Gestion des stocks › Écarts de stock) qu'à la fermeture de la
-- caisse : confirmed_at reste vide tant que la caisse du contrôle (ou celle dont on recompte les ventes) est ouverte.
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_controls
    ADD COLUMN confirmed_at      timestamptz,
    -- caisse ouverte dont la fermeture transmet les écarts restants au titulaire
    ADD COLUMN review_session_id uuid REFERENCES cash_sessions (id) ON DELETE SET NULL;
-- contrôles déjà faits : transmis au titulaire (alerte envoyée à la validation)
UPDATE stock_controls SET confirmed_at = coalesce(closed_at, created_at) WHERE status <> 'OPEN';
CREATE INDEX idx_stock_controls_review ON stock_controls (review_session_id) WHERE confirmed_at IS NULL;

ALTER TABLE stock_control_lines DROP CONSTRAINT IF EXISTS stock_control_lines_resolution_check;
ALTER TABLE stock_control_lines
    ADD CONSTRAINT stock_control_lines_resolution_check CHECK (resolution IN ('ADJUSTED', 'KEPT', 'CORRECTED'));
-- comptage de départ, gardé quand la caisse revérifie un écart (la ligne porte alors le dernier comptage)
ALTER TABLE stock_control_lines ADD COLUMN first_counted_qty numeric(12, 2);
-- heure du dernier comptage de la ligne (revérification) : base des ventes et entrées faites depuis
ALTER TABLE stock_control_lines ADD COLUMN recounted_at timestamptz;
