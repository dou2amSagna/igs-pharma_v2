package com.igspharma.catalog.domain;

/** Énumérations du catalogue et du stock. */
public final class CatalogEnums {

    private CatalogEnums() {
    }

    /** Tableau réglementaire : A (Liste I), B, C (Liste II), ST, ou aucun. */
    public enum DrugSchedule { NONE, A, B, C, ST }

    public enum CodeType { EAN, CIP, SUPPLIER, INTERNAL }

    /** Emplacement : salle de vente ou magasin (réserve). */
    public enum Location { SALES_FLOOR, STOREROOM }

    public enum ProductStatus { ACTIVE, INACTIVE }

    /** Vente / mouvement en boîte entière ou au détail (CH : conditionnement hospitalier). */
    public enum SaleMode { BOX, UNIT }

    public enum MovementType { OPENING, RECEIPT, ADJUSTMENT, DECONDITION, INVENTORY, SALE, RETURN, SUPPLIER_RETURN,
        /** Vente au-delà du stock soldée par une entrée : quantité passée du lot reçu au lot « à régulariser ». */
        REGULARIZATION,
        /** Stock envoyé à un dépôt (sortie de l'officine) ou revenu d'un dépôt (retour, transfert annulé). */
        TRANSFER_OUT, TRANSFER_IN }
}
