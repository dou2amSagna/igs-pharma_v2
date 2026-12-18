package com.igspharma.stock;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@Tag(name = "Alertes produits", description = "Produits à zéro non commandés, dormants, à retourner")
@RestController
@RequestMapping("/api/v1/stock/alerts")
@RequiredArgsConstructor
public class ProductAlertController {

    private final ProductAlertService service;

    @Operation(summary = "Compteurs : ruptures non commandées, dormants (et valeur), produits à retourner, réglages")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_purchase:manage')")
    @GetMapping("/summary")
    public ProductAlertService.Summary summary() {
        return service.summary();
    }

    @Operation(summary = "Produits épuisés depuis plus de 24 h et sur aucune commande en cours")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_purchase:manage')")
    @GetMapping("/zero-not-ordered")
    public List<ProductAlertService.ZeroRow> zeroNotOrdered() {
        return service.zeroNotOrdered();
    }

    @Operation(summary = "Produits en stock non vendus depuis la durée réglée (Administration, 6 mois par défaut)")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_purchase:manage')")
    @GetMapping("/dormant")
    public List<ProductAlertService.DormantRow> dormant() {
        return service.dormant();
    }

    @Operation(summary = "Produits à retourner : péremption trop proche à la réception, produit dormant commandé ou reçu")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_purchase:manage')")
    @GetMapping("/returns")
    public List<ProductAlertService.FlagRow> returns() {
        return service.flags();
    }

    @Operation(summary = "Signalement traité (produit retourné, gardé...) : la pastille du produit est retirée")
    @PreAuthorize("hasAnyAuthority('PERM_stock:adjust','PERM_purchase:manage')")
    @PostMapping("/returns/{id}/resolve")
    public void resolve(@PathVariable UUID id, @Valid @RequestBody(required = false) ProductAlertService.ResolveRequest req) {
        service.resolve(id, req);
    }
}
