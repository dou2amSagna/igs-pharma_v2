package com.igspharma.console;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.whatsapp.PlatformWhatsAppConfig;
import com.igspharma.whatsapp.WhatsAppService;
import com.igspharma.whatsapp.WhatsAppSignupService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Compte WhatsApp Business général d'IGS Pharma : utilisé par défaut par toutes les pharmacies pour les envois
 * automatiques (titulaire, équipe, clients). Une pharmacie peut le remplacer par son propre compte Meta dans
 * Administration › WhatsApp. Le jeton est chiffré et jamais renvoyé.
 */
@Tag(name = "Console - WhatsApp", description = "Compte WhatsApp Business d'IGS, essais et file des messages de toutes les pharmacies")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/whatsapp")
@RequiredArgsConstructor
public class ConsoleWhatsAppController {

    public record TestRequest(@Size(max = 30) String to) {
    }

    public record RegisterRequest(@Size(max = 6) String pin) {
    }

    private final WhatsAppService whatsapp;
    private final PlatformWhatsAppConfig platform;
    private final WhatsAppSignupService signup;

    @Operation(summary = "Réglages du compte IGS (sans jeton), pharmacies par compte utilisé, 100 derniers messages")
    @GetMapping
    public WhatsAppService.PlatformOverview overview() {
        return whatsapp.platformOverview();
    }

    @Operation(summary = "Enregistre le compte WhatsApp Business d'IGS (jeton chiffré ; vide = inchangé)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping
    public PlatformWhatsAppConfig.View save(@Valid @RequestBody PlatformWhatsAppConfig.SaveRequest req) {
        return platform.save(req, TenantContext.actorName());
    }

    @Operation(summary = "Vérifie le numéro d'IGS auprès de Meta, et envoie un message d'essai si un numéro est donné")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/test")
    public WhatsAppService.TestResult test(@Valid @RequestBody(required = false) TestRequest req) {
        return whatsapp.testPlatform(req == null ? null : req.to());
    }

    @Operation(summary = "Relit chez Meta le statut des modèles IGS du compte WhatsApp Business d'IGS")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/templates/sync")
    public PlatformWhatsAppConfig.View syncTemplates() {
        return whatsapp.syncPlatformTemplates();
    }

    @Operation(summary = "Branche le numéro choisi dans la fenêtre d'inscription de Meta (Embedded Signup, avec ou sans coexistence)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/signup")
    public WhatsAppSignupService.SignupResult signup(@Valid @RequestBody WhatsAppSignupService.SignupRequest req) {
        return signup.signup(req, TenantContext.actorName());
    }

    @Operation(summary = "Soumet à Meta les modèles IGS absents du compte WhatsApp Business d'IGS, puis relit leur statut")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/templates/create")
    public WhatsAppSignupService.CreateResult createTemplates() {
        return signup.createTemplates(TenantContext.actorName());
    }

    @Operation(summary = "Enregistre le numéro d'IGS sur l'API Cloud (code PIN de la validation en deux étapes)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/register")
    public WhatsAppService.TestResult register(@Valid @RequestBody RegisterRequest req) {
        return whatsapp.registerPlatformNumber(req.pin());
    }

    @Operation(summary = "Remet en file un message en échec (toute pharmacie)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/retry")
    public Map<String, Object> retry(@PathVariable UUID id) {
        return Map.of("ok", whatsapp.retryAny(id));
    }
}
