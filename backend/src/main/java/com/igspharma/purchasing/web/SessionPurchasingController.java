package com.igspharma.purchasing.web;

import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.purchasing.SessionPurchasingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Fin de caisse côté achats, ouverte à la caisse : la commande des produits vendus (BC brouillons, envoyés ensuite par
 * un utilisateur qui a le droit « Commandes fournisseurs et BL ») et le point sur les BL de la caisse.
 */
@Tag(name = "Fin de caisse (achats)", description = "Commande des produits vendus pendant une caisse, BL de la caisse")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/purchasing/session/{sessionId}")
@RequiredArgsConstructor
public class SessionPurchasingController {

    private final SessionPurchasingService service;

    @Operation(summary = "Proposition de commande : produits vendus pendant la caisse, en boîtes, par dernier fournisseur")
    @GetMapping("/restock")
    @PreAuthorize("hasAnyAuthority('PERM_purchase:manage','PERM_pos:sell')")
    public SessionPurchasingService.RestockProposal restock(@PathVariable UUID sessionId) {
        return service.restock(sessionId);
    }

    @Operation(summary = "Créer les bons de commande (brouillons, un par fournisseur) de la commande de fin de caisse")
    @PostMapping("/restock")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('PERM_purchase:manage','PERM_pos:sell')")
    public List<PurchasingDtos.OrderResponse> createOrders(@PathVariable UUID sessionId,
                                                           @Valid @RequestBody SessionPurchasingService.RestockRequest req) {
        return service.createOrders(sessionId, req);
    }

    @Operation(summary = "BL de la caisse : BL saisis pendant la caisse, BC attendus, brouillons de BL, commandes de la caisse")
    @GetMapping("/deliveries")
    @PreAuthorize("hasAnyAuthority('PERM_purchase:manage','PERM_pos:sell')")
    public SessionPurchasingService.SessionDeliveries deliveries(@PathVariable UUID sessionId) {
        return service.deliveries(sessionId);
    }
}
