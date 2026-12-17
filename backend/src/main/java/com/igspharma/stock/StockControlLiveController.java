package com.igspharma.stock;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Contrôle de stock après caisse à plusieurs, côté postes connectés (les téléphones passent par le QR code). */
@Tag(name = "Contrôle de stock à plusieurs", description = "Liste commune, compteurs par QR code ou autre poste, validation")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/stock/controls")
@PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_stock:adjust')")
@RequiredArgsConstructor
public class StockControlLiveController {

    private final StockControlLiveService live;

    @Operation(summary = "Ouvrir un contrôle à plusieurs avec la liste en cours (le poste en est le premier compteur)")
    @PostMapping("/open")
    @ResponseStatus(HttpStatus.CREATED)
    public StockControlLiveService.LiveResponse open(@Valid @RequestBody StockControlLiveService.OpenRequest req) {
        return live.open(req);
    }

    @Operation(summary = "Contrôles à plusieurs en cours (à rejoindre depuis un autre poste)")
    @GetMapping("/open")
    public List<StockControlLiveService.OpenSummary> openList() {
        return live.openList();
    }

    @GetMapping("/{id}/live")
    public StockControlLiveService.LiveResponse live(@PathVariable UUID id) {
        return live.live(id);
    }

    @PostMapping("/{id}/items")
    public StockControlLiveService.LiveResponse addItems(@PathVariable UUID id,
                                                        @Valid @RequestBody StockControlLiveService.ItemsRequest req) {
        return live.addItems(id, req);
    }

    @DeleteMapping("/{id}/items/{productId}")
    public StockControlLiveService.LiveResponse removeItem(@PathVariable UUID id, @PathVariable UUID productId) {
        return live.removeItem(id, productId);
    }

    @Operation(summary = "Comptage de ce poste (déjà compté par un autre : mode REPLACE ou ADD, sinon 409 ALREADY_COUNTED)")
    @PostMapping("/{id}/counts")
    public Map<String, Object> count(@PathVariable UUID id, @Valid @RequestBody StockControlLiveService.CountRequest req) {
        return live.countHere(id, req);
    }

    @DeleteMapping("/{id}/counts/{countId}")
    public StockControlLiveService.LiveResponse removeCount(@PathVariable UUID id, @PathVariable UUID countId) {
        return live.removeCount(id, countId);
    }

    @Operation(summary = "QR code commun pour relier des téléphones compteurs (12 h)")
    @PostMapping("/{id}/qr")
    public StockControlLiveService.QrResponse qr(@PathVariable UUID id) {
        return live.qr(id);
    }

    @PostMapping("/{id}/counters/{counterId}/disconnect")
    public StockControlLiveService.LiveResponse disconnect(@PathVariable UUID id, @PathVariable UUID counterId) {
        return live.disconnect(id, counterId);
    }

    @Operation(summary = "Valider : comptages additionnés par produit, écarts signalés au titulaire, téléphones déconnectés")
    @PostMapping("/{id}/close")
    public StockControlService.ControlResponse close(@PathVariable UUID id,
                                                     @RequestBody(required = false) StockControlLiveService.CloseRequest req) {
        return live.close(id, req);
    }

    @PostMapping("/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable UUID id) {
        live.cancel(id);
        return Map.of("ok", true);
    }
}
