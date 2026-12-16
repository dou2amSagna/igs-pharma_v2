package com.igspharma.purchasing.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Format d'échange d'un fournisseur (stocké en JSON, versionné) : export du BC au format de l'extranet, lecture du BL
 * en CSV / Excel, en texte (TXT) ou en PDF texte.
 * <p>
 * {@code deliveryCsv} et {@code deliveryPdf} décrivent le format principal (profils de version 1) ; {@code formats}
 * ajoute les autres fichiers que l'extranet produit (BL, facture, BL valorisé, export de commande…), chacun reconnu par
 * sa signature. À la lecture, les formats sont essayés dans l'ordre de {@link #deliveryFormats()}.
 */
public record ExchangeConfig(OrderFormat order, DeliveryCsv deliveryCsv, DeliveryPdf deliveryPdf,
                             List<DeliveryFormat> formats) {

    public ExchangeConfig(OrderFormat order, DeliveryCsv deliveryCsv, DeliveryPdf deliveryPdf) {
        this(order, deliveryCsv, deliveryPdf, null);
    }

    /** Champs exportables : CODE, LABEL, QUANTITY, UNIT_PRICE, ACCOUNT, ORDER_NUMBER, DATE. */
    public record Column(String header, String field) {
    }

    /**
     * Fichier de commande attendu par l'extranet du fournisseur.
     *
     * @param codeFallback      types de code essayés, dans l'ordre, pour un article sans code du type principal
     *                          (ex. SUPPLIER puis CIP puis EAN) ; un CIP 7 se déduit d'un CIP 13 (34009…) et inversement
     * @param trailingSeparator séparateur aussi en fin de ligne (« 2471272;2; »)
     * @param lineEnding        CRLF (défaut) ou LF
     */
    public record OrderFormat(String separator, String encoding, Boolean header, String codeType, Boolean decimalComma,
                              List<Column> columns, List<String> codeFallback, Boolean trailingSeparator,
                              String lineEnding) {
        public OrderFormat(String separator, String encoding, Boolean header, String codeType, Boolean decimalComma,
                           List<Column> columns) {
            this(separator, encoding, header, codeType, decimalComma, columns, null, null, null);
        }
    }

    /**
     * Colonnes du BL CSV / Excel : clés code, label, quantity, freeQuantity, lot, expiry, unitPrice, vatRate (voir
     * {@link DeliveryFormat}). Une valeur est le nom de la colonne, ou son numéro « #3 » (1 = première colonne).
     */
    public record DeliveryCsv(Map<String, String> columns, String dateFormat) {
    }

    /**
     * BL PDF (texte) : expression régulière appliquée à chaque ligne avec les groupes nommés code, label,
     * quantity, free, lot, expiry, price ; referencePattern (groupe ref) pour le n° du BL.
     */
    public record DeliveryPdf(String linePattern, String referencePattern, String dateFormat) {
    }

    /**
     * Un fichier que l'extranet du fournisseur produit.
     *
     * @param name                nom affiché (« BL valorisé CSV »)
     * @param kind                TABLE (CSV ou Excel), TEXT (fichier texte) ou PDF (PDF texte)
     * @param signature           expression cherchée dans les premières lignes (TABLE, TEXT) ou dans le texte (PDF) pour
     *                            reconnaître le fichier ; absente : format essayé quand le fournisseur est choisi
     * @param header              TABLE : la première ligne est un en-tête (défaut : oui)
     * @param columns             TABLE : clé → nom de colonne ou « #n » (code, barcode, altCodes « #13,#14 », label,
     *                            orderedQuantity, quantity, freeQuantity, lot, expiry, unitPrice, publicPrice, vatRate,
     *                            reference, date)
     * @param linePattern         TEXT / PDF : expression appliquée à chaque ligne (groupes code, barcode, label, ordered,
     *                            quantity, free, lot, expiry, price, public, vat)
     * @param referencePattern    TEXT / PDF : n° du document (groupe ref)
     * @param datePattern         TEXT / PDF : date du document (groupe date)
     * @param dateFormat          format des dates (péremption, date du document), ex. dd/MM/yyyy ou ddMMyyyy
     * @param continuationPattern TEXT / PDF : ligne qui prolonge la désignation de la ligne précédente (désignation coupée
     *                            à largeur fixe), recollée telle quelle
     */
    public record DeliveryFormat(String name, String kind, String signature, Boolean header, Map<String, String> columns,
                                 String linePattern, String referencePattern, String datePattern, String dateFormat,
                                 String continuationPattern) {

        public boolean table() {
            return "TABLE".equalsIgnoreCase(kind);
        }

        public boolean pdf() {
            return "PDF".equalsIgnoreCase(kind);
        }

        public boolean text() {
            return "TEXT".equalsIgnoreCase(kind);
        }
    }

    /** Formats de lecture des BL : ceux de {@code formats}, puis le CSV et le PDF principaux. */
    public List<DeliveryFormat> deliveryFormats() {
        List<DeliveryFormat> out = new ArrayList<>(formats == null ? List.of() : formats);
        if (deliveryCsv != null) {
            out.add(new DeliveryFormat("CSV", "TABLE", null, true, deliveryCsv.columns(), null, null, null,
                    deliveryCsv.dateFormat(), null));
        }
        if (deliveryPdf != null) {
            out.add(new DeliveryFormat("PDF", "PDF", null, null, null, deliveryPdf.linePattern(),
                    deliveryPdf.referencePattern(), null, deliveryPdf.dateFormat(), null));
        }
        return out;
    }
}
