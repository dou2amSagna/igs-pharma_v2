-- Compte WhatsApp Business général d'IGS Pharma, réglé dans la console (onglet WhatsApp) : il sert à toutes les
-- pharmacies qui n'ont pas leur propre compte Meta (Administration › WhatsApp). Une seule ligne (id = 1) ; le jeton
-- d'accès est chiffré (SecretBox) et jamais réaffiché. Sans ligne, les variables d'environnement WHATSAPP_* servent.
CREATE TABLE platform_whatsapp
(
    id                smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    enabled           boolean      NOT NULL DEFAULT true,
    phone_number_id   varchar(30),
    api_version       varchar(10)  NOT NULL DEFAULT 'v21.0',
    access_token_enc  varchar(2000),
    -- modèles approuvés par Meta (corps avec une variable {{1}}) pour écrire hors de la fenêtre de 24 h
    alert_template    varchar(120),
    document_template varchar(120),
    template_lang     varchar(10)  NOT NULL DEFAULT 'fr',
    last_test         jsonb,
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    updated_by        varchar(160)
);

-- Journal : quel compte a envoyé le message (pharmacy : compte de la pharmacie ; platform : compte IGS)
ALTER TABLE whatsapp_outbox ADD COLUMN account varchar(12);
