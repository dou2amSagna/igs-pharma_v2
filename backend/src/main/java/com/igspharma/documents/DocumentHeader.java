package com.igspharma.documents;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.media.MediaService;
import com.igspharma.platform.branding.TenantBranding;
import com.igspharma.platform.branding.TenantBrandingRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.UUID;

/** En-tête des documents : identité de la pharmacie (logo, coordonnées, mentions, couleur, bas de page). */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentHeader {

    public record Header(String name, String legalName, String address, String city, String phone, String email,
                         String dpmNumber, String arreteNumber, String ninea, String logo, String logoMono,
                         String color, String footer, String legalMentions, String currency,
                         String rccm, String signature, String stamp, String signer) {

        /** « NINEA … · RCCM … » (vide si aucun des deux n'est renseigné). */
        public String legalIds() {
            String a = ninea == null || ninea.isBlank() ? "" : "NINEA " + ninea;
            String b = rccm == null || rccm.isBlank() ? "" : "RCCM " + rccm;
            return a.isEmpty() ? b : b.isEmpty() ? a : a + " · " + b;
        }

        /** Signature ou cachet à imprimer dans la case « Signature et cachet ». */
        public boolean hasSeal() {
            return signature != null || stamp != null;
        }
    }

    private final TenantRepository tenants;
    private final TenantBrandingRepository brandings;
    private final MediaService media;

    public Header current() {
        UUID tenantId = TenantContext.requireTenantId();
        Tenant t = tenants.findById(tenantId).orElseThrow();
        TenantBranding b = brandings.findById(tenantId).orElseGet(TenantBranding::new);
        return new Header(t.getName(), t.getLegalName(), t.getAddress(), t.getCity(), t.getPhone(), t.getEmail(),
                t.getDpmNumber(), t.getArreteNumber(), t.getNinea(), image(b.getLogoMediaId()),
                image(b.getLogoMonoMediaId() != null ? b.getLogoMonoMediaId() : b.getLogoMediaId()),
                b.getDocumentColor() != null ? b.getDocumentColor() : "#1B475D",
                b.getFooterText(), b.getLegalMentions(), "XOF".equals(t.getCurrencyCode()) ? "FCFA" : t.getCurrencyCode(),
                t.getRcNumber(), image(b.getSignatureMediaId()), image(b.getStampMediaId()), signer(b));
    }

    /** « Dr X, le pharmacien titulaire » : représentant légal et mention de la signature (Administration › Organisation). */
    private static String signer(TenantBranding b) {
        String who = b.getOwnerName() == null ? "" : b.getOwnerName().trim();
        String label = b.getSignatureLabel() == null ? "" : b.getSignatureLabel().trim();
        String s = who.isEmpty() ? label : label.isEmpty() ? who : who + ", " + label.toLowerCase(java.util.Locale.ROOT);
        return s.isEmpty() ? null : s;
    }

    private String image(UUID mediaId) {
        if (mediaId == null) {
            return null;
        }
        try {
            MediaService.MediaContent c = media.open(mediaId);
            try (InputStream in = c.stream()) {
                return PdfService.dataUri(c.media().getContentType(), in.readAllBytes());
            }
        } catch (Exception e) {
            log.warn("Logo {} illisible pour le document : {}", mediaId, e.getMessage());
            return null;
        }
    }
}
