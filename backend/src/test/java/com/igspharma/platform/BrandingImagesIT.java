package com.igspharma.platform;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.documents.DocumentHeader;
import com.igspharma.platform.branding.BrandingService;
import com.igspharma.platform.branding.BrandingService.ImageKind;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Logo, signature et cachet de la pharmacie gardés sur le serveur (Administration › Organisation) : servis aux documents
 * par un lien public le temps qu'ils sont en place, et imprimés dans la case « Signature et cachet » des PDF.
 */
class BrandingImagesIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired BrandingService branding;
    @Autowired DocumentHeader documentHeader;
    @Autowired PlatformTransactionManager txManager;
    @Autowired MockMvc mvc;

    private <T> T asDemo(Supplier<T> action) {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        return TenantContext.call(TenantContext.system(demo.getId(), demo.getCode()),
                () -> new TransactionTemplate(txManager).execute(s -> action.get()));
    }

    private static MockMultipartFile png(String name) throws Exception {
        try (InputStream in = BrandingImagesIT.class.getResourceAsStream("/branding/dixit-trame-48.png")) {
            return new MockMultipartFile("file", name, "image/png", in.readAllBytes());
        }
    }

    @Test
    void signatureAndStampReachDocumentsAndTheirPublicLinkEndsWhenRemoved() throws Exception {
        MockMultipartFile sig = png("signature.png");
        MockMultipartFile stamp = png("cachet.png");
        try {
            asDemo(() -> branding.setImage(ImageKind.SIGNATURE, sig));
            BrandingService.BrandingResponse r = asDemo(() -> branding.setImage(ImageKind.STAMP, stamp));
            asDemo(() -> branding.setSignatureText(new BrandingService.SignatureTextRequest("Dr Test", "Le pharmacien titulaire")));
            assertThat(r.signatureMediaId()).isNotNull();
            assertThat(r.stampMediaId()).isNotNull().isNotEqualTo(r.signatureMediaId());

            // lien public (sans jeton) : ce que les fenêtres d'impression et les PDF du navigateur chargent
            mvc.perform(get("/api/v1/public/branding/" + r.signatureMediaId()))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType("image/png"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"));
            mvc.perform(get("/api/v1/public/branding/" + UUID.randomUUID())).andExpect(status().isNotFound());

            DocumentHeader.Header h = asDemo(documentHeader::current);
            assertThat(h.signature()).startsWith("data:image/png;base64,");
            assertThat(h.stamp()).startsWith("data:image/png;base64,");
            assertThat(h.hasSeal()).isTrue();
            assertThat(h.signer()).isEqualTo("Dr Test, le pharmacien titulaire");

            // retirée : plus servie, plus imprimée
            asDemo(() -> branding.setImage(ImageKind.SIGNATURE, null));
            mvc.perform(get("/api/v1/public/branding/" + r.signatureMediaId())).andExpect(status().isNotFound());
            assertThat(asDemo(documentHeader::current).signature()).isNull();
        } finally {
            asDemo(() -> branding.setImage(ImageKind.SIGNATURE, null));
            asDemo(() -> branding.setImage(ImageKind.STAMP, null));
            asDemo(() -> branding.setSignatureText(new BrandingService.SignatureTextRequest(null, null)));
        }
    }

    @Test
    void legalIdsJoinNineaAndRccm() {
        DocumentHeader.Header both = new DocumentHeader.Header("P", null, null, null, null, null, null, null, "0123456",
                null, null, "#000", null, null, "FCFA", "SN-DKR-2026-B-1", null, null, null);
        assertThat(both.legalIds()).isEqualTo("NINEA 0123456 · RCCM SN-DKR-2026-B-1");
        DocumentHeader.Header none = new DocumentHeader.Header("P", null, null, null, null, null, null, null, " ",
                null, null, "#000", null, null, "FCFA", null, null, null, null);
        assertThat(none.legalIds()).isEmpty();
        assertThat(none.hasSeal()).isFalse();
    }
}
