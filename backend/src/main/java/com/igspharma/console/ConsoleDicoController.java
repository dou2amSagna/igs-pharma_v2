package com.igspharma.console;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.dico.DicoAccessService;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Administration d'IGS Dico (onglet IGS Dico de la console) : formule et suspension de chaque pharmacie, formule
 * propre ou suspension d'un utilisateur, niveau d'accès des contenus (gratuit, Premium, Pro). Les pharmacies ne voient
 * que leur propre accès ; la console lit et règle toutes les pharmacies.
 */
@Tag(name = "Console - IGS Dico", description = "Accès des pharmacies et des utilisateurs à IGS Dico, niveau des contenus")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/dico")
@RequiredArgsConstructor
public class ConsoleDicoController {

    private final DicoAccessService dico;

    @Operation(summary = "Pharmacies (formule, suspension, échéance), utilisateurs par formule, contenus dont le niveau a changé")
    @GetMapping
    public DicoAccessService.Overview overview() {
        return TenantContext.asPlatform(dico::overview);
    }

    @Operation(summary = "Règle la formule IGS Dico d'une pharmacie, son échéance, ou suspend son accès")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PutMapping("/tenants/{tenantId}")
    public DicoAccessService.TenantRow saveTenant(@PathVariable UUID tenantId,
                                                  @Valid @RequestBody DicoAccessService.TenantRequest req) {
        return TenantContext.asPlatform(() -> dico.saveTenant(tenantId, req));
    }

    @Operation(summary = "Utilisateurs d'une pharmacie et leur accès à IGS Dico")
    @GetMapping("/tenants/{tenantId}/users")
    public List<DicoAccessService.UserRow> users(@PathVariable UUID tenantId) {
        return TenantContext.asPlatform(() -> dico.users(tenantId));
    }

    @Operation(summary = "Formule propre d'un utilisateur (vide = celle de la pharmacie) ou suspension de son accès")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PutMapping("/tenants/{tenantId}/users/{userId}")
    public DicoAccessService.UserRow saveUser(@PathVariable UUID tenantId, @PathVariable UUID userId,
                                              @Valid @RequestBody DicoAccessService.UserRequest req) {
        return TenantContext.asPlatform(() -> dico.saveUser(tenantId, userId, req));
    }

    @Operation(summary = "Contenus dont IGS a changé le niveau d'accès")
    @GetMapping("/contents")
    public List<DicoAccessService.ContentRow> contents() {
        return dico.contents();
    }

    @Operation(summary = "Change le niveau d'accès d'un contenu IGS Dico (FREE, PREMIUM, PRO)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/contents/{contentId}")
    public DicoAccessService.ContentRow saveContent(@PathVariable String contentId,
                                                    @Valid @RequestBody DicoAccessService.ContentRequest req) {
        return TenantContext.asPlatform(() -> dico.saveContent(contentId, req));
    }

    @Operation(summary = "Rend à un contenu le niveau d'accès d'IGS Dico")
    @PreAuthorize(ConsoleRoles.WRITE)
    @DeleteMapping("/contents/{contentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetContent(@PathVariable String contentId) {
        TenantContext.asPlatform(() -> {
            dico.resetContent(contentId);
            return null;
        });
    }
}
