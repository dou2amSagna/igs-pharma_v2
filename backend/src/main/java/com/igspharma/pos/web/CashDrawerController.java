package com.igspharma.pos.web;

import com.igspharma.audit.AuditService;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.OwnerAlertService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Tiroir-caisse ouvert sans dispensation (rendre la monnaie, faire un change...) : le poste ouvre le tiroir lui-même
 * (port série du navigateur ou agent local) puis enregistre ici le motif, au nom de l'utilisateur connecté. Le
 * titulaire est prévenu (notification et WhatsApp si l'alerte est active).
 */
@RestController
@RequestMapping("/api/v1/pos/drawer")
@RequiredArgsConstructor
@Tag(name = "Tiroir-caisse", description = "Ouvertures du tiroir sans vente, avec motif")
@SecurityRequirement(name = "bearer")
public class CashDrawerController {

    public record OpenRequest(@NotBlank @Size(max = 200) String reason, @Size(max = 20) String via) {
    }

    private final AuditService audit;
    private final OwnerAlertService ownerAlerts;

    @Operation(summary = "Enregistrer une ouverture du tiroir sans vente (motif obligatoire)")
    @PostMapping("/openings")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public Map<String, Object> opened(@Valid @RequestBody OpenRequest req) {
        String by = TenantContext.actorName();
        UUID ref = UUID.randomUUID();
        String reason = req.reason().trim();
        audit.record("CASH_DRAWER_OPENED", "CashDrawer", ref, Map.of("reason", reason, "by", String.valueOf(by),
                "via", req.via() == null ? "" : req.via()));
        ownerAlerts.alert("DRAWER_OPENED", "Tiroir-caisse ouvert sans vente", by + " · " + reason, "/audit",
                "🗄️ " + ownerAlerts.pharmacyName() + "\nTiroir-caisse ouvert sans vente par " + by + " ("
                        + ownerAlerts.time(Instant.now()) + ")\nMotif : " + reason, TenantContext.actorId(), "CashDrawer", ref.toString());
        return Map.of("ok", true, "id", ref);
    }
}
