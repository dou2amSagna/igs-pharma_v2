package com.igspharma.catalog;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.Location;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.Category;
import com.igspharma.catalog.domain.Shelf;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class CatalogDtos {

    private CatalogDtos() {
    }

    public record CategoryRequest(@NotBlank @Size(max = 120) String name, UUID parentId, @Size(max = 40) String icon,
                                  Integer sortOrder, Boolean active) {
    }

    public record CategoryResponse(UUID id, String name, UUID parentId, String icon, int sortOrder, boolean active,
                                   UUID globalCategoryId) {
        public static CategoryResponse of(Category c) {
            return new CategoryResponse(c.getId(), c.getName(), c.getParentId(), c.getIcon(), c.getSortOrder(),
                    c.isActive(), c.getGlobalCategoryId());
        }
    }

    public record ShelfRequest(@NotBlank @Size(max = 30) String code, @NotBlank @Size(max = 100) String name,
                               Location location, Boolean active,
                               @jakarta.validation.constraints.Pattern(regexp = "RAYON|VITRINE|COMPTOIR|FRIGO|RESERVE|COFFRE") String kind,
                               @jakarta.validation.constraints.Pattern(regexp = "#[0-9A-Fa-f]{6}") String color,
                               Integer sortOrder) {
        public ShelfRequest(String code, String name, Location location, Boolean active) {
            this(code, name, location, active, null, null, null);
        }
    }

    public record ShelfResponse(UUID id, String code, String name, Location location, boolean active, String kind,
                                String color, Integer sortOrder) {
        public static ShelfResponse of(Shelf s) {
            return new ShelfResponse(s.getId(), s.getCode(), s.getName(), s.getLocation(), s.isActive(), s.getKind(),
                    s.getColor(), s.getSortOrder());
        }
    }

    public record BarcodeDto(CodeType codeType, @NotBlank @Size(max = 60) String code) {
    }

    @Schema(description = "Article. Prix en unités de la devise (XOF : sans décimales).")
    public record ProductRequest(
            @NotBlank @Size(max = 250) String name,
            @Size(max = 40) String internalCode,
            @Size(max = 250) String dci,
            @Size(max = 100) String dosage,
            @Size(max = 100) String form,
            @Size(max = 100) String packaging,
            @Size(max = 150) String laboratory,
            UUID categoryId,
            UUID shelfId,
            DrugSchedule drugSchedule,
            @Size(max = 20) String rubric,
            Boolean socialList,
            Boolean rxRequired,
            @DecimalMin("0") @DecimalMax("100") BigDecimal vatRate,
            @NotNull @Min(0) @Schema(description = "Prix d'achat en gros (boîte)") Long purchasePriceBox,
            @NotNull @Min(0) @Schema(description = "Prix de vente en gros (boîte)") Long salePriceBox,
            @Schema(description = "Vente au détail (CH) autorisée") Boolean retailEnabled,
            @Min(1) @Schema(description = "Nombre d'unités de détail par boîte") Integer unitsPerBox,
            @Size(max = 40) @Schema(example = "plaquette") String retailUnitLabel,
            @Min(0) @Schema(description = "Prix de vente au détail (CH), par unité") Long retailPrice,
            @Min(0) Integer reorderMin,
            @Min(0) Integer reorderMax,
            Boolean trackStock,
            Map<String, Object> attributes,
            List<@Valid BarcodeDto> barcodes,
            @Schema(description = "Fiche du catalogue de référence liée") UUID globalProductId,
            @Size(max = 30) @Schema(description = "Famille (liste PRODUCT_FAMILY) ; vide = inchangée") String productFamily) {

        /** Sans famille (inchangée). */
        public ProductRequest(String name, String internalCode, String dci, String dosage, String form, String packaging,
                              String laboratory, UUID categoryId, UUID shelfId, DrugSchedule drugSchedule, String rubric,
                              Boolean socialList, Boolean rxRequired, BigDecimal vatRate, Long purchasePriceBox,
                              Long salePriceBox, Boolean retailEnabled, Integer unitsPerBox, String retailUnitLabel,
                              Long retailPrice, Integer reorderMin, Integer reorderMax, Boolean trackStock,
                              Map<String, Object> attributes, List<BarcodeDto> barcodes, UUID globalProductId) {
            this(name, internalCode, dci, dosage, form, packaging, laboratory, categoryId, shelfId, drugSchedule, rubric,
                    socialList, rxRequired, vatRate, purchasePriceBox, salePriceBox, retailEnabled, unitsPerBox,
                    retailUnitLabel, retailPrice, reorderMin, reorderMax, trackStock, attributes, barcodes,
                    globalProductId, null);
        }
    }

    public record StockSummary(int boxes, int units, int totalUnits, int batchCount, long valueAtCost) {
    }

    public record ProductResponse(UUID id, String name, String internalCode, String dci, String dosage, String form,
                                  String packaging, String laboratory, UUID categoryId, UUID shelfId,
                                  DrugSchedule drugSchedule, String rubric, boolean socialList, boolean rxRequired,
                                  BigDecimal vatRate, long purchasePriceBox, long salePriceBox, boolean retailEnabled,
                                  int unitsPerBox, String retailUnitLabel, Long retailPrice, int reorderMin,
                                  int reorderMax, boolean trackStock, ProductStatus status,
                                  Map<String, Object> attributes, List<BarcodeDto> barcodes, UUID globalProductId,
                                  int completeness, List<String> missingFields, UUID imageMediaId,
                                  StockSummary stock, Instant updatedAt, UUID mergedIntoId, String productFamily,
                                  @Schema(description = "Conditionnement à vérifier : vente refusée tant que la fiche n'est pas enregistrée")
                                  boolean unitSetupRequired, String unitSetupNote,
                                  @Schema(description = "Produit suivi : titulaire prévenu à chaque vente")
                                  boolean watched) {
    }

    public record WatchedRequest(boolean watched) {
    }

    public record PriceHistoryResponse(long purchasePriceBox, long salePriceBox, Long retailPrice, Instant changedAt,
                                       String changedBy) {
    }

    public record StatusRequest(@NotNull ProductStatus status) {
    }

    @Schema(description = "Nouveau prix de vente (boîte et/ou unité de détail) décidé à la caisse")
    public record SalePriceRequest(@jakarta.validation.constraints.Min(0) Long salePriceBox,
                                   @jakarta.validation.constraints.Min(0) Long retailPrice,
                                   @jakarta.validation.constraints.Size(max = 200) String reason) {
    }
}
