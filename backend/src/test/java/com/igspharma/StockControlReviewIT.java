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
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SellerContext;
import com.igspharma.security.JwtService;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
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
 * Corrections du 23/12 : le contrôle de stock après caisse ne modifie pas le stock ; ses écarts restent vérifiés par la
 * caisse (corriger une vente, revérifier) jusqu'à sa fermeture, puis passent au titulaire. Produits reçus en BL pendant
 * la caisse proposés au contrôle ; péremption d'un lot corrigible ; dernière péremption proposée au chargement d'un BL.
 */
class StockControlReviewIT extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired CashSessionService sessions;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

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

    private SellerContext seller(String username) {
        return as(() -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
    }

    private Res call(String method, String path, String who, Object body) throws Exception {
        MockHttpServletRequestBuilder rq = request(HttpMethod.valueOf(method), path);
        if (who != null) {
            rq.header("Authorization", tokens.get(who));
        }
        if (body != null) {
            rq.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        MvcResult r = mvc.perform(rq).andReturn();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new Res(r.getResponse().getStatus(), text.isBlank() || !text.trim().matches("^[\\[{\"].*")
                ? json.nullNode() : json.readTree(text));
    }

    /** Article de test avec un lot de {@code boxes} boîtes. */
    private UUID product(String name, int boxes) {
        UUID id = as(() -> catalog.create(new CatalogDtos.ProductRequest(name, null, "Paracétamol", null, null, null, null,
                null, null, null, null, null, false, null, 2000L, 3000L, true, 10, "plaquette", 400L, 0, 0, true, Map.of(),
                List.of(), null)).id());
        if (boxes > 0) {
            as(() -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + Math.abs(name.hashCode()),
                    LocalDate.now().plusYears(2), boxes, 0, null, null, MovementType.RECEIPT, null, null)));
        }
        return id;
    }

    private UUID batchOf(UUID productId) {
        return as(() -> jdbc.queryForObject("select id from batches where product_id = ? and not deficit order by received_at limit 1",
                UUID.class, productId));
    }

    /** Mouvement de stock d'une vente (ou de sa correction) : boîtes retirées du lot, mouvement tracé. */
    private void sold(UUID productId, int boxes, String reason, String reference) {
        as(() -> {
            UUID b = batchOf(productId);
            jdbc.update("update batches set sealed_boxes = sealed_boxes - ? where id = ?", boxes, b);
            jdbc.update("""
                    insert into stock_movements (tenant_id, product_id, batch_id, movement_type, boxes_delta, units_delta, reason,
                                                 reference_type, reference_id, created_at)
                    values (?, ?, ?, 'SALE', ?, 0, ?, 'SALE', ?, now())
                    """, demo.getId(), productId, b, -boxes, reason, reference);
            return null;
        });
    }

    private static JsonNode line(JsonNode control, UUID productId) {
        for (JsonNode l : control.path("lines")) {
            if (l.path("productId").asText().equals(productId.toString())) {
                return l;
            }
        }
        return null;
    }

    private static JsonNode gap(JsonNode rows, String lineId) {
        for (JsonNode r : rows) {
            if (r.path("lineId").asText().equals(lineId)) {
                return r;
            }
        }
        return null;
    }

    @Test
    void controlGapsReviewedAtTillThenSentToOwnerAtClosing() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID wrongSale = product("Revue A " + tag, 5);   // vente saisie sur un autre produit : corrigée à la caisse
        UUID missing = product("Revue B " + tag, 4);     // vraie perte : transmise au titulaire
        UUID received = product("Revue C " + tag, 0);    // reçu en BL pendant la caisse
        UUID session = UUID.randomUUID();
        String saleNo = "V-REV-" + tag;
        as(() -> {
            // caisse ouverte (compte RH : aucune autre caisse ouverte) avec une vente faite avant le contrôle
            jdbc.update("update cash_sessions set status = 'CLOSED', closed_at = now() where cashier_id = ? and status = 'OPEN'", ids.get("rh"));
            jdbc.update("""
                    insert into cash_sessions (id, tenant_id, number, team, cashier_id, cashier_name, status, opened_at)
                    values (?, ?, ?, 'MATIN', ?, 'Caisse revue', 'OPEN', now() - interval '3 hours')
                    """, session, demo.getId(), "CS-REV" + tag, ids.get("rh"));
            UUID sale = UUID.randomUUID();
            jdbc.update("""
                    insert into sales (id, tenant_id, number, kind, status, session_id, total, cashier_name, completed_at)
                    values (?, ?, ?, 'SALE', 'COMPLETED', ?, 6000, 'Caisse revue', now() - interval '1 hour')
                    """, sale, demo.getId(), saleNo, session);
            jdbc.update("""
                    insert into sale_lines (id, tenant_id, sale_id, line_no, product_id, label, mode, quantity, unit_price, line_total, returned_qty)
                    values (?, ?, ?, 1, ?, 'Revue B', 'BOX', 2, 3000, 6000, 0)
                    """, UUID.randomUUID(), demo.getId(), sale, missing);
            // BL validé pendant la caisse : le produit reçu est proposé au contrôle
            UUID supplier = jdbc.queryForObject("select id from suppliers where code = 'LABOREX'", UUID.class);
            UUID delivery = UUID.randomUUID();
            jdbc.update("""
                    insert into deliveries (id, tenant_id, number, supplier_id, delivered_on, status, validated_at)
                    values (?, ?, ?, ?, current_date, 'VALIDATED', now() - interval '30 minutes')
                    """, delivery, demo.getId(), "BL-REV" + tag, supplier);
            jdbc.update("""
                    insert into delivery_lines (id, tenant_id, delivery_id, line_no, product_id, quantity, free_quantity, expiry_date)
                    values (?, ?, ?, 1, ?, 6, 1, current_date + 400)
                    """, UUID.randomUUID(), demo.getId(), delivery, received);
            return null;
        });

        // produits à recompter : vendus et reçus (BL) pendant la caisse
        JsonNode products = call("GET", "/api/v1/stock/controls/sessions/" + session + "/products", "caissier", null).body();
        JsonNode got = null;
        for (JsonNode p : products) {
            if (p.path("productId").asText().equals(received.toString())) {
                got = p;
            }
        }
        assertThat(got).as("produit reçu en BL pendant la caisse").isNotNull();
        assertThat(got.path("received").asInt()).isEqualTo(7);
        assertThat(products.toString()).contains(missing.toString());

        // contrôle : 3 boîtes au lieu de 5 (A) et 2 au lieu de 4 (B) ; le stock ne bouge pas
        Res made = call("POST", "/api/v1/stock/controls", "caissier", Map.of("scope", "ALL", "sessionId", session,
                "referenceSessionId", session, "lines", List.of(Map.of("productId", wrongSale, "counted", 3),
                        Map.of("productId", missing, "counted", 2))));
        assertThat(made.ok()).isTrue();
        JsonNode ctl = made.body();
        String ctlId = ctl.path("id").asText();
        assertThat(ctl.path("confirmed").asBoolean()).as("caisse ouverte : écarts vérifiés par la caisse").isFalse();
        assertThat(ctl.path("openGaps").asInt()).isEqualTo(2);
        assertThat(ctl.path("reviewSession").asText()).contains("CS-REV" + tag);
        assertThat(as(() -> jdbc.queryForObject("select sealed_boxes from batches where id = ?", Integer.class, batchOf(wrongSale))))
                .as("le contrôle ne modifie pas le stock").isEqualTo(5);
        String lineA = line(ctl, wrongSale).path("id").asText();
        String lineB = line(ctl, missing).path("id").asText();

        // pas encore chez le titulaire : régularisation refusée, écart marqué « en vérification à la caisse »
        assertThat(call("POST", "/api/v1/stock/controls/lines/" + lineB + "/resolve", "titulaire", Map.of("action", "ADJUST")).status())
                .isEqualTo(409);
        JsonNode open = call("GET", "/api/v1/stock/controls/gaps?open=true", "titulaire", null).body();
        assertThat(gap(open, lineB).path("pending").asBoolean()).isTrue();
        // ventes des produits en écart pendant la caisse (à corriger si mal saisies)
        JsonNode sales = call("GET", "/api/v1/stock/controls/" + ctlId + "/sales", "caissier", null).body();
        assertThat(sales.toString()).contains(saleNo);
        // vente de la caisse d'un autre (compte RH) : pas « la sienne », le caissier ne la corrige pas
        for (JsonNode s : sales) {
            if (s.path("number").asText().equals(saleNo)) {
                assertThat(s.path("mine").isBoolean()).isTrue();
                assertThat(s.path("mine").asBoolean()).isFalse();
            }
        }

        // une vente normale d'A après le contrôle : la revérification sans recomptage en tient compte (écart inchangé)
        sold(wrongSale, 1, null, "V-AUTRE-" + tag);
        JsonNode r1 = call("POST", "/api/v1/stock/controls/" + ctlId + "/recheck", "caissier", Map.of()).body();
        assertThat(line(r1, wrongSale).path("resolution").isTextual()).as("écart encore ouvert").isFalse();
        assertThat(line(r1, wrongSale).path("countedQty").asDouble()).isEqualTo(2.0);
        assertThat(line(r1, wrongSale).path("firstCountedQty").asDouble()).isEqualTo(3.0);

        // la vente d'avant le contrôle est corrigée (2 boîtes d'A) : revérifiée, l'écart d'A disparaît
        sold(wrongSale, 2, "SALE_CORRECTION", saleNo + " (correction)");
        JsonNode r2 = call("POST", "/api/v1/stock/controls/" + ctlId + "/recheck", "caissier", Map.of()).body();
        assertThat(line(r2, wrongSale).path("resolution").asText()).isEqualTo("CORRECTED");
        assertThat(r2.path("openGaps").asInt()).isEqualTo(1);
        // recomptage explicite de B : toujours 2, l'écart reste
        JsonNode r3 = call("POST", "/api/v1/stock/controls/" + ctlId + "/recheck", "caissier",
                Map.of("lines", List.of(Map.of("productId", missing, "counted", 2)))).body();
        assertThat(line(r3, missing).path("resolution").isTextual()).as("écart encore ouvert").isFalse();

        // fermeture de la caisse : l'écart restant passe au titulaire (alerte), qui peut le régulariser
        SellerContext owner = seller("titulaire");
        TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false, TenantContext.ActorType.USER,
                owner.userId(), owner.name()), () -> new TransactionTemplate(txManager).execute(s ->
                sessions.forceClose(session, new CashSessionService.ForceCloseRequest(null, "Fin du test"), owner)));
        JsonNode after = call("GET", "/api/v1/stock/controls/" + ctlId, "titulaire", null).body();
        assertThat(after.path("confirmed").asBoolean()).isTrue();
        assertThat(as(() -> jdbc.queryForObject("select count(*) from audit_log where action = 'STOCK_CONTROL_CONFIRMED' and entity_id = ?",
                Integer.class, ctlId))).isEqualTo(1);
        assertThat(gap(call("GET", "/api/v1/stock/controls/gaps?open=true", "titulaire", null).body(), lineB).path("pending").asBoolean())
                .isFalse();
        assertThat(call("POST", "/api/v1/stock/controls/" + ctlId + "/recheck", "caissier", Map.of()).status())
                .as("écarts transmis : plus à la caisse de les revérifier").isEqualTo(403);
        assertThat(call("POST", "/api/v1/stock/controls/lines/" + lineB + "/resolve", "titulaire", Map.of("action", "ADJUST")).ok()).isTrue();
        assertThat(gap(call("GET", "/api/v1/stock/controls/gaps?open=false", "titulaire", null).body(), lineA).path("resolution").asText())
                .isEqualTo("CORRECTED");

        // contrôle sans caisse ouverte : écarts transmis tout de suite
        JsonNode direct = call("POST", "/api/v1/stock/controls", "titulaire", Map.of("scope", "ALL",
                "lines", List.of(Map.of("productId", received, "counted", 1)))).body();
        assertThat(direct.path("confirmed").asBoolean()).isTrue();
    }

    @Test
    void lotExpiryCorrectionAndLastExpiries() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID p = product("Péremption " + tag, 4);
        UUID none = product("Sans lot " + tag, 0);
        UUID batch = batchOf(p);
        String newDate = LocalDate.now().plusMonths(9).withDayOfMonth(15).toString();

        assertThat(call("PUT", "/api/v1/stock/batches/" + batch + "/expiry", "caissier", Map.of("expiryDate", newDate)).status())
                .isEqualTo(403);
        assertThat(call("PUT", "/api/v1/stock/batches/" + batch + "/expiry", "titulaire", Map.of("expiryDate", "1999-12-31")).status())
                .isEqualTo(400);
        Res ok = call("PUT", "/api/v1/stock/batches/" + batch + "/expiry", "titulaire",
                Map.of("expiryDate", newDate, "lotNumber", "LOT-" + tag, "reason", "Date lue sur les boîtes"));
        assertThat(ok.ok()).isTrue();
        assertThat(ok.body().path("expiryDate").asText()).isEqualTo(newDate);
        assertThat(ok.body().path("lotNumber").asText()).isEqualTo("LOT-" + tag);
        assertThat(as(() -> jdbc.queryForObject("select sealed_boxes from batches where id = ?", Integer.class, batch)))
                .as("quantités inchangées").isEqualTo(4);
        assertThat(as(() -> jdbc.queryForObject("select count(*) from audit_log where action = 'BATCH_EXPIRY_CHANGED' and entity_id = ?",
                Integer.class, batch.toString()))).isEqualTo(1);

        // dernière péremption enregistrée, proposée au chargement d'un BL (aucune pour un produit jamais reçu)
        JsonNode last = call("POST", "/api/v1/purchasing/products/last-expiries", "titulaire",
                Map.of("productIds", List.of(p, none))).body();
        assertThat(last.size()).isEqualTo(1);
        assertThat(last.get(0).path("productId").asText()).isEqualTo(p.toString());
        assertThat(last.get(0).path("lastExpiry").asText()).isEqualTo(newDate);
        assertThat(last.get(0).path("lastLot").asText()).isEqualTo("LOT-" + tag);
        assertThat(call("POST", "/api/v1/purchasing/products/last-expiries", "caissier", Map.of("productIds", List.of(p))).status())
                .isEqualTo(403);
    }
}
