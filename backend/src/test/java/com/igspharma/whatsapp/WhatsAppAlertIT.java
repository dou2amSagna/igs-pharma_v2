package com.igspharma.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SellerContext;
import com.igspharma.support.IntegrationTest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Envois WhatsApp automatiques (ouverture et clôture de caisse au titulaire, accès au compte…) : mise en file dans la
 * transaction de l'opération, puis envoi en arrière-plan par l'API WhatsApp Business, par le modèle IGS du message
 * quand les modèles sont approuvés, sinon en message libre. Les autres alertes ne partent plus seules.
 * L'API Graph de Meta est remplacée par un faux serveur local (igs.whatsapp.graph-url de application-test.yml) :
 * aucun message ne sort de la machine.
 */
class WhatsAppAlertIT extends IntegrationTest {

    private static final int GRAPH_PORT = 18089;
    private static final String PHONE_ID = "123456789012";
    private static final String TOKEN = "EAAG-test-token-0123456789-abcdef";
    /** Téléphone du titulaire de démonstration (+221 77 000 00 01), normalisé. */
    private static final String OWNER_NUMBER = "221770000001";

    record GraphCall(String method, String path, String authorization, JsonNode body) {
    }

    private static final List<GraphCall> CALLS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static HttpServer graph;

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired CashSessionService sessions;
    @Autowired ReadingService readings;
    @Autowired WhatsAppService whatsapp;
    @Autowired OwnerAlertService ownerAlerts;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformWhatsAppConfig platform;
    @Autowired com.igspharma.dashboard.DailyReportService dailyReports;
    @Autowired com.igspharma.finance.MonthlyStatementJob monthly;
    @Autowired WhatsAppSignupService signupService;

    private static final String PLATFORM_PHONE = "998877665544";
    private static final String PLATFORM_TOKEN = "EAAG-igs-platform-token-9876543210";
    /** Jeton rendu par le faux serveur contre le code de l'inscription intégrée. */
    private static final String SIGNUP_TOKEN = "EAAG-business-token-from-signup-123456";
    private static final String APP_ID = "1828072978473669";
    private static final String APP_SECRET = "0123456789abcdef0123456789abcdef";

    private Tenant demo;

    @BeforeAll
    static void startFakeGraph() throws IOException {
        graph = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), GRAPH_PORT), 0);
        graph.createContext("/", ex -> {
            byte[] in = ex.getRequestBody().readAllBytes();
            String type = String.valueOf(ex.getRequestHeaders().getFirst("Content-Type"));
            // envoi d'un PDF (multipart ou fichier brut) : le corps n'est pas du JSON, on n'en garde que la taille ;
            // échange du code de l'inscription : formulaire, gardé en texte
            JsonNode body = in.length == 0 ? null : type.startsWith("multipart/")
                    ? JSON.createObjectNode().put("multipartBytes", in.length)
                    : type.startsWith("application/x-www-form-urlencoded")
                    ? JSON.createObjectNode().put("form", new String(in, StandardCharsets.UTF_8))
                    : type.startsWith("application/json") ? JSON.readTree(in) : JSON.createObjectNode().put("bytes", in.length);
            CALLS.add(new GraphCall(ex.getRequestMethod(), ex.getRequestURI().getPath(),
                    ex.getRequestHeaders().getFirst("Authorization"), body));
            String path = ex.getRequestURI().getPath();
            boolean post = "POST".equals(ex.getRequestMethod());
            byte[] out = (path.endsWith("/media")
                    ? "{\"id\":\"media-TEST-" + SEQ.incrementAndGet() + "\"}"
                    : path.endsWith("/oauth/access_token")
                    ? "{\"access_token\":\"" + SIGNUP_TOKEN + "\",\"token_type\":\"bearer\"}"
                    : path.endsWith("/subscribed_apps") ? "{\"success\":true}"
                    : path.endsWith("/uploads") ? "{\"id\":\"upload:SESSION-TEST\"}"
                    : path.contains("/upload:") ? "{\"h\":\"4::HANDLE-TEST\"}"
                    : post && path.endsWith("/message_templates")
                    ? "{\"id\":\"tpl-" + SEQ.incrementAndGet() + "\",\"status\":\"PENDING\",\"category\":\"UTILITY\"}"
                    : path.endsWith("/message_templates")
                    // statut des modèles chez Meta : caisse approuvée, rapport du soir en attente
                    // (structure du modèle de caisse rendue, conforme au catalogue : 6 variables, sans en-tête)
                    ? "{\"data\":[{\"name\":\"igs_caisse_ouverte\",\"status\":\"APPROVED\",\"category\":\"UTILITY\",\"language\":\"fr\","
                    + "\"components\":[{\"type\":\"BODY\",\"text\":\"Caisse {{1}} {{2}} {{3}} {{4}} {{5}} {{6}}\"}]},"
                    + "{\"name\":\"igs_rapport_fin_journee\",\"status\":\"PENDING\",\"category\":\"UTILITY\",\"language\":\"fr\"},"
                    + "{\"name\":\"igs_caisse_ouverte\",\"status\":\"REJECTED\",\"category\":\"UTILITY\",\"language\":\"en_US\"}]}"
                    : "{\"messaging_product\":\"whatsapp\",\"messages\":[{\"id\":\"wamid.TEST-" + SEQ.incrementAndGet() + "\"}]}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        graph.start();
    }

    @AfterAll
    static void stopFakeGraph() {
        if (graph != null) {
            graph.stop(0);
        }
    }

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        CALLS.clear();
    }

    @AfterEach
    void disableWhatsApp() {
        SellerContext owner = seller("titulaire");
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(false, "", null, null, true, false, "", null, "",
                Map.of(), null, "RECEIPT")));
        jdbc.update("delete from platform_whatsapp");
        // messages restés en file (clôtures mises en file après le dernier envoi) traités tout de suite : sans cela,
        // l'envoi planifié (toutes les 15 s) les passe à SKIPPED pendant la classe de test suivante
        whatsapp.sendPending();
    }

    /** Compte IGS réglé dans la console : il sert aux pharmacies sans compte Meta ; coupé, plus rien ne part. */
    @Test
    void platformAccountFromTheConsoleServesPharmaciesWithoutTheirOwnAccount() {
        SellerContext owner = seller("titulaire");
        // pharmacie : envois activés, sans compte Meta propre
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(true, "", null, null, true, false, "", "fr", "", Map.of(),
                null, null)));
        assertThat(as(owner, () -> whatsapp.settings()).configured()).isFalse();

        var view = as(null, () -> platform.save(new PlatformWhatsAppConfig.SaveRequest(true, PLATFORM_PHONE, "v25.0",
                PLATFORM_TOKEN, null, false, "", "fr", ""), "console-test"));
        assertThat(view.configured()).isTrue();
        assertThat(view.source()).isEqualTo("console");
        assertThat(view.tokenHint()).isEqualTo("…" + PLATFORM_TOKEN.substring(PLATFORM_TOKEN.length() - 4));
        assertThat(as(null, () -> jdbc.queryForObject("select access_token_enc from platform_whatsapp", String.class)))
                .as("jeton chiffré en base").doesNotContain(PLATFORM_TOKEN);

        var st = as(owner, () -> whatsapp.settings());
        assertThat(st.configured()).isTrue();
        assertThat(st.source()).isEqualTo("platform");
        assertThat(st.platformLabel()).contains("console");
        // seuls envois automatiques : caisse, rapport du soir et résumé du mois au titulaire, accès, planning et RH au
        // personnel, reçu ou facture au client ; le reste (commandes, relances, écarts…) se fait à la main
        assertThat(st.alertAudience()).containsOnlyKeys("CASH_SESSION_OPENED", "CASH_SESSION_CLOSED", "DAILY_REPORT",
                "MONTHLY_STATEMENT", "ACCOUNT_ACCESS", "PLANNING", "HR_MESSAGE", "SALE_RECEIPT");
        assertThat(st.alertAudience()).containsEntry("HR_MESSAGE", "STAFF").containsEntry("SALE_RECEIPT", "CUSTOMER")
                .containsEntry("DAILY_REPORT", "OWNER").containsEntry("MONTHLY_STATEMENT", "OWNER").containsEntry("ACCOUNT_ACCESS", "STAFF");
        assertThat(st.templates()).extracting(WhatsAppService.TemplateView::name)
                .contains(WaTemplates.CASH_OPENED, WaTemplates.DAILY_REPORT, WaTemplates.ACCOUNT_ACCESS, WaTemplates.SALE_DOCUMENT);
        assertThat(st.dailyReportTime()).isEqualTo("22:00");

        // alerte au titulaire : envoyée par le numéro d'IGS
        SellerContext assistant = seller("assistant");
        var opened = openFresh(assistant);
        whatsapp.sendPending();
        assertThat(outbox(opened.id())).filteredOn(r -> OWNER_NUMBER.equals(r.get("to_number")))
                .allSatisfy(r -> assertThat(r.get("status")).as("erreur : %s", r.get("last_error")).isEqualTo("SENT"));
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.path()).isEqualTo("/v25.0/" + PLATFORM_PHONE + "/messages");
            assertThat(c.authorization()).isEqualTo("Bearer " + PLATFORM_TOKEN);
        });
        close(assistant, opened.id());

        // console : la pharmacie est comptée sur le compte IGS, numéros masqués dans la file
        var ov = as(null, () -> whatsapp.platformOverview());
        assertThat(ov.tenantsOnPlatform()).isPositive();
        assertThat(ov.messages()).isNotEmpty().allSatisfy(m -> assertThat(m.to()).doesNotContain(OWNER_NUMBER));

        // essai depuis la console (faux serveur Graph)
        var t = as(null, () -> whatsapp.testPlatform("77 000 00 09"));
        assertThat(t.ok()).as(t.message()).isTrue();
        // l'essai part par le modèle hello_world (reçu à toute heure), pas en message libre (perdu hors des 24 h)
        assertThat(t.message()).contains("modèle hello_world");
        assertThat(CALLS).filteredOn(c -> c.path().endsWith("/messages") && "221770000009".equals(c.body().path("to").asText()))
                .singleElement().satisfies(c -> {
            assertThat(c.body().path("type").asText()).isEqualTo("template");
            assertThat(c.body().path("template").path("name").asText()).isEqualTo("hello_world");
        });

        // type coupé par la pharmacie : rien en file ; compte IGS coupé dans la console : plus rien ne part
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(null, null, null, null, null, null, null, null, null,
                Map.of("SALE_RECEIPT", false), null, null)));
        assertThat(as(null, () -> whatsapp.active("SALE_RECEIPT"))).isFalse();
        assertThat(as(null, () -> whatsapp.active("HR_MESSAGE"))).isTrue();
        // commande disponible, relance… : plus d'envoi automatique, même avec WhatsApp configuré
        assertThat(as(null, () -> whatsapp.active("ORDER_READY"))).isFalse();
        assertThat(as(null, () -> whatsapp.queue("ORDER_READY", OWNER_NUMBER, null, "Test", "Test", "z"))).isFalse();
        as(null, () -> platform.save(new PlatformWhatsAppConfig.SaveRequest(false, null, null, null, null, null, null, null, null), "console-test"));
        assertThat(as(owner, () -> whatsapp.settings()).configured()).isFalse();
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

    /** Ouvre une caisse sans fond pour ce vendeur (en refermant d'abord celle qu'il aurait laissée ouverte). */
    private CashSessionService.SessionResponse openFresh(SellerContext s) {
        try {
            var current = as(s, () -> sessions.current(s));
            close(s, current.id());
        } catch (ApiException e) {
            // aucune caisse ouverte
        }
        return as(s, () -> sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), s));
    }

    private CashSessionService.SessionResponse close(SellerContext s, UUID id) {
        List<ReadingService.ReadingRequest> values = as(s, () -> readings.requiredAtClose()).stream()
                .map(code -> new ReadingService.ReadingRequest(code, new BigDecimal("20"), null)).toList();
        return as(s, () -> sessions.close(id, new CashSessionService.CloseRequest(List.of(), values,
                "Test WhatsApp", null), s));
    }

    private List<Map<String, Object>> outbox(UUID sessionId) {
        return as(null, () -> jdbc.queryForList("""
                select alert_type, to_number, body, status, via, message_id, attempts, last_error from whatsapp_outbox
                where ref_type = 'CashSession' and ref_id = ? order by created_at""", sessionId.toString()));
    }

    private void configure(Map<String, Boolean> alerts) {
        SellerContext owner = seller("titulaire");
        var saved = as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(true, PHONE_ID, "v25.0", TOKEN,
                null, false, "", "fr", "", alerts, null, null)));
        assertThat(saved.enabled()).isTrue();
        assertThat(saved.tokenSet()).isTrue();
        assertThat(saved.source()).isEqualTo("pharmacy");
    }

    @Test
    void cashOpeningAndClosingAreSentToTheOwnerInTheBackground() {
        configure(Map.of());
        SellerContext assistant = seller("assistant");

        // Ouverture : un message en file pour le titulaire, dans la même transaction que la caisse
        var opened = openFresh(assistant);
        var queued = outbox(opened.id());
        assertThat(queued).filteredOn(r -> "CASH_SESSION_OPENED".equals(r.get("alert_type"))
                && OWNER_NUMBER.equals(r.get("to_number"))).singleElement().satisfies(r -> {
            assertThat((String) r.get("body")).contains("la caisse " + opened.number()).contains("ouverte par")
                    .contains("fond de caisse").contains("équipe matin");
            assertThat(r.get("status")).isIn("PENDING", "SENT"); // la tâche planifiée a pu passer avant nous
        });

        // Envoi en arrière-plan : l'API Graph reçoit le texte, le message passe à SENT avec l'identifiant de Meta
        whatsapp.sendPending();
        assertThat(outbox(opened.id())).filteredOn(r -> OWNER_NUMBER.equals(r.get("to_number")))
                .allSatisfy(r -> {
                    assertThat(r.get("status")).as("erreur : %s", r.get("last_error")).isEqualTo("SENT");
                    assertThat((String) r.get("message_id")).startsWith("wamid.TEST-");
                    assertThat(r.get("via")).isEqualTo("text");
                });
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.method()).isEqualTo("POST");
            assertThat(c.path()).isEqualTo("/v25.0/" + PHONE_ID + "/messages");
            assertThat(c.authorization()).isEqualTo("Bearer " + TOKEN);
            assertThat(c.body().path("messaging_product").asText()).isEqualTo("whatsapp");
            assertThat(c.body().path("to").asText()).isEqualTo(OWNER_NUMBER);
            assertThat(c.body().path("type").asText()).isEqualTo("text");
            assertThat(c.body().path("text").path("body").asText()).contains("ouverte par");
        });

        // Clôture : le rapport de caisse part en PDF joint (envoyé à Meta puis cité dans un message « document »),
        // le texte n'en est que la légende
        CALLS.clear();
        close(assistant, opened.id());
        whatsapp.sendPending();
        assertThat(outbox(opened.id())).filteredOn(r -> "CASH_SESSION_CLOSED".equals(r.get("alert_type"))
                && OWNER_NUMBER.equals(r.get("to_number"))).singleElement().satisfies(r -> {
            assertThat((String) r.get("body")).contains("clôturée par").contains("Recette nette en espèces").contains("joint");
            assertThat(r.get("status")).as("erreur : %s", r.get("last_error")).isEqualTo("SENT");
            assertThat(r.get("via")).isEqualTo("document");
        });
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.path()).isEqualTo("/v25.0/" + PHONE_ID + "/media");
            assertThat(c.body().path("multipartBytes").asInt()).isGreaterThan(1000);
        });
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.body().path("type").asText()).isEqualTo("document");
            assertThat(c.body().path("to").asText()).isEqualTo(OWNER_NUMBER);
            assertThat(c.body().path("document").path("id").asText()).startsWith("media-TEST-");
            assertThat(c.body().path("document").path("filename").asText()).startsWith("Cloture_caisse_").endsWith(".pdf");
            assertThat(c.body().path("document").path("caption").asText()).contains("clôturée par");
        });
    }

    @Test
    void eachMessageUsesItsOwnApprovedTemplate() {
        SellerContext owner = seller("titulaire");
        configure(Map.of());
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(null, null, null, null, null, true,
                null, "fr", null, null, null, null)));
        SellerContext assistant = seller("assistant");
        var opened = openFresh(assistant);
        whatsapp.sendPending();
        assertThat(outbox(opened.id())).filteredOn(r -> OWNER_NUMBER.equals(r.get("to_number")))
                .allSatisfy(r -> assertThat(r.get("via")).as("erreur : %s", r.get("last_error")).isEqualTo("template"));
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.body().path("type").asText()).isEqualTo("template");
            assertThat(c.body().path("template").path("name").asText()).isEqualTo(WaTemplates.CASH_OPENED);
            assertThat(c.body().path("template").path("language").path("code").asText()).isEqualTo("fr");
            // six variables, chacune sur une ligne (règle Meta) : pharmacie, caisse, caissier, date, équipe, fond
            JsonNode params = c.body().path("template").path("components").path(0).path("parameters");
            assertThat(params).hasSize(6);
            assertThat(params.path(1).path("text").asText()).isEqualTo(opened.number());
            assertThat(params.path(4).path("text").asText()).isEqualTo("matin");
            params.forEach(p -> assertThat(p.path("text").asText()).isNotBlank().doesNotContain("\n"));
        });

        // clôture : modèle à en-tête document, le rapport de clôture en PDF
        CALLS.clear();
        close(assistant, opened.id());
        whatsapp.sendPending();
        assertThat(outbox(opened.id())).filteredOn(r -> "CASH_SESSION_CLOSED".equals(r.get("alert_type"))
                && OWNER_NUMBER.equals(r.get("to_number"))).singleElement()
                .satisfies(r -> assertThat(r.get("via")).as("erreur : %s", r.get("last_error")).isEqualTo("doc-template"));
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.body().path("template").path("name").asText()).isEqualTo(WaTemplates.CASH_CLOSED);
            JsonNode header = c.body().path("template").path("components").path(0);
            assertThat(header.path("type").asText()).isEqualTo("header");
            assertThat(header.path("parameters").path(0).path("document").path("id").asText()).startsWith("media-TEST-");
            assertThat(c.body().path("template").path("components").path(1).path("parameters")).hasSize(6);
        });
        // variables effacées une fois parties
        assertThat(as(null, () -> jdbc.queryForList("select template_params from whatsapp_outbox where ref_id = ? and status = 'SENT'",
                String.class, opened.id().toString()))).isNotEmpty().allSatisfy(p -> assertThat(p).isNull());
    }

    /** Mot de passe provisoire : chiffré dans la file, masqué dans le journal, effacé une fois parti. */
    @Test
    void accountAccessHidesThePasswordInTheJournal() {
        SellerContext owner = seller("titulaire");
        configure(Map.of());
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(null, null, null, null, null, true,
                null, "fr", null, null, null, null)));
        String secret = "Zq8-Mot-De-Passe-Test";
        boolean queued = as(owner, () -> new TransactionTemplate(txManager).execute(s -> whatsapp.queue("ACCOUNT_ACCESS",
                "77 000 00 09", "Awa Test", WaTemplates.msg(WaTemplates.ACCOUNT_CODE, secret), "User", "acces-test")));
        assertThat(queued).isTrue();
        Map<String, Object> row = as(null, () -> jdbc.queryForMap("select body, template, template_params from whatsapp_outbox where ref_id = 'acces-test'"));
        assertThat((String) row.get("body")).contains("code de vérification").contains("••••••").doesNotContain(secret);
        assertThat((String) row.get("template_params")).isNotBlank().doesNotContain(secret);
        assertThat(row.get("template")).isEqualTo(WaTemplates.ACCOUNT_CODE);
        whatsapp.sendPending();
        // modèle Authentification : le code dans le corps et dans le bouton « Copier le code »
        assertThat(CALLS).anySatisfy(c -> {
            JsonNode comps = c.body().path("template").path("components");
            assertThat(comps.path(0).path("parameters").path(0).path("text").asText()).isEqualTo(secret);
            assertThat(comps.path(1).path("type").asText()).isEqualTo("button");
            assertThat(comps.path(1).path("sub_type").asText()).isEqualTo("url");
            assertThat(comps.path(1).path("parameters").path(0).path("text").asText()).isEqualTo(secret);
        });
        assertThat(as(null, () -> jdbc.queryForObject("select template_params from whatsapp_outbox where ref_id = 'acces-test'", String.class))).isNull();
        // pas d'envoi automatique pour une alerte qui n'en fait plus partie : notification seule
        int sent = as(null, () -> new TransactionTemplate(txManager).execute(s -> ownerAlerts.alert("PRICE_OVERRIDE", "Prix modifié",
                "Test", "/dashboard", "Texte WhatsApp", null, "Test", "prix-test")));
        assertThat(sent).isZero();
        assertThat(as(null, () -> jdbc.queryForObject("select count(*) from whatsapp_outbox where ref_id = 'prix-test'", Long.class))).isZero();
    }

    /** Statut des modèles relu chez Meta : un modèle en attente part en message libre au lieu d'être refusé. */
    @Test
    void templateStatusReadFromMetaDecidesTemplateOrFreeText() {
        as(null, () -> platform.save(new PlatformWhatsAppConfig.SaveRequest(true, PLATFORM_PHONE, "v25.0", PLATFORM_TOKEN, null,
                true, "", "fr", "2078344886207608"), "console-test"));
        var v = as(null, () -> whatsapp.syncPlatformTemplates());
        assertThat(v.templateCheckedAt()).isNotNull();
        assertThat(v.templates()).filteredOn(t -> t.name().equals(WaTemplates.CASH_OPENED)).singleElement()
                .satisfies(t -> assertThat(t.metaStatus()).isEqualTo("APPROVED"));
        assertThat(v.templates()).filteredOn(t -> t.name().equals(WaTemplates.DAILY_REPORT)).singleElement()
                .satisfies(t -> assertThat(t.metaStatus()).isEqualTo("PENDING"));
        assertThat(CALLS).anySatisfy(c -> assertThat(c.path()).isEqualTo("/v25.0/2078344886207608/message_templates"));

        var e = as(null, () -> whatsapp.effective(null));
        assertThat(e.useTemplate(WaTemplates.CASH_OPENED)).isTrue();
        assertThat(e.useTemplate(WaTemplates.DAILY_REPORT)).as("en attente chez Meta").isFalse();
        assertThat(e.useTemplate(WaTemplates.PAYSLIP)).as("absent du compte Meta relu : message libre").isFalse();
    }

    /**
     * Bouton « Connecter un numéro WhatsApp Business » : le code rendu par la fenêtre de Meta est échangé sur le serveur
     * (clé secrète jamais envoyée au navigateur), le numéro devient celui d'IGS, puis les modèles manquants sont soumis à
     * Meta dans son compte, avec un PDF d'exemple pour les en-têtes « document ».
     */
    @Test
    void embeddedSignupConnectsTheNumberThenCreatesTheMissingTemplates() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> as(null, () -> platform.save(new PlatformWhatsAppConfig.SaveRequest(
                        null, null, null, null, null, null, null, null, null, APP_ID, "987654321012", "pas-une-cle", null), "console-test")))
                .isInstanceOf(ApiException.class);
        var saved = as(null, () -> platform.save(new PlatformWhatsAppConfig.SaveRequest(true, null, "v25.0", null, null, null, null,
                "fr", null, APP_ID, "987654321012", APP_SECRET, null), "console-test"));
        assertThat(saved.appId()).isEqualTo(APP_ID);
        assertThat(saved.appSecretSet()).isTrue();
        assertThat(as(null, () -> jdbc.queryForObject("select app_secret_enc from platform_whatsapp", String.class)))
                .as("clé secrète chiffrée en base").doesNotContain(APP_SECRET);

        String waba = "555666777888";
        var r = as(null, () -> signupService.signup(new WhatsAppSignupService.SignupRequest("CODE-ES-123", waba, PLATFORM_PHONE,
                "1656293519307645", true), "console-test"));
        assertThat(r.ok()).isTrue();
        assertThat(r.needsPin()).as("coexistence : numéro déjà enregistré par Meta").isFalse();
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.path()).isEqualTo("/v25.0/oauth/access_token");
            assertThat(c.authorization()).isNull();
            assertThat(c.body().path("form").asText()).contains("client_id=" + APP_ID, "client_secret=" + APP_SECRET, "code=CODE-ES-123");
        });
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.path()).isEqualTo("/v25.0/" + waba + "/subscribed_apps");
            assertThat(c.authorization()).isEqualTo("Bearer " + SIGNUP_TOKEN);
        });
        assertThat(CALLS).noneMatch(c -> c.path().endsWith("/register"));
        var v = r.settings();
        assertThat(v.configured()).isTrue();
        assertThat(v.wabaId()).isEqualTo(waba);
        assertThat(v.phoneNumberId()).isEqualTo(PLATFORM_PHONE);
        assertThat(v.coexistence()).isTrue();
        assertThat(v.onboardedAt()).isNotNull();
        assertThat(v.templatesEnabled()).as("modèles pas encore créés dans ce compte").isFalse();
        assertThat(v.tokenHint()).isEqualTo("…" + SIGNUP_TOKEN.substring(SIGNUP_TOKEN.length() - 4));
        assertThat(as(null, () -> whatsapp.effective(null)).token()).isEqualTo(SIGNUP_TOKEN);

        CALLS.clear();
        var created = as(null, () -> signupService.createTemplates("console-test"));
        // le faux compte contient déjà igs_caisse_ouverte et igs_rapport_fin_journee en fr
        assertThat(created.existing()).isEqualTo(2);
        assertThat(created.failed()).as("%s", created.templates()).isZero();
        assertThat(created.created()).isEqualTo(WaTemplates.all().size() - 2);
        assertThat(created.settings().templatesEnabled()).isTrue();
        List<GraphCall> posts = CALLS.stream().filter(c -> c.method().equals("POST") && c.path().equals("/v25.0/" + waba + "/message_templates")).toList();
        assertThat(posts).hasSize(WaTemplates.all().size() - 2)
                .allSatisfy(c -> assertThat(c.authorization()).isEqualTo("Bearer " + SIGNUP_TOKEN))
                .noneMatch(c -> c.body().path("name").asText().equals(WaTemplates.CASH_OPENED));
        JsonNode closed = posts.stream().map(GraphCall::body).filter(b -> b.path("name").asText().equals(WaTemplates.CASH_CLOSED)).findFirst().orElseThrow();
        assertThat(closed.path("category").asText()).isEqualTo("UTILITY");
        assertThat(closed.path("language").asText()).isEqualTo("fr");
        assertThat(closed.path("components").get(0).path("format").asText()).isEqualTo("DOCUMENT");
        assertThat(closed.path("components").get(0).path("example").path("header_handle").get(0).asText()).isEqualTo("4::HANDLE-TEST");
        assertThat(closed.path("components").get(1).path("example").path("body_text").get(0).size())
                .isEqualTo(WaTemplates.get(WaTemplates.CASH_CLOSED).params());
        JsonNode code = posts.stream().map(GraphCall::body).filter(b -> b.path("name").asText().equals(WaTemplates.ACCOUNT_CODE)).findFirst().orElseThrow();
        assertThat(code.path("category").asText()).isEqualTo("AUTHENTICATION");
        assertThat(code.path("components").get(1).path("buttons").get(0).path("otp_type").asText()).isEqualTo("COPY_CODE");
        // un seul PDF d'exemple, envoyé par l'API d'envoi en plusieurs fois de l'application
        assertThat(CALLS).filteredOn(c -> c.path().equals("/v25.0/" + APP_ID + "/uploads")).hasSize(1);
        assertThat(CALLS).filteredOn(c -> c.path().equals("/v25.0/upload:SESSION-TEST")).singleElement()
                .satisfies(c -> {
                    assertThat(c.authorization()).isEqualTo("OAuth " + SIGNUP_TOKEN);
                    assertThat(c.body().path("bytes").asInt()).isPositive();
                });
    }

    @Test
    void disabledAlertOrMissingConfigurationQueuesNothing() {
        // alerte « ouverture » décochée : seule la clôture part
        configure(Map.of("CASH_SESSION_OPENED", false));
        SellerContext assistant = seller("assistant");
        var opened = openFresh(assistant);
        assertThat(outbox(opened.id())).noneMatch(r -> "CASH_SESSION_OPENED".equals(r.get("alert_type")));
        close(assistant, opened.id());
        assertThat(outbox(opened.id())).anyMatch(r -> "CASH_SESSION_CLOSED".equals(r.get("alert_type")));

        // WhatsApp Business désactivé : rien en file (le bouton wa.me reste la solution de repli dans l'application)
        disableWhatsApp();
        WaTemplates.Msg msg = WaTemplates.msg(WaTemplates.CASH_OPENED, "Pharmacie", "C-1", "Test", "27/12/2026 à 08:00", "matin", "0 F");
        int queued = as(null, () -> ownerAlerts.alert("CASH_SESSION_OPENED", null, null, null, msg, null, "Test", "x", null, null));
        assertThat(queued).isZero();
        assertThat(as(null, () -> whatsapp.queue("CASH_SESSION_OPENED", OWNER_NUMBER, null, msg, "Test", "y"))).isFalse();
    }

    /**
     * Ligne de réglages créée par une tâche automatique (rapport du soir) avant que le compte IGS soit réglé : la
     * pharmacie n'est pas coupée pour autant, elle envoie dès que le compte est réglé dans la console.
     */
    @Test
    void settingsRowCreatedBeforeThePlatformAccountDoesNotSilenceThePharmacy() {
        as(null, () -> jdbc.update("delete from whatsapp_settings where tenant_id = ?", demo.getId()));
        jdbc.update("delete from platform_whatsapp");
        as(null, () -> {
            whatsapp.ensureSettingsRow(demo.getId());
            return null;
        });
        assertThat(as(null, () -> jdbc.queryForObject("select enabled from whatsapp_settings where tenant_id = ?", Boolean.class,
                demo.getId()))).as("ligne active, en attente du compte IGS").isTrue();
        assertThat(as(null, () -> whatsapp.active(null))).as("rien ne part sans compte").isFalse();

        as(null, () -> platform.save(new PlatformWhatsAppConfig.SaveRequest(true, PLATFORM_PHONE, "v25.0", PLATFORM_TOKEN, null,
                false, "", "fr", ""), "console-test"));
        SellerContext assistant = seller("assistant");
        var opened = openFresh(assistant);
        whatsapp.sendPending();
        assertThat(outbox(opened.id())).filteredOn(r -> OWNER_NUMBER.equals(r.get("to_number"))).isNotEmpty()
                .allSatisfy(r -> assertThat(r.get("status")).as("erreur : %s", r.get("last_error")).isEqualTo("SENT"));
        close(assistant, opened.id());
    }

    /** Rapport de fin de journée : un seul message au titulaire et une notification, une fois par date. */
    @Test
    void dailyReportGathersTheDayInOneMessage() {
        configure(Map.of());
        SellerContext assistant = seller("assistant");
        var opened = openFresh(assistant);
        close(assistant, opened.id());
        as(null, () -> jdbc.update("update whatsapp_settings set daily_report_time = '23:59', daily_report_sent_on = null where tenant_id = ?",
                demo.getId()));
        java.time.ZoneId zone = java.time.ZoneId.of("Africa/Dakar");
        java.time.LocalDate today = java.time.LocalDate.now(zone);
        java.time.Instant at = today.atTime(23, 59, 30).atZone(zone).toInstant();

        // avant l'heure : rien ; à l'heure : un rapport ; ensuite plus rien pour la même date
        assertThat(report(today.atTime(12, 0).atZone(zone).toInstant())).isFalse();
        assertThat(report(at)).isTrue();
        assertThat(report(at)).isFalse();

        Map<String, Object> row = as(null, () -> jdbc.queryForMap("""
                select body, template from whatsapp_outbox where alert_type = 'DAILY_REPORT' and to_number = ?
                order by created_at desc limit 1""", OWNER_NUMBER));
        assertThat(row.get("template")).isEqualTo(WaTemplates.DAILY_REPORT);
        assertThat((String) row.get("body")).contains("Rapport de fin de journée").contains("Chiffre d'affaires")
                .contains("Écarts de caisse").contains("BL enregistrés").contains("(jusqu'à 23:59)")
                .contains("Avoirs :").contains("Ventes à crédit :").contains("Clients IPM et assurances :")
                .contains("Remises accordées en caisse :").contains("Prix modifiés en caisse :")
                .contains("caisse").doesNotContain("{{");
        assertThat(as(null, () -> jdbc.queryForObject("""
                select count(*) from notifications n join users u on u.id = n.user_id
                where n.message_type = 'DAILY_REPORT' and u.username = 'titulaire' and n.created_at > now() - interval '5 minutes'""",
                Long.class))).isPositive();

        // le même rapport par le modèle approuvé : 17 variables, toutes sur une ligne
        CALLS.clear();
        as(seller("titulaire"), () -> whatsapp.save(new WhatsAppService.SettingsRequest(null, null, null, null, null, true,
                null, "fr", null, null, null, null)));
        whatsapp.sendPending();
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.body().path("template").path("name").asText()).isEqualTo(WaTemplates.DAILY_REPORT);
            JsonNode params = c.body().path("template").path("components").path(0).path("parameters");
            assertThat(params).hasSize(17);
            params.forEach(p -> assertThat(p.path("text").asText()).isNotBlank().doesNotContain("\n"));
        });
    }

    /** Résumé financier du mois : au titulaire, le 1er, modèle igs_resume_financier avec le PDF du résumé joint. */
    @Test
    void monthlyStatementGoesToTheOwnerWithItsPdf() {
        configure(Map.of());
        java.time.YearMonth month = java.time.YearMonth.of(2019, 11);
        Boolean sent = as(null, () -> new TransactionTemplate(txManager).execute(s -> monthly.sendFor(demo.getId(), month)));
        assertThat(sent).isTrue();
        Map<String, Object> row = as(null, () -> jdbc.queryForMap("""
                select body, template, doc_kind, doc_ref from whatsapp_outbox where alert_type = 'MONTHLY_STATEMENT' and to_number = ?
                order by created_at desc limit 1""", OWNER_NUMBER));
        assertThat(row.get("template")).isEqualTo(WaTemplates.MONTHLY_STATEMENT);
        assertThat(row.get("doc_kind")).isEqualTo(WhatsAppAttachments.STATEMENT);
        assertThat(row.get("doc_ref")).isEqualTo("2019-11");
        assertThat((String) row.get("body")).contains("novembre 2019").contains("Marge brute").contains("Dispensations")
                .contains("Trésorerie du mois").doesNotContain("{{");
        CALLS.clear();
        as(seller("titulaire"), () -> whatsapp.save(new WhatsAppService.SettingsRequest(null, null, null, null, null, true,
                null, "fr", null, null, null, null)));
        whatsapp.sendPending();
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.body().path("template").path("name").asText()).isEqualTo(WaTemplates.MONTHLY_STATEMENT);
            assertThat(c.body().path("template").path("components").path(0).path("type").asText()).isEqualTo("header");
            assertThat(c.body().path("template").path("components").path(1).path("parameters")).hasSize(8);
        });
    }

    private boolean report(java.time.Instant at) {
        Boolean sent = as(null, () -> new TransactionTemplate(txManager).execute(s -> dailyReports.sendIfDue(demo.getId(), at)));
        return Boolean.TRUE.equals(sent);
    }

    @Test
    void phoneNumbersAreNormalisedForSenegal() {
        assertThat(WhatsAppService.normPhone("77 123 45 67")).isEqualTo("221771234567");
        assertThat(WhatsAppService.normPhone("+221 77 123 45 67")).isEqualTo("221771234567");
        assertThat(WhatsAppService.normPhone("00221771234567")).isEqualTo("221771234567");
        assertThat(WhatsAppService.normPhone("12")).isNull();
        assertThat(WhatsAppService.templateParam("Ligne 1\n\nLigne 2\tfin")).isEqualTo("Ligne 1 · Ligne 2 fin");
        assertThat(WaTemplates.param("Ligne 1\n\nLigne 2\tfin", 300)).isEqualTo("Ligne 1, Ligne 2 fin");
        assertThat(WaTemplates.param("  ", 300)).isEqualTo("—");
    }
}
