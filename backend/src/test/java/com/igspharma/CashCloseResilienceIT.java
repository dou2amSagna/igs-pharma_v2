package com.igspharma;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.ReadingService;
import com.igspharma.security.JwtService;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Incident du 24/12/2026 : la production tournait le code de clôture sans la migration V56 ; l'étape qui transmet au
 * titulaire les écarts des contrôles de stock vérifiés par la caisse échouait (colonne absente) et annulait toute la
 * clôture. Cette étape passe maintenant après l'enregistrement de la fermeture, à part : la caisse se ferme quoi qu'il
 * arrive, et le contrôle resté en attente est transmis à la fermeture suivante d'une caisse de la pharmacie.
 */
class CashCloseResilienceIT extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired ReadingService readings;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    /** Base du conteneur de test : la colonne de V56 est retirée le temps du test avec son super-utilisateur. */
    @Value("${spring.datasource.url}") String url;
    @Value("${spring.flyway.user}") String ownerUser;
    @Value("${spring.flyway.password}") String ownerPassword;

    private Tenant demo;
    private final Map<String, String> tokens = new HashMap<>();
    private final Map<String, UUID> ids = new HashMap<>();

    record Res(int status, JsonNode body) {
        boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        for (String username : List.of("titulaire", "caissier", "rh")) {
            as(() -> new TransactionTemplate(txManager).execute(s -> {
                var u = users.findByUsernameIgnoreCase(username).orElseThrow();
                ids.put(username, u.getId());
                tokens.put(username, TestTokens.app(jwtService, demo.getId(), demo.getCode(), u.getId(),
                        new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB))));
                return null;
            }));
        }
    }

    private <T> T as(Supplier<T> action) {
        return TenantContext.asTenant(demo.getId(), null, action::get);
    }

    private Res call(String method, String path, String who, Object body) throws Exception {
        MockHttpServletRequestBuilder rq = request(HttpMethod.valueOf(method), path).header("Authorization", tokens.get(who));
        if (body != null) {
            rq.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        MvcResult r = mvc.perform(rq).andReturn();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new Res(r.getResponse().getStatus(), text.isBlank() || !text.trim().matches("^[\\[{\"].*")
                ? json.nullNode() : json.readTree(text));
    }

    /** Caisse ouverte du compte RH (aucune autre caisse ouverte pour lui). */
    private UUID openSession(String number) {
        UUID id = UUID.randomUUID();
        as(() -> {
            jdbc.update("update cash_sessions set status = 'CLOSED', closed_at = now() where cashier_id = ? and status = 'OPEN'", ids.get("rh"));
            jdbc.update("""
                    insert into cash_sessions (id, tenant_id, number, team, cashier_id, cashier_name, status, opened_at)
                    values (?, ?, ?, 'MATIN', ?, 'Caisse incident', 'OPEN', now() - interval '2 hours')
                    """, id, demo.getId(), number, ids.get("rh"));
            return null;
        });
        return id;
    }

    private String status(UUID session) {
        return as(() -> jdbc.queryForObject("select status from cash_sessions where id = ?", String.class, session));
    }

    private boolean confirmed(String controlId) {
        return Boolean.TRUE.equals(as(() -> jdbc.queryForObject(
                "select confirmed_at is not null from stock_controls where id = ?::uuid", Boolean.class, controlId)));
    }

    private void ddl(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(url, ownerUser, ownerPassword); Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    @Test
    void closingSucceedsWhenStockControlStepFailsThenGapsAreSentAtNextClosing() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID product = as(() -> catalog.create(new CatalogDtos.ProductRequest("Incident " + tag, null, "Paracétamol", null,
                null, null, null, null, null, null, null, null, false, null, 2000L, 3000L, true, 10, "plaquette", 400L, 0, 0,
                true, Map.of(), List.of(), null)).id());
        as(() -> stock.receive(new StockDtos.ReceiptRequest(product, "L-INC-" + tag, LocalDate.now().plusYears(2), 5, 0,
                null, null, MovementType.RECEIPT, null, null)));
        UUID first = openSession("CS-INC1" + tag);

        // contrôle de stock vérifié par la caisse : 3 boîtes comptées au lieu de 5, écart en attente de la fermeture
        Res made = call("POST", "/api/v1/stock/controls", "caissier", Map.of("scope", "ALL", "sessionId", first,
                "referenceSessionId", first, "lines", List.of(Map.of("productId", product, "counted", 3))));
        assertThat(made.ok()).as(made.body().toString()).isTrue();
        String ctlId = made.body().path("id").asText();
        assertThat(made.body().path("confirmed").asBoolean()).isFalse();

        // clôture normale par le titulaire pendant que l'étape des contrôles échoue (colonne de V56 absente, comme en prod)
        List<Map<String, Object>> required = as(() -> readings.requiredAtClose()).stream()
                .map(code -> Map.<String, Object>of("typeCode", code, "value", 5)).toList();
        ddl("alter table stock_controls rename column review_session_id to review_session_id_hors_v56");
        Res closed;
        try {
            closed = call("POST", "/api/v1/cash-sessions/" + first + "/close", "titulaire", Map.of("counts", List.of(),
                    "readings", required, "differenceReason", "Test incident V56"));
        } finally {
            ddl("alter table stock_controls rename column review_session_id_hors_v56 to review_session_id");
        }
        assertThat(closed.ok()).as("la clôture ne dépend pas de l'étape des contrôles : " + closed.body()).isTrue();
        assertThat(status(first)).isEqualTo("CLOSED");
        assertThat(confirmed(ctlId)).as("transmission échouée : contrôle encore en attente").isFalse();

        // fermeture suivante d'une caisse de la pharmacie (fermeture forcée) : le contrôle en attente est transmis
        UUID second = openSession("CS-INC2" + tag);
        Res forced = call("POST", "/api/v1/cash-sessions/" + second + "/force-close", "titulaire", Map.of("reason", "Fin du test"));
        assertThat(forced.ok()).as(forced.body().toString()).isTrue();
        assertThat(status(second)).isEqualTo("CLOSED");
        assertThat(confirmed(ctlId)).as("repris à la fermeture suivante").isTrue();
        assertThat(as(() -> jdbc.queryForObject("""
                select details ->> 'session' from audit_log where action = 'STOCK_CONTROL_CONFIRMED' and entity_id = ?
                """, String.class, ctlId))).as("transmis au nom de sa propre caisse").isEqualTo(first.toString());
    }
}
