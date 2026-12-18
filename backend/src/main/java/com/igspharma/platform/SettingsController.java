package com.igspharma.platform;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.branding.BrandingService;
import com.igspharma.platform.currency.CurrencyService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Paramètres pharmacie", description = "Informations, identité visuelle, documents, coupures de caisse")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/settings")
@RequiredArgsConstructor
public class SettingsController {

    private final TenantRepository tenants;
    private final BrandingService branding;
    private final CurrencyService currencies;
    private final ThresholdService thresholds;

    @io.swagger.v3.oas.annotations.Operation(summary = "Seuils : péremption proche, à risque, couverture et historique des commandes, "
            + "produits dormants (mois sans vente), péremption trop proche à la réception (mois)")
    @GetMapping("/thresholds")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_purchase:manage','PERM_settings:write')")
    public ThresholdService.Thresholds thresholds() {
        return thresholds.get();
    }

    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @PutMapping("/thresholds")
    public ThresholdService.Thresholds updateThresholds(@Valid @RequestBody ThresholdService.Thresholds req) {
        return thresholds.update(req);
    }

    @Operation(summary = "Informations de la pharmacie (lecture ; modification via la console)")
    @GetMapping("/pharmacy")
    public TenantDtos.TenantResponse pharmacy() {
        return TenantDtos.TenantResponse.of(tenants.findById(TenantContext.requireTenantId()).orElseThrow());
    }

    @Operation(summary = "Identité visuelle (logos, couleurs, mentions, bas de page)")
    @GetMapping("/branding")
    public BrandingService.BrandingResponse branding() {
        return branding.get();
    }

    @Operation(summary = "Gérant : couleur des documents et bas de page")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @PutMapping("/documents")
    public BrandingService.BrandingResponse documents(@Valid @RequestBody BrandingService.DocumentSettingsRequest req) {
        return branding.updateDocumentSettings(req);
    }

    @Operation(summary = "Billets et pièces proposés au comptage de caisse (ouverture / fermeture)")
    @GetMapping("/cash-denominations")
    public List<CurrencyService.DenominationResponse> denominations() {
        return currencies.enabledForCurrentTenant();
    }
}
