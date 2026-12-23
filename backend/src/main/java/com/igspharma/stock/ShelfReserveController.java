package com.igspharma.stock;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/stock")
@RequiredArgsConstructor
@Tag(name = "Stock rayon et réserve", description = "Répartition rayon / réserve, transferts, réassort, contrôles de stock à la caisse")
@SecurityRequirement(name = "bearer")
public class ShelfReserveController {

    private final ShelfReserveService service;
    private final StockControlService controls;

    @Operation(summary = "Articles suivis : au rayon, en réserve, réassort conseillé (where = all | shelf | reserve)")
    @GetMapping("/shelf-reserve")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_pos:sell')")
    public List<ShelfReserveService.Row> rows(@RequestParam(defaultValue = "all") String where,
                                              @RequestParam(required = false) String q,
                                              @RequestParam(defaultValue = "false") boolean restock) {
        return service.rows(where, q, restock);
    }

    @GetMapping("/shelf-reserve/summary")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_pos:sell')")
    public Map<String, Object> summary() {
        Map<String, Object> m = new java.util.LinkedHashMap<>(service.summary());
        m.putAll(controls.summary());
        return m;
    }

    @Operation(summary = "Ranger en réserve (TO_RESERVE) ou sortir de réserve vers le rayon (TO_SHELF)")
    @PostMapping("/shelf-reserve/{productId}/transfer")
    @PreAuthorize("hasAnyAuthority('PERM_stock:adjust','PERM_stock:decondition','PERM_inventory:count','PERM_pos:sell')")
    public ShelfReserveService.TransferResult transfer(@PathVariable UUID productId,
                                                       @Valid @RequestBody ShelfReserveService.TransferRequest req) {
        return service.transfer(productId, req);
    }

    @Operation(summary = "Réassort groupé du rayon (plusieurs articles)")
    @PostMapping("/shelf-reserve/bulk")
    @PreAuthorize("hasAnyAuthority('PERM_stock:adjust','PERM_stock:decondition','PERM_inventory:count')")
    public ShelfReserveService.BulkResult bulk(@Valid @RequestBody ShelfReserveService.BulkRequest req) {
        return service.bulk(req);
    }

    @Operation(summary = "Emplacement de réserve et minimum au rayon d'un article")
    @PutMapping("/shelf-reserve/{productId}/settings")
    @PreAuthorize("hasAnyAuthority('PERM_stock:adjust','PERM_catalog:write')")
    public ShelfReserveService.Row settings(@PathVariable UUID productId,
                                            @Valid @RequestBody ShelfReserveService.SettingsRequest req) {
        return service.settings(productId, req);
    }

    @Operation(summary = "Historique des transferts entre rayon et réserve")
    @GetMapping("/shelf-reserve/transfers")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    public List<ShelfReserveService.TransferResponse> transfers(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) ShelfReserveService.Direction direction,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) String q) {
        return service.transfers(from, to, direction, productId, q);
    }

    // ------------------------------------------------------------ contrôles de stock (caisse)

    @Operation(summary = "Contrôle de stock : recomptage de quelques articles (rayon ou total), sans toucher au stock ; écarts "
            + "vérifiés par la caisse puis transmis au titulaire à sa fermeture")
    @PostMapping("/controls")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_stock:adjust')")
    public StockControlService.ControlResponse createControl(@Valid @RequestBody StockControlService.ControlRequest req) {
        return controls.create(req);
    }

    @GetMapping("/controls")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_inventory:validate')")
    public List<StockControlService.ControlResponse> listControls(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status) {
        return controls.list(from, to, status);
    }

    @Operation(summary = "Contrôle après vente : caisses ouvertes et dernières caisses fermées, avec le nombre de produits vendus")
    @GetMapping("/controls/sessions")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_stock:adjust')")
    public List<StockControlService.SessionRef> controlSessions() {
        return controls.recentSessions();
    }

    @Operation(summary = "Contrôle après vente : produits suivis vendus pendant une caisse, à recompter")
    @GetMapping("/controls/sessions/{sessionId}/products")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_stock:adjust')")
    public List<StockControlService.SoldProduct> controlSessionProducts(@PathVariable UUID sessionId) {
        return controls.soldProducts(sessionId);
    }

    @GetMapping("/controls/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_inventory:validate','PERM_pos:sell')")
    public StockControlService.ControlResponse control(@PathVariable UUID id) {
        return controls.get(id);
    }

    @Operation(summary = "Revérifier les écarts d'un contrôle après correction des ventes : écart disparu = corrigé à la caisse "
            + "(aucun mouvement de stock)")
    @PostMapping("/controls/{id}/recheck")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_stock:adjust')")
    public StockControlService.ControlResponse recheckControl(@PathVariable UUID id,
                                                              @Valid @RequestBody StockControlService.RecheckRequest req) {
        return controls.recheck(id, req);
    }

    @Operation(summary = "Contrôles encore vérifiés par une caisse ouverte (écarts non corrigés, transmis au titulaire à sa fermeture)")
    @GetMapping("/controls/review/{sessionId}")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_stock:adjust')")
    public List<StockControlService.ControlResponse> reviewedBySession(@PathVariable UUID sessionId) {
        return controls.reviewedBy(sessionId);
    }

    @Operation(summary = "Ventes des produits en écart pendant la caisse du contrôle (à vérifier, à corriger si mal saisies)")
    @GetMapping("/controls/{id}/sales")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_inventory:validate','PERM_pos:sell')")
    public List<StockControlService.GapSale> controlSales(@PathVariable UUID id) {
        return controls.gapSales(id);
    }

    @Operation(summary = "Écarts de stock constatés à la caisse (ouverts par défaut)")
    @GetMapping("/controls/gaps")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_inventory:validate')")
    public List<StockControlService.GapRow> gaps(@RequestParam(defaultValue = "true") boolean open,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return controls.gaps(open, from, to);
    }

    @Operation(summary = "Régulariser (ADJUST : ajustement du stock) ou garder (KEEP) un écart")
    @PostMapping("/controls/lines/{lineId}/resolve")
    @PreAuthorize("hasAuthority('PERM_stock:adjust')")
    public StockControlService.ControlResponse resolve(@PathVariable UUID lineId,
                                                       @Valid @RequestBody StockControlService.ResolveRequest req) {
        return controls.resolve(lineId, req);
    }

    @Operation(summary = "Régulariser tout (ADJUST) ou garder tout (KEEP) : écarts choisis, déjà traités ignorés")
    @PostMapping("/controls/lines/resolve")
    @PreAuthorize("hasAuthority('PERM_stock:adjust')")
    public StockControlService.ResolveManyResponse resolveMany(@Valid @RequestBody StockControlService.ResolveManyRequest req) {
        return controls.resolveMany(req);
    }
}
