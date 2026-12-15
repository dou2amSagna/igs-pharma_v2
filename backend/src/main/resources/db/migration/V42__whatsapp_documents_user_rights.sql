-- 1. Messages WhatsApp avec document joint : le reçu au client, le rapport de clôture et le résumé financier au
--    titulaire partent en PDF (produit au moment de l'envoi) ; le texte du message n'est plus qu'une courte légende.
ALTER TABLE whatsapp_outbox
    ADD COLUMN doc_kind varchar(30),
    ADD COLUMN doc_ref  varchar(80);

-- 2. Comptes des pharmacies : créés par l'équipe IGS (console) ; le titulaire affecte chaque personne à un profil,
--    change son profil et lui accorde ou retire des droits individuels.
UPDATE permissions
SET description = 'Affecter l''équipe aux profils et ajuster les droits de chacun (comptes créés par l''équipe IGS)'
WHERE code = 'users:manage';
