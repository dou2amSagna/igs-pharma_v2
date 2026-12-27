package com.igspharma.whatsapp;

/**
 * PDF joint à un message automatique, WhatsApp ou e-mail (reçu, rapport de clôture, résumé financier, documents d'un
 * tiers payant). Produit au moment de l'envoi, dans le contexte de la pharmacie du message : la file ne garde que le
 * type et la référence du document.
 */
public interface WhatsAppAttachments {

    String RECEIPT = "RECEIPT";
    /** Facture A4 d'une vente (réf. : identifiant de la vente). */
    String INVOICE = "INVOICE";
    String CASH_REPORT = "CASH_REPORT";
    String STATEMENT = "STATEMENT";
    /** Bordereau de facturation d'un tiers payant (réf. : identifiant du bordereau). */
    String PAYER_INVOICE = "PAYER_INVOICE";
    /** Récapitulatif d'un tiers payant (réf. : identifiant|AAAA-MM ou identifiant|AAAA). */
    String PAYER_STATEMENT = "PAYER_STATEMENT";
    /** Factures des patients réunies (réf. : claim:identifiant du bordereau, ou identifiant|période). */
    String PAYER_BILLS = "PAYER_BILLS";

    record Attachment(byte[] pdf, String fileName) {
    }

    /** @return le PDF, ou null si le document n'existe plus (le message part alors sans pièce jointe). */
    Attachment render(String kind, String ref);
}
