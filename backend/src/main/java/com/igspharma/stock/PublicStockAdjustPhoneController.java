package com.igspharma.stock;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Téléphone d'ajustement du stock (sans compte) : jeton du QR code dans l'en-tête {@code X-Adjust-Token}. */
@RestController
@RequestMapping("/api/v1/public/stock-adjust-phone")
@RequiredArgsConstructor
@Tag(name = "Ajustement du stock par téléphone", description = "Côté téléphone")
public class PublicStockAdjustPhoneController {

    private static final String HEADER = "X-Adjust-Token";

    private final StockAdjustPhoneService service;

    @Operation(summary = "Relie le téléphone avec le jeton du QR code et le nom de la personne")
    @PostMapping("/join")
    public Map<String, Object> join(@Valid @RequestBody StockAdjustPhoneService.JoinRequest req) {
        return service.join(req);
    }

    @GetMapping("/search")
    public List<Map<String, Object>> search(@RequestHeader(value = HEADER, required = false) String token,
                                            @RequestParam(required = false) String q) {
        return service.search(token, q);
    }

    @Operation(summary = "Vérifier (dryRun) puis valider : le stock du produit devient le compte saisi")
    @PostMapping("/adjust")
    public Map<String, Object> adjust(@RequestHeader(value = HEADER, required = false) String token,
                                      @Valid @RequestBody StockAdjustPhoneService.AdjustRequest req) {
        return service.adjust(token, req);
    }
}
