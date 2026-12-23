package com.igspharma.stock;

import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class StockDtos {

    private StockDtos() {
    }

    public record BatchResponse(UUID id, String lotNumber, LocalDate expiryDate, int sealedBoxes, int looseUnits,
                                int totalUnits, long purchasePriceBox, String supplierName, Instant receivedAt,
                                boolean expired, Long daysToExpiry, boolean blocked, String blockedReason,
                                Instant blockedAt, String blockedBy,
                                @io.swagger.v3.oas.annotations.media.Schema(description = "Lot « à régulariser » : ventes au-delà "
                                        + "du stock (quantités négatives), soldé par la prochaine entrée") boolean deficit) {
    }

    /** Vente faite au-delà du stock (« Vendre quand même » à la caisse) et ce qui reste à régulariser sur l'article. */
    public record OutOfStockSale(UUID saleId, String saleNumber, Instant soldAt, UUID productId, String productName,
                                 int boxes, int units, String cashierName, int productBoxes, int productUnits,
                                 int shortfallBoxes, int shortfallUnits) {
    }

    /** Blocage ou déblocage d'un lot (motif obligatoire pour bloquer). */
    public record BlockRequest(boolean blocked, @Size(max = 300) String reason) {
    }

    /** Correction de la péremption d'un lot ; lotNumber null = inchangé, vide = retiré. */
    public record ExpiryRequest(@jakarta.validation.constraints.NotNull LocalDate expiryDate, @Size(max = 60) String lotNumber,
                                @Size(max = 300) String reason) {
    }

    /** Vente ayant pris des boîtes ou des unités d'un lot (traçabilité inverse, rappel de lot). */
    public record LotSale(UUID saleId, String saleNumber, Instant date, String customerName, String customerPhone,
                          String cashierName, int boxes, int units, String status) {
    }

    public record LotTrace(BatchResponse batch, String productName, int soldBoxes, int soldUnits,
                           List<LotSale> sales) {
    }

    public record ProductStock(UUID productId, String productName, boolean retailEnabled, int unitsPerBox,
                               String retailUnitLabel, int boxes, int units, int totalUnits, long valueAtCost,
                               int reorderMin, int reorderMax, List<BatchResponse> batches) {
    }

    public record StockLevel(UUID productId, String productName, String dci, int boxes, int units, int totalUnits,
                             long valueAtCost, int reorderMin, int reorderMax, boolean belowMin,
                             LocalDate nextExpiry) {
    }

    @Schema(description = "Entrée en stock d'un lot (stock d'ouverture ou réception manuelle)")
    public record ReceiptRequest(@NotNull UUID productId, @Size(max = 60) String lotNumber, LocalDate expiryDate,
                                 @Min(0) int boxes, @Min(0) int units, @Min(0) Long purchasePriceBox,
                                 @Size(max = 150) String supplierName,
                                 @Schema(description = "OPENING ou RECEIPT (défaut)") MovementType type,
                                 @Size(max = 60) String referenceId, @Size(max = 500) String comment) {
    }

    @Schema(description = "Ajustement manuel avec motif. Sans lot précisé, une sortie est répartie selon FEFO.")
    public record AdjustmentRequest(@NotNull UUID productId, UUID batchId, int boxesDelta, int unitsDelta,
                                    @NotBlank @Schema(example = "EXPIRED") String reason,
                                    @Size(max = 500) String comment) {
    }

    @Schema(description = "Déconditionnement : ouvre des boîtes pour la vente au détail (CH)")
    /** @param force ouvrir la boîte même si une boîte entamée de l'article n'est pas finie (après l'alerte) */
    public record DeconditionRequest(@NotNull UUID batchId, @Positive int boxes, Boolean force) {
        public DeconditionRequest(UUID batchId, int boxes) {
            this(batchId, boxes, null);
        }
    }

    public record MovementResponse(Long id, UUID productId, String productName, UUID batchId, String lotNumber,
                                   MovementType type, int boxesDelta, int unitsDelta, String reason, String comment,
                                   String referenceType, String referenceId, String userName, Instant createdAt) {
    }

    public record ExpiryAlert(UUID productId, String productName, UUID batchId, String lotNumber,
                              LocalDate expiryDate, long daysToExpiry, int boxes, int units, long valueAtCost) {
    }

    public record ReorderSuggestion(UUID productId, String productName, String dci, int currentBoxes,
                                    int reorderMin, int reorderMax, int suggestedBoxes, long estimatedCost) {
    }
}
