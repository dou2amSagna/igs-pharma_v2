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
 * Après une session de caisse : contrôle de stock à plusieurs (compteurs sur poste et téléphone, choix explicite quand un
 * produit est déjà compté, validation unique), commande des produits vendus et BL relié à sa commande.
 */
class AfterSessionIT extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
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
        for (String username : List.of("titulaire", "caissier", "assistant", "rh")) {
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
        return send(method, path, who == null ? null : tokens.get(who), null, body);
    }

    private Res phone(String method, String path, String counterToken, Object body) throws Exception {
        return send(method, "/api/v1/public/stock-control-phone" + path, null, counterToken, body);
    }

    private Res send(String method, String path, String token, String counterToken, Object body) throws Exception {
        MockHttpServletRequestBuilder rq = request(HttpMethod.valueOf(method), path);
        if (token != null) {
            rq.header("Authorization", token);
        }
        if (counterToken != null) {
            rq.header("X-Counter-Token", counterToken);
        }
        if (body != null) {
            rq.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        MvcResult r = mvc.perform(rq).andReturn();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new Res(r.getResponse().getStatus(), text.isBlank() || !text.trim().matches("^[\\[{\"].*")
                ? json.nullNode() : json.readTree(text));
    }

    /** Article de test avec un lot de {@code boxes} boîtes (détail en plaquettes de 10). */
    private UUID product(String name, int boxes) {
        UUID id = as(() -> catalog.create(new CatalogDtos.ProductRequest(name, null, "Paracétamol", null, null, null, null,
                null, null, null, null, null, false, null, 2000L, 3000L, true, 10, "plaquette", 400L, 0, 0, true, Map.of(),
                List.of(), null)).id());
        as(() -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + Math.abs(name.hashCode()),
                LocalDate.now().plusYears(2), boxes, 0, null, null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private static JsonNode item(JsonNode live, UUID productId) {
        for (JsonNode it : live.path("items")) {
            if (it.path("productId").asText().equals(productId.toString())) {
                return it;
            }
        }
        return null;
    }

    @Test
    void stockControlWithSeveralCounters() throws Exception {
        // un seul contrôle à plusieurs ouvert par pharmacie : on part d'une situation propre
        as(() -> jdbc.update("update stock_controls set status = 'CANCELLED' where status = 'OPEN'"));
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID a = product("Compteurs A " + tag, 5);
        UUID b = product("Compteurs B " + tag, 3);

        Res open = call("POST", "/api/v1/stock/controls/open", "caissier", Map.of("scope", "ALL",
                "productIds", List.of(a, b), "counts", List.of(Map.of("productId", a, "boxes", 2, "units", 0))));
        assertThat(open.status()).isEqualTo(201);
        String id = open.body().path("id").asText();
        assertThat(open.body().path("status").asText()).isEqualTo("OPEN");
        assertThat(open.body().path("itemsCount").asInt()).isEqualTo(2);
        assertThat(open.body().path("countedCount").asInt()).isEqualTo(1);
        assertThat(call("POST", "/api/v1/stock/controls/open", "assistant", Map.of("scope", "ALL", "productIds", List.of(a))).status())
                .as("un seul contrôle à plusieurs à la fois").isEqualTo(409);
        assertThat(call("GET", "/api/v1/stock/controls/open", "assistant", null).body().toString()).contains(id);
        assertThat(call("POST", "/api/v1/stock/controls/open", "rh", Map.of("scope", "ALL", "productIds", List.of(a))).status()).isEqualTo(403);

        // téléphone ajouté par QR code
        String qr = call("POST", "/api/v1/stock/controls/" + id + "/qr", "caissier", Map.of()).body().path("token").asText();
        assertThat(phone("POST", "/join", null, Map.of("token", "faux", "name", "Awa Diop")).status()).isEqualTo(401);
        Res join = phone("POST", "/join", null, Map.of("token", qr, "name", "Awa Diop"));
        assertThat(join.ok()).isTrue();
        String awa = join.body().path("counterToken").asText();

        // déjà compté par la caisse : le téléphone doit choisir, rien ne s'additionne en silence
        Res dup = phone("POST", "/counts", awa, Map.of("productId", a, "boxes", 2, "units", 0));
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.body().path("code").asText()).isEqualTo("ALREADY_COUNTED");
        assertThat(dup.body().at("/others/0/boxes").asInt()).isEqualTo(2);
        assertThat(phone("POST", "/counts", awa, Map.of("productId", a, "boxes", 3, "units", 0, "mode", "ADD")).ok()).isTrue();
        JsonNode seen = item(phone("GET", "/state", awa, null).body(), a);
        assertThat(seen.path("counts").size()).isEqualTo(2);
        for (JsonNode k : seen.path("counts")) {
            if (!k.path("mine").asBoolean()) {
                assertThat(k.hasNonNull("boxes")).as("le téléphone ne voit pas les quantités des autres").isFalse();
                assertThat(k.path("counterName").asText()).isNotBlank();
            } else {
                assertThat(k.path("elsewhere").asBoolean()).as("boîtes rangées ailleurs").isTrue();
            }
        }
        assertThat(phone("GET", "/search?q=" + "Compteurs", awa, null).body().size()).isGreaterThanOrEqualTo(2);

        // autre poste : l'assistant compte B, la caisse remplace son comptage
        assertThat(call("POST", "/api/v1/stock/controls/" + id + "/counts", "assistant", Map.of("productId", b, "boxes", 2, "units", 5)).ok()).isTrue();
        assertThat(call("POST", "/api/v1/stock/controls/" + id + "/counts", "caissier", Map.of("productId", b, "boxes", 3, "units", 0)).status())
                .isEqualTo(409);
        assertThat(call("POST", "/api/v1/stock/controls/" + id + "/counts", "caissier",
                Map.of("productId", b, "boxes", 3, "units", 0, "mode", "REPLACE")).ok()).isTrue();
        JsonNode live = call("GET", "/api/v1/stock/controls/" + id + "/live", "titulaire", null).body();
        assertThat(item(live, b).path("counts").size()).as("comptage de l'assistant remplacé").isEqualTo(1);
        for (JsonNode k : item(live, a).path("counts")) {
            assertThat(k.hasNonNull("boxes")).as("le poste voit toutes les quantités").isTrue();
        }
        assertThat(live.path("counters").size()).isEqualTo(3);
        assertThat(phone("POST", "/finish", awa, Map.of("done", true)).ok()).isTrue();

        // validation unique : 2 + 3 boîtes de A (= 5), 3 de B (= 3) : conforme ; le téléphone est déconnecté
        Res closed = call("POST", "/api/v1/stock/controls/" + id + "/close", "caissier", Map.of());
        assertThat(closed.ok()).isTrue();
        assertThat(closed.body().path("status").asText()).isEqualTo("OK");
        assertThat(closed.body().path("lines").size()).isEqualTo(2);
        assertThat(as(() -> jdbc.queryForObject("select details::text from audit_log where entity_id = ? and action = 'STOCK_CONTROL'",
                String.class, id))).as("compteurs gardés dans l'audit").contains("Awa Diop");
        Res after = phone("GET", "/state", awa, null);
        assertThat(after.status()).isEqualTo(401);
        assertThat(after.body().path("reason").asText()).isEqualTo("CONTROL_CLOSED");
        assertThat(after.body().path("detail").asText()).contains("validé");
        assertThat(call("GET", "/api/v1/stock/controls/open", "caissier", null).body().toString()).doesNotContain(id);
        assertThat(call("POST", "/api/v1/stock/controls/" + id + "/close", "caissier", Map.of()).ok()).as("déjà validé").isFalse();

        // produits pas encore comptés : validation refusée sauf à les retirer ; puis annulation
        String second = call("POST", "/api/v1/stock/controls/open", "caissier", Map.of("scope", "SHELF", "productIds", List.of(a, b),
                "counts", List.of(Map.of("productId", a, "boxes", 1, "units", 0)))).body().path("id").asText();
        Res refused = call("POST", "/api/v1/stock/controls/" + second + "/close", "caissier", Map.of());
        assertThat(refused.status()).isEqualTo(400);
        assertThat(call("POST", "/api/v1/stock/controls/" + second + "/cancel", "caissier", Map.of()).ok()).isTrue();
        assertThat(call("GET", "/api/v1/stock/controls/open", "caissier", null).body().toString()).doesNotContain(second);
    }

    /** Fusion de deux fiches présentes dans un contrôle en cours : une seule ligne à compter, comptages additionnés par compteur. */
    @Test
    void mergingProductsInsideAnOpenControl() throws Exception {
        as(() -> jdbc.update("update stock_controls set status = 'CANCELLED' where status = 'OPEN'"));
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID keep = product("Fusion gardée " + tag, 2);
        UUID dup = product("Fusion doublon " + tag, 3);
        String id = call("POST", "/api/v1/stock/controls/open", "caissier", Map.of("scope", "ALL", "productIds", List.of(keep, dup),
                "counts", List.of(Map.of("productId", keep, "boxes", 1, "units", 0), Map.of("productId", dup, "boxes", 2, "units", 3))))
                .body().path("id").asText();
        String qr = call("POST", "/api/v1/stock/controls/" + id + "/qr", "caissier", Map.of()).body().path("token").asText();
        String phoneToken = phone("POST", "/join", null, Map.of("token", qr, "name", "Moussa Fall")).body().path("counterToken").asText();
        assertThat(phone("POST", "/counts", phoneToken, Map.of("productId", dup, "boxes", 1, "units", 0, "mode", "ADD")).ok()).isTrue();

        assertThat(call("POST", "/api/v1/catalog/products/" + keep + "/merge", "titulaire", Map.of("sourceIds", List.of(dup), "reason", "Doublon")).ok())
                .isTrue();
        JsonNode live = call("GET", "/api/v1/stock/controls/" + id + "/live", "caissier", null).body();
        assertThat(live.path("itemsCount").asInt()).isEqualTo(1);
        JsonNode it = item(live, keep);
        assertThat(it).isNotNull();
        int caisse = -1;
        int tel = -1;
        for (JsonNode k : it.path("counts")) {
            if (k.path("mine").asBoolean()) {
                caisse = k.path("boxes").asInt() * 100 + k.path("units").asInt();
            } else {
                tel = k.path("boxes").asInt();
            }
        }
        assertThat(caisse).as("1 boîte + 2 boîtes et 3 plaquettes, même compteur").isEqualTo(303);
        assertThat(tel).isEqualTo(1);
        assertThat(call("POST", "/api/v1/stock/controls/" + id + "/cancel", "caissier", Map.of()).ok()).isTrue();
    }

    @Test
    void restockOrderAndDeliveryLinkedToOrder() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID p = product("Réassort caisse " + tag, 10);
        UUID other = product("Réassort non vendu " + tag, 2);
        UUID session = UUID.randomUUID();
        UUID laborex = as(() -> jdbc.queryForObject("select id from suppliers where code = 'LABOREX'", UUID.class));
        as(() -> {
            jdbc.update("""
                    insert into cash_sessions (id, tenant_id, number, team, cashier_id, cashier_name, status, opened_at, closed_at)
                    values (?, ?, ?, 'MATIN', ?, 'Caissier matin', 'CLOSED', now() - interval '6 hours', now() + interval '1 minute')
                    """, session, demo.getId(), "CS-R" + tag, ids.get("caissier"));
            UUID sale = UUID.randomUUID();
            jdbc.update("insert into sales (id, tenant_id, kind, status, session_id, total) values (?, ?, 'SALE', 'COMPLETED', ?, 9000)",
                    sale, demo.getId(), session);
            // 3 boîtes entières et 15 plaquettes (2 boîtes ouvertes)
            jdbc.update("""
                    insert into sale_lines (id, tenant_id, sale_id, line_no, product_id, label, mode, quantity, unit_price, line_total, returned_qty)
                    values (?, ?, ?, 1, ?, 'Ligne', 'BOX', 3, 3000, 9000, 0), (?, ?, ?, 2, ?, 'Ligne', 'UNIT', 15, 400, 6000, 0)
                    """, UUID.randomUUID(), demo.getId(), sale, p, UUID.randomUUID(), demo.getId(), sale, p);
            return null;
        });

        JsonNode rs = call("GET", "/api/v1/purchasing/session/" + session + "/restock", "caissier", null).body();
        assertThat(rs.path("session").asText()).contains("CS-R" + tag);
        assertThat(rs.path("rows").size()).isEqualTo(1);
        JsonNode row = rs.path("rows").get(0);
        assertThat(row.path("soldBoxes").asInt()).isEqualTo(3);
        assertThat(row.path("soldUnits").asInt()).isEqualTo(15);
        assertThat(row.path("consumedBoxes").asInt()).as("boîtes vendues + boîtes ouvertes").isEqualTo(5);
        assertThat(row.path("proposedBoxes").asInt()).isEqualTo(5);
        assertThat(rs.path("suppliers").toString()).contains(laborex.toString());
        assertThat(call("GET", "/api/v1/purchasing/session/" + session + "/restock", "rh", null).status()).isEqualTo(403);

        // la caisse prépare le BC brouillon (pas d'envoi : il faut le droit des commandes)
        assertThat(call("POST", "/api/v1/purchasing/session/" + session + "/restock", "caissier", Map.of("orders", List.of(Map.of(
                "supplierId", laborex, "lines", List.of(Map.of("productId", other, "quantity", 1)))))).status())
                .as("produit non vendu pendant la caisse").isEqualTo(400);
        Res made = call("POST", "/api/v1/purchasing/session/" + session + "/restock", "caissier", Map.of("orders", List.of(Map.of(
                "supplierId", laborex, "lines", List.of(Map.of("productId", p, "quantity", 5, "unitPrice", 2000))))));
        assertThat(made.status()).isEqualTo(201);
        JsonNode order = made.body().get(0);
        String orderId = order.path("id").asText();
        assertThat(order.path("origin").asText()).isEqualTo("SESSION");
        assertThat(order.path("status").asText()).isEqualTo("DRAFT");
        assertThat(order.path("notes").asText()).contains("CS-R" + tag);
        JsonNode again = call("GET", "/api/v1/purchasing/session/" + session + "/restock", "caissier", null).body();
        assertThat(again.at("/rows/0/proposedBoxes").asInt()).as("déjà commandé pour cette caisse").isZero();
        assertThat(again.at("/rows/0/reason").asText()).contains("Déjà commandé");
        assertThat(again.path("orders").size()).isEqualTo(1);
        assertThat(call("POST", "/api/v1/purchasing/orders/" + orderId + "/send", "caissier", null).status()).isEqualTo(403);
        assertThat(call("POST", "/api/v1/purchasing/orders/" + orderId + "/send", "titulaire", null).ok()).isTrue();

        // BL de la caisse : la commande envoyée est attendue ; BL saisi relié à la commande (3 boîtes sur 5)
        JsonNode bl = call("GET", "/api/v1/purchasing/session/" + session + "/deliveries", "caissier", null).body();
        JsonNode awaited = null;
        for (JsonNode o : bl.path("awaited")) {
            if (o.path("id").asText().equals(orderId)) {
                awaited = o;
            }
        }
        assertThat(awaited).isNotNull();
        assertThat(awaited.path("remainingBoxes").asInt()).isEqualTo(5);
        assertThat(awaited.path("session").asText()).contains("CS-R" + tag);
        Map<String, Object> entry = new HashMap<>(Map.of("supplierId", laborex, "invoiceNumber", "BL-" + tag, "orderId", orderId,
                "lines", List.of(Map.of("productId", p, "quantity", 3, "lotNumber", "LR-" + tag,
                        "expiryDate", LocalDate.now().plusYears(2).toString(), "unitPrice", 2000))));
        assertThat(call("POST", "/api/v1/purchasing/purchases", "caissier", entry).status()).isEqualTo(403);
        Res saved = call("POST", "/api/v1/purchasing/purchases", "titulaire", entry);
        assertThat(saved.ok()).isTrue();
        JsonNode o2 = call("GET", "/api/v1/purchasing/orders/" + orderId, "titulaire", null).body();
        assertThat(o2.path("status").asText()).isEqualTo("PARTIAL");
        assertThat(o2.at("/lines/0/receivedQty").asInt()).isEqualTo(3);
        JsonNode bl2 = call("GET", "/api/v1/purchasing/session/" + session + "/deliveries", "caissier", null).body();
        boolean linked = false;
        for (JsonNode d : bl2.path("deliveries")) {
            if (d.path("reference").asText().equals("BL-" + tag)) {
                linked = d.path("orderNumber").asText().equals(order.path("number").asText());
            }
        }
        assertThat(linked).as("BL saisi pendant la caisse, relié à sa commande").isTrue();
        int remaining = -1;
        for (JsonNode o : bl2.path("awaited")) {
            if (o.path("id").asText().equals(orderId)) {
                remaining = o.path("remainingBoxes").asInt();
            }
        }
        assertThat(remaining).as("reste attendu sur la commande").isEqualTo(2);
    }
}
