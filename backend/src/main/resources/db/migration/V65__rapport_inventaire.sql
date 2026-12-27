-- Rapport d'inventaire (PDF pour le comptable) : chiffres figés à la validation et chiffres de l'ancien logiciel.
-- report : nombre de comptages, articles et boîtes comptés, valeurs au prix public et au prix de cession, péremptions,
--          marge estimée ; calculés une fois à la validation, aux prix de ce moment-là (un inventaire validé avant cette
--          version est calculé à la demande, aux prix du jour).
-- legacy_figures : chiffres notés dans l'ancien logiciel de la pharmacie (inventaire de démarrage sans inventaire global
--          précédent) : nombre de variétés, quantité totale, prix public total, prix de cession total.
-- Table déjà classée dans DataResetPlan (inventaires) : rien à ajouter.
ALTER TABLE inventory_campaigns
    ADD COLUMN report jsonb,
    ADD COLUMN legacy_figures jsonb;
