-- Inventaire : type (stock, dispensation, démarrage) et périmètre réellement enregistrés sur la campagne.
-- Jusqu'ici seuls « FULL / PARTIAL » étaient gardés : les rayons choisis et la période d'un inventaire de dispensation
-- restaient sur le poste qui avait créé l'inventaire. Les colonnes sont facultatives : les campagnes existantes
-- restent des inventaires de stock sans restriction de rayon.
ALTER TABLE inventory_campaigns
    ADD COLUMN kind varchar(20) NOT NULL DEFAULT 'STOCK',
    ADD COLUMN zones text,
    ADD COLUMN include_no_zone boolean NOT NULL DEFAULT false,
    ADD COLUMN period_from date,
    ADD COLUMN period_to date;

ALTER TABLE inventory_campaigns
    ADD CONSTRAINT inventory_campaigns_kind_check CHECK (kind IN ('STOCK', 'DISPENSATION', 'OPENING'));
