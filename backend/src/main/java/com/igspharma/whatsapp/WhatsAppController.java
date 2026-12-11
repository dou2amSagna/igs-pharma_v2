package com.igspharma.whatsapp;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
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

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/whatsapp")
@RequiredArgsConstructor
@Tag(name = "WhatsApp Business", description = "Alertes automatiques au titulaire et envoi de documents par la Cloud API Meta")
@SecurityRequirement(name = "bearer")
public class WhatsAppController {

    private final WhatsAppService service;
    private final WatchedProductService watched;

    @Operation(summary = "Envoi automatique disponible ? (les écrans gardent le lien wa.me sinon)")
    @GetMapping("/status")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_cash:session','PERM_settings:write','PERM_hr:manage','PERM_finance:read')")
    public Map<String, Object> status() {
        return service.status();
    }

    @Operation(summary = "Réglages WhatsApp Business de la pharmacie (le jeton n'est jamais renvoyé)")
    @GetMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public WhatsAppService.Settings settings() {
        return service.settings();
    }

    @PutMapping("/settings")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public WhatsAppService.Settings save(@Valid @RequestBody WhatsAppService.SettingsRequest req) {
        return service.save(req);
    }

    @Operation(summary = "Produits surveillés à la vente (alerte au titulaire)")
    @GetMapping("/watched-products")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public WatchedProductService.Watched watched() {
        return watched.get();
    }

    @PutMapping("/watched-products")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public WatchedProductService.Watched saveWatched(@Valid @RequestBody WatchedProductService.Request req) {
        return watched.save(req);
    }

    @Operation(summary = "Vérifie le numéro auprès de Meta et envoie un message d'essai")
    @PostMapping("/test")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public WhatsAppService.TestResult test(@Valid @RequestBody(required = false) WhatsAppService.TestRequest req) {
        return service.test(req);
    }

    @Operation(summary = "Journal des messages WhatsApp (200 derniers)")
    @GetMapping("/outbox")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public List<WhatsAppService.OutboxRow> outbox() {
        return service.outbox();
    }

    @PostMapping("/outbox/{id}/retry")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public Map<String, Object> retry(@PathVariable UUID id) {
        return Map.of("ok", service.retry(id));
    }

    @Operation(summary = "Envoie un PDF (facture, proforma, ticket) au client, en pièce jointe WhatsApp")
    @PostMapping(value = "/document", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read','PERM_purchase:manage')")
    public WhatsAppService.SendResult document(@RequestPart("file") MultipartFile file, @RequestParam("to") String to,
                                               @RequestParam(value = "caption", required = false) String caption,
                                               @RequestParam(value = "ref", required = false) String ref) throws IOException {
        if (file.getSize() > 15L * 1024 * 1024) {
            throw new com.igspharma.common.api.ApiException(com.igspharma.common.api.ErrorCode.VALIDATION_FAILED, "PDF trop lourd (15 Mo au plus)");
        }
        return service.sendDocument(to, file.getBytes(), file.getOriginalFilename(), caption, ref);
    }
}
