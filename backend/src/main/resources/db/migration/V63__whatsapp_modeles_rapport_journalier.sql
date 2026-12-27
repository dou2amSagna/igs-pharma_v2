-- WhatsApp : un modèle « Utilitaire » approuvé par Meta pour chaque message automatique (texte fixe et variables
-- précises, voir WaTemplates), envois automatiques réduits à l'essentiel et rapport de fin de journée au titulaire.

-- File d'envoi : modèle utilisé et ses paramètres (chiffrés : le mot de passe provisoire d'un compte en fait partie ;
-- effacés une fois le message parti)
ALTER TABLE whatsapp_outbox ADD COLUMN template varchar(60);
ALTER TABLE whatsapp_outbox ADD COLUMN template_params text;

-- Réglages de la pharmacie
--   templates_enabled : les modèles IGS sont approuvés dans le compte Meta de la pharmacie (son propre compte)
--   daily_report_time : heure du rapport de fin de journée (avant 06:00 : rapport de la veille, journée complète)
--   customer_document : pièce jointe envoyée au client enregistré après une vente (RECEIPT : reçu, INVOICE : facture)
ALTER TABLE whatsapp_settings ADD COLUMN templates_enabled boolean NOT NULL DEFAULT false;
ALTER TABLE whatsapp_settings ADD COLUMN daily_report_time varchar(5) NOT NULL DEFAULT '22:00'
    CHECK (daily_report_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$');
ALTER TABLE whatsapp_settings ADD COLUMN daily_report_sent_on date;
ALTER TABLE whatsapp_settings ADD COLUMN customer_document varchar(10) NOT NULL DEFAULT 'RECEIPT'
    CHECK (customer_document IN ('RECEIPT', 'INVOICE'));

-- Compte IGS (console) : modèles IGS approuvés, compte WhatsApp Business (WABA) pour relire leur statut chez Meta
ALTER TABLE platform_whatsapp ADD COLUMN templates_enabled boolean NOT NULL DEFAULT false;
ALTER TABLE platform_whatsapp ADD COLUMN waba_id varchar(30);
ALTER TABLE platform_whatsapp ADD COLUMN template_status jsonb;
ALTER TABLE platform_whatsapp ADD COLUMN template_checked_at timestamptz;

-- Version de l'API Graph : v21.0 (octobre 2024) arrive en fin de vie, v25.0 est celle de l'application Meta d'IGS
ALTER TABLE whatsapp_settings ALTER COLUMN api_version SET DEFAULT 'v25.0';
ALTER TABLE platform_whatsapp ALTER COLUMN api_version SET DEFAULT 'v25.0';
UPDATE whatsapp_settings SET api_version = 'v25.0' WHERE api_version = 'v21.0';
UPDATE platform_whatsapp SET api_version = 'v25.0' WHERE api_version = 'v21.0';

INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('DAILY_REPORT', 'Rapport de fin de journée (au titulaire)', '["IN_APP","WHATSAPP"]', false)
ON CONFLICT (code) DO NOTHING;
