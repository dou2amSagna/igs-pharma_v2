-- ---------------------------------------------------------------------------------------------------------------------
-- Console IGS : enrôlement de l'application Authenticator.
--  * totp_pending_secret : nouvel appareil en cours d'enrôlement ; l'ancien reste valable jusqu'au premier code confirmé.
--  * platform_security   : 4 codes à 6 chiffres par défaut, valables pour tous les comptes de la console, tirés au
--                          hasard pour chaque installation, chiffrés (SecretBox), renouvelables par un administrateur.
--  * refresh_tokens.default_code : session ouverte avec un de ces codes (conservé au renouvellement du jeton).
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE platform_users ADD COLUMN totp_pending_secret varchar(64);
ALTER TABLE refresh_tokens ADD COLUMN default_code boolean NOT NULL DEFAULT false;

CREATE TABLE platform_security
(
    id                smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    default_codes_enc varchar(500) NOT NULL,
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    updated_by        varchar(160)
);
