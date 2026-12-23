package com.igspharma.stock;

import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.common.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Tag(name = "Stock", description = "Lots (FEFO), entrées, ajustements, déconditionnement CH, mouvements, alertes")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/stock")
@RequiredArgsConstructor
public class StockController {

    private final StockService stock;
    private final com.igspharma.platform.ThresholdService thresholds;

    @Operation(summary = "Niveaux de stock (boîtes + unités, valeur, prochaine péremption)")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/levels")
    public PageResponse<StockDtos.StockLevel> levels(@RequestParam(required = false) String q,
                                                     @RequestParam(defaultValue = "false") boolean belowMinOnly,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "50") int size) {
        return stock.levels(q, belowMinOnly, PageRequest.of(page, Math.min(size, 200), Sort.by("name")));
    }

    @Operation(summary = "Stock d'un article par lot (ordre FEFO)")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/products/{productId}")
    public StockDtos.ProductStock product(@PathVariable UUID productId) {
        return stock.productStock(productId);
    }

    @Operation(summary = "Bloquer ou débloquer un lot (rappel, défaut) : un lot bloqué n'est plus vendu")
    @PreAuthorize("hasAuthority('PERM_stock:adjust')")
    @PostMapping("/batches/{id}/block")
    public StockDtos.BatchResponse block(@PathVariable UUID id, @Valid @RequestBody StockDtos.BlockRequest req) {
        return stock.block(id, req);
    }

    @Operation(summary = "Corriger la date de péremption (et le n° de lot) d'un lot, sans toucher aux quantités")
    @PreAuthorize("hasAnyAuthority('PERM_stock:adjust','PERM_catalog:write')")
    @PutMapping("/batches/{id}/expiry")
    public StockDtos.BatchResponse changeExpiry(@PathVariable UUID id, @Valid @RequestBody StockDtos.ExpiryRequest req) {
        return stock.changeExpiry(id, req);
    }

    @Operation(summary = "Ventes d'un lot : clients et quantités (traçabilité inverse, rappel de lot)")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/batches/{id}/sales")
    public StockDtos.LotTrace lotSales(@PathVariable UUID id) {
        return stock.lotSales(id);
    }

    @Operation(summary = "Entrée d'un lot (stock d'ouverture ou réception manuelle)")
    @PreAuthorize("hasAuthority('PERM_stock:adjust')")
    @PostMapping("/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    public StockDtos.ProductStock receive(@Valid @RequestBody StockDtos.ReceiptRequest req) {
        return stock.receive(req);
    }

    @Operation(summary = "Ajustement avec motif (périmé, casse, retour fournisseur…)")
    @PreAuthorize("hasAuthority('PERM_stock:adjust')")
    @PostMapping("/adjustments")
    public StockDtos.ProductStock adjust(@Valid @RequestBody StockDtos.AdjustmentRequest req) {
        return stock.adjust(req);
    }

    @Operation(summary = "Déconditionner des boîtes pour la vente au détail (CH)")
    @PreAuthorize("hasAuthority('PERM_stock:decondition')")
    @PostMapping("/decondition")
    public StockDtos.ProductStock decondition(@Valid @RequestBody StockDtos.DeconditionRequest req) {
        return stock.decondition(req);
    }

    @Operation(summary = "Historique des mouvements")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/movements")
    public PageResponse<StockDtos.MovementResponse> movements(
            @RequestParam(required = false) UUID productId, @RequestParam(required = false) MovementType type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return stock.movements(productId, type, from, to, PageRequest.of(page, Math.min(size, 200)));
    }

    @Operation(summary = "Lots périmés encore en stock")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/alerts/expired")
    public List<StockDtos.ExpiryAlert> expired() {
        return stock.expired();
    }

    @Operation(summary = "Lots arrivant à péremption (par défaut 90 jours)")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/alerts/expiring")
    public List<StockDtos.ExpiryAlert> expiring(@RequestParam(required = false) Integer days) {
        return stock.expiring(days != null ? days : thresholds.get().expiryWarningDays());
    }

    @Operation(summary = "Articles à risque : péremption proche, triés par valeur")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/alerts/at-risk")
    public List<StockDtos.ExpiryAlert> atRisk(@RequestParam(required = false) Integer days) {
        return stock.atRisk(days != null ? days : thresholds.get().expiryRiskDays());
    }

    @Operation(summary = "Lots sans date de péremption")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/alerts/without-expiry")
    public List<StockDtos.ExpiryAlert> withoutExpiry() {
        return stock.withoutExpiry();
    }

    @Operation(summary = "Articles à commander (stock ≤ minimum)")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/alerts/to-order")
    public List<StockDtos.ReorderSuggestion> toOrder() {
        return stock.toOrder();
    }

    @Operation(summary = "Ventes faites au-delà du stock (par défaut 90 jours) et reste à régulariser par article")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    @GetMapping("/out-of-stock-sales")
    public List<StockDtos.OutOfStockSale> outOfStockSales(@RequestParam(defaultValue = "90") int days) {
        return stock.outOfStockSales(Math.min(days, 730));
    }
}
