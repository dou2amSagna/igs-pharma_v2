package com.igspharma.purchasing;

import com.igspharma.purchasing.domain.ExchangeConfig;
import com.igspharma.purchasing.domain.PurchasingEnums.DeliverySource;
import com.igspharma.purchasing.domain.PurchasingEnums.DeliveryStatus;
import com.igspharma.purchasing.domain.PurchasingEnums.MatchMethod;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderOrigin;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderStatus;
import com.igspharma.purchasing.domain.PurchasingEnums.ReturnStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DTO de l'approvisionnement : fournisseurs, profils d'échange, commandes, BL, retours. */
public final class PurchasingDtos {

    private PurchasingDtos() {
    }

    // ------------------------------------------------------------ fournisseurs

    public record SupplierRequest(@NotBlank @Size(max = 30) String code, @NotBlank @Size(max = 150) String name,
                                  UUID globalSupplierId, @Size(max = 60) String customerAccount,
                                  @Size(max = 300) String extranetUrl, @Size(max = 40) String phone,
                                  @Email @Size(max = 160) String email, @Size(max = 300) String address,
                                  @Min(0) Integer leadTimeDays, @Min(0) Integer paymentTermsDays,
                                  @Min(0) Long minOrderAmount, Boolean active, @Size(max = 1000) String notes,
                                  @Pattern(regexp = "CSV|PDF|BOTH")
                                  @Schema(description = "Format de bon de commande accepté par l'extranet du fournisseur : CSV, PDF ou BOTH")
                                  String orderFormat) {
        public SupplierRequest(String code, String name, UUID globalSupplierId, String customerAccount, String extranetUrl,
                               String phone, String email, String address, Integer leadTimeDays, Integer paymentTermsDays,
                               Long minOrderAmount, Boolean active, String notes) {
            this(code, name, globalSupplierId, customerAccount, extranetUrl, phone, email, address, leadTimeDays,
                    paymentTermsDays, minOrderAmount, active, notes, null);
        }
    }

    public record SupplierResponse(UUID id, String code, String name, UUID globalSupplierId, String customerAccount,
                                   String extranetUrl, String phone, String email, String address, int leadTimeDays,
                                   int paymentTermsDays, long minOrderAmount, boolean active, String notes,
                                   Integer exchangeProfileVersion, String orderFormat) {
    }

    @Schema(description = "Comparaison des prix d'achat d'un article par fournisseur (BL validés)")
    public record SupplierPrice(UUID supplierId, String supplierName, long minPrice, long maxPrice,
                                LocalDate lastDelivery, long deliveries) {
    }

    // ------------------------------------------------------- profils d'échange

    public record ProfileRequest(@NotNull @Valid ExchangeConfig config, @Size(max = 500) String notes) {
    }

    public record ProfileResponse(UUID id, UUID supplierId, int version, boolean active, ExchangeConfig config,
                                  String notes, Instant publishedAt, String publishedBy) {
    }

    // ---------------------------------------------------------------- commandes

    @Schema(description = "Article à commander : seuils, ventes récentes, couverture souhaitée")
    public record Suggestion(UUID productId, String productName, int stockBoxes, int reorderMin, int reorderMax,
                             BigDecimal dailySales, int suggestedBoxes, long unitPrice, long estimatedCost,
                             UUID lastSupplierId, String lastSupplierName) {
    }

    public record OrderLineRequest(@NotNull UUID productId, @Positive int quantity, @Min(0) Long unitPrice) {
    }

    public record OrderRequest(@NotNull UUID supplierId, LocalDate expectedAt, @Size(max = 1000) String notes,
                               @NotNull List<@Valid OrderLineRequest> lines) {
    }

    public record FromSuggestionsRequest(@NotNull UUID supplierId, List<UUID> productIds,
                                         @Min(1) Integer coverDays, @Min(7) Integer historyDays,
                                         Boolean onlyLastSupplier) {
    }

    public record OrderLineResponse(UUID id, int lineNo, UUID productId, String label, int quantity, long unitPrice,
                                    BigDecimal vatRate, long lineTotal, int receivedQty, Integer suggestedQty,
                                    String supplierCode) {
    }

    public record OrderResponse(UUID id, String number, UUID supplierId, String supplierName, String extranetUrl,
                                OrderStatus status, OrderOrigin origin, LocalDate expectedAt, long totalHt,
                                long totalVat, long totalTtc, String notes, Instant sentAt, String sentBy,
                                Integer profileVersion, Instant createdAt, String createdBy,
                                List<OrderLineResponse> lines) {
    }

    @Schema(description = "Contrôle avant export : articles sans code pour le fournisseur")
    public record ExportCheck(int lines, int mapped, String codeType, Integer profileVersion,
                              List<OrderLineResponse> unmapped) {
    }

    // ---------------------------------------------------------------------- BL

    public record DeliveryLineRequest(UUID productId, @Size(max = 60) String rawCode, @Size(max = 250) String rawLabel,
                                      @Min(0) int quantity, @Min(0) Integer freeQuantity,
                                      @Size(max = 60) String lotNumber, LocalDate expiryDate, @Min(0) Long unitPrice,
                                      @DecimalMin("0") @DecimalMax("100") BigDecimal vatRate, Boolean forRetail,
                                      @Min(0) Long retailPrice, Boolean ignored,
                                      @Schema(description = "Prix public : prix de vente de la fiche, mis à jour à l'entrée en stock")
                                      @Min(0) Long salePrice,
                                      @Schema(description = "Ligne facturée mais non livrée : hors stock, avoir à réclamer")
                                      Boolean notDelivered,
                                      @Schema(description = "Détail (CH) : unités dans la boîte, pour une fiche pas encore vendue au détail")
                                      @Min(2) Integer unitsPerBox,
                                      @Schema(description = "Détail (CH) : nom de l'unité vendue (plaquette, sachet…)")
                                      @Size(max = 40) String retailUnitLabel) {
        public DeliveryLineRequest(UUID productId, String rawCode, String rawLabel, int quantity, Integer freeQuantity,
                                   String lotNumber, LocalDate expiryDate, Long unitPrice, BigDecimal vatRate, Boolean forRetail,
                                   Long retailPrice, Boolean ignored, Long salePrice, Boolean notDelivered) {
            this(productId, rawCode, rawLabel, quantity, freeQuantity, lotNumber, expiryDate, unitPrice, vatRate, forRetail,
                    retailPrice, ignored, salePrice, notDelivered, null, null);
        }

        public DeliveryLineRequest(UUID productId, String rawCode, String rawLabel, int quantity, Integer freeQuantity,
                                   String lotNumber, LocalDate expiryDate, Long unitPrice, BigDecimal vatRate, Boolean forRetail,
                                   Long retailPrice, Boolean ignored) {
            this(productId, rawCode, rawLabel, quantity, freeQuantity, lotNumber, expiryDate, unitPrice, vatRate, forRetail,
                    retailPrice, ignored, null, null);
        }
    }

    /** Dernières valeurs d'un article pour préremplir une ligne de BL (saisie manuelle). */
    public record LastEntry(UUID productId, long purchasePrice, long salePrice, BigDecimal vatRate, LocalDate lastExpiry,
                            String lastLot, String supplierCode, Long lastUnitPrice, LocalDate lastDeliveredOn,
                            boolean retailEnabled, int unitsPerBox, String retailUnitLabel, Long retailPrice) {
    }

    /** Dernière péremption enregistrée d'un article (proposée au chargement d'un BL, à vérifier). */
    public record LastExpiry(UUID productId, LocalDate lastExpiry, String lastLot) {
    }

    public record LastExpiriesRequest(@NotNull @Size(max = 1000) List<UUID> productIds) {
    }

    public record DeliveryRequest(@NotNull UUID supplierId, UUID orderId, @Size(max = 60) String supplierReference,
                                  LocalDate deliveredOn, @Size(max = 1000) String notes,
                                  List<@Valid DeliveryLineRequest> lines) {
    }

    /**
     * Validation du BL. {@code allowMissingExpiry} : les lignes sans péremption entrent en stock telles quelles (import).
     * {@code deferIncomplete} : les lignes sans péremption valide (absente ou déjà passée) restent en attente de
     * complétion, hors stock ; les autres entrent en stock.
     */
    /**
     * Correction d'une ligne d'un BL déjà enregistré : article, code, quantités (facturée, gratuites), prix cession,
     * TVA, prix public, lot et péremption. Champs absents (null) inchangés ; lot vide : lot retiré. Le motif est
     * obligatoire (journal et alerte au titulaire).
     */
    public record CorrectLineRequest(@Min(0) Integer quantity, @Min(0) Integer freeQuantity, UUID productId,
                                     @Size(max = 60) String code, @Size(max = 250) String label,
                                     @NotBlank @Size(max = 300) String reason,
                                     @Schema(description = "Prix cession HT d'une boîte") @Min(0) Long unitPrice,
                                     @DecimalMin("0") @DecimalMax("100") BigDecimal vatRate,
                                     @Schema(description = "Prix public (prix de vente de la fiche, droit « Modifier les prix ») ; 0 : retiré de la ligne") @Min(0) Long salePrice,
                                     @Size(max = 60) String lotNumber, LocalDate expiryDate) {
        public CorrectLineRequest(Integer quantity, Integer freeQuantity, UUID productId, String code, String label, String reason) {
            this(quantity, freeQuantity, productId, code, label, reason, null, null, null, null, null);
        }
    }

    @Schema(description = "Achat (BL) dans la corbeille : supprimé après enregistrement, ou brouillon annulé")
    public record TrashedDelivery(UUID id, String number, UUID supplierId, String supplierName, String supplierReference,
                                  LocalDate deliveredOn, long totalTtc, int lines,
                                  @Schema(description = "true : l'achat était enregistré (son stock sera remis à la restauration)") boolean recorded,
                                  Instant deletedAt, String deletedBy, String deleteReason, String validatedBy) {
    }

    @Schema(description = "Ligne corrigée : BL à jour et effet sur la facture du fournisseur (mise à jour, ou à vérifier)")
    public record CorrectedLine(DeliveryResponse delivery, String invoiceNote) {
    }

    @Schema(description = "Produits oubliés ajoutés à un BL enregistré (ou absents du fichier chargé) : ils entrent en "
            + "stock comme à l'enregistrement ; sans péremption valide, en attente de complétion")
    public record AddLinesRequest(@NotEmpty @Size(max = 200) List<@Valid DeliveryLineRequest> lines,
                                  @Schema(description = "Motif (par défaut : produit oublié à la saisie du BL)") @Size(max = 300) String reason,
                                  @Pattern(regexp = "shelf|reserve|fill") String storeMode) {
    }

    public record RestoreRequest(@Schema(description = "Sans le droit purchase:delete : jeton de validation (identifiant + PIN)") String approvalToken) {
    }

    @Schema(description = "Achat restauré : stock remis, facture rouverte (ses anciens paiements sont à ressaisir)")
    public record RestoreResult(UUID id, String number, String status, List<java.util.Map<String, Object>> stockBack,
                                String invoiceNumber, String invoiceNote) {
    }

    /**
     * storeMode : rangement des boîtes reçues — shelf (tout au rayon, défaut), reserve (tout en réserve),
     * fill (compléter le rayon jusqu'à son minimum x 2, le reste en réserve).
     */
    public record ValidateRequest(Boolean allowMissingExpiry, Boolean deferIncomplete,
                                  @jakarta.validation.constraints.Pattern(regexp = "shelf|reserve|fill") String storeMode) {
        public ValidateRequest(Boolean allowMissingExpiry) {
            this(allowMissingExpiry, null, null);
        }

        public ValidateRequest(Boolean allowMissingExpiry, Boolean deferIncomplete) {
            this(allowMissingExpiry, deferIncomplete, null);
        }
    }

    @Schema(description = "Complétion d'une ligne en attente : lot, péremption et, au besoin, quantités, prix, TVA et détail "
            + "(champ absent : inchangé) ; la ligne entre alors en stock")
    public record CompleteLineRequest(@NotNull UUID lineId, @Size(max = 60) String lotNumber, LocalDate expiryDate,
                                      @Min(0) Integer quantity, @Min(0) Integer freeQuantity,
                                      @Schema(description = "Prix cession HT d'une boîte") @Min(0) Long unitPrice,
                                      @DecimalMin("0") @DecimalMax("100") BigDecimal vatRate,
                                      @Schema(description = "Prix public (droit « Modifier les prix »)") @Min(0) Long salePrice,
                                      @Schema(description = "Vendu au détail (CH)") Boolean forRetail,
                                      @Min(0) Long retailPrice, @Min(2) Integer unitsPerBox,
                                      @Size(max = 40) String retailUnitLabel) {
        public CompleteLineRequest(UUID lineId, String lotNumber, LocalDate expiryDate) {
            this(lineId, lotNumber, expiryDate, null, null, null, null, null, null, null, null, null);
        }
    }

    public record CompleteRequest(@NotEmpty List<@Valid CompleteLineRequest> lines) {
    }

    @Schema(description = "Modification d'un achat enregistré : n° de facture / référence du fournisseur, notes")
    public record PurchaseUpdateRequest(@Size(max = 60) String invoiceNumber, @Size(max = 1000) String notes) {
    }

    @Schema(description = "Achat saisi en une fois : BL, entrée en stock des lignes complètes, facture et paiement éventuels")
    public record PurchaseEntryRequest(@NotNull UUID supplierId, LocalDate deliveredOn,
                                       @Size(max = 60) String invoiceNumber, @Size(max = 1000) String notes,
                                       @NotEmpty List<@Valid DeliveryLineRequest> lines,
                                       @Valid com.igspharma.finance.FinanceDtos.SupplierPaymentRequest payment,
                                       @jakarta.validation.constraints.Pattern(regexp = "shelf|reserve|fill") String storeMode,
                                       @Schema(description = "Bon de commande livré par ce BL : ses quantités reçues suivent")
                                       UUID orderId) {
        public PurchaseEntryRequest(UUID supplierId, LocalDate deliveredOn, String invoiceNumber, String notes,
                                    List<DeliveryLineRequest> lines, com.igspharma.finance.FinanceDtos.SupplierPaymentRequest payment) {
            this(supplierId, deliveredOn, invoiceNumber, notes, lines, payment, null, null);
        }

        public PurchaseEntryRequest(UUID supplierId, LocalDate deliveredOn, String invoiceNumber, String notes,
                                    List<DeliveryLineRequest> lines, com.igspharma.finance.FinanceDtos.SupplierPaymentRequest payment,
                                    String storeMode) {
            this(supplierId, deliveredOn, invoiceNumber, notes, lines, payment, storeMode, null);
        }
    }

    @Schema(description = "Suppression d'un achat enregistré (BL saisi deux fois…) : motif obligatoire")
    public record PurchaseDeleteRequest(@NotBlank @Size(max = 300) String reason,
                                        @Schema(description = "Sans le droit purchase:delete : jeton de validation (identifiant + PIN du titulaire) obtenu via POST /api/v1/auth/approvals") String approvalToken) {
    }

    @Schema(description = "Ligne d'un achat à supprimer : boîtes qui sortiront du stock, stock de l'article avant et après")
    public record DeletionLine(UUID productId, String productName, String lotNumber, LocalDate expiryDate, int boxes,
                               @Schema(description = "false : ligne en attente de complétion, jamais entrée en stock") boolean inStock,
                               int stockBoxes, int stockUnits, int stockBoxesAfter) {
    }

    @Schema(description = "Récapitulatif d'un achat avant sa suppression : lignes et stock, facture et paiements, blocages")
    public record PurchaseDeletionPreview(UUID id, String number, String supplierName, String supplierReference,
                                          LocalDate deliveredOn, long totalHt, long totalVat, long totalTtc,
                                          String validatedBy, Instant validatedAt, String notes, List<DeletionLine> lines,
                                          String invoiceNumber, long invoicedTotal, long paidAmount,
                                          List<com.igspharma.finance.PayablesService.PaymentUndo> payments,
                                          List<String> blockers) {
    }

    public record DeliveryLineResponse(UUID id, int lineNo, UUID productId, String productName, String rawCode,
                                       String rawLabel, MatchMethod matchMethod, int quantity, int freeQuantity,
                                       String lotNumber, LocalDate expiryDate, long unitPrice, BigDecimal vatRate,
                                       Integer orderedQty, boolean forRetail, Long retailPrice,
                                       Long suggestedRetailPrice, Long currentPurchasePrice, boolean priceChanged,
                                       boolean ignored, UUID batchId, boolean awaitingCompletion,
                                       List<String> warnings, Long salePrice, boolean notDelivered,
                                       Integer unitsPerBox, String retailUnitLabel) {
    }

    public record DeliveryResponse(UUID id, String number, UUID supplierId, String supplierName, UUID orderId,
                                   String orderNumber, String supplierReference, LocalDate deliveredOn,
                                   DeliveryStatus status, DeliverySource source, UUID sourceMediaId,
                                   Integer profileVersion, long totalHt, long totalVat, long totalTtc,
                                   Instant validatedAt, String validatedBy, String notes, int unmatchedLines,
                                   @Schema(description = "Lignes en attente de complétion (hors stock)") int pendingLines,
                                   List<DeliveryLineResponse> lines, List<OrderLineResponse> notDelivered) {
    }

    // ------------------------------------------------------ retours fournisseurs

    public record ReturnLineRequest(@NotNull UUID batchId, @Min(0) int boxes, @Min(0) int units) {
    }

    public record ReturnRequest(@NotNull UUID supplierId, UUID deliveryId,
                                @NotBlank @Size(max = 30) @Schema(example = "EXPIRED") String reason,
                                @Size(max = 1000) String notes, @NotEmpty List<@Valid ReturnLineRequest> lines) {
    }

    public record CreditRequest(@NotBlank @Size(max = 60) String creditReference, @Min(0) long amount) {
    }

    public record ReturnLineResponse(UUID id, UUID productId, UUID batchId, String label, String lotNumber,
                                     LocalDate expiryDate, int boxes, int units, long unitCost, long amount) {
    }

    public record ReturnResponse(UUID id, String number, UUID supplierId, String supplierName, UUID deliveryId,
                                 ReturnStatus status, String reason, long total, Instant shippedAt,
                                 String creditReference, Long creditedAmount, Instant creditedAt, String notes,
                                 Instant createdAt, String createdBy, List<ReturnLineResponse> lines) {
    }

    @Schema(description = "Lot candidat au retour (périmé ou proche de la péremption)")
    public record ReturnCandidate(UUID batchId, UUID productId, String productName, String lotNumber,
                                  LocalDate expiryDate, int boxes, int units, String supplierName, long unitCost) {
    }
}
