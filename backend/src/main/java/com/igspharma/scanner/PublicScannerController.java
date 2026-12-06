package com.igspharma.scanner;

import com.igspharma.common.web.RequestTracingFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * Accès sans compte, limité par un secret : le téléphone (jeton du QR ou code à 6 chiffres) ne peut
 * qu'envoyer des codes-barres vers le panier de cette caisse ; la caisse lit le flux avec la clé reçue à
 * l'appairage (un EventSource ne peut pas porter l'en-tête Authorization).
 */
@Tag(name = "Public", description = "Téléphone scanner relié à une caisse (accès par jeton d'appairage)")
@RestController
@RequestMapping("/api/v1/public/scanner")
@RequiredArgsConstructor
public class PublicScannerController {

    private final ScannerService scanner;

    @Operation(summary = "Flux temps réel de la caisse : téléphones reliés et codes scannés")
    @GetMapping(value = "/{token}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String token, @RequestParam("k") String streamKey, HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no"); // nginx : pas de mise en tampon du flux
        response.setHeader("Cache-Control", "no-cache");
        return scanner.events(token, streamKey);
    }

    @Operation(summary = "Relier un téléphone avec le code à 6 chiffres affiché sur la caisse")
    @PostMapping("/join")
    public ScannerService.JoinResponse join(@RequestBody Map<String, String> body, HttpServletRequest request) {
        return scanner.join(body == null ? null : body.get("code"), RequestTracingFilter.clientIp(request));
    }

    @Operation(summary = "Le téléphone se présente (nom de l'appareil)")
    @PostMapping("/{token}/hello")
    public ScannerService.HelloResponse hello(@PathVariable String token, @RequestBody(required = false) ScannerService.HelloRequest req) {
        return scanner.hello(token, req);
    }

    @Operation(summary = "Code-barres lu par le téléphone : recherché dans le catalogue et envoyé au panier")
    @PostMapping("/{token}/scan")
    public ScannerService.ScanResponse scan(@PathVariable String token, @RequestBody ScannerService.ScanRequest req) {
        return scanner.scan(token, req);
    }
}
