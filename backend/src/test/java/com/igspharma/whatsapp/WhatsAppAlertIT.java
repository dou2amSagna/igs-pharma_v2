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
 * Alertes WhatsApp automatiques au titulaire (ouverture et clôture de caisse) : mise en file dans la transaction de
 * l'opération, puis envoi en arrière-plan par l'API WhatsApp Business, sans ouvrir WhatsApp sur le poste.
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

    private static final String PLATFORM_PHONE = "998877665544";
    private static final String PLATFORM_TOKEN = "EAAG-igs-platform-token-9876543210";

    private Tenant demo;

    @BeforeAll
    static void startFakeGraph() throws IOException {
        graph = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), GRAPH_PORT), 0);
        graph.createContext("/", ex -> {
            byte[] in = ex.getRequestBody().readAllBytes();
            String type = String.valueOf(ex.getRequestHeaders().getFirst("Content-Type"));
            // envoi d'un PDF (multipart) : le corps n'est pas du JSON, on n'en garde que la taille
            JsonNode body = in.length == 0 ? null : type.startsWith("multipart/")
                    ? JSON.createObjectNode().put("multipartBytes", in.length) : JSON.readTree(in);
            CALLS.add(new GraphCall(ex.getRequestMethod(), ex.getRequestURI().getPath(),
                    ex.getRequestHeaders().getFirst("Authorization"), body));
            byte[] out = (ex.getRequestURI().getPath().endsWith("/media")
                    ? "{\"id\":\"media-TEST-" + SEQ.incrementAndGet() + "\"}"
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
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(false, "", null, null, true, "", "", null, "",
                Map.of())));
        jdbc.update("delete from platform_whatsapp");
    }

    /** Compte IGS réglé dans la console : il sert aux pharmacies sans compte Meta ; coupé, plus rien ne part. */
    @Test
    void platformAccountFromTheConsoleServesPharmaciesWithoutTheirOwnAccount() {
        SellerContext owner = seller("titulaire");
        // pharmacie : envois activés, sans compte Meta propre
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(true, "", null, null, true, "", "", "fr", "", Map.of())));
        assertThat(as(owner, () -> whatsapp.settings()).configured()).isFalse();

        var view = as(null, () -> platform.save(new PlatformWhatsAppConfig.SaveRequest(true, PLATFORM_PHONE, "v21.0",
                PLATFORM_TOKEN, null, "", "", "fr"), "console-test"));
        assertThat(view.configured()).isTrue();
        assertThat(view.source()).isEqualTo("console");
        assertThat(view.tokenHint()).isEqualTo("…" + PLATFORM_TOKEN.substring(PLATFORM_TOKEN.length() - 4));
        assertThat(as(null, () -> jdbc.queryForObject("select access_token_enc from platform_whatsapp", String.class)))
                .as("jeton chiffré en base").doesNotContain(PLATFORM_TOKEN);

        var st = as(owner, () -> whatsapp.settings());
        assertThat(st.configured()).isTrue();
        assertThat(st.source()).isEqualTo("platform");
        assertThat(st.platformLabel()).contains("console");
        assertThat(st.alertAudience()).containsEntry("HR_MESSAGE", "STAFF").containsEntry("SALE_RECEIPT", "CUSTOMER")
                .containsEntry("ORDER_READY", "CUSTOMER").containsEntry("CASH_GAP", "OWNER");

        // alerte au titulaire : envoyée par le numéro d'IGS
        SellerContext assistant = seller("assistant");
        var opened = openFresh(assistant);
        whatsapp.sendPending();
        assertThat(outbox(opened.id())).filteredOn(r -> OWNER_NUMBER.equals(r.get("to_number")))
                .allSatisfy(r -> assertThat(r.get("status")).as("erreur : %s", r.get("last_error")).isEqualTo("SENT"));
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.path()).isEqualTo("/v21.0/" + PLATFORM_PHONE + "/messages");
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

        // type coupé par la pharmacie : rien en file ; compte IGS coupé dans la console : plus rien ne part
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(null, null, null, null, null, null, null, null, null,
                Map.of("SALE_RECEIPT", false))));
        assertThat(as(null, () -> whatsapp.active("SALE_RECEIPT"))).isFalse();
        assertThat(as(null, () -> whatsapp.active("ORDER_READY"))).isTrue();
        as(null, () -> platform.save(new PlatformWhatsAppConfig.SaveRequest(false, null, null, null, null, null, null, null), "console-test"));
        assertThat(as(owner, () -> whatsapp.settings()).configured()).isFalse();
        assertThat(as(null, () -> whatsapp.queue("ORDER_READY", OWNER_NUMBER, null, "Test", "Test", "z"))).isFalse();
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
        var saved = as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(true, PHONE_ID, "v21.0", TOKEN,
                null, "", "", "fr", "", alerts)));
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
            assertThat((String) r.get("body")).contains("Caisse " + opened.number()).contains("ouverte par")
                    .contains("Fond de caisse");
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
            assertThat(c.path()).isEqualTo("/v21.0/" + PHONE_ID + "/messages");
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
            assertThat((String) r.get("body")).contains("clôturée par").contains("Recette nette espèces").contains("PDF");
            assertThat(r.get("status")).as("erreur : %s", r.get("last_error")).isEqualTo("SENT");
            assertThat(r.get("via")).isEqualTo("document");
        });
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.path()).isEqualTo("/v21.0/" + PHONE_ID + "/media");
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
    void approvedTemplateIsUsedOutsideThe24HourWindow() {
        SellerContext owner = seller("titulaire");
        configure(Map.of());
        as(owner, () -> whatsapp.save(new WhatsAppService.SettingsRequest(null, null, null, null, null, "alerte_pharmacie",
                null, "fr", null, null)));
        SellerContext assistant = seller("assistant");
        var opened = openFresh(assistant);
        whatsapp.sendPending();
        assertThat(outbox(opened.id())).filteredOn(r -> OWNER_NUMBER.equals(r.get("to_number")))
                .allSatisfy(r -> assertThat(r.get("via")).isEqualTo("template"));
        assertThat(CALLS).anySatisfy(c -> {
            assertThat(c.body().path("type").asText()).isEqualTo("template");
            assertThat(c.body().path("template").path("name").asText()).isEqualTo("alerte_pharmacie");
            assertThat(c.body().path("template").path("language").path("code").asText()).isEqualTo("fr");
            // paramètre du modèle : une seule ligne (règle Meta), le texte de l'alerte y figure
            String param = c.body().path("template").path("components").path(0).path("parameters").path(0).path("text").asText();
            assertThat(param).contains("ouverte par").doesNotContain("\n");
        });
        close(assistant, opened.id());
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
        int queued = as(null, () -> ownerAlerts.alert("CASH_SESSION_OPENED", null, null, null, "Test", null, "Test", "x"));
        assertThat(queued).isZero();
        assertThat(as(null, () -> whatsapp.queue("CASH_SESSION_OPENED", OWNER_NUMBER, null, "Test", "Test", "y"))).isFalse();
    }

    @Test
    void phoneNumbersAreNormalisedForSenegal() {
        assertThat(WhatsAppService.normPhone("77 123 45 67")).isEqualTo("221771234567");
        assertThat(WhatsAppService.normPhone("+221 77 123 45 67")).isEqualTo("221771234567");
        assertThat(WhatsAppService.normPhone("00221771234567")).isEqualTo("221771234567");
        assertThat(WhatsAppService.normPhone("12")).isNull();
        assertThat(WhatsAppService.templateParam("Ligne 1\n\nLigne 2\tfin")).isEqualTo("Ligne 1 · Ligne 2 fin");
    }
}
