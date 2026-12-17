package com.igspharma.purchasing.domain;

/** Énumérations de l'approvisionnement. */
public final class PurchasingEnums {
    public enum OrderStatus { DRAFT, SENT, PARTIAL, RECEIVED, CANCELLED }

    public enum OrderOrigin { MANUAL, SUGGESTION, SESSION }

    public enum DeliveryStatus { DRAFT, VALIDATED, CANCELLED }

    public enum DeliverySource { MANUAL, CSV, PDF }

    public enum MatchMethod { NONE, CIP, EAN, SUPPLIER, INTERNAL, LABEL, MANUAL, CREATED }

    public enum ReturnStatus { DRAFT, SHIPPED, CREDITED, CANCELLED }

    private PurchasingEnums() {
    }
}
