package com.igspharma.platform;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.branding.BrandingService;
import com.igspharma.platform.currency.CurrencyService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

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
    private final AuditService audit;

    /** Fiche de la pharmacie modifiable par le titulaire (Administration › Organisation). */
    public record PharmacyIdentityRequest(
            @NotBlank @Size(max = 160) String name,
            @Size(max = 200) String legalName,
            @Size(max = 40) String ninea,
            @Size(max = 60) String rcNumber,
            @Size(max = 300) String address,
            @Size(max = 100) String city,
            @Size(max = 40) String phone,
            @Email @Size(max = 160) String email,
            @Size(max = 160) String website) {
    }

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

    @Operation(summary = "Informations de la pharmacie (lecture)")
    @GetMapping("/pharmacy")
    public TenantDtos.TenantResponse pharmacy() {
        return TenantDtos.TenantResponse.of(tenants.findById(TenantContext.requireTenantId()).orElseThrow());
    }

    @Operation(summary = "Titulaire : nom, raison sociale, NINEA, RCCM, adresse, ville, téléphone, e-mail et site de la pharmacie")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @PutMapping("/pharmacy")
    @Transactional
    public TenantDtos.TenantResponse updatePharmacy(@Valid @RequestBody PharmacyIdentityRequest req) {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        Map<String, Object> changes = new LinkedHashMap<>();
        set(changes, "name", t.getName(), req.name().trim(), t::setName);
        set(changes, "legalName", t.getLegalName(), clean(req.legalName()), t::setLegalName);
        set(changes, "ninea", t.getNinea(), clean(req.ninea()), t::setNinea);
        set(changes, "rcNumber", t.getRcNumber(), clean(req.rcNumber()), t::setRcNumber);
        set(changes, "address", t.getAddress(), clean(req.address()), t::setAddress);
        set(changes, "city", t.getCity(), clean(req.city()), t::setCity);
        set(changes, "phone", t.getPhone(), clean(req.phone()), t::setPhone);
        set(changes, "email", t.getEmail(), clean(req.email()), t::setEmail);
        set(changes, "website", t.getWebsite(), clean(req.website()), t::setWebsite);
        if (!changes.isEmpty()) {
            tenants.save(t);
            audit.record("TENANT_INFO_UPDATED", "Tenant", t.getId(), changes);
        }
        return TenantDtos.TenantResponse.of(t);
    }

    private static String clean(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static void set(Map<String, Object> changes, String key, String before, String after,
                            java.util.function.Consumer<String> setter) {
        if (!Objects.equals(before, after)) {
            setter.accept(after);
            changes.put(key, after == null ? "" : after);
        }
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

    @Operation(summary = "Titulaire : logo, signature ou cachet de la pharmacie (PNG, JPEG ou WEBP, 4 Mo)")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @PostMapping(value = "/branding/{kind}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BrandingService.BrandingResponse uploadImage(@PathVariable String kind, @RequestParam("file") MultipartFile file) {
        return branding.setImage(imageKind(kind), file);
    }

    @Operation(summary = "Titulaire : retirer le logo, la signature ou le cachet")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @DeleteMapping("/branding/{kind}")
    public BrandingService.BrandingResponse removeImage(@PathVariable String kind) {
        return branding.setImage(imageKind(kind), null);
    }

    @Operation(summary = "Titulaire : représentant légal et mention au-dessus de la signature")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @PutMapping("/branding/signature-text")
    public BrandingService.BrandingResponse signatureText(@Valid @RequestBody BrandingService.SignatureTextRequest req) {
        return branding.setSignatureText(req);
    }

    private static BrandingService.ImageKind imageKind(String kind) {
        try {
            return BrandingService.ImageKind.valueOf(kind.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Image inconnue : logo, signature ou stamp");
        }
    }

    @Operation(summary = "Billets et pièces proposés au comptage de caisse (ouverture / fermeture)")
    @GetMapping("/cash-denominations")
    public List<CurrencyService.DenominationResponse> denominations() {
        return currencies.enabledForCurrentTenant();
    }
}
