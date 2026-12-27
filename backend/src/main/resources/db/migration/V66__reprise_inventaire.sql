-- Reprise d'un inventaire validé (27/12/2026) : l'inventaire repasse en comptage pour ajouter des comptages
-- (articles créés après la validation, produits inconnus devenus des fiches). À la validation de la reprise, seuls
-- les comptages faits depuis la reprise (counted_at > reopened_at) touchent au stock ; les comptages déjà validés
-- ne se modifient plus. closed_at reste la date de la première validation ; completed_at, celle de la dernière reprise.
ALTER TABLE inventory_campaigns
    ADD COLUMN reopened_at timestamptz,
    ADD COLUMN reopened_by varchar(160),
    ADD COLUMN reopen_count integer NOT NULL DEFAULT 0,
    ADD COLUMN completed_at timestamptz,
    ADD COLUMN completed_by varchar(160);
