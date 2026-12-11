package com.igspharma.finance.domain;

/** Énumérations de la finance et de la trésorerie. */
public final class FinanceEnums {
    public enum CategoryKind { OPERATING, PETTY, ENERGY, SALARY, TAX, BANK, OTHER }

    public enum ExpenseMethod { CASH, WAVE, ORANGE_MONEY, FREE_MONEY, CARD, CHEQUE, TRANSFER }

    /**
     * Origine de l'argent d'une dépense. CASH_REGISTER (recettes de la caisse) et CASH_FLOAT (fond de caisse) sortent
     * du tiroir de la session ouverte ; BANK d'un compte bancaire ; MOBILE_MONEY du compte Wave / Orange Money de la
     * pharmacie ; WORKING_CAPITAL (fond de roulement), DEPOSITS (versements remis au titulaire) et OTHER sont notés.
     */
    public enum PaidFrom {
        CASH_REGISTER, CASH_FLOAT, BANK, MOBILE_MONEY, WORKING_CAPITAL, DEPOSITS, OTHER;

        /** L'argent sort du tiroir-caisse : session ouverte et espèces obligatoires. */
        public boolean drawer() {
            return this == CASH_REGISTER || this == CASH_FLOAT;
        }
    }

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
