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

/**
 * Téléphone compteur du contrôle de stock après caisse (sans compte) : jeton du QR code pour se relier, puis jeton du
 * compteur dans l'en-tête {@code X-Counter-Token}. Le stock du logiciel n'est jamais renvoyé (comptage à l'aveugle).
 */
@RestController
@RequestMapping("/api/v1/public/stock-control-phone")
@RequiredArgsConstructor
@Tag(name = "Contrôle de stock par téléphones", description = "Côté téléphone compteur")
public class PublicStockControlPhoneController {

    private static final String HEADER = "X-Counter-Token";

    private final StockControlLiveService live;

    @Operation(summary = "Rejoint le contrôle avec le jeton du QR code et le nom du compteur")
    @PostMapping("/join")
    public Map<String, Object> join(@Valid @RequestBody StockControlLiveService.JoinRequest req) {
        return live.join(req);
    }

    @GetMapping("/state")
    public StockControlLiveService.LiveResponse state(@RequestHeader(value = HEADER, required = false) String token) {
        return live.phoneState(token);
    }

    @GetMapping("/search")
    public List<Map<String, Object>> search(@RequestHeader(value = HEADER, required = false) String token,
                                            @RequestParam(required = false) String q) {
        return live.phoneSearch(token, q);
    }

    @PostMapping("/counts")
    public Map<String, Object> count(@RequestHeader(value = HEADER, required = false) String token,
                                     @Valid @RequestBody StockControlLiveService.CountRequest req) {
        return live.phoneCount(token, req);
    }

    @PostMapping("/finish")
    public Map<String, Object> finish(@RequestHeader(value = HEADER, required = false) String token,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return live.phoneFinish(token, body == null || !Boolean.FALSE.equals(body.get("done")));
    }
}
