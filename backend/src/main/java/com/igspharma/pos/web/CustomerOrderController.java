package com.igspharma.pos.web;

import com.igspharma.pos.AccountService;
import com.igspharma.pos.CustomerOrderService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CustomerOrder;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Commandes clients", description = "Produits à faire venir pour un patient, acompte en avoir, retrait, avoir rendu")
@SecurityRequirement(name = "bearer")
public class CustomerOrderController {

    private final CustomerOrderService service;

    @Operation(summary = "Commandes clients (open=true : en attente, disponibles, client prévenu) ; disponibilité relue")
    @GetMapping("/customer-orders")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public List<CustomerOrderService.OrderResponse> list(@RequestParam(defaultValue = "false") boolean open) {
        return service.list(open);
    }

    @GetMapping("/customer-orders/{id}")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @Operation(summary = "Nouvelle commande client (acompte facultatif, versé sur le compte du client)")
    @PostMapping("/customer-orders")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse create(@Valid @RequestBody CustomerOrderService.OrderRequest req) {
        return service.create(req, SellerContext.current(null));
    }

    @Operation(summary = "Acompte sur une commande (en espèces : entre dans la caisse ouverte du vendeur)")
    @PostMapping("/customer-orders/{id}/deposits")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse deposit(@PathVariable UUID id, @Valid @RequestBody CustomerOrderService.DepositRequest req) {
        return service.deposit(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Client prévenu que sa commande est disponible")
    @PostMapping("/customer-orders/{id}/notified")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse notified(@PathVariable UUID id) {
        return service.notified(id);
    }

    @Operation(summary = "Commande retirée : rattachée à sa vente (payée par l'avoir du client)")
    @PostMapping("/customer-orders/{id}/collect")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse collect(@PathVariable UUID id, @Valid @RequestBody CustomerOrderService.CollectRequest req) {
        return service.collect(id, req.saleId());
    }

    @Operation(summary = "Annuler : l'acompte reste en avoir ou est rendu en espèces")
    @PostMapping("/customer-orders/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse cancel(@PathVariable UUID id, @Valid @RequestBody CustomerOrderService.CancelRequest req) {
        return service.cancel(id, req, SellerContext.current(null));
    }

    // ------------------------------------------------------------------------------------------- avoirs clients

    @Operation(summary = "Avoirs clients (produits payés d'avance) ; open=true : en cours. La disponibilité est relue.")
    @GetMapping("/customer-avoirs")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public List<CustomerOrderService.OrderResponse> avoirs(@RequestParam(defaultValue = "false") boolean open) {
        return service.list(CustomerOrder.Kind.AVOIR, open);
    }

    @Operation(summary = "Nouvel avoir client : client retrouvé par son téléphone (sinon créé), paiement d'avance facultatif")
    @PostMapping("/customer-avoirs")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse createAvoir(@Valid @RequestBody CustomerOrderService.AvoirRequest req) {
        return service.createAvoir(req, SellerContext.current(null));
    }

    @Operation(summary = "Avoir en argent : client enregistré ou de passage (nom + téléphone) ; argent reçu dans la caisse "
            + "ou accordé sans encaissement (titulaire)")
    @PostMapping("/customer-avoirs/money")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.MoneyAvoirResponse addMoneyAvoir(@Valid @RequestBody CustomerOrderService.MoneyAvoirRequest req) {
        return service.addMoneyAvoir(req, SellerContext.current(null));
    }

    @Operation(summary = "Envoi automatique des avoirs disponibles (réglages WhatsApp, type AVOIR_READY)")
    @GetMapping("/customer-avoirs/settings")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.AvoirSettings avoirSettings() {
        return service.avoirSettings();
    }

    @Operation(summary = "Contact noté (WhatsApp ouvert, appel) ; quand tout est disponible, le client est prévenu")
    @PostMapping("/customer-orders/{id}/contacts")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse contact(@PathVariable UUID id, @Valid @RequestBody CustomerOrderService.ContactRequest req) {
        return service.contact(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Retrait à la pharmacie ou livraison (adresse)")
    @PostMapping("/customer-orders/{id}/delivery")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CustomerOrderService.OrderResponse delivery(@PathVariable UUID id, @Valid @RequestBody CustomerOrderService.DeliveryRequest req) {
        return service.delivery(id, req);
    }

    @Operation(summary = "Rendre l'avoir d'un client en espèces (sortie de la caisse ouverte)")
    @PostMapping("/customers/{id}/refunds")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public AccountService.Statement refund(@PathVariable UUID id, @Valid @RequestBody CustomerOrderService.RefundRequest req) {
        return service.refund(id, req, SellerContext.current(null));
    }
}
