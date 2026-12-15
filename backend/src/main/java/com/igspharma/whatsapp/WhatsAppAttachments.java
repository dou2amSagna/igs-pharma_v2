package com.igspharma.whatsapp;

/**
 * PDF joint à un message WhatsApp de la file d'envoi (reçu, rapport de clôture, résumé financier). Produit au moment
 * de l'envoi, dans le contexte de la pharmacie du message : la file ne garde que le type et la référence du document.
 */
public interface WhatsAppAttachments {

    String RECEIPT = "RECEIPT";
    String CASH_REPORT = "CASH_REPORT";
    String STATEMENT = "STATEMENT";

    record Attachment(byte[] pdf, String fileName) {
    }

    /** @return le PDF, ou null si le document n'existe plus (le message part alors sans pièce jointe). */
    Attachment render(String kind, String ref);
}
