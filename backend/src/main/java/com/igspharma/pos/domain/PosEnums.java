package com.igspharma.pos.domain;

/** Énumérations de la caisse. */
public final class PosEnums {
    private PosEnums() {
    }

    public enum SessionStatus { OPEN, CLOSED, VALIDATED }

    public enum CountKind { OPENING, CLOSING }

    public enum CashMovementType { CASH_IN, CASH_OUT }

    /** SALE : vente normale ; VISA : vente hors visa (sans impact sur le stock) ; QUOTE : proforma. */
    public enum SaleKind { SALE, VISA, QUOTE }

    public enum SaleStatus { HELD, COMPLETED, VOIDED, QUOTE, CONVERTED }

    public enum PaymentMethod { CASH, WAVE, ORANGE_MONEY, FREE_MONEY, CARD, CHEQUE, TRANSFER, CREDIT, THIRD_PARTY }

    public enum AccountType { CUSTOMER, PAYER }

    public enum AccountMovementType { CHARGE, PAYMENT, CREDIT, ADJUSTMENT }

    public enum PayerKind { IPM, ASSURANCE, MUTUELLE, ENTREPRISE }

    public enum CustomerKind { INDIVIDUAL, COMPANY }

    public enum DemandOrigin { CONSEIL, ORDONNANCE }
}
