package com.igspharma.stock.domain;

import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.GlobalExceptionHandler;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Répartition d'une sortie de stock sur les lots, du plus proche de la péremption au plus
 * lointain (FEFO). Les lots périmés sont exclus. En vente au détail, les unités déjà
 * ouvertes sont consommées en premier, puis des boîtes sont déconditionnées si nécessaire.
 * <p>
 * Classe pure (sans accès base) : testable unitairement et réutilisée par la caisse.
 */
public final class FefoAllocator {

    private FefoAllocator() {
    }

    /** État d'un lot au moment de l'allocation. */
    public record BatchState(UUID batchId, LocalDate expiryDate, int sealedBoxes, int looseUnits) {
    }

    /**
     * Prélèvement sur un lot.
     *
     * @param boxesTaken       boîtes scellées sorties entières
     * @param boxesOpened      boîtes déconditionnées pour servir du détail
     * @param unitsTaken       unités au détail sorties
     */
    public record Allocation(UUID batchId, LocalDate expiryDate, int boxesTaken, int boxesOpened, int unitsTaken) {
    }

    /** Répartition possible et quantité qui manque (vente au-delà du stock). */
    public record Result(List<Allocation> allocations, int missing) {
    }

    /** Répartition sur les lots ; refusée (stock insuffisant ou seuls des lots périmés) s'il manque une quantité. */
    public static List<Allocation> allocate(List<BatchState> batches, SaleMode mode, int quantity, int unitsPerBox,
                                            LocalDate today) {
        Result r = allocateAvailable(batches, mode, quantity, unitsPerBox, today);
        if (r.missing() > 0) {
            List<BatchState> usable = batches.stream().filter(b -> b.expiryDate() == null || !b.expiryDate().isBefore(today)).toList();
            boolean onlyExpired = usable.size() < batches.size() && usable.stream().allMatch(
                    b -> b.sealedBoxes() == 0 && b.looseUnits() == 0);
            throw new ApiException(onlyExpired ? ErrorCode.BATCH_EXPIRED : ErrorCode.STOCK_INSUFFICIENT,
                    onlyExpired ? "Seuls des lots périmés sont disponibles" : "Stock insuffisant",
                    GlobalExceptionHandler.details("requested", quantity, "missing", r.missing(), "mode", mode.name()));
        }
        return r.allocations();
    }

    /** Répartition sur ce qui est disponible ; ce qui manque est rendu (la caisse le porte en stock négatif). */
    public static Result allocateAvailable(List<BatchState> batches, SaleMode mode, int quantity, int unitsPerBox,
                                           LocalDate today) {
        if (quantity <= 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Quantité invalide");
        }
        if (mode == SaleMode.UNIT && unitsPerBox <= 1) {
            throw new ApiException(ErrorCode.RETAIL_NOT_ENABLED);
        }
        List<BatchState> usable = batches.stream()
                .filter(b -> b.expiryDate() == null || !b.expiryDate().isBefore(today))
                .sorted(Comparator.comparing(BatchState::expiryDate, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        List<Allocation> result = new ArrayList<>();
        int remaining = quantity;
        for (BatchState b : usable) {
            if (remaining == 0) {
                break;
            }
            if (mode == SaleMode.BOX) {
                int take = Math.min(remaining, b.sealedBoxes());
                if (take > 0) {
                    result.add(new Allocation(b.batchId(), b.expiryDate(), take, 0, 0));
                    remaining -= take;
                }
            } else {
                int available = b.looseUnits() + b.sealedBoxes() * unitsPerBox;
                int take = Math.min(remaining, available);
                if (take > 0) {
                    int fromLoose = Math.min(take, b.looseUnits());
                    int stillNeeded = take - fromLoose;
                    int opened = stillNeeded == 0 ? 0 : (stillNeeded + unitsPerBox - 1) / unitsPerBox;
                    result.add(new Allocation(b.batchId(), b.expiryDate(), 0, opened, take));
                    remaining -= take;
                }
            }
        }
        return new Result(result, remaining);
    }
}
