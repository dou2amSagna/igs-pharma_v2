package com.igspharma.pos;

import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SaleStatus;
import com.igspharma.pos.domain.SaleLine;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SaleDtos {

    private SaleDtos() {
    }

    @Schema(description = "Ligne : article vendu en boîte (BOX) ou au détail CH (UNIT). Le prix est calculé par le serveur.")
    public record LineRequest(UUID productId,
                              @Size(max = 250) @Schema(description = "Libellé (vente hors visa sans article)") String label,
                              @NotNull SaleMode mode,
                              @Positive int quantity,
                              @Min(0) @Schema(description = "Prix unitaire : ligne libre ou vente hors visa ; sur un article, "
                                      + "prix modifié à la caisse (droit price:write ou validation d'un responsable)") Long unitPrice,
                              @DecimalMin("0") @DecimalMax("100") BigDecimal discountPct,
                              @Min(0) Long discountAmount,
                              @Size(max = 200) @Schema(description = "Motif du prix modifié") String priceNote,
                              @Schema(description = "Vente au-delà du stock acceptée à la caisse (« Vendre quand même ») : "
                                      + "le manque passe en stock négatif, régularisé à la prochaine entrée de l'article") Boolean outOfStock) {
        public LineRequest(UUID productId, String label, SaleMode mode, int quantity, Long unitPrice, BigDecimal discountPct,
                           Long discountAmount) {
            this(productId, label, mode, quantity, unitPrice, discountPct, discountAmount, null, null);
        }

        public LineRequest(UUID productId, String label, SaleMode mode, int quantity, Long unitPrice, BigDecimal discountPct,
                           Long discountAmount, String priceNote) {
            this(productId, label, mode, quantity, unitPrice, discountPct, discountAmount, priceNote, null);
        }
    }

    public record PaymentRequest(@NotNull PaymentMethod method, @Positive long amount,
                                 @Size(max = 100) @Schema(description = "Référence Wave / Orange Money / carte / chèque") String reference) {
    }

    @Schema(description = "Contrôle d'ordonnance (médicaments soumis à prescription)")
    public record PrescriptionRequest(boolean verified, @Size(max = 60) String number, @Size(max = 160) String prescriber,
                                      @Schema(description = "Ordonnancier : patient (médicaments sur liste)") @Size(max = 160) String patientName,
                                      @Size(max = 300) String patientAddress,
                                      @Schema(description = "Prescripteur de l'annuaire (sinon le nom saisi)") java.util.UUID prescriberId,
                                      @Size(max = 100) String prescriberSpecialty,
                                      @Schema(description = "Date de l'ordonnance") java.time.LocalDate rxDate) {

        public PrescriptionRequest(boolean verified, String number, String prescriber) {
            this(verified, number, prescriber, null, null, null, null, null);
        }
    }

    @Schema(description = "Vente. approvals : jetons de validation d'un responsable par droit "
            + "(pos:discount, rx:validate, credit:manage) obtenus via POST /api/v1/auth/approvals.")
    public record SaleRequest(
            @Schema(description = "Identifiant généré par le poste : rend l'envoi idempotent (hors ligne)") UUID clientUuid,
            @Schema(description = "SALE (défaut) ou VISA (hors visa, sans impact sur le stock)") SaleKind kind,
            @Size(max = 20) String orderType,
            @NotEmpty List<@Valid LineRequest> lines,
            @DecimalMin("0") @DecimalMax("100") BigDecimal discountPct,
            @Min(0) Long discountAmount,
            UUID customerId,
            @Size(max = 160) String customerName,
            @Size(max = 40) String customerPhone,
            UUID payerId,
            UUID memberId,
            @Valid PrescriptionRequest prescription,
            List<@Valid PaymentRequest> payments,
            @Min(0) @Schema(description = "Espèces remises par le client (calcul de la monnaie)") Long cashTendered,
            @Size(max = 1000) String notes,
            UUID heldSaleId,
            UUID quoteId,
            Map<String, String> approvals,
            UUID deviceId,
            @DecimalMin("0") @DecimalMax("100")
            @Schema(description = "Taux de prise en charge de cette vente (bon de prise en charge) ; vide = taux de l'adhérent, sinon de l'organisme")
            BigDecimal coveragePct) {

        /** Sans taux propre à la vente (taux de l'adhérent ou de l'organisme). */
        public SaleRequest(UUID clientUuid, SaleKind kind, String orderType, List<LineRequest> lines, BigDecimal discountPct,
                           Long discountAmount, UUID customerId, String customerName, String customerPhone, UUID payerId,
                           UUID memberId, PrescriptionRequest prescription, List<PaymentRequest> payments, Long cashTendered,
                           String notes, UUID heldSaleId, UUID quoteId, Map<String, String> approvals, UUID deviceId) {
            this(clientUuid, kind, orderType, lines, discountPct, discountAmount, customerId, customerName, customerPhone,
                    payerId, memberId, prescription, payments, cashTendered, notes, heldSaleId, quoteId, approvals, deviceId, null);
        }
    }

    public record LineResponse(UUID id, int lineNo, UUID productId, String label, SaleMode mode, int quantity,
                               long unitPrice, long discountAmount, long lineTotal, BigDecimal vatRate, boolean rxRequired,
                               int returnedQty, List<SaleLine.Allocation> allocations,
                               @Schema(description = "Prix catalogue quand le prix a été modifié à la caisse") Long listPrice,
                               String priceNote,
                               @Schema(description = "Promotion appliquée à la ligne") UUID promotionId,
                               @Schema(description = "Prix normal quand la ligne est vendue au prix promo") Long promoBasePrice,
                               @Schema(description = "Stock du logiciel juste avant la sortie, en unités au détail (boîtes sans détail) ; null = non suivi")
                               Integer stockBefore,
                               @Schema(description = "Stock du logiciel juste après la sortie, même unité") Integer stockAfter,
                               @Schema(description = "Unités par boîte au moment de la vente") Integer stockUnitsPerBox) {
    }

    public record PaymentResponse(PaymentMethod method, long amount, String reference,
                                  @Schema(description = "Frais retenus par l'opérateur (Wave, Orange Money…)") long feeAmount) {
    }

    public record SaleResponse(UUID id, String number, SaleKind kind, SaleStatus status, String orderType,
                               UUID sessionId, String team, UUID cashierId, String cashierName, UUID customerId, String customerName,
                               String customerPhone, UUID payerId, UUID memberId, BigDecimal coveragePct,
                               long subtotal, long discountTotal, long total, long payerAmount, long patientAmount,
                               long paidAmount, Long cashTendered, long changeAmount, boolean rxRequired,
                               String prescriptionNumber, String prescriber, String prescriptionCheckedBy,
                               String discountApprovedBy, String notes, String voidReason, String voidedBy,
                               Instant voidedAt, LocalDate validUntil, Instant createdAt, Instant completedAt,
                               List<LineResponse> lines, List<PaymentResponse> payments, String verificationUrl,
                               @Schema(description = "Corrections de la vente (caissier tant que sa caisse est ouverte, titulaire ensuite)") List<java.util.Map<String, Object>> corrections) {
    }

    /** Nom et téléphone du client inscrits sur la facture d'une vente sans client enregistré. */
    public record InvoiceContactRequest(@Size(max = 160) String name, @Size(max = 40) String phone) {
    }

    public record VoidRequest(@NotBlank @Size(max = 300) String reason, String approvalToken) {
    }

    public record ReturnLineRequest(@NotNull UUID saleLineId, @Positive int quantity) {
    }

    /** Part d'un remboursement réparti à la main entre plusieurs modes. */
    public record RefundPart(@NotBlank String method, @Min(0) long amount) {
    }

    @Schema(description = "Avoir : retour d'articles. refundMethod ORIGINAL (défaut : comme le client a payé, réparti sur les "
            + "modes encaissés), CASH, WAVE, ORANGE_MONEY… ou CUSTOMER_CREDIT (crédit sur compte client) ; refunds : "
            + "répartition explicite dont la somme doit égaler le montant de l'avoir")
    public record ReturnRequest(@NotEmpty List<@Valid ReturnLineRequest> lines, @NotBlank @Size(max = 300) String reason,
                                String refundMethod, boolean restock, String approvalToken,
                                List<@Valid RefundPart> refunds,
                                @Schema(description = "Avoir gardé pour un client de passage : son nom (la vente n'a pas de client)")
                                @Size(max = 160) String customerName,
                                @Schema(description = "Avoir gardé pour un client de passage : son téléphone (client retrouvé ou créé)")
                                @Size(max = 30) String customerPhone) {
        public ReturnRequest(List<ReturnLineRequest> lines, String reason, String refundMethod, boolean restock,
                             String approvalToken) {
            this(lines, reason, refundMethod, restock, approvalToken, null, null, null);
        }

        public ReturnRequest(List<ReturnLineRequest> lines, String reason, String refundMethod, boolean restock,
                             String approvalToken, List<RefundPart> refunds) {
            this(lines, reason, refundMethod, restock, approvalToken, refunds, null, null);
        }
    }

    public record CreditNoteResponse(UUID id, String number, UUID saleId, String saleNumber, String reason, long total,
                                     String refundMethod, boolean restocked, List<com.igspharma.pos.domain.CreditNote.Line> lines,
                                     String createdBy, Instant createdAt,
                                     @Schema(description = "Remboursement par mode") List<com.igspharma.pos.domain.CreditNote.Refund> refunds) {
    }

    public record TeamSummary(String team, long sales, long revenue, long discounts, long payerAmount, long credit,
                              long visaSales, long visaRevenue, long averageBasket, Map<String, Long> byMethod) {
    }

    public record DailySummary(LocalDate date, TeamSummary global, List<TeamSummary> teams) {
    }
}
