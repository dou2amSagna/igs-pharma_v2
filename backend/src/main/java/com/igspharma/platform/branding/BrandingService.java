package com.igspharma.platform.branding;

import com.igspharma.audit.AuditService;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.media.MediaService;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BrandingService {

    private static final String COLOR = "^#[0-9A-Fa-f]{6}$";

    public record BrandingResponse(String primaryColor, String secondaryColor, String documentColor,
                                   UUID logoMediaId, UUID logoMonoMediaId, String legalMentions, String footerText,
                                   UUID signatureMediaId, UUID stampMediaId, String signatureLabel, String ownerName) {
        static BrandingResponse of(TenantBranding b) {
            return new BrandingResponse(b.getPrimaryColor(), b.getSecondaryColor(), b.getDocumentColor(),
                    b.getLogoMediaId(), b.getLogoMonoMediaId(), b.getLegalMentions(), b.getFooterText(),
                    b.getSignatureMediaId(), b.getStampMediaId(), b.getSignatureLabel(), b.getOwnerName());
        }
    }

    /** Images de la pharmacie que le titulaire téléverse lui-même. */
    public enum ImageKind { LOGO, SIGNATURE, STAMP }

    /** Représentant légal (contrats, lettres) et mention au-dessus de la signature. */
    public record SignatureTextRequest(@Size(max = 160) String ownerName, @Size(max = 160) String signatureLabel) {
    }

    /** Console : identité visuelle et mentions. */
    public record ConsoleBrandingRequest(@Pattern(regexp = COLOR) String primaryColor,
                                         @Pattern(regexp = COLOR) String secondaryColor,
                                         @Size(max = 1000) String legalMentions) {
    }

    /** Gérant : couleur des documents et bas de page (les modèles restent non modifiables). */
    public record DocumentSettingsRequest(@Pattern(regexp = COLOR) String documentColor,
                                          @Size(max = 1000) String footerText) {
    }

    private final TenantBrandingRepository repository;
    private final MediaService media;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public BrandingResponse get() {
        return BrandingResponse.of(load());
    }

    @Transactional
    public BrandingResponse updateByConsole(ConsoleBrandingRequest req) {
        TenantBranding b = load();
        b.setPrimaryColor(req.primaryColor());
        b.setSecondaryColor(req.secondaryColor());
        b.setLegalMentions(req.legalMentions());
        repository.save(b);
        audit.record("BRANDING_UPDATED", "TenantBranding", b.getTenantId(), Map.of());
        return BrandingResponse.of(b);
    }

    @Transactional
    public BrandingResponse updateDocumentSettings(DocumentSettingsRequest req) {
        TenantBranding b = load();
        b.setDocumentColor(req.documentColor());
        b.setFooterText(req.footerText());
        repository.save(b);
        audit.record("DOCUMENT_SETTINGS_UPDATED", "TenantBranding", b.getTenantId(), Map.of());
        return BrandingResponse.of(b);
    }

    @Transactional
    public BrandingResponse setLogo(MultipartFile file, boolean monochrome) {
        TenantBranding b = load();
        MediaService.MediaInfo info = media.storeImage(file, monochrome ? "LOGO_MONO" : "LOGO",
                b.getTenantId().toString(), false);
        if (monochrome) {
            b.setLogoMonoMediaId(info.id());
        } else {
            b.setLogoMediaId(info.id());
        }
        repository.save(b);
        audit.record("LOGO_UPDATED", "TenantBranding", b.getTenantId(), Map.of("monochrome", monochrome));
        return BrandingResponse.of(b);
    }

    /** Logo, signature ou cachet téléversé depuis Administration › Organisation ; {@code file} null = image retirée. */
    @Transactional
    public BrandingResponse setImage(ImageKind kind, MultipartFile file) {
        TenantBranding b = load();
        UUID id = file == null ? null : media.storeImage(file, kind.name(), b.getTenantId().toString(), false).id();
        switch (kind) {
            case LOGO -> b.setLogoMediaId(id);
            case SIGNATURE -> b.setSignatureMediaId(id);
            case STAMP -> b.setStampMediaId(id);
        }
        repository.save(b);
        audit.record(kind.name() + (id == null ? "_REMOVED" : "_UPDATED"), "TenantBranding", b.getTenantId(), Map.of());
        return BrandingResponse.of(b);
    }

    @Transactional
    public BrandingResponse setSignatureText(SignatureTextRequest req) {
        TenantBranding b = load();
        b.setOwnerName(req.ownerName() == null || req.ownerName().isBlank() ? null : req.ownerName().trim());
        b.setSignatureLabel(req.signatureLabel() == null || req.signatureLabel().isBlank() ? null : req.signatureLabel().trim());
        repository.save(b);
        return BrandingResponse.of(b);
    }

    private TenantBranding load() {
        UUID tenantId = TenantContext.requireTenantId();
        return repository.findById(tenantId).orElseGet(() -> {
            TenantBranding b = new TenantBranding();
            b.setTenantId(tenantId);
            return b;
        });
    }
}
