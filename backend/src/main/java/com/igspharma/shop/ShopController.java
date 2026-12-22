package com.igspharma.shop;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Boutique en ligne", description = "Réglages, produits en ligne et commandes des clients")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/shop")
@RequiredArgsConstructor
public class ShopController {

    private final ShopService service;

    @Operation(summary = "Boutiques de la pharmacie")
    @GetMapping("/shops")
    @PreAuthorize("hasAuthority('PERM_shop:orders') or hasAuthority('PERM_shop:manage')")
    public List<ShopService.ShopInfo> shops() {
        return service.shops();
    }

    @Operation(summary = "Crée une boutique (fermée par défaut)")
    @PostMapping("/shops")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public ShopService.Settings create(@RequestBody ShopService.CreateRequest req) {
        return service.create(req);
    }

    @Operation(summary = "Supprime une boutique sans commande")
    @DeleteMapping("/shops/{id}")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public void delete(@PathVariable UUID id) {
        service.delete(id);
    }

    @Operation(summary = "Réglages d'une boutique (adresse du lien, ouverture, apparence, livraison, paiements)",
            description = "Sans shopId : la première boutique ouverte.")
    @GetMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_shop:orders') or hasAuthority('PERM_shop:manage')")
    public ShopService.Settings settings(@RequestParam(required = false) UUID shopId) {
        return service.settings(shopId);
    }

    @PutMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public ShopService.Settings save(@RequestParam(required = false) UUID shopId, @RequestBody ShopService.SettingsRequest req) {
        return service.save(shopId, req);
    }

    @Operation(summary = "Produits d'une boutique ou à y ajouter (filter : pub = dans la boutique, add = à ajouter, sellable = hors ordonnance)")
    @GetMapping("/products")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public ShopService.ProductPage products(@RequestParam(required = false) UUID shopId, @RequestParam(required = false) String q,
                                            @RequestParam(required = false) String filter,
                                            @RequestParam(required = false) UUID categoryId, @RequestParam(required = false) UUID shelfId,
                                            @RequestParam(defaultValue = "false") boolean inStock,
                                            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.products(shopId, new ShopService.ProductQuery(q, filter, categoryId, shelfId, inStock), page, size);
    }

    @PutMapping("/products/{id}")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public ShopService.ShopProduct updateProduct(@RequestParam(required = false) UUID shopId, @PathVariable UUID id,
                                                 @RequestBody ShopService.ProductRequest req) {
        return service.updateProduct(shopId, id, req);
    }

    @Operation(summary = "Photo du produit (PNG, JPEG, WEBP, 4 Mo max) : celle de la fiche article")
    @PostMapping(value = "/products/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public ShopService.ShopProduct image(@RequestParam(required = false) UUID shopId, @PathVariable UUID id,
                                         @RequestPart("file") MultipartFile file) {
        return service.setImage(shopId, id, file);
    }

    @Operation(summary = "Ajoute ou retire plusieurs produits (jamais ceux sur ordonnance)")
    @PostMapping("/products/publish")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public Map<String, Object> publish(@RequestParam(required = false) UUID shopId, @RequestBody ShopService.BulkRequest req) {
        return service.publish(shopId, req);
    }

    @Operation(summary = "Ajoute une ligne de produits : catégorie, rayon ou marque (dryRun : compter seulement)")
    @PostMapping("/products/line")
    @PreAuthorize("hasAuthority('PERM_shop:manage')")
    public Map<String, Object> addLine(@RequestParam(required = false) UUID shopId, @RequestBody ShopService.LineRequest req) {
        return service.addLine(shopId, req);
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
