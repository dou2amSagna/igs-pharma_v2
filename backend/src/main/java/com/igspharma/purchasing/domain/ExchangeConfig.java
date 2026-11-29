package com.igspharma.purchasing.domain;

import java.util.List;
import java.util.Map;

/**
 * Format d'échange d'un fournisseur (stocké en JSON, versionné) :
 * export du BC en CSV, lecture du BL en CSV / Excel et en PDF texte.
 */
public record ExchangeConfig(OrderFormat order, DeliveryCsv deliveryCsv, DeliveryPdf deliveryPdf) {

    /** Champs exportables : CODE, LABEL, QUANTITY, UNIT_PRICE, ACCOUNT, ORDER_NUMBER, DATE. */
    public record Column(String header, String field) {
    }

    /** Fichier de commande attendu par l'extranet du fournisseur. */
    public record OrderFormat(String separator, String encoding, Boolean header, String codeType, Boolean decimalComma,
                              List<Column> columns) {
    }

    /** Colonnes du BL CSV / Excel : clés code, label, quantity, freeQuantity, lot, expiry, unitPrice, vatRate. */
    public record DeliveryCsv(Map<String, String> columns, String dateFormat) {
    }

    /**
     * BL PDF (texte) : expression régulière appliquée à chaque ligne avec les groupes nommés code, label,
     * quantity, free, lot, expiry, price ; referencePattern (groupe ref) pour le n° du BL.
     */
    public record DeliveryPdf(String linePattern, String referencePattern, String dateFormat) {
    }
}
