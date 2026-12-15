package com.igspharma.shop;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@Tag(name = "Boutique en ligne", description = "Réglages, produits en ligne et commandes des clients")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/shop")
@RequiredArgsConstructor
public class ShopController {

    private final ShopService service;

    @Operation(summary = "Réglages de la boutique (adresse du lien, ouverture, apparence, livraison, paiements)")
    @GetMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_shop:orders') or hasAuthority('PERM_shop:manage')")
    public ShopService.Settings settings() {
        return service.settings();
    }

    @PutMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public ShopService.Settings save(@RequestBody ShopService.SettingsRequest req) {
        return service.save(req);
    }

    @Operation(summary = "Produits à mettre en ligne (filter : pub = en ligne, sellable = hors ordonnance)")
    @GetMapping("/products")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public ShopService.ProductPage products(@RequestParam(required = false) String q, @RequestParam(required = false) String filter,
                                            @RequestParam(required = false) UUID categoryId,
                                            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.products(q, filter, categoryId, page, size);
    }

    @PutMapping("/products/{id}")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public ShopService.ShopProduct updateProduct(@PathVariable UUID id, @RequestBody ShopService.ProductRequest req) {
        return service.updateProduct(id, req);
    }

    @Operation(summary = "Met en ligne ou retire plusieurs produits (jamais ceux sur ordonnance)")
    @PostMapping("/products/publish")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public Map<String, Object> publish(@RequestBody ShopService.BulkRequest req) {
        return service.publish(req);
    }

    @Operation(summary = "Commandes (filter : cours, all, fin, ann)")
    @GetMapping("/orders")
    @PreAuthorize("hasAuthority('PERM_shop:orders')")
    public Map<String, Object> orders(@RequestParam(required = false) String filter) {
        return service.orders(filter);
    }

    @Operation(summary = "Change le statut : Confirmée, Prête, Livrée, Retirée, Annulée (motif envoyé au client)")
    @PostMapping("/orders/{id}/status")
    @PreAuthorize("hasAuthority('PERM_shop:orders')")
    public Map<String, Object> status(@PathVariable UUID id, @RequestBody ShopService.StatusRequest req) {
        return service.setStatus(id, req);
    }

    @PostMapping("/orders/{id}/paid")
    @PreAuthorize("hasAuthority('PERM_shop:orders')")
    public Map<String, Object> paid(@PathVariable UUID id, @RequestBody(required = false) ShopService.PaidRequest req) {
        return service.markPaid(id, req);
    }

    @Operation(summary = "Panier de caisse de la commande (prix boutique en remise, frais de livraison)")
    @PostMapping("/orders/{id}/checkout")
    @PreAuthorize("hasAuthority('PERM_shop:orders')")
    public Map<String, Object> checkout(@PathVariable UUID id) {
        return service.checkout(id);
    }

    @Operation(summary = "Rattache la vente qui a encaissé la commande")
    @PostMapping("/orders/{id}/sale")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public Map<String, Object> linkSale(@PathVariable UUID id, @RequestBody ShopService.SaleLink req) {
        return service.linkSale(id, req);
    }
}
