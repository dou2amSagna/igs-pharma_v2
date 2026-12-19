-- Administration › Organisation : signature et cachet de la pharmacie gardés sur le serveur (avant : sur le seul poste qui
-- les avait téléversés), avec le représentant légal et la mention au-dessus de la signature. Le logo existait déjà
-- (logo_media_id, posé par la console) : le titulaire peut maintenant le changer lui-même.
ALTER TABLE tenant_branding
    ADD COLUMN signature_media_id uuid,
    ADD COLUMN stamp_media_id     uuid,
    ADD COLUMN signature_label    varchar(160),
    ADD COLUMN owner_name         varchar(160);
