package com.igspharma.documents;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.media.MediaService;
import com.igspharma.office.OfficeDocumentService;
import com.igspharma.platform.branding.TenantBranding;
import com.igspharma.platform.branding.TenantBrandingRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** En-tête des documents : identité de la pharmacie (logo, coordonnées, mentions, couleur, bas de page). */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentHeader {

    public record Header(String name, String legalName, String address, String city, String phone, String email,
                         String dpmNumber, String arreteNumber, String ninea, String logo, String logoMono,
                         String color, String footer, String legalMentions, String currency,
                         String rccm, String signature, String stamp, String signer, DocumentDesign design) {

        /** Présentation d'origine (aucun format réglé). */
        public Header(String name, String legalName, String address, String city, String phone, String email,
                      String dpmNumber, String arreteNumber, String ninea, String logo, String logoMono,
                      String color, String footer, String legalMentions, String currency,
                      String rccm, String signature, String stamp, String signer) {
            this(name, legalName, address, city, phone, email, dpmNumber, arreteNumber, ninea, logo, logoMono, color, footer,
                    legalMentions, currency, rccm, signature, stamp, signer, null);
        }

        /** Règles de style du format choisi par la pharmacie (vide : présentation d'origine). */
        public String css() {
            return design == null ? "" : design.css();
        }

        /** Slogan et lignes ajoutés sous le nom. */
        public List<String> lines() {
            if (design == null) {
                return List.of();
            }
            return Stream.concat(Stream.ofNullable(design.tagline()), design.lines().stream()).toList();
        }

        public String terms() {
            return design == null ? null : design.terms();
        }

        /** Titre choisi, sinon celui du document. */
        public String title(String fallback) {
            return design == null || design.title() == null ? fallback : design.title();
        }

        public boolean showQr() {
            return design == null || design.qr();
        }

        public boolean showStamp() {
            return design == null || design.stamp();
        }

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
    private final OfficeDocumentService office;

    /** En-tête sans réglage de format (ticket de caisse). */
    public Header current() {
        return build(null);
    }

    /** En-tête d'un document A4, au format choisi dans Administration › Format des documents. */
    Header current(DocumentDesign.Kind kind) {
        return build(DocumentDesign.of(office.data("docdesign"), kind));
    }

    private Header build(DocumentDesign d) {
        UUID tenantId = TenantContext.requireTenantId();
        Tenant t = tenants.findById(tenantId).orElseThrow();
        TenantBranding b = brandings.findById(tenantId).orElseGet(TenantBranding::new);
        return new Header(t.getName(), t.getLegalName(), t.getAddress(), t.getCity(), t.getPhone(), t.getEmail(),
                t.getDpmNumber(), t.getArreteNumber(), t.getNinea(), d == null || d.logo() ? image(b.getLogoMediaId()) : null,
                image(b.getLogoMonoMediaId() != null ? b.getLogoMonoMediaId() : b.getLogoMediaId()),
                d != null ? d.c1() : b.getDocumentColor() != null ? b.getDocumentColor() : "#1B475D",
                d != null && d.footer() != null ? d.footer() : b.getFooterText(), b.getLegalMentions(), "XOF".equals(t.getCurrencyCode()) ? "FCFA" : t.getCurrencyCode(),
                t.getRcNumber(), d == null || d.stamp() ? image(b.getSignatureMediaId()) : null,
                d == null || d.stamp() ? image(b.getStampMediaId()) : null, d == null || d.stamp() ? signer(b) : null, d);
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
