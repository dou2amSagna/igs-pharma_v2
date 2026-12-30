-- Tiers payant (IPM, assurances, mutuelles) : facturation de fin de mois.
-- Le 1er du mois, pour chaque organisme qui l'a demandé, IGS établit le bordereau des ventes du mois écoulé à sa charge
-- et l'envoie par e-mail à l'adresse de sa fiche, avec le récapitulatif détaillé par patient et les factures des patients.
-- Sans envoi automatique (défaut), le titulaire reçoit un rappel des montants à facturer.
ALTER TABLE third_party_payers ADD COLUMN auto_monthly boolean NOT NULL DEFAULT false;
-- dernier mois traité (AAAA-MM) : un mois n'est traité qu'une fois par organisme
ALTER TABLE third_party_payers ADD COLUMN auto_last_month varchar(7);
