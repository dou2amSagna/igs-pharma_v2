-- =====================================================================
-- IGS Pharma v2 - V39 : remises libres, crédit client
-- =====================================================================
-- Remises : plus de plafond par profil ni de validation ; chaque remise est signalée au titulaire (notification dans
-- l'application et WhatsApp selon ses réglages). La colonne roles.max_discount_pct est gardée, sans effet.
-- Crédit client : dans le plafond accordé au client, toute caisse lui vend à crédit et encaisse ses remboursements ;
-- au-delà, ou pour un client sans crédit, un responsable (droit « Crédit clients ») le fait ou le valide par PIN.

INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('DISCOUNT_GRANTED', 'Remise accordée à la caisse (au titulaire)', '["IN_APP","WHATSAPP"]', false)
ON CONFLICT (code) DO NOTHING;

UPDATE permissions
SET description = 'Remise à la caisse (libre pour tous les vendeurs, le titulaire est prévenu)'
WHERE code = 'pos:discount';

UPDATE permissions
SET description = 'Crédit clients : accorder un crédit (plafond), vendre au-delà, bons et tiers payant'
WHERE code = 'credit:manage';
