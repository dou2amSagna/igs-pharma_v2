package com.igspharma.finance;

import com.igspharma.finance.domain.FinanceEnums.BankTxType;
import com.igspharma.finance.domain.FinanceEnums.CategoryKind;
import com.igspharma.finance.domain.FinanceEnums.ChequeStatus;
import com.igspharma.finance.domain.FinanceEnums.DepositKind;
import com.igspharma.finance.domain.FinanceEnums.ExpenseMethod;
import com.igspharma.finance.domain.FinanceEnums.ExpenseStatus;
import com.igspharma.finance.domain.FinanceEnums.PaidFrom;
import com.igspharma.finance.domain.FinanceEnums.PayerInvoiceStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierInvoiceStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierPaymentMethod;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** DTO de la finance : dépenses, banque, chèques, factures fournisseurs, bordereaux tiers payant, rapports. */
public final class FinanceDtos {

    private FinanceDtos() {
    }

    // ------------------------------------------------------------- dépenses

    public record CategoryRequest(@NotBlank @Size(max = 30) String code, @NotBlank @Size(max = 100) String label,
                                  @NotNull CategoryKind kind, Boolean active, Integer sortOrder) {
    }

    public record CategoryResponse(UUID id, String code, String label, CategoryKind kind, boolean active, int sortOrder) {
    }

    @Schema(description = "Dépense ; payée en caisse (petite dépense : sortie d'espèces de la session ouverte), "
            + "par la banque (virement, carte, chèque émis) ou autrement")
    public record ExpenseRequest(LocalDate expenseDate, @NotNull UUID categoryId, @NotBlank @Size(max = 300) String label,
                                 @Size(max = 150) String beneficiary, @Positive long amount, @Min(0) Long vatAmount,
                                 @NotNull ExpenseMethod paymentMethod, @NotNull PaidFrom paidFrom, UUID bankAccountId,
                                 @Size(max = 60) String reference,
                                 @DecimalMin("0") @Schema(description = "kWh achetés (recharge Woyofal)") BigDecimal energyKwh,
                                 UUID attachmentMediaId) {
    }

    public record ExpenseResponse(UUID id, String number, LocalDate expenseDate, UUID categoryId, String categoryLabel,
                                  String label, String beneficiary, long amount, long vatAmount, ExpenseMethod paymentMethod,
                                  PaidFrom paidFrom, UUID sessionId, UUID bankAccountId, UUID chequeId, Integer chequeNumber,
                                  String reference, BigDecimal energyKwh, UUID attachmentMediaId, ExpenseStatus status,
                                  String cancelReason, Instant createdAt, String createdBy) {
    }

    public record CancelRequest(@NotBlank @Size(max = 300) String reason) {
    }

    // ---------------------------------------------------------------- banque

    public record BankAccountRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 100) String bankName,
                                     @Size(max = 60) String accountNumber, Long openingBalance, LocalDate openingDate,
                                     Boolean active) {
    }

    public record BankAccountResponse(UUID id, String name, String bankName, String accountNumber, long openingBalance,
                                      LocalDate openingDate, boolean active, long balance) {
    }

    @Schema(description = "Opération bancaire : versement (recette, ristourne…), retrait, frais, virement entre comptes")
    public record BankOperationRequest(@NotNull BankTxType type, DepositKind depositKind, LocalDate operationDate,
                                       @Schema(description = "Journée de recette versée") LocalDate businessDate,
                                       @Positive long amount, @NotBlank @Size(max = 300) String label,
                                       @Size(max = 60) String receiptNumber, UUID attachmentMediaId,
                                       @Schema(description = "Compte destinataire (virement)") UUID targetAccountId) {
    }

    public record BankTransactionResponse(UUID id, UUID bankAccountId, LocalDate operationDate, BankTxType type,
                                          DepositKind depositKind, LocalDate businessDate, long amount, String label,
                                          String receiptNumber, UUID attachmentMediaId, UUID chequeId, String refType,
                                          UUID refId, Instant createdAt, String createdBy) {
    }

    public record ChequeBookRequest(@Positive int firstNumber, @Positive int lastNumber, LocalDate receivedOn) {
    }

    public record ChequeBookResponse(UUID id, UUID bankAccountId, int firstNumber, int lastNumber, LocalDate receivedOn,
                                     boolean active, int used, Integer nextNumber) {
    }

    public record ChequeRequest(Integer number, LocalDate issuedOn, @NotBlank @Size(max = 150) String beneficiary,
                                @Positive long amount, @Size(max = 300) String reason) {
    }

    public record ChequeResponse(UUID id, UUID bankAccountId, int number, LocalDate issuedOn, String beneficiary,
                                 long amount, ChequeStatus status, LocalDate cashedOn, String reason, String refType,
                                 UUID refId) {
    }

    // -------------------------------------------------- factures fournisseurs

    public record SupplierInvoiceRequest(@NotNull UUID supplierId, @NotBlank @Size(max = 60) String supplierInvoiceNumber,
                                         @NotNull LocalDate invoiceDate, LocalDate dueDate, LocalDate periodFrom,
                                         LocalDate periodTo, @Min(0) long totalHt, @Min(0) long totalVat,
                                         List<UUID> deliveryIds,
                                         @Schema(description = "Rattacher automatiquement les BL validés non facturés de la période")
                                         Boolean autoMatchDeliveries, UUID attachmentMediaId,
                                         @Size(max = 1000) String notes) {
    }

    public record SupplierInvoiceResponse(UUID id, String number, UUID supplierId, String supplierName,
                                          String supplierInvoiceNumber, LocalDate invoiceDate, LocalDate dueDate,
                                          LocalDate periodFrom, LocalDate periodTo, long totalHt, long totalVat,
                                          long totalTtc, long paidAmount, long remaining, SupplierInvoiceStatus status,
                                          List<UUID> deliveryIds, long deliveriesTotal, long gapWithDeliveries,
                                          boolean openingBalance, UUID attachmentMediaId, String notes,
                                          List<SupplierPaymentResponse> payments) {
    }

    @Schema(description = "Correction d'une facture fournisseur ; un champ absent reste inchangé. La TVA change sans "
            + "toucher au TTC (le HT suit) : les montants dus et payés ne bougent pas.")
    public record SupplierInvoiceEditRequest(@Size(max = 60) String supplierInvoiceNumber, @Min(0) Long totalVat,
                                             LocalDate dueDate) {
    }

    /** Facture corrigée et, si besoin, un avertissement pour l'écran (TVA différente de celle des BL…). */
    public record SupplierInvoiceEditResponse(SupplierInvoiceResponse invoice, String note) {
    }

    public record SupplierPaymentRequest(LocalDate paymentDate, @Positive long amount, @NotNull SupplierPaymentMethod method,
                                         UUID bankAccountId, Integer chequeNumber, @Size(max = 60) String reference) {
    }

    public record SupplierPaymentResponse(UUID id, UUID invoiceId, LocalDate paymentDate, long amount,
                                          SupplierPaymentMethod method, UUID bankAccountId, UUID chequeId,
                                          String reference, String createdBy, UUID settlementId) {
    }

    // -------------------------------------------- règlements groupés (facture récapitulative)

    @Schema(description = "Règlement groupé : factures et BL d'un fournisseur payés en une fois (tout ou partie)")
    public record SettlementRequest(@NotNull UUID supplierId,
                                    @Schema(description = "Factures fournisseurs couvertes") List<UUID> invoiceIds,
                                    @Schema(description = "BL validés sans facture : une facture par BL est créée")
                                    List<UUID> deliveryIds,
                                    @Positive long amount, LocalDate paymentDate, @NotNull SupplierPaymentMethod method,
                                    UUID bankAccountId, Integer chequeNumber, @Size(max = 60) String reference,
                                    @Schema(description = "N° de la facture récapitulative du fournisseur")
                                    @Size(max = 60) String supplierInvoiceNumber, LocalDate invoiceDate,
                                    LocalDate periodFrom, LocalDate periodTo, UUID attachmentMediaId,
                                    @Size(max = 1000) String notes) {
    }

    /** Facture couverte par un règlement groupé, et la part réglée par ce règlement. */
    public record SettlementLine(UUID invoiceId, String number, String supplierInvoiceNumber, LocalDate invoiceDate,
                                 List<String> deliveryNumbers, long totalHt, long totalVat, long totalTtc, long settled,
                                 long remaining, SupplierInvoiceStatus status) {
    }

    public record SettlementResponse(UUID id, String number, UUID supplierId, String supplierName,
                                     String supplierInvoiceNumber, LocalDate invoiceDate, LocalDate periodFrom,
                                     LocalDate periodTo, UUID attachmentMediaId, long totalHt, long totalVat,
                                     long totalTtc, long amount, LocalDate paymentDate, SupplierPaymentMethod method,
                                     UUID bankAccountId, UUID chequeId, Integer chequeNumber, String reference,
                                     String notes, String status, String cancelReason, Instant createdAt,
                                     String createdBy, List<SettlementLine> lines) {
    }

    @Schema(description = "Facture récapitulative jointe après coup (fichier, n°, date)")
    public record SettlementAttachRequest(UUID attachmentMediaId, @Size(max = 60) String supplierInvoiceNumber,
                                          LocalDate invoiceDate) {
    }

    @Schema(description = "Dette fournisseur : factures restant dues et BL validés non encore facturés")
    public record SupplierDebt(UUID supplierId, String supplierName, long invoicesDue, long overdue,
                               long deliveriesNotInvoiced) {
    }

    // ------------------------------------------------- bordereaux tiers payant

    public record PayerInvoiceRequest(@NotNull UUID payerId, @NotNull LocalDate periodFrom, @NotNull LocalDate periodTo,
                                      @Size(max = 1000) String notes) {
    }

    public record PayerInvoiceLineResponse(UUID id, UUID saleId, String saleNumber, Instant saleDate, String memberName,
                                           String memberNumber, long saleTotal, long amount, long rejectedAmount,
                                           String rejectReason) {
    }

    public record PayerInvoiceResponse(UUID id, String number, UUID payerId, String payerName, LocalDate periodFrom,
                                       LocalDate periodTo, long total, long rejectedAmount, long paidAmount, long remaining,
                                       PayerInvoiceStatus status, Instant sentAt, String notes, Instant createdAt,
                                       List<PayerInvoiceLineResponse> lines, boolean settlement, LocalDate settleDate,
                                       String settleMethod, String settleReference, Long settleExpected,
                                       Long settleAmount, String settledBy, Instant settledAt) {
    }

    /**
     * Règlement direct des ventes choisies d'un organisme : montant reçu, mode, date, référence ; writeOffGap = l'écart
     * (part attendue - reçu) est abandonné (rejet), sinon il reste dû.
     */
    public record SettleRequest(@NotNull UUID payerId, @jakarta.validation.constraints.NotEmpty @Size(max = 2000) List<UUID> saleIds,
                                @jakarta.validation.constraints.PositiveOrZero long amount,
                                @NotBlank @Size(max = 20) String method, UUID bankAccountId,
                                @Size(max = 100) String reference, LocalDate paymentDate, Boolean writeOffGap,
                                @Size(max = 300) String notes) {
    }

    /**
     * Vente en tiers payant : state UNBILLED (pas encore facturée), BILLED (sur un bordereau en cours), PAID (réglée),
     * REJECTED (part rejetée par l'organisme).
     */
    public record PayerReceivable(UUID saleId, String saleNumber, Instant date, UUID payerId, String payerName,
                                  String memberName, String memberNumber, UUID customerId, String customerName,
                                  long total, long payerAmount, long patientAmount, UUID invoiceId, String invoiceNumber,
                                  PayerInvoiceStatus invoiceStatus, boolean settlement, long paid, long rejected,
                                  long remaining, String state) {
    }

    public record PayerPaymentRequest(@Positive long amount, @NotBlank @Size(max = 20) String method, UUID bankAccountId,
                                      @Size(max = 100) String reference, LocalDate paymentDate) {
    }

    public record RejectRequest(@Positive long amount, @NotBlank @Size(max = 300) String reason,
                                @Schema(description = "Reporter le montant rejeté sur le compte du client de la vente")
                                Boolean chargeCustomer) {
    }

    // ------------------------------------------------------------- rapports

    public record SessionReconciliation(UUID sessionId, String number, String cashierName, String team, String status,
                                        long openingFloat, Long expectedCash, Long countedCash, Long cashDifference,
                                        Map<String, Long> byMethod) {
    }

    @Schema(description = "Par mode : encaissé (attendu brut), frais de l'opérateur, attendu net (à comparer au relevé)")
    public record MethodReconciliation(String method, long expected, long fees, long expectedNet, Long declared,
                                       Long difference, String note, String reconciledBy) {
    }

    @Schema(description = "Recette corrigée : recette logiciel / espèces comptées / versements, par caissier et par mode")
    public record DailyReconciliation(LocalDate date, List<SessionReconciliation> sessions, long revenue,
                                      long cashCounted, long cashDeposited, long cashNotDeposited, long pettyExpenses,
                                      List<MethodReconciliation> methods) {
    }

    public record DeclaredAmount(@NotBlank String method, @Min(0) long declared, @Size(max = 300) String note) {
    }

    public record DeclareRequest(@NotNull List<@Valid DeclaredAmount> amounts) {
    }

    public record MonthPoint(String month, long revenue, long salesCount, long expenses, boolean imported) {
    }

    @Schema(description = "Résumé financier d'une période")
    public record FinancialSummary(LocalDate from, LocalDate to, long revenue, long creditNotes, long netRevenue,
                                   long vatCollected, long costOfSales, long grossMargin, BigDecimal grossMarginPct,
                                   long expenses, Map<String, Long> expensesByCategory, long purchasesHt,
                                   long purchasesVat, long purchasesTtc, long vatDeductible, long vatDue,
                                   long operatingResult, long customerReceivables, long payerReceivables,
                                   long supplierDebts, long deliveriesNotInvoiced, long bankBalance,
                                   List<MonthPoint> monthly,
                                   @Schema(description = "Frais des paiements mobiles et carte (inclus dans les charges)") long paymentFees) {
    }

    public record ImportReport(boolean dryRun, int rows, int applied, List<String> errors, Map<String, Integer> byType) {
    }
}
