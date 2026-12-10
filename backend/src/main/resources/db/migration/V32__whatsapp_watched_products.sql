-- Produits surveillés à la vente : le titulaire est prévenu (notification + WhatsApp) quand l'un d'eux est vendu,
-- à chaque vente ou à partir d'une quantité ; option « tous les produits sur liste (I, II, stupéfiants) ».
-- Format : {"listed": false, "items": [{"productId": "...", "minQty": 0}]}
ALTER TABLE whatsapp_settings ADD COLUMN watched_products jsonb NOT NULL DEFAULT '{}'::jsonb;

-- Résumé financier envoyé automatiquement au titulaire le 1er du mois : dernier mois envoyé (pas de double envoi).
ALTER TABLE whatsapp_settings ADD COLUMN last_statement_month varchar(7);
