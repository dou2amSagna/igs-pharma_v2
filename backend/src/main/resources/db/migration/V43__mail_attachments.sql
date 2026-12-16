-- E-mails automatiques avec PDF joint : alertes de caisse au titulaire (rapport de clôture), documents transmis par
-- la pharmacie (facture d'une vente, bordereau et récapitulatif d'un tiers payant).
-- Chaque message garde le nom affiché de l'expéditeur (« Pharmacie X via IGS Pharma ») et l'adresse de réponse
-- (celle de la pharmacie), l'adresse d'envoi restant celle d'IGS Pharma (MAIL_FROM, domaine authentifié).
ALTER TABLE email_outbox
    ADD COLUMN from_name varchar(160),
    ADD COLUMN reply_to  varchar(160);

-- Pièces jointes : soit le PDF fourni (data, vidé après l'envoi), soit un document produit au moment de l'envoi
-- dans le contexte de la pharmacie (doc_kind + doc_ref : rapport de clôture, bordereau, récapitulatif...).
-- Comme email_outbox : file traitée par le système, sans RLS, jamais exposée par une API de pharmacie.
CREATE TABLE email_attachments
(
    id           uuid PRIMARY KEY,
    email_id     uuid         NOT NULL REFERENCES email_outbox (id) ON DELETE CASCADE,
    tenant_id    uuid REFERENCES tenants (id),
    position     smallint     NOT NULL DEFAULT 0,
    file_name    varchar(200) NOT NULL,
    content_type varchar(100) NOT NULL DEFAULT 'application/pdf',
    data         bytea,
    doc_kind     varchar(30),
    doc_ref      varchar(160),
    size_bytes   integer
);
CREATE INDEX idx_email_attachments_email ON email_attachments (email_id, position);

-- Envois de documents par la pharmacie : plafond journalier et historique (qui a envoyé quoi, à qui)
ALTER TABLE email_outbox
    ADD COLUMN ref_type varchar(40),
    ADD COLUMN ref_id   varchar(80),
    ADD COLUMN sent_by  varchar(160);
CREATE INDEX idx_email_outbox_tenant_type ON email_outbox (tenant_id, message_type, created_at);
