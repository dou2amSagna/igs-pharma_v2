package com.igspharma.stock;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Ajuster le stock par téléphone, côté poste : QR code, suivi des ajustements reçus, fermeture. */
@Tag(name = "Ajustement du stock par téléphone", description = "QR code affiché dans Gestion des stocks")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/stock/adjust-phone")
@PreAuthorize("hasAuthority('PERM_stock:adjust')")
@RequiredArgsConstructor
public class StockAdjustPhoneController {

    private final StockAdjustPhoneService service;

    @Operation(summary = "Nouveau QR code (4 h) ; celui qui était ouvert est fermé")
    @PostMapping("/open")
    public StockAdjustPhoneService.LinkResponse open() {
        return service.open();
    }

    @Operation(summary = "Dernier QR code des 24 dernières heures et ajustements reçus des téléphones")
    @GetMapping("/current")
    public StockAdjustPhoneService.LinkState current() {
        return service.current();
    }

    @Operation(summary = "Fermer le QR code : les téléphones ne peuvent plus ajuster le stock")
    @PostMapping("/{id}/close")
    public StockAdjustPhoneService.LinkState close(@PathVariable UUID id) {
        return service.close(id);
    }
}
