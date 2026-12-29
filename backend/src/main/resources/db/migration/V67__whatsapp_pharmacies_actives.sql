-- WhatsApp : la ligne de réglages d'une pharmacie est créée d'office par les tâches automatiques (rapport de fin de
-- journée toutes les 5 minutes, résumé financier du mois, produits suivis). Créée avant que le compte IGS soit réglé
-- dans la console, elle restait coupée, et la pharmacie n'envoyait rien une fois le compte réglé. Les lignes que
-- personne n'a réglées (ni enregistrement depuis Paramètres › WhatsApp, ni compte Meta propre) suivent désormais le
-- compte IGS ; une pharmacie qui a coupé WhatsApp elle-même garde son choix (updated_by renseigné).
UPDATE whatsapp_settings
SET enabled = true
WHERE enabled = false
  AND updated_by IS NULL
  AND access_token_enc IS NULL
  AND phone_number_id IS NULL;
