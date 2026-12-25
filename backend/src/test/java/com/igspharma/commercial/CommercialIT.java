package com.igspharma.commercial;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.Claims;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import javax.imageio.ImageIO;
import java.io.File;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Console › Commercial : devis d'une nouvelle pharmacie (croix au prix indicatif), droits par rôle, devis transformé en
 * facture, facture d'une pharmacie connectée réglée en deux fois (abonnement prolongé, ligne de paiement dans les notes),
 * paiement encaissé depuis l'onglet Abonnement, mensualités (une par mois), relance puis mise en demeure selon les délais
 * du contrat, documents vus par la pharmacie (les siens seulement), e-mail au modèle DIXIT avec les PDF joints, contrat
 * rempli par questionnaire et modèles vierges. Les PDF sont aussi rendus en PNG dans target/commercial-pdf pour relecture.
 */
class CommercialIT extends IntegrationTest {

    @Autowired TenantAdminService tenantAdmin;
    @Autowired TenantRepository tenants;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;

    private static final String BASE = "/api/console/v1/commercial";
    private static final File OUT = new File("target/commercial-pdf");

    private String console(String role) {
        return "Bearer " + jwt.issue(JwtService.AUD_CONSOLE, UUID.randomUUID(),
                Map.of(Claims.PLATFORM_ROLE, role, "mfa", true, Claims.NAME, "Console " + role)).value();
    }

    private MockHttpServletResponse raw(String method, String url, String token, Object body, int expected) throws Exception {
        var req = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), url)
                .header("Authorization", token).contentType("application/json");
        if (body != null) {
            req.content(body instanceof String s ? s : json.writeValueAsString(body));
        }
        MockHttpServletResponse res = mvc.perform(req).andReturn().getResponse();
        assertThat(res.getStatus()).as(method + " " + url + " : " + res.getContentAsString()).isEqualTo(expected);
        return res;
    }

    private JsonNode call(String method, String url, String token, Object body, int expected) throws Exception {
        String s = raw(method, url, token, body, expected).getContentAsString();
        return s.isBlank() ? null : json.readTree(s);
    }

    private String pdf(String url, String token, String name) throws Exception {
        MockHttpServletResponse res = raw("GET", url, token, null, 200);
        assertThat(res.getContentType()).isEqualTo("application/pdf");
        byte[] b = res.getContentAsByteArray();
        assertThat(new String(b, 0, 5)).isEqualTo("%PDF-");
        OUT.mkdirs();
        try (PDDocument d = Loader.loadPDF(b)) {
            PDFRenderer r = new PDFRenderer(d);
            for (int i = 0; i < Math.min(d.getNumberOfPages(), name.startsWith("contrat") ? 14 : 3); i++) {
                ImageIO.write(r.renderImageWithDPI(i, 70), "png", new File(OUT, name + "-" + (i + 1) + ".png"));
            }
            // espaces insécables et retours à la ligne ramenés à un espace simple, pour chercher des phrases entières
            PDFTextStripper strip = new PDFTextStripper();
            strip.setSortByPosition(true);
            return strip.getText(d).replace('\u00a0', ' ').replaceAll("\\s+", " ");
        }
    }

    private Tenant tenant(String code, String name, String email) {
        return TenantContext.call(TenantContext.system(null, null), () -> {
            tenantAdmin.create(new TenantDtos.CreateTenantRequest(code, new TenantDtos.TenantInfoRequest(
                    name, null, null, null, null, null, null, null, "Dakar", null, null, null, null, null,
                    null, null), null, null, null, null, null, null, null,
                    new TenantDtos.OwnerRequest("titulaire." + code.toLowerCase(), "Awa", "Ndiaye", null, null)));
            Tenant t = tenants.findByCodeIgnoreCase(code).orElseThrow();
            jdbc.update("update tenants set status = 'ACTIVE', subscription_plan = 'Standard', subscription_amount = 20000, email = ?, address = 'Rue 10, Médina' where id = ?",
                    email, t.getId());
            return t;
        });
    }

    /** Requête sans pharmacie choisie (comme la console) : la RLS laisse tout voir. */
    private <T> T platform(java.util.function.Supplier<T> action) {
        return TenantContext.call(TenantContext.system(null, null), action);
    }

    @Test
    void quotesInvoicesPaymentsDunningAndTenantView() throws Exception {
        String admin = console("SUPER_ADMIN");
        String sales = console("SALES");
        String support = console("SUPPORT");
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Dakar"));
        int year = today.getYear();

        // ---- réglages : croix au prix indicatif de 400 000 à 600 000 ; seuls les super-administrateurs les changent
        JsonNode st = call("GET", BASE + "/settings", support, null, 200);
        JsonNode croix = null;
        for (JsonNode m : st.at("/prices/materiel")) {
            if ("croix".equals(m.get("k").asText())) {
                croix = m;
            }
        }
        assertThat(croix).isNotNull();
        assertThat(croix.get("min").asLong()).isEqualTo(400_000);
        assertThat(croix.get("max").asLong()).isEqualTo(600_000);
        assertThat(st.at("/prices/adhesion").asLong()).isEqualTo(350_000);
        Map<String, Object> settings = Map.of("issuer", Map.of("nom", "DIXIT GROUPE", "wave", "77 000 00 00", "relanceJours", 10, "signataire", "Le gérant"),
                "prices", json.convertValue(st.get("prices"), Map.class), "next", Map.of("PF", 7));
        call("PUT", BASE + "/settings", sales, settings, 403);
        JsonNode saved = call("PUT", BASE + "/settings", admin, settings, 200);
        assertThat(saved.at("/issuer/wave").asText()).isEqualTo("77 000 00 00");
        assertThat(saved.at("/next/PF").asInt()).isEqualTo(7);

        // ---- devis d'une nouvelle pharmacie (support) : adhésion, Pro 1 mois, croix à 500 000
        Map<String, Object> offer = Map.of("adhesion", true, "inventaire", false, "formule", "PRO", "mois", 1,
                "materiel", Map.of("croix", 1), "prixMateriel", Map.of("croix", 500_000), "remise", 0, "tva", 0, "validite", 30);
        Map<String, Object> client = Map.of("pharmacie", "Pharmacie Nouvelle Aube", "titulaire", "Dr Fatou Sarr", "ville", "Thiès",
                "tel", "77 111 22 33", "email", "aube@example.com");
        call("POST", BASE + "/documents", support, Map.of("kind", "INVOICE", "client", client, "offer", offer), 403);
        JsonNode quote = call("POST", BASE + "/documents", support, Map.of("kind", "QUOTE", "client", client, "offer", offer), 200);
        assertThat(quote.get("number").asText()).isEqualTo("PF-" + year + "-007");
        assertThat(quote.get("total").asLong()).isEqualTo(870_000);
        assertThat(quote.get("status").asText()).isEqualTo("ISSUED");
        String qid = quote.get("id").asText();
        String quoteText = pdf(BASE + "/documents/" + qid + "/pdf", support, "devis");
        assertThat(quoteText).contains("DEVIS PROFORMA", "PF-" + year + "-007", "Pharmacie Nouvelle Aube", "Croix de pharmacie LED",
                "400 000 à 600 000", "Huit cent soixante-dix mille francs CFA", "77 000 00 00");
        assertThat(quoteText).doesNotContain("\u2014", "\u2013");
        raw("POST", BASE + "/preview", support, Map.of("kind", "QUOTE", "client", client, "offer", offer), 200);

        // ---- devis accepté : facture au même montant (commercial), une seule fois
        call("POST", BASE + "/documents/" + qid + "/invoice", support, null, 403);
        JsonNode fromQuote = call("POST", BASE + "/documents/" + qid + "/invoice", sales, null, 200);
        assertThat(fromQuote.get("number").asText()).startsWith("FA-" + year + "-");
        assertThat(fromQuote.get("total").asLong()).isEqualTo(870_000);
        assertThat(fromQuote.get("refNumber").asText()).isEqualTo("PF-" + year + "-007");
        assertThat(call("GET", BASE + "/documents/" + qid, support, null, 200).get("status").asText()).isEqualTo("ACCEPTED");
        call("POST", BASE + "/documents/" + qid + "/invoice", sales, null, 409);
        assertThat(pdf(BASE + "/documents/" + fromQuote.get("id").asText() + "/pdf", sales, "facture-devis")).contains("FACTURE", "PF-" + year + "-007");

        // ---- pharmacie connectée : facture Pro 3 mois réglée en deux fois, abonnement prolongé de 3 mois
        Tenant ph = tenant("PH-COM-0001", "Pharmacie Commerciale", "commerciale@example.com");
        Tenant other = tenant("PH-COM-0002", "Pharmacie Voisine", "voisine@example.com");
        JsonNode inv = call("POST", BASE + "/documents", sales, Map.of("kind", "INVOICE", "tenantId", ph.getId(),
                "offer", Map.of("formule", "PRO", "mois", 3)), 200);
        assertThat(inv.get("total").asLong()).isEqualTo(60_000);
        assertThat(inv.at("/client/pharmacie").asText()).isEqualTo("Pharmacie Commerciale");
        assertThat(inv.at("/client/titulaire").asText()).isEqualTo("Awa Ndiaye");
        assertThat(inv.at("/client/code").asText()).isEqualTo("PH-COM-0001");
        String iid = inv.get("id").asText();
        call("POST", BASE + "/documents/" + iid + "/payments", sales, Map.of("amount", 70_000, "method", "Wave"), 400);
        assertThat(call("POST", BASE + "/documents/" + iid + "/payments", sales, Map.of("amount", 20_000, "method", "Wave", "reference", "TX1"), 200)
                .get("status").asText()).isEqualTo("PARTIAL");
        JsonNode paid = call("POST", BASE + "/documents/" + iid + "/payments", sales, Map.of("amount", 40_000, "method", "Orange Money"), 200);
        assertThat(paid.get("status").asText()).isEqualTo("PAID");
        assertThat(paid.get("payments").size()).isEqualTo(2);
        Map<String, Object> sub = jdbc.queryForMap("select subscription_end, subscription_notes from tenants where id = ?", ph.getId());
        LocalDate end1 = ((java.sql.Date) sub.get("subscription_end")).toLocalDate();
        assertThat(end1).isEqualTo(today.plusMonths(3));
        assertThat((String) sub.get("subscription_notes")).contains("Paiement 60000 F (Orange Money, réf. " + inv.get("number").asText() + ") le "
                + DateTimeFormatter.ofPattern("dd/MM/yyyy").format(today) + " · 3 mois · jusqu'au " + end1);
        call("POST", BASE + "/documents/" + iid + "/cancel", sales, Map.of("reason", "erreur"), 409);
        assertThat(pdf(BASE + "/documents/" + iid + "/pdf", sales, "facture-reglee")).contains("RÉGLÉE", "Reste à payer");

        // ---- paiement encaissé depuis Pharmacies › Abonnement : facture réglée créée, échéance + 2 mois
        JsonNode sp = call("POST", BASE + "/subscription-payments", sales, Map.of("tenantId", ph.getId(), "amount", 40_000, "months", 2,
                "method", "Espèces"), 200);
        assertThat(sp.get("expiresAt").asText()).isEqualTo(end1.plusMonths(2).toString());
        JsonNode spDoc = call("GET", BASE + "/documents/" + sp.get("invoiceId").asText(), sales, null, 200);
        assertThat(spDoc.get("status").asText()).isEqualTo("PAID");
        assertThat(spDoc.get("origin").asText()).isEqualTo("PAYMENT");
        assertThat(spDoc.get("total").asLong()).isEqualTo(40_000);

        // ---- mensualités : la pharmacie payée d'avance est signalée, la voisine non ; une facture par pharmacie et par mois
        YearMonth next = YearMonth.from(today).plusMonths(1);
        call("GET", BASE + "/monthly?period=" + next, support, null, 403);
        JsonNode cands = call("GET", BASE + "/monthly?period=" + next, sales, null, 200);
        JsonNode cPh = null;
        JsonNode cOther = null;
        for (JsonNode c : cands) {
            if (c.get("code").asText().equals("PH-COM-0001")) {
                cPh = c;
            }
            if (c.get("code").asText().equals("PH-COM-0002")) {
                cOther = c;
            }
        }
        assertThat(cPh.get("covered").asBoolean()).isTrue();
        assertThat(cOther.get("covered").asBoolean()).isFalse();
        JsonNode gen = call("POST", BASE + "/monthly", sales, Map.of("period", next.toString(), "tenantIds", List.of(other.getId())), 200);
        assertThat(gen.size()).isEqualTo(1);
        assertThat(gen.get(0).get("total").asLong()).isEqualTo(20_000);
        assertThat(call("POST", BASE + "/monthly", sales, Map.of("period", next.toString(), "tenantIds", List.of(other.getId())), 200).size()).isZero();
        String monthlyId = gen.get(0).get("id").asText();
        assertThat(pdf(BASE + "/documents/" + monthlyId + "/pdf", sales, "mensualite")).contains("Abonnement IGS Pharma, formule Pro", "Période");

        // ---- relance après le délai réglé (10 jours), puis mise en demeure 15 jours après la relance (contrat, art. 6 et 12)
        platform(() -> jdbc.update("update commercial_documents set issue_date = ?, due_date = ? where id = ?::uuid", java.sql.Date.valueOf(today.minusDays(20)),
                java.sql.Date.valueOf(today.minusDays(20)), monthlyId));
        JsonNode dun = call("GET", BASE + "/dunning", sales, null, 200);
        assertThat(dun.get("toRemind").findValuesAsText("id")).contains(monthlyId);
        JsonNode reminder = call("POST", BASE + "/letters", sales, Map.of("kind", "REMINDER", "invoiceIds", List.of(monthlyId)), 200);
        assertThat(reminder.get("number").asText()).isEqualTo("RL-" + year + "-001");
        assertThat(reminder.get("total").asLong()).isEqualTo(20_000);
        dun = call("GET", BASE + "/dunning", sales, null, 200);
        assertThat(dun.get("toRemind").findValuesAsText("id")).doesNotContain(monthlyId);
        assertThat(dun.get("toNotice").findValuesAsText("id")).doesNotContain(monthlyId);
        platform(() -> jdbc.update("update commercial_documents set issue_date = ? where id = ?::uuid", java.sql.Date.valueOf(today.minusDays(16)), reminder.get("id").asText()));
        dun = call("GET", BASE + "/dunning", sales, null, 200);
        assertThat(dun.get("toNotice").findValuesAsText("id")).contains(monthlyId);
        JsonNode notice = call("POST", BASE + "/letters", sales, Map.of("kind", "FORMAL_NOTICE", "invoiceIds", List.of(monthlyId)), 200);
        assertThat(notice.get("number").asText()).isEqualTo("MD-" + year + "-001");
        assertThat(notice.at("/content/reminderNumber").asText()).isEqualTo("RL-" + year + "-001");
        assertThat(pdf(BASE + "/documents/" + reminder.get("id").asText() + "/pdf", sales, "relance")).contains("RELANCE DE PAIEMENT", "article 6");
        assertThat(pdf(BASE + "/documents/" + notice.get("id").asText() + "/pdf", sales, "mise-en-demeure"))
                .contains("MISE EN DEMEURE", "RL-" + year + "-001", "articles 6 et 12", "vingt mille francs CFA");
        call("POST", BASE + "/letters", sales, Map.of("kind", "REMINDER", "invoiceIds", List.of(iid)), 400);

        // ---- la pharmacie voit ses factures et courriers, pas ceux des autres
        UUID ownerId = UUID.randomUUID();
        String voisine = TestTokens.app(jwt, other.getId(), other.getCode(), ownerId, List.of("settings:write"));
        String voisineCaisse = TestTokens.app(jwt, other.getId(), other.getCode(), ownerId, List.of("pos:sell"));
        String commerciale = TestTokens.app(jwt, ph.getId(), ph.getCode(), ownerId, List.of("settings:write"));
        call("GET", "/api/v1/subscription-documents", voisineCaisse, null, 403);
        JsonNode mine = call("GET", "/api/v1/subscription-documents", voisine, null, 200);
        assertThat(mine.findValuesAsText("number")).containsExactlyInAnyOrder(gen.get(0).get("number").asText(), "RL-" + year + "-001", "MD-" + year + "-001");
        JsonNode theirs = call("GET", "/api/v1/subscription-documents", commerciale, null, 200);
        assertThat(theirs.findValuesAsText("number")).contains(inv.get("number").asText()).doesNotContain("RL-" + year + "-001");
        assertThat(theirs.findValuesAsText("kind")).doesNotContain("QUOTE", "CONTRACT");
        pdf("/api/v1/subscription-documents/" + notice.get("id").asText() + "/pdf", voisine, "pharmacie-md");
        raw("GET", "/api/v1/subscription-documents/" + notice.get("id").asText() + "/pdf", commerciale, null, 404);

        // ---- e-mail du devis : PDF du devis, contrat à remplir, CGU-CGV et offre joints ; devis « envoyé »
        JsonNode draft = call("GET", BASE + "/mail/draft?documentIds=" + qid, support, null, 200);
        assertThat(draft.get("to").get(0).asText()).isEqualTo("aube@example.com");
        assertThat(draft.get("subject").asText()).contains("PF-" + year + "-007");
        assertThat(draft.get("body").asText()).startsWith("Bonjour Docteur Fatou Sarr,").doesNotContain("\u2014", "\u2013");
        JsonNode sent = call("POST", BASE + "/mail", support, Map.of("to", List.of("aube@example.com"), "subject", draft.get("subject").asText(),
                "body", draft.get("body").asText(), "documentIds", List.of(qid), "library", List.of("contrat-vierge", "cgu-cgv", "offre")), 200);
        assertThat(sent.get("emails").asInt()).isEqualTo(1);
        Map<String, Object> mail = jdbc.queryForMap("select id, from_name, subject, body_html, tenant_id from email_outbox where message_type = 'COMMERCIAL_QUOTE' and to_address = 'aube@example.com'");
        assertThat(mail.get("from_name")).isEqualTo("DIXIT Groupe · IGS Pharma");
        assertThat((String) mail.get("body_html")).contains("DIXIT", "GROUPE", "Documents joints", "Bonjour Docteur Fatou Sarr");
        assertThat(jdbc.queryForList("select file_name from email_attachments where email_id = ? order by position", String.class, mail.get("id")))
                .containsExactly(CommercialService.fileName(CommercialModel.Kind.QUOTE, "PF-" + year + "-007", "Pharmacie Nouvelle Aube"),
                        "DIXIT_Contrat_IGS_Pharma_modele.pdf", "IGS_Pharma_CGU_CGV.pdf", "IGS_Pharma_Presentation_et_offre.pdf");
        JsonNode q2 = call("GET", BASE + "/documents/" + qid, support, null, 200);
        assertThat(q2.get("sends").size()).isEqualTo(1);
        assertThat(q2.get("sentAt").isNull()).isFalse();
        call("POST", BASE + "/mail", support, Map.of("to", List.of("x@example.com"), "subject", "Facture", "body", "Bonjour",
                "documentIds", List.of(iid)), 403);

        // ---- contrat : questionnaire prérempli depuis le devis, document tout fait ; modèles vierges de la bibliothèque
        JsonNode pre = call("GET", BASE + "/contracts/prefill?quoteId=" + qid, support, null, 200);
        assertThat(pre.get("pharmacie").asText()).isEqualTo("Pharmacie Nouvelle Aube");
        assertThat(pre.get("devisNumero").asText()).isEqualTo("PF-" + year + "-007");
        assertThat(pre.get("formule").asText()).isEqualTo("PRO");
        assertThat(pre.get("materielMontant").asLong()).isEqualTo(500_000);
        Map<String, Object> answers = json.convertValue(pre, Map.class);
        answers.put("exploitation", "PROPRE");
        answers.put("periodicite", "MENSUELLE");
        answers.put("postes", 2);
        JsonNode ct = call("POST", BASE + "/contracts", support, Map.of("quoteId", qid, "answers", answers), 200);
        assertThat(ct.get("number").asText()).isEqualTo("CT-" + year + "-001");
        String ctText = pdf(BASE + "/documents/" + ct.get("id").asText() + "/pdf", support, "contrat-rempli");
        assertThat(ctText).contains("Pharmacie Nouvelle Aube", "PF-" + year + "-007", "870 000", "Conditions générales de vente",
                "Accord de sous-traitance");
        assertThat(ctText).doesNotContain("\u2014", "\u2013");
        assertThat(call("GET", BASE + "/library", support, null, 200).size()).isEqualTo(5);
        for (String key : List.of("contrat-vierge", "devis-vierge", "facture-vierge", "cgu-cgv", "offre")) {
            pdf(BASE + "/library/" + key, support, "bibliotheque-" + key);
        }

        // ---- listes et audit
        assertThat(call("GET", BASE + "/documents?kind=INVOICE&status=UNPAID", sales, null, 200).findValuesAsText("id")).contains(monthlyId)
                .doesNotContain(iid);
        assertThat(call("GET", BASE + "/documents?q=Nouvelle", support, null, 200).findValuesAsText("number")).contains("PF-" + year + "-007");
        assertThat(platform(() -> jdbc.queryForObject("select count(*) from audit_log where action like 'COMMERCIAL_%'", Integer.class))).isGreaterThan(8);
    }
}
