package com.igspharma.finance.domain;

/** Énumérations de la finance et de la trésorerie. */
public final class FinanceEnums {
    public enum CategoryKind { OPERATING, PETTY, ENERGY, SALARY, TAX, BANK, OTHER }

    public enum ExpenseMethod { CASH, WAVE, ORANGE_MONEY, FREE_MONEY, CARD, CHEQUE, TRANSFER }

    public enum PaidFrom { CASH_REGISTER, BANK, OTHER }

    public enum ExpenseStatus { RECORDED, CANCELLED }

    public enum BankTxType { DEPOSIT, WITHDRAWAL, FEE, TRANSFER_IN, TRANSFER_OUT, SUPPLIER_PAYMENT, EXPENSE, PAYER_PAYMENT, CHEQUE }

    /** Types de versement (repris de la v1). */
    public enum DepositKind { RECETTE, RISTOURNE, REMBOURSEMENT_PRET, MISE_EN_PLACE, GROUPE, AUTRE }

    public enum ChequeStatus { ISSUED, CASHED, CANCELLED }

    public enum SupplierInvoiceStatus { UNPAID, PARTIAL, PAID, CANCELLED }

    public enum SupplierPaymentMethod { CASH, CHEQUE, TRANSFER, WAVE, ORANGE_MONEY, FREE_MONEY }

    public enum PayerInvoiceStatus { DRAFT, SENT, PARTIAL, PAID, CANCELLED }

    private FinanceEnums() {
    }
}
