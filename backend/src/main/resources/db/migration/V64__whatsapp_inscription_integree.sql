-- Console › WhatsApp : branchement du numéro d'IGS par l'inscription intégrée de Meta (Embedded Signup), avec ou sans
-- coexistence avec l'application WhatsApp Business, puis création des modèles IGS par l'API dans le compte obtenu.
-- Table globale (aucune colonne tenant_id) : rien à classer dans DataResetPlan.

-- application Meta d'IGS (identifiant et configuration « WhatsApp Embedded Signup » de Facebook Login for Business)
ALTER TABLE platform_whatsapp ADD COLUMN app_id varchar(30);
ALTER TABLE platform_whatsapp ADD COLUMN signup_config_id varchar(30);
-- clé secrète de l'application, chiffrée (échange du code de l'inscription contre un jeton d'accès)
ALTER TABLE platform_whatsapp ADD COLUMN app_secret_enc varchar(2000);

-- dernier branchement : portefeuille Meta, numéro gardé dans l'application WhatsApp Business ou non, étapes passées
ALTER TABLE platform_whatsapp ADD COLUMN business_id varchar(30);
ALTER TABLE platform_whatsapp ADD COLUMN coexistence boolean NOT NULL DEFAULT false;
ALTER TABLE platform_whatsapp ADD COLUMN onboarded_at timestamptz;
ALTER TABLE platform_whatsapp ADD COLUMN onboarded_by varchar(160);
ALTER TABLE platform_whatsapp ADD COLUMN onboarding jsonb;
