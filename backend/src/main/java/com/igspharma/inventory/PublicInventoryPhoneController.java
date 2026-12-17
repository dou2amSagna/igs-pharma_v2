package com.igspharma.inventory;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Téléphone compteur (sans compte) : protégé par le jeton du QR code puis par le jeton du compteur
 * (en-tête {@code X-Counter-Token}).
 */
@RestController
@RequestMapping("/api/v1/public/inventory-phone")
@RequiredArgsConstructor
@Tag(name = "Inventaire par téléphones", description = "Côté téléphone compteur")
public class PublicInventoryPhoneController {

    private static final String HEADER = "X-Counter-Token";

    private final InventoryPhoneService service;

    @Operation(summary = "Rejoint l'inventaire avec le jeton du QR code et le nom du compteur")
    @PostMapping("/join")
    public Map<String, Object> join(@Valid @RequestBody InventoryPhoneService.JoinRequest req) {
        return service.join(req);
    }

    @GetMapping("/catalog")
    public Map<String, Object> catalog(@RequestHeader(value = HEADER, required = false) String token) {
        return service.catalog(token);
    }

    @GetMapping("/state")
    public Map<String, Object> state(@RequestHeader(value = HEADER, required = false) String token) {
        return service.state(token);
    }

    @PostMapping("/current")
    public Map<String, Object> current(@RequestHeader(value = HEADER, required = false) String token,
                                       @RequestBody Map<String, String> body) {
        return service.current(token, body == null ? null : body.get("label"));
    }

    /** Comptages déjà reçus pour un article : le téléphone prévient avant d'en saisir un second (doublon). */
    @GetMapping("/product-counts")
    public Map<String, Object> productCounts(@RequestHeader(value = HEADER, required = false) String token,
                                             @org.springframework.web.bind.annotation.RequestParam UUID productId) {
        return service.productCounts(token, productId);
    }

    @PostMapping("/entries")
    public Map<String, Object> entry(@RequestHeader(value = HEADER, required = false) String token,
                                     @Valid @RequestBody InventoryPhoneService.EntryRequest req) {
        return service.entry(token, req);
    }

    @PutMapping("/entries/{countId}")
    public Map<String, Object> correct(@RequestHeader(value = HEADER, required = false) String token, @PathVariable UUID countId,
                                       @Valid @RequestBody InventoryPhoneService.CorrectRequest req) {
        return service.correctOwn(token, countId, req);
    }

    @PostMapping("/lots")
    public Map<String, Object> lot(@RequestHeader(value = HEADER, required = false) String token,
                                   @Valid @RequestBody InventoryPhoneService.LotRequest req) {
        return service.lot(token, req);
    }

    @PostMapping("/unknowns")
    public Map<String, Object> unknown(@RequestHeader(value = HEADER, required = false) String token,
                                       @Valid @RequestBody InventoryPhoneService.UnknownRequest req) {
        return service.unknown(token, req);
    }

    @PostMapping("/finish")
    public Map<String, Object> finish(@RequestHeader(value = HEADER, required = false) String token,
                                      @RequestBody Map<String, Object> body) {
        return service.finish(token, body != null && Boolean.TRUE.equals(body.get("done")));
    }

    @Operation(summary = "Réponse à une vente faite pendant le comptage (non suivie en v2 : accusé de réception)")
    @PostMapping("/sale-answer")
    public Map<String, Object> saleAnswer(@RequestHeader(value = HEADER, required = false) String token) {
        service.state(token);
        return Map.of("ok", true);
    }
}
