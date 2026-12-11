-- Inventaire : péremption lue sur les boîtes au comptage (téléphone ou ordinateur). À la validation, elle date le lot
-- compté (lot sans date, ou date corrigée) ou range les boîtes sur le lot de cette date (créé au besoin).
ALTER TABLE inventory_counts ADD COLUMN expiry_date date;

-- Péremption proposée par défaut aux compteurs (ajustable à chaque comptage) quand le lot n'a pas de date connue.
ALTER TABLE inventory_campaigns ADD COLUMN default_expiry date;
