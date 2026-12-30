package com.igspharma.documents;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.whatsapp.WhatsAppAttachments;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Year;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E-mails automatiques et documents transmis par e-mail : ouverture et clôture de caisse au titulaire (rapport de
 * clôture en PDF joint), document du poste envoyé en PDF, bordereau et récapitulatif d'un tiers payant, avis de
 * changement de mot de passe, client inscrit sur la facture, signature IGS Pharma sur les PDF.
 */
class MailDocumentsIT extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TenantRepository tenants;
    @Autowired
    UserRepository users;
    @Autowired
    PermissionResolver permissionResolver;
    @Autowired
    PlatformTransactionManager txManager;
    @Autowired
    CashSessionService sessions;
    @Autowired
    ReadingService readings;
    @Autowired
    WhatsAppAttachments renderer;
    @Autowired
    CatalogService catalog;
    @Autowired
    StockService stock;
    @Autowired
    SaleService saleService;
    @Autowired
    com.igspharma.pos.AccountService accounts;
    @Autowired
    PayerMonthEndJob monthEnd;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    @Test
    void cashOpeningAndClosingAreEmailedToTheOwnerWithTheClosingReport() throws Exception {
        SellerContext assistant = seller("assistant");
        var opened = openFresh(assistant);
        List<Map<String, Object>> mails = outbox("CashSession", opened.id().toString());
        assertThat(mails).filteredOn(m -> "CASH_SESSION_OPENED".equals(m.get("message_type"))).singleElement().satisfies(m -> {
            // le titulaire de la démo n'a pas d'e-mail : l'adresse de la pharmacie prend le relais
            assertThat(m.get("to_address")).isEqualTo("contact@demo.igs-pharma.com");
            assertThat((String) m.get("from_name")).endsWith("via IGS Pharma");
            assertThat((String) m.get("subject")).contains("Ouverture de la caisse " + opened.number());
            assertThat((String) m.get("body_html")).contains("Fond de caisse").contains("IGS Pharma");
        });

        close(assistant, opened.id());
        Map<String, Object> closed = outbox("CashSession", opened.id().toString()).stream()
                .filter(m -> "CASH_SESSION_CLOSED".equals(m.get("message_type"))).findFirst().orElseThrow();
        // corps en HTML échappé : esp&egrave;ces
        assertThat((String) closed.get("body_html")).contains("Recette nette esp&egrave;ces").contains("compt&eacute;es");
        List<Map<String, Object>> files = attachments((UUID) closed.get("id"));
        assertThat(files).singleElement().satisfies(a -> {
            assertThat(a.get("doc_kind")).isEqualTo(WhatsAppAttachments.CASH_REPORT);
            assertThat((String) a.get("file_name")).startsWith("Cloture_caisse_");
        });
        // le rapport joint se produit bien, signé IGS Pharma
        byte[] pdf = as(null, () -> renderer.render(WhatsAppAttachments.CASH_REPORT, opened.id().toString())).pdf();
        assertThat(text(pdf)).contains("IGS Pharma");
    }

    @Test
    void documentsAndIpmStatementsAreEmailedAsPdfAttachments() throws Exception {
        String owner = "Bearer " + token("titulaire");
        String payerId = payerId(owner, "IPM Sahel");
        String year = String.valueOf(Year.now().getValue());

        // récapitulatif annuel en PDF, signé IGS Pharma
        MvcResult pdf = mvc.perform(get("/api/v1/third-party-payers/" + payerId + "/statement.pdf").param("period", year)
                .header("Authorization", owner)).andExpect(status().isOk()).andReturn();
        byte[] statement = pdf.getResponse().getContentAsByteArray();
        assertThat(text(statement)).contains("RÉCAPITULATIF ANNUEL").contains("IPM Sahel").contains("IGS Pharma");

        // document du poste transmis en PDF joint, au nom de la pharmacie
        MvcResult sent = mvc.perform(post("/api/v1/documents/email").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "to", "client@example.com", "fileName", "Facture_T-0001", "title", "Facture T-0001",
                        "pdfBase64", Base64.getEncoder().encodeToString(statement), "refType", "Sale", "refId", "test-doc-1"))))
                .andExpect(status().isOk()).andReturn();
        assertThat(json(sent).get("attachments").get(0).asText()).isEqualTo("Facture_T-0001.pdf");
        Map<String, Object> doc = outbox("Sale", "test-doc-1").get(0);
        assertThat(doc.get("message_type")).isEqualTo("DOCUMENT");
        assertThat(doc.get("reply_to")).isEqualTo("contact@demo.igs-pharma.com");
        assertThat(attachments((UUID) doc.get("id"))).singleElement()
                .satisfies(a -> assertThat((Integer) a.get("size_bytes")).isEqualTo(statement.length));

        // seul un PDF part
        mvc.perform(post("/api/v1/documents/email").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("to", "client@example.com", "fileName", "x.pdf",
                                "pdfBase64", Base64.getEncoder().encodeToString("<html>".getBytes())))))
                .andExpect(status().isBadRequest());

        // récapitulatif annuel transmis à l'IPM
        MvcResult toIpm = mvc.perform(post("/api/v1/third-party-payers/" + payerId + "/email").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "to", "factures@ipm-sahel.example", "kind", "YEAR", "period", year, "includeBills", false))))
                .andExpect(status().isOk()).andReturn();
        assertThat(json(toIpm).get("attachments").get(0).asText()).startsWith("Recapitulatif_IPM_Sahel_" + year);
        Map<String, Object> ipm = outbox("ThirdPartyPayer", payerId).get(0);
        assertThat(ipm.get("message_type")).isEqualTo("PAYER_DOCUMENTS");
        assertThat(ipm.get("to_address")).isEqualTo("factures@ipm-sahel.example");
        assertThat(attachments((UUID) ipm.get("id"))).singleElement()
                .satisfies(a -> assertThat(a.get("doc_kind")).isEqualTo(WhatsAppAttachments.PAYER_STATEMENT));
        byte[] produced = as(null, () -> renderer.render(WhatsAppAttachments.PAYER_STATEMENT, payerId + "|" + year)).pdf();
        assertThat(text(produced)).contains("RÉCAPITULATIF ANNUEL");

        // mois attendu pour un récapitulatif mensuel
        mvc.perform(post("/api/v1/third-party-payers/" + payerId + "/email").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                                "to", "factures@ipm-sahel.example", "kind", "MONTH", "period", year))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void passwordChangeIsNotifiedByEmail() throws Exception {
        UUID id = as(null, () -> users.findByUsernameIgnoreCase("comptable").orElseThrow().getId());
        String before = as(null, () -> jdbc.queryForObject("select email from users where id = ?", String.class, id));
        as(null, () -> jdbc.update("update users set email = 'comptable@example.com' where id = ?", id));
        try {
            String bearer = "Bearer " + token("comptable");
            changePassword(bearer, "demo1234", "Nouveau2026x");
            assertThat(as(null, () -> jdbc.queryForList("""
                    select subject from email_outbox where message_type = 'PASSWORD_CHANGED' and to_address = 'comptable@example.com'""",
                    String.class))).isNotEmpty();
            changePassword(bearer, "Nouveau2026x", "demo1234");
        } finally {
            as(null, () -> jdbc.update("update users set email = ? where id = ?", before, id));
        }
    }

    @Test
    void walkInInvoiceGetsTheCustomerTypedAtPrintTime() throws Exception {
        String owner = "Bearer " + token("titulaire");
        // vente au comptoir sans client du fichier
        SellerContext assistant = seller("assistant");
        var session = openFresh(assistant);
        UUID pid = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("FACTURE CLIENT", "MAIL-INV-1", null, null, null,
                null, null, null, null, null, null, null, false, null, 1000L, 1500L, false, 1, null, null, 0, 0, true,
                null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(pid, "L-MAIL-INV", LocalDate.now().plusYears(1), 5, 0,
                null, null, MovementType.RECEIPT, null, null)));
        UUID id = as(assistant, () -> saleService.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 1, null, null, null)), null, null, null, null,
                null, null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 1500, null)), null, null, null,
                null, null, null), assistant)).id();
        try {
            MvcResult walkIn = mvc.perform(get("/api/v1/sales/" + id + "/invoice.pdf").header("Authorization", owner))
                    .andExpect(status().isOk()).andReturn();
            assertThat(text(walkIn.getResponse().getContentAsByteArray())).contains("Client fidèle");
            MvcResult r = mvc.perform(put("/api/v1/sales/" + id + "/invoice-contact").header("Authorization", owner)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"  Moussa   Fall \",\"phone\":\"77 123 45 67\"}"))
                    .andExpect(status().isOk()).andReturn();
            assertThat(json(r).get("customerName").asText()).isEqualTo("Moussa Fall");
            assertThat(json(r).get("customerPhone").asText()).isEqualTo("77 123 45 67");
            // la facture serveur porte le client saisi
            MvcResult pdf = mvc.perform(get("/api/v1/sales/" + id + "/invoice.pdf").header("Authorization", owner))
                    .andExpect(status().isOk()).andReturn();
            assertThat(text(pdf.getResponse().getContentAsByteArray())).contains("Moussa Fall").contains("IGS Pharma");
        } finally {
            close(assistant, session.id());
        }
        List<UUID> withCustomer = as(null, () -> jdbc.queryForList(
                "select id from sales where customer_id is not null and status = 'COMPLETED' limit 1", UUID.class));
        if (!withCustomer.isEmpty()) {
            mvc.perform(put("/api/v1/sales/" + withCustomer.get(0) + "/invoice-contact").header("Authorization", owner)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"X\"}"))
                    .andExpect(status().isBadRequest());
        }
    }

    /** Administration › Format des documents : le réglage du titulaire s'applique aux PDF du serveur, sans toucher aux autres types. */
    @Test
    void documentDesignAppliesToServerPdfs() throws Exception {
        String owner = "Bearer " + token("titulaire");
        String cashier = "Bearer " + token("assistant");
        String url = "/api/v1/office/documents/docdesign";
        UUID sale = as(null, () -> jdbc.queryForList("select id from sales where status = 'COMPLETED' limit 1", UUID.class)).get(0);
        String payerId = payerId(owner, "IPM Sahel");
        String year = String.valueOf(Year.now().getValue());

        // lu par tous les postes, réglé par le titulaire seulement
        mvc.perform(get(url).header("Authorization", cashier)).andExpect(status().isOk());
        mvc.perform(put(url).header("Authorization", cashier).contentType(MediaType.APPLICATION_JSON).content("{\"data\":{}}"))
                .andExpect(status().isForbidden());
        try {
            for (String model : List.of("igs", "classique", "moderne", "epure")) {
                Map<String, Object> invoice = Map.of("model", model, "c1", "#C9A227", "c2", "red;}</style>", "title", "FACTURE DE VENTE",
                        "tagline", "Au service de votre sante", "lines", "Ouvert 7 jours sur 7\nPlace du marche",
                        "terms", "Ni repris ni echange", "footer", "Merci et a bientot", "show", Map.of("qr", false));
                mvc.perform(put(url).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("data", Map.of("invoice", invoice,
                                        "report", Map.of("model", model, "tagline", "Rapport interne"))))))
                        .andExpect(status().isOk());
                byte[] pdf = mvc.perform(get("/api/v1/sales/" + sale + "/invoice.pdf").header("Authorization", owner))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
                assertThat(text(pdf)).contains("FACTURE DE VENTE").contains("Au service de votre sante").contains("Place du marche")
                        .contains("Ni repris ni echange").contains("Merci et a bientot").doesNotContain("Rapport interne");
                byte[] report = mvc.perform(get("/api/v1/third-party-payers/" + payerId + "/statement.pdf").param("period", year)
                        .header("Authorization", owner)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
                assertThat(text(report)).contains("Rapport interne").contains("RÉCAPITULATIF ANNUEL").doesNotContain("Au service de votre sante");
            }
        } finally {
            mvc.perform(put(url).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON).content("{\"data\":{}}"))
                    .andExpect(status().isOk());
        }
        byte[] plain = mvc.perform(get("/api/v1/sales/" + sale + "/invoice.pdf").header("Authorization", owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(text(plain)).doesNotContain("FACTURE DE VENTE").doesNotContain("Au service de votre sante");
        // valeur libre jamais recopiée dans la feuille de style
        DocumentDesign d = DocumentDesign.of(mapper.readTree("{\"invoice\":{\"model\":\"x\",\"c1\":\"red;}\"}}"), DocumentDesign.Kind.INVOICE);
        assertThat(d.model()).isEqualTo("igs");
        assertThat(d.c1()).isEqualTo("#14B8A6");
        assertThat(DocumentDesign.ink("#FFF3C4")).isEqualTo("#1d2733");
    }

    @Test
    void everyServerPdfIsSignedIgsPharma() {
        String a4 = "<html><head><style>@page { size: A4; @bottom-center { content: counter(page); } }</style></head><body>x</body></html>";
        assertThat(PdfService.sign(a4)).contains("@bottom-right").contains("une solution de <b>DIXIT Groupe</b>")
                .contains("data:image/png;base64,");
        // la marge basse avec l'élément courant (texte + trame) se rend sans erreur, comme le ticket
        assertThat(new PdfService().renderHtml(a4, "signature-a4")).isNotEmpty();
        assertThat(new PdfService().renderHtml("<html><head></head><body>ticket</body></html>", "signature-ticket")).isNotEmpty();
        String ticket = "<html><head></head><body>ticket</body></html>";
        assertThat(PdfService.sign(ticket)).contains("<b>IGS Pharma</b> - une solution de <b>DIXIT Groupe</b>").endsWith("</body></html>");
        assertThat(PdfService.sign(PdfService.sign(ticket))).isEqualTo(PdfService.sign(ticket));
    }

    // ------------------------------------------------------------------ outils

    private void changePassword(String bearer, String current, String next) throws Exception {
        mvc.perform(post("/api/v1/auth/change-password").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("currentPassword", current, "newPassword", next))))
                .andExpect(status().is2xxSuccessful());
    }

    private String payerId(String bearer, String name) throws Exception {
        JsonNode list = json(mvc.perform(get("/api/v1/third-party-payers").header("Authorization", bearer))
                .andExpect(status().isOk()).andReturn());
        JsonNode rows = list.isArray() ? list : list.get("content");
        for (JsonNode p : rows) {
            if (name.equals(p.get("name").asText())) {
                return p.get("id").asText();
            }
        }
        throw new AssertionError("tiers payant introuvable : " + name);
    }

    /**
     * Tiers payant : le patient ne paie que sa part (taux saisi à la caisse, articles exclus à sa charge) ; le 1er du
     * mois, le bordereau de l'organisme en envoi automatique part par e-mail avec le récapitulatif et les factures.
     */
    @Test
    void ipmShareIsChargedToThePatientAndTheMonthEndBordereauIsEmailed() {
        SellerContext assistant = seller("assistant");
        var session = openFresh(assistant);
        try {
            var payer = as(null, () -> accounts.savePayer(null, new com.igspharma.pos.AccountService.PayerRequest("IPM Fin de mois", "IPM-FDM",
                    com.igspharma.pos.domain.PosEnums.PayerKind.IPM, new BigDecimal("80"), null, "factures@ipm-fdm.example",
                    null, true, true)));
            assertThat(payer.autoMonthly()).isTrue();
            UUID covered = product("IPM COUVERT", "MAIL-IPM-1", 5000L, null);
            // fiche article : « Pris en charge (tiers payant) ? » NON
            UUID excluded = product("IPM EXCLU", "MAIL-IPM-2", 3000L, Map.of(com.igspharma.catalog.CatalogService.PAYER_EXCLUDED, true));
            assertThat(as(null, () -> catalog.get(excluded)).attributes()).containsEntry("payerExcluded", true);

            List<SaleDtos.LineRequest> lines = List.of(new SaleDtos.LineRequest(covered, null, SaleMode.BOX, 1, null, null, null),
                    new SaleDtos.LineRequest(excluded, null, SaleMode.BOX, 1, null, null, null));
            // taux modifié à la caisse (50 %) : 50 % de 5 000 à l'IPM, l'article exclu reste au patient
            var sale = as(assistant, () -> saleService.complete(ipmSale(lines, payer.id(), new BigDecimal("50"), 5500), assistant));
            assertThat(sale.total()).isEqualTo(8000);
            assertThat(sale.payerAmount()).isEqualTo(2500);
            assertThat(sale.patientAmount()).isEqualTo(5500);
            // encaisser le prix entier au patient est refusé
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> as(assistant, () -> saleService.complete(
                    ipmSale(lines, payer.id(), new BigDecimal("50"), 8000), assistant))).isInstanceOf(ApiException.class);

            java.time.YearMonth month = java.time.YearMonth.now(java.time.ZoneId.of("Africa/Dakar"));
            var done = as(null, () -> monthEnd.runFor(demo.getId(), month));
            var mine = done.stream().filter(o -> o.payerId().equals(payer.id())).findFirst().orElseThrow();
            assertThat(mine.amount()).isEqualTo(2500);
            assertThat(mine.claim()).startsWith("FT-");
            assertThat(mine.sentTo()).isEqualTo("factures@ipm-fdm.example");
            UUID claimId = as(null, () -> jdbc.queryForObject(
                    "select invoice_id from payer_invoice_lines where sale_id = ?", UUID.class, sale.id()));
            Map<String, Object> mail = outbox("PayerInvoice", claimId.toString()).get(0);
            assertThat(mail.get("message_type")).isEqualTo("PAYER_DOCUMENTS");
            assertThat(mail.get("to_address")).isEqualTo("factures@ipm-fdm.example");
            assertThat(attachments((UUID) mail.get("id"))).extracting(a -> a.get("doc_kind")).containsExactly(
                    WhatsAppAttachments.PAYER_INVOICE, WhatsAppAttachments.PAYER_STATEMENT, WhatsAppAttachments.PAYER_BILLS);
            assertThat(as(null, () -> jdbc.queryForObject("select status from payer_invoices where id = ?", String.class, claimId))).isEqualTo("SENT");
            // le mois n'est traité qu'une fois, et le titulaire est prévenu dans l'application
            assertThat(as(null, () -> monthEnd.runFor(demo.getId(), month))).noneMatch(o -> o.payerId().equals(payer.id()));
            assertThat(as(null, () -> jdbc.queryForObject("select count(*) from notifications where tenant_id = ? and message_type = 'PAYER_MONTH_END'",
                    Integer.class, demo.getId()))).isPositive();
            // « OUI » sur la fiche : l'article est de nouveau pris en charge
            as(null, () -> catalog.update(excluded, productRequest("IPM EXCLU", "MAIL-IPM-2", 3000L,
                    Map.of(com.igspharma.catalog.CatalogService.PAYER_EXCLUDED, false)), true));
            assertThat(as(null, () -> catalog.get(excluded)).attributes()).doesNotContainKey("payerExcluded");
        } finally {
            close(assistant, session.id());
        }
    }

    private UUID product(String name, String code, long price, Map<String, Object> attributes) {
        UUID pid = as(null, () -> catalog.create(productRequest(name, code, price, attributes)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(pid, "L-" + code, LocalDate.now().plusYears(1), 5, 0,
                null, null, MovementType.RECEIPT, null, null)));
        return pid;
    }

    private static CatalogDtos.ProductRequest productRequest(String name, String code, long price, Map<String, Object> attributes) {
        return new CatalogDtos.ProductRequest(name, code, null, null, null, null, null, null, null, null, null, null, false, null,
                price / 2, price, false, 1, null, null, 0, 0, true, attributes, List.of(), null);
    }

    private static SaleDtos.SaleRequest ipmSale(List<SaleDtos.LineRequest> lines, UUID payerId, BigDecimal pct, long cash) {
        return new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, lines, null, null, null, null, null,
                payerId, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, cash, null)), null, null,
                null, null, null, null, pct);
    }

    private List<Map<String, Object>> outbox(String refType, String refId) {
        return jdbc.queryForList("""
                select id, message_type, to_address, subject, body_html, from_name, reply_to, status from email_outbox
                where ref_type = ? and ref_id = ? order by created_at desc""", refType, refId);
    }

    private List<Map<String, Object>> attachments(UUID emailId) {
        return jdbc.queryForList("select file_name, doc_kind, doc_ref, size_bytes from email_attachments where email_id = ? order by position",
                emailId);
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d);
        }
    }

    private String token(String username) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"tenantCode":"PH-DEMO","username":"%s","password":"demo1234","channel":"WEB"}
                """.formatted(username))).andExpect(status().isOk()).andReturn();
        return json(r).get("accessToken").asText();
    }

    private JsonNode json(MvcResult r) throws Exception {
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    private <T> T as(SellerContext seller, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                seller == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                seller == null ? null : seller.userId(), seller == null ? "test" : seller.name()), action);
    }

    private SellerContext seller(String username) {
        return as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
    }

    private CashSessionService.SessionResponse openFresh(SellerContext s) {
        try {
            var current = as(s, () -> sessions.current(s));
            close(s, current.id());
        } catch (ApiException e) {
            // aucune caisse ouverte
        }
        return as(s, () -> sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), s));
    }

    private void close(SellerContext s, UUID id) {
        List<ReadingService.ReadingRequest> values = as(s, () -> readings.requiredAtClose()).stream()
                .map(code -> new ReadingService.ReadingRequest(code, new BigDecimal("20"), null)).toList();
        as(s, () -> sessions.close(id, new CashSessionService.CloseRequest(List.of(), values, "Test e-mail", null), s));
    }
}
