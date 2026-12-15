package com.igspharma.shop;

import com.igspharma.media.MediaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** Page client de la boutique en ligne : sans compte, la pharmacie est désignée par l'adresse du lien. */
@Tag(name = "Boutique en ligne (page client)", description = "Catalogue, commande, suivi, paiement signalé")
@RestController
@RequestMapping("/api/v1/public/shop/{slug}")
@RequiredArgsConstructor
public class PublicShopController {

    private final PublicShopService service;

    @Operation(summary = "Boutique : présentation, réglages publics et produits en ligne")
    @GetMapping
    public Map<String, Object> get(@PathVariable String slug) {
        return service.get(slug);
    }

    @Operation(summary = "Passe une commande (6 par demi-heure et par appareil)")
    @PostMapping("/order")
    public Map<String, Object> order(@PathVariable String slug, @RequestBody PublicShopService.OrderRequest req,
                                     HttpServletRequest http) {
        return service.order(slug, req, http.getRemoteAddr());
    }

    @Operation(summary = "Suivi d'une commande : numéro + 6 derniers chiffres du téléphone")
    @GetMapping("/order/{number}")
    public Map<String, Object> track(@PathVariable String slug, @PathVariable String number,
                                     @RequestParam(required = false) String tel, HttpServletRequest http) {
        return service.track(slug, number, tel, http.getRemoteAddr());
    }

    @Operation(summary = "« J'ai payé » (Wave, Orange Money) : à vérifier par la pharmacie")
    @PostMapping("/order/{number}/paid")
    public Map<String, Object> paid(@PathVariable String slug, @PathVariable String number,
                                    @RequestBody PublicShopService.PaidSignal req, HttpServletRequest http) {
        return service.paid(slug, number, req, http.getRemoteAddr());
    }

    @GetMapping("/photo/{productId}")
    public ResponseEntity<InputStreamResource> photo(@PathVariable String slug, @PathVariable UUID productId) {
        return image(service.photo(slug, productId));
    }

    @GetMapping("/logo")
    public ResponseEntity<InputStreamResource> logo(@PathVariable String slug) {
        return image(service.logo(slug));
    }

    private static ResponseEntity<InputStreamResource> image(MediaService.MediaContent c) {
        String type = c.media().getContentType();
        if (type == null || !type.startsWith("image/") || type.contains("svg")) {
            type = MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .contentLength(c.media().getSizeBytes())
                .cacheControl(CacheControl.maxAge(Duration.ofHours(6)).cachePublic())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(c.stream()));
    }
}
