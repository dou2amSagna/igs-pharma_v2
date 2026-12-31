package com.igspharma;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.CatalogDtos;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Modules repris de l'application IGS en ligne (V24 à V28), par l'API comme le front les appelle : rayon et réserve,
 * contrôles et écarts de stock, audit d'un produit, messagerie et appels, téléphones compteurs d'inventaire, bureau
 * (produits demandés, cartes, Mon espace, courrier) et audit financier. Le scénario de bout en bout
 * {@code scripts/smoke-test-parite-igs-api.mjs} rejoue les mêmes parcours sur la pile Docker.
 */
class ParityModulesIT extends IntegrationTest {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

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
        for (String username : List.of("titulaire", "caissier", "assistant", "rh", "comptable", "stagiaire")) {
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
        return send(method, "/api/v1/public/inventory-phone" + path, null, counterToken, body);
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

    /** Article de test avec un lot de {@code boxes} boîtes (et détail en plaquettes de 10). */
    private UUID product(String name, int boxes) {
        UUID id = as(() -> catalog.create(new CatalogDtos.ProductRequest(name, null, "Paracétamol", null, null, null, null,
                null, null, null, null, null, false, null, 2000L, 3000L, true, 10, "plaquette", 400L, 0, 0, true, Map.of(),
                List.of(), null)).id());
        as(() -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + Math.abs(name.hashCode()),
                LocalDate.now().plusYears(2), boxes, 0, null, null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private JsonNode shelfRow(UUID productId, String name) throws Exception {
        Res r = call("GET", "/api/v1/stock/shelf-reserve?where=all&q=" + name.substring(name.lastIndexOf(' ') + 1), "titulaire", null);
        for (JsonNode row : r.body()) {
            if (productId.toString().equals(row.path("productId").asText())) {
                return row;
            }
        }
        return null;
    }

    @Test
    void shelfReserveControlsAndProductAudit() throws Exception {
        String name = "Parité réserve " + UUID.randomUUID().toString().substring(0, 6);
        UUID pid = product(name, 6);

        Res toReserve = call("POST", "/api/v1/stock/shelf-reserve/" + pid + "/transfer", "caissier",
                Map.of("boxes", 2, "direction", "TO_RESERVE", "location", "Magasin", "source", "test", "comment", "Rangement"));
        assertThat(toReserve.ok()).as("rangement %s", toReserve).isTrue();
        assertThat(toReserve.body().at("/row/reserve").asInt()).isEqualTo(2);
        assertThat(toReserve.body().at("/row/total").asDouble()).isEqualTo(6.0);
        assertThat(call("POST", "/api/v1/stock/shelf-reserve/" + pid + "/transfer", "caissier",
                Map.of("boxes", 1, "direction", "TO_SHELF")).body().at("/row/reserve").asInt()).isEqualTo(1);
        assertThat(call("POST", "/api/v1/stock/shelf-reserve/" + pid + "/transfer", "caissier",
                Map.of("boxes", 50, "direction", "TO_RESERVE")).ok()).as("plus que le stock").isFalse();
        assertThat(call("POST", "/api/v1/stock/shelf-reserve/" + pid + "/transfer", "caissier",
                Map.of("boxes", 5, "direction", "TO_SHELF")).ok()).as("plus que la réserve").isFalse();
        assertThat(call("POST", "/api/v1/stock/shelf-reserve/bulk", "titulaire", Map.of("source", "Liste",
                "items", List.of(Map.of("productId", pid, "boxes", 1, "direction", "TO_RESERVE"))))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("PUT", "/api/v1/stock/shelf-reserve/" + pid + "/settings", "titulaire",
                Map.of("location", "Étagère B", "shelfMin", 5))).matches(Res::ok, "réponse 2xx").isNotNull();
        String today = LocalDate.now(DAKAR).toString();
        Res hist = call("GET", "/api/v1/stock/shelf-reserve/transfers?productId=" + pid + "&from=" + today + "&to=" + today, "titulaire", null);
        assertThat(hist.body().size()).isEqualTo(3);
        assertThat(call("GET", "/api/v1/stock/shelf-reserve/transfers?direction=TO_SHELF&q=" + name.substring(name.lastIndexOf(' ') + 1), "titulaire", null)
                .body().size()).isEqualTo(1);
        assertThat(call("GET", "/api/v1/stock/shelf-reserve/summary", "caissier", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/stock/shelf-reserve?where=reserve&restock=true", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/stock/shelf-reserve?where=shelf", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        JsonNode row = shelfRow(pid, name);
        assertThat(row).isNotNull();
        assertThat(row.path("reserve").asInt()).isEqualTo(2);
        assertThat(row.path("location").asText()).isEqualTo("Étagère B");

        // contrôle juste, puis écart (une boîte de moins au rayon)
        double shelf = row.path("shelf").asDouble();
        Res ok = call("POST", "/api/v1/stock/controls", "caissier", Map.of("scope", "SHELF",
                "lines", List.of(Map.of("productId", pid, "counted", shelf))));
        assertThat(ok.body().path("status").asText()).isEqualTo("OK");
        assertThat(ok.body().path("number").asText()).startsWith("CTL-");
        Res gap = call("POST", "/api/v1/stock/controls", "caissier", Map.of("scope", "SHELF",
                "lines", List.of(Map.of("productId", pid, "counted", shelf - 1))));
        assertThat(gap.body().path("status").asText()).isEqualTo("GAP");
        Res all = call("POST", "/api/v1/stock/controls", "assistant", Map.of("scope", "ALL",
                "lines", List.of(Map.of("productId", pid, "counted", 4))));
        assertThat(all.body().path("status").asText()).isEqualTo("GAP");
        assertThat(call("GET", "/api/v1/stock/controls/" + gap.body().path("id").asText(), "caissier", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/stock/controls?from=" + today + "&to=" + today, "titulaire", null).body().size()).isGreaterThanOrEqualTo(3);
        JsonNode gaps = call("GET", "/api/v1/stock/controls/gaps", "titulaire", null).body();
        String keepLine = null;
        String adjustLine = null;
        for (JsonNode g : gaps) {
            if (g.path("controlId").asText().equals(gap.body().path("id").asText())) {
                keepLine = g.path("lineId").asText();
            }
            if (g.path("controlId").asText().equals(all.body().path("id").asText())) {
                adjustLine = g.path("lineId").asText();
            }
        }
        assertThat(keepLine).isNotNull();
        assertThat(adjustLine).isNotNull();
        assertThat(call("POST", "/api/v1/stock/controls/lines/" + keepLine + "/resolve", "caissier", Map.of("action", "KEEP")).status())
                .isEqualTo(403);
        assertThat(call("POST", "/api/v1/stock/controls/lines/" + keepLine + "/resolve", "titulaire",
                Map.of("action", "KEEP", "note", "Recompté")).body().at("/lines/0/resolution").asText()).isEqualTo("KEPT");
        assertThat(call("POST", "/api/v1/stock/controls/lines/" + adjustLine + "/resolve", "titulaire",
                Map.of("action", "ADJUST", "reason", "CORRECTION", "note", "Boîtes manquantes"))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/stock/controls/lines/" + adjustLine + "/resolve", "titulaire",
                Map.of("action", "KEEP")).ok()).as("écart déjà réglé").isFalse();
        int boxesAfter = as(() -> stock.productStock(pid)).boxes();
        assertThat(boxesAfter).as("stock ajusté au comptage").isEqualTo(4);

        // audit du produit : initiale + entrées - sorties + annulations + internes = finale = stock actuel (en plaquettes)
        Res audit = call("GET", "/api/v1/stock/products/" + pid + "/audit?from=" + LocalDate.now(DAKAR).minusDays(3) + "&to=" + today, "titulaire", null);
        JsonNode a = audit.body();
        assertThat(audit.ok()).isTrue();
        assertThat(a.path("unit").asText()).isEqualTo("plaquette");
        assertThat(a.path("initial").asLong()).isZero();
        assertThat(a.path("entries").asLong()).isEqualTo(60);
        assertThat(a.path("exits").asLong()).isEqualTo(20);
        assertThat(a.path("last").asLong()).isEqualTo(40);
        assertThat(a.path("initial").asLong() + a.path("entries").asLong() - a.path("exits").asLong()
                + a.path("cancellations").asLong() + a.path("internal").asLong()).isEqualTo(a.path("last").asLong());
        JsonNode lines = a.path("lines");
        assertThat(lines.get(lines.size() - 1).path("balance").asLong()).isEqualTo(40);
        assertThat(call("GET", "/api/v1/stock/products/" + pid + "/audit", "titulaire", null).body().path("last").asLong()).isEqualTo(40);
        assertThat(call("GET", "/api/v1/stock/products/" + pid + "/audit?from=" + today + "&to=" + LocalDate.now(DAKAR).minusDays(1), "titulaire", null).status())
                .isEqualTo(400);
        assertThat(call("GET", "/api/v1/stock/products/" + UUID.randomUUID() + "/audit", "titulaire", null).status()).isEqualTo(404);
        assertThat(call("GET", "/api/v1/stock/products/" + pid + "/audit", "rh", null).status()).isEqualTo(403);
        // période avant l'entrée : rien dans la période, quantité initiale = finale = 0
        JsonNode before = call("GET", "/api/v1/stock/products/" + pid + "/audit?from=2020-01-01&to=2020-01-31", "titulaire", null).body();
        assertThat(before.path("initial").asLong()).isZero();
        assertThat(before.path("last").asLong()).isZero();
        assertThat(before.path("lines").size()).isZero();
    }

    /**
     * Régulariser sans garde-fou (cas PH-PUASZ) : un manquant plus grand que le stock restant met le stock à zéro au lieu
     * de refuser « Stock insuffisant » ; boîte entamée et surplus sans erreur ; « Régulariser tout » / « Garder tout ».
     */
    @Test
    void stockGapsResolvedWithoutGuardAndInBulk() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID gone = product("Écart vendu " + tag, 5);
        UUID half = product("Écart entamé " + tag, 4);
        UUID more = product("Écart surplus " + tag, 4);
        UUID kept = product("Écart gardé " + tag, 4);
        Res ctl = call("POST", "/api/v1/stock/controls", "caissier", Map.of("scope", "ALL", "lines", List.of(
                Map.of("productId", gone, "counted", 2), Map.of("productId", half, "counted", 2.5),
                Map.of("productId", more, "counted", 6), Map.of("productId", kept, "counted", 1))));
        assertThat(ctl.body().path("status").asText()).isEqualTo("GAP");
        String controlId = ctl.body().path("id").asText();
        // après le comptage, 4 boîtes sortent : il en reste 1, moins que le manquant de 3 (refusé avant)
        as(() -> stock.adjust(new StockDtos.AdjustmentRequest(gone, null, -4, 0, "CORRECTION", "test")));
        Map<String, String> lineOf = new HashMap<>();
        for (JsonNode g : call("GET", "/api/v1/stock/controls/gaps", "titulaire", null).body()) {
            if (g.path("controlId").asText().equals(controlId)) {
                lineOf.put(g.path("productId").asText(), g.path("lineId").asText());
            }
        }
        assertThat(lineOf).hasSize(4);
        Res one = call("POST", "/api/v1/stock/controls/lines/" + lineOf.get(gone.toString()) + "/resolve", "titulaire",
                Map.of("action", "ADJUST"));
        assertThat(one.ok()).as("régularisation sans garde-fou %s", one).isTrue();
        assertThat(as(() -> stock.productStock(gone)).totalUnits()).as("stock à zéro, jamais négatif").isZero();
        assertThat(call("POST", "/api/v1/stock/controls/lines/resolve", "caissier",
                Map.of("action", "ADJUST", "lineIds", List.of(lineOf.get(half.toString())))).status()).isEqualTo(403);
        Res all = call("POST", "/api/v1/stock/controls/lines/resolve", "titulaire", Map.of("action", "ADJUST",
                "lineIds", List.of(lineOf.get(gone.toString()), lineOf.get(half.toString()), lineOf.get(more.toString()))));
        assertThat(all.ok()).as("régulariser tout %s", all).isTrue();
        assertThat(all.body().path("adjusted").asInt()).isEqualTo(2);
        assertThat(all.body().path("skipped").asInt()).as("déjà traité").isEqualTo(1);
        assertThat(as(() -> stock.productStock(half)).totalUnits()).as("2 boîtes + 5 plaquettes").isEqualTo(25);
        assertThat(as(() -> stock.productStock(more)).totalUnits()).as("surplus rangé sur le lot").isEqualTo(60);
        Res keep = call("POST", "/api/v1/stock/controls/lines/resolve", "titulaire", Map.of("action", "KEEP",
                "lineIds", List.of(lineOf.get(kept.toString())), "note", "Erreur de comptage"));
        assertThat(keep.body().path("kept").asInt()).isEqualTo(1);
        assertThat(as(() -> stock.productStock(kept)).totalUnits()).as("stock du logiciel gardé").isEqualTo(40);
        assertThat(call("GET", "/api/v1/stock/controls/" + controlId, "titulaire", null).body().path("status").asText())
                .isEqualTo("DONE");
    }

    /**
     * Le contrôle seul ne change jamais le stock ; régulariser donne la quantité comptée (jamais logiciel + comptage),
     * même quand l'article a été compté deux fois avant que les écarts ne soient traités.
     */
    @Test
    void stockControlNeverAddsTheCountToTheStock() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID pid = product("Compté deux fois " + tag, 10);
        String first = gapLine(pid, 7);
        assertThat(as(() -> stock.productStock(pid)).boxes()).as("compter ne change pas le stock").isEqualTo(10);
        String second = gapLine(pid, 6);
        as(() -> stock.adjust(new StockDtos.AdjustmentRequest(pid, null, -1, 0, "CORRECTION", "sortie après comptage")));

        assertThat(call("POST", "/api/v1/stock/controls/lines/resolve", "titulaire", Map.of("action", "ADJUST",
                "lineIds", List.of(second, first))).ok()).isTrue();
        assertThat(as(() -> stock.productStock(pid)).boxes()).as("dernier comptage (6) moins la sortie faite depuis").isEqualTo(5);

        // sans portée précisée, le comptage porte sur le stock total ; l'écran annonce le stock obtenu
        String third = gapLine(pid, 8);
        Res kept = call("POST", "/api/v1/stock/controls/lines/" + third + "/resolve", "titulaire", Map.of("action", "KEEP"));
        assertThat(kept.ok()).isTrue();
        assertThat(as(() -> stock.productStock(pid)).boxes()).as("garder ne change rien").isEqualTo(5);
        Res ctl = call("POST", "/api/v1/stock/controls", "caissier", Map.of("lines", List.of(Map.of("productId", pid, "counted", 9))));
        assertThat(ctl.body().path("scope").asText()).isEqualTo("ALL");
        assertThat(ctl.body().at("/lines/0/stockQty").asDouble()).isEqualTo(5);
        assertThat(ctl.body().at("/lines/0/stockAfter").asDouble()).isEqualTo(9);
        assertThat(call("POST", "/api/v1/stock/controls/lines/" + ctl.body().at("/lines/0/id").asText() + "/resolve", "titulaire",
                Map.of("action", "ADJUST")).ok()).isTrue();
        assertThat(as(() -> stock.productStock(pid)).boxes()).isEqualTo(9);
    }

    private String gapLine(UUID pid, int counted) throws Exception {
        return call("POST", "/api/v1/stock/controls", "caissier", Map.of("lines", List.of(Map.of("productId", pid, "counted", counted)))).body().at("/lines/0/id").asText();
    }

    /**
     * Contrôle après vente : avant d'ouvrir, l'équipe du matin recompte les produits vendus pendant la dernière caisse
     * fermée (équipe du soir) ; ventes VISA et lignes retournées exclues ; contrôle rattaché à la caisse vérifiée.
     */
    @Test
    void stockControlAfterLastClosedSession() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID sold = product("Contrôle vendu " + tag, 6);
        UUID visa = product("Contrôle visa " + tag, 6);
        UUID returned = product("Contrôle retourné " + tag, 6);
        UUID session = UUID.randomUUID();
        as(() -> {
            jdbc.update("""
                    insert into cash_sessions (id, tenant_id, number, team, cashier_id, cashier_name, status, opened_at, closed_at)
                    values (?, ?, ?, 'SOIR', ?, 'Caissier soir', 'CLOSED', now() - interval '6 hours', now() + interval '1 minute')
                    """, session, demo.getId(), "CS-T" + tag, ids.get("caissier"));
            Object[][] sales = {{sold, "SALE", 2, 0}, {visa, "VISA", 1, 0}, {returned, "SALE", 1, 1}};
            for (Object[] s : sales) {
                UUID sale = UUID.randomUUID();
                jdbc.update("insert into sales (id, tenant_id, kind, status, session_id, total) values (?, ?, ?, 'COMPLETED', ?, 3000)",
                        sale, demo.getId(), s[1], session);
                jdbc.update("""
                        insert into sale_lines (id, tenant_id, sale_id, line_no, product_id, label, mode, quantity, unit_price,
                                                line_total, returned_qty)
                        values (?, ?, ?, 1, ?, 'Ligne', 'BOX', ?, 3000, 3000, ?)
                        """, UUID.randomUUID(), demo.getId(), sale, s[0], s[2], s[3]);
            }
            return null;
        });

        JsonNode list = call("GET", "/api/v1/stock/controls/sessions", "caissier", null).body();
        JsonNode ref = null;
        for (JsonNode s : list) {
            if (s.path("id").asText().equals(session.toString())) {
                ref = s;
            }
        }
        assertThat(ref).as("dernière caisse fermée proposée").isNotNull();
        // produits vendus (hors visas et retours) et, depuis le 23/12, reçus par BL pendant la caisse (BL d'autres tests possibles)
        assertThat(ref.path("products").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(ref.path("label").asText()).contains("CS-T" + tag).contains("Soir").contains("Caissier soir").contains("fermée le");
        JsonNode products = call("GET", "/api/v1/stock/controls/sessions/" + session + "/products", "caissier", null).body();
        JsonNode soldRow = null;
        for (JsonNode p : products) {
            assertThat(p.path("productId").asText()).as("visa et vente retournée exclus").isNotIn(visa.toString(), returned.toString());
            if (p.path("productId").asText().equals(sold.toString())) {
                soldRow = p;
            }
        }
        assertThat(soldRow).isNotNull();
        assertThat(soldRow.path("sold").asLong()).isEqualTo(2);
        assertThat(soldRow.path("received").asLong()).isZero();
        assertThat(call("GET", "/api/v1/stock/controls/sessions/" + UUID.randomUUID() + "/products", "caissier", null).status()).isEqualTo(404);
        assertThat(call("GET", "/api/v1/stock/controls/sessions", "rh", null).status()).isEqualTo(403);

        // comptage à l'aveugle : une boîte de moins que le logiciel, rattaché à la caisse vérifiée
        double shelf = shelfRow(sold, "Contrôle vendu " + tag).path("shelf").asDouble();
        Res gap = call("POST", "/api/v1/stock/controls", "caissier", Map.of("scope", "SHELF", "referenceSessionId", session.toString(),
                "lines", List.of(Map.of("productId", sold, "counted", shelf - 1))));
        assertThat(gap.body().path("status").asText()).isEqualTo("GAP");
        assertThat(gap.body().path("referenceSessionId").asText()).isEqualTo(session.toString());
        assertThat(gap.body().path("referenceSession").asText()).startsWith("caisse CS-T" + tag);
        boolean listed = false;
        for (JsonNode g : call("GET", "/api/v1/stock/controls/gaps", "titulaire", null).body()) {
            if (g.path("controlId").asText().equals(gap.body().path("id").asText())) {
                listed = g.path("referenceSession").asText().startsWith("caisse CS-T" + tag);
            }
        }
        assertThat(listed).as("écart avec la caisse vérifiée").isTrue();
        assertThat(call("POST", "/api/v1/stock/controls", "caissier", Map.of("scope", "SHELF", "referenceSessionId", UUID.randomUUID().toString(),
                "lines", List.of(Map.of("productId", sold, "counted", shelf)))).status()).isEqualTo(404);
    }

    @Test
    void messagingAndCalls() throws Exception {
        UUID owner = ids.get("titulaire");
        UUID cashier = ids.get("caissier");
        UUID assistant = ids.get("assistant");
        assertThat(call("GET", "/api/v1/chat/contacts", "caissier", null).body().size()).isGreaterThanOrEqualTo(3);
        assertThat(call("GET", "/api/v1/chat/ice", "caissier", null).body().path("iceServers").isArray()).isTrue();
        String ticket = call("POST", "/api/v1/chat/stream-ticket", "titulaire", null).body().path("ticket").asText();
        assertThat(ticket).isNotBlank();
        assertThat(send("GET", "/api/v1/public/chat/events?k=bad-" + ticket, null, null, null).ok()).isFalse();

        JsonNode direct = call("POST", "/api/v1/chat/direct/" + owner, "caissier", null).body();
        assertThat(call("POST", "/api/v1/chat/direct/" + owner, "caissier", null).body().path("id").asText())
                .as("une seule conversation directe").isEqualTo(direct.path("id").asText());
        assertThat(call("POST", "/api/v1/chat/direct/" + cashier, "caissier", null).ok()).as("avec soi-même").isFalse();
        String thread = direct.path("id").asText();
        Res sent = call("POST", "/api/v1/chat/threads/" + thread + "/messages", "caissier", Map.of("kind", "TEXT", "body", "Bonjour, rupture de Doliprane"));
        assertThat(sent.ok()).isTrue();
        assertThat(call("POST", "/api/v1/chat/threads/" + thread + "/messages", "caissier", Map.of("kind", "TEXT", "body", " ")).ok())
                .as("message vide").isFalse();
        assertThat(call("GET", "/api/v1/chat/unread", "titulaire", null).body().path("unread").asInt()).isGreaterThanOrEqualTo(1);
        Res reply = call("POST", "/api/v1/chat/threads/" + thread + "/messages", "titulaire",
                Map.of("kind", "TEXT", "body", "Je commande", "replyTo", sent.body().path("id").asText()));
        assertThat(reply.ok()).isTrue();
        assertThat(call("GET", "/api/v1/chat/unread", "titulaire", null).body().path("unread").asInt()).as("répondre vaut lecture").isZero();
        assertThat(call("GET", "/api/v1/chat/threads", "titulaire", null).body().size()).isGreaterThanOrEqualTo(1);
        assertThat(call("GET", "/api/v1/chat/threads/" + thread + "/messages?limit=10", "titulaire", null).body().size()).isGreaterThanOrEqualTo(2);
        assertThat(call("POST", "/api/v1/chat/threads/" + thread + "/read", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/threads/" + thread + "/typing", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/chat/threads/" + thread, "titulaire", null).body().path("unread").asInt()).isZero();
        assertThat(call("POST", "/api/v1/chat/threads/" + thread + "/mute?muted=true", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/threads/" + thread + "/mute?muted=false", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/chat/threads/" + thread + "/messages", "comptable", null).ok()).as("non-membre").isFalse();
        assertThat(call("DELETE", "/api/v1/chat/messages/" + sent.body().path("id").asText(), "titulaire", null).ok())
                .as("message d'un autre").isFalse();
        assertThat(call("DELETE", "/api/v1/chat/messages/" + sent.body().path("id").asText(), "caissier", null)).matches(Res::ok, "réponse 2xx").isNotNull();

        // groupe : création, renommage, ajout / retrait, message, départ
        JsonNode group = call("POST", "/api/v1/chat/groups", "titulaire", Map.of("title", "Équipe du matin",
                "members", List.of(cashier, assistant))).body();
        String gid = group.path("id").asText();
        assertThat(group.path("members").size()).isEqualTo(3);
        assertThat(call("PUT", "/api/v1/chat/groups/" + gid, "titulaire", Map.of("title", "Équipe matin",
                "add", List.of(ids.get("stagiaire")), "remove", List.of(cashier))).body().path("members").size()).isEqualTo(3);
        assertThat(call("POST", "/api/v1/chat/threads/" + gid + "/messages", "assistant", Map.of("kind", "TEXT", "body", "Présent"))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/chat/threads/" + gid + "/messages", "caissier", null).ok()).as("retiré du groupe").isFalse();
        assertThat(call("POST", "/api/v1/chat/threads/" + gid + "/leave", "assistant", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/threads/" + gid + "/messages", "assistant", Map.of("kind", "TEXT", "body", "x")).ok()).isFalse();

        // appel vidéo : sonnerie, décroché, offre relayée, signal vers un étranger refusé, raccroché
        Res started = call("POST", "/api/v1/chat/calls", "caissier", Map.of("threadId", thread, "video", true));
        assertThat(started.ok()).as("appel %s", started).isTrue();
        String callId = started.body().path("id").asText();
        assertThat(call("GET", "/api/v1/chat/calls", "titulaire", null).body().size()).isGreaterThanOrEqualTo(1);
        assertThat(call("POST", "/api/v1/chat/calls/" + callId + "/signal", "titulaire", Map.of("type", "accept"))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/calls/" + callId + "/signal", "caissier", Map.of("type", "offer", "to", owner,
                "payload", Map.of("type", "offer", "sdp", "v=0")))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/calls/" + callId + "/signal", "titulaire", Map.of("type", "answer", "to", cashier,
                "payload", Map.of("type", "answer", "sdp", "v=0")))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/calls/" + callId + "/signal", "caissier", Map.of("type", "ice", "to", owner,
                "payload", Map.of("candidate", "candidate:1")))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/calls/" + callId + "/signal", "caissier", Map.of("type", "media", "to", owner,
                "payload", Map.of("muted", true)))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/calls/" + callId + "/signal", "caissier", Map.of("type", "offer", "to", UUID.randomUUID(),
                "payload", Map.of())).ok()).isFalse();
        assertThat(call("POST", "/api/v1/chat/calls/" + callId + "/signal", "comptable", Map.of("type", "accept")).ok()).isFalse();
        assertThat(call("POST", "/api/v1/chat/calls/" + callId + "/signal", "caissier", Map.of("type", "hangup"))).matches(Res::ok, "réponse 2xx").isNotNull();
        // second appel refusé par le destinataire
        String call2 = call("POST", "/api/v1/chat/calls", "titulaire", Map.of("threadId", thread, "video", false)).body().path("id").asText();
        assertThat(call("POST", "/api/v1/chat/calls/" + call2 + "/signal", "caissier", Map.of("type", "reject"))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/calls", "comptable", Map.of("threadId", thread, "video", false)).ok()).isFalse();
        JsonNode log = call("GET", "/api/v1/chat/threads/" + thread + "/messages", "caissier", null).body();
        assertThat(log.toString()).as("journal des appels dans la conversation").contains("CALL");
        // quitter une conversation directe la retire de la liste
        assertThat(call("POST", "/api/v1/chat/threads/" + thread + "/leave", "caissier", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/chat/threads/" + thread + "/messages", "caissier", Map.of("kind", "TEXT", "body", "x")).ok()).isFalse();
    }

    @Test
    void inventoryPhonesCountTogether() throws Exception {
        String name = "Parité inventaire " + UUID.randomUUID().toString().substring(0, 6);
        UUID pid = product(name, 3);
        Res inv = call("POST", "/api/v1/inventories", "titulaire", Map.of("name", name, "location", "SALES_FLOOR", "scope", "PARTIAL"));
        assertThat(inv.status()).isEqualTo(201);
        String invId = inv.body().path("id").asText();
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/phone-session", "titulaire", null).ok()).as("avant le démarrage").isFalse();
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/start", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        Res qr = call("POST", "/api/v1/inventories/" + invId + "/phone-session", "titulaire", null);
        assertThat(qr.ok()).isTrue();
        String qrToken = qr.body().path("token").asText();

        assertThat(phone("POST", "/join", null, Map.of("token", qrToken, "name", "A")).status()).isEqualTo(400);
        assertThat(phone("POST", "/join", null, Map.of("token", "faux", "name", "Intrus")).status()).isEqualTo(401);
        String t1 = phone("POST", "/join", null, Map.of("token", qrToken, "name", "Compteur 1")).body().path("counterToken").asText();
        String t2 = phone("POST", "/join", null, Map.of("token", qrToken, "name", "Compteur 2")).body().path("counterToken").asText();
        assertThat(t1).isNotBlank().isNotEqualTo(t2);
        assertThat(phone("GET", "/state", null, null).status()).isEqualTo(401);

        JsonNode items = phone("GET", "/catalog", t1, null).body().path("items");
        JsonNode item = null;
        for (JsonNode it : items) {
            if (it.path("itemId").asText().startsWith(pid.toString())) {
                item = it;
            }
        }
        assertThat(item).as("article de test dans le catalogue du téléphone").isNotNull();
        String itemId = item.path("itemId").asText();
        assertThat(phone("POST", "/entries", t1, Map.of("itemId", itemId, "qty", 2, "clientKey", "k1")).ok()).isTrue();
        assertThat(phone("POST", "/entries", t1, Map.of("itemId", itemId, "qty", 2, "clientKey", "k1")).ok()).isTrue();
        assertThat(phone("POST", "/entries", t2, Map.of("itemId", itemId, "qty", 1.5, "clientKey", "k1")).ok()).isTrue();
        assertThat(phone("POST", "/entries", t2, Map.of("itemId", "pas-un-article", "qty", 1, "clientKey", "k2")).ok()).isFalse();
        assertThat(phone("POST", "/entries", t2, Map.of("itemId", itemId, "qty", -1, "clientKey", "k3")).ok()).isFalse();
        // alerte « déjà compté » : le téléphone voit les comptages de l'article, les siens marqués
        JsonNode already = phone("GET", "/product-counts?productId=" + pid, t1, null).body().path("counts");
        assertThat(already.size()).isEqualTo(2);
        assertThat(already.at("/0/Mine").asBoolean()).isTrue();
        assertThat(already.at("/1/Mine").asBoolean()).isFalse();
        // la même personne qui rouvre le lien (casse et espaces différents) retrouve ses comptages
        Res again = phone("POST", "/join", null, Map.of("token", qrToken, "name", "  compteur   1 "));
        assertThat(again.body().path("alreadyCounted").asInt()).isEqualTo(1);
        assertThat(phone("GET", "/state", again.body().path("counterToken").asText(), null).body().path("mine").size()).isEqualTo(1);
        JsonNode st1 = phone("GET", "/state", t1, null).body();
        assertThat(st1.path("mine").size()).as("renvoi idempotent").isEqualTo(1);
        assertThat(st1.path("counted").toString()).contains(pid.toString());
        // lot compté par deux personnes : les autres téléphones voient qui l'a compté (pas de recomptage en double)
        assertThat(st1.path("countedBy").path(itemId).asText()).contains("Compteur 1").contains("Compteur 2");
        String entryId = st1.at("/mine/0/EntryID").asText();
        assertThat(phone("PUT", "/entries/" + entryId, t1, Map.of("qty", 3, "mode", "correct")).ok()).isTrue();
        assertThat(phone("PUT", "/entries/" + entryId, t1, Map.of("qty", 1, "mode", "recount")).ok()).isTrue();
        assertThat(phone("PUT", "/entries/" + entryId, t2, Map.of("qty", 1, "mode", "correct")).ok()).as("saisie d'un autre").isFalse();
        assertThat(phone("POST", "/lots", t1, Map.of("productId", pid, "lotNo", "NOUVEAU-1", "expiryDate", LocalDate.now().plusYears(1).toString())).ok()).isTrue();
        assertThat(phone("POST", "/unknowns", t2, Map.of("name", "Produit inconnu", "barcode", "9990001112223", "qty", 1)).ok()).isTrue();
        assertThat(phone("POST", "/unknowns", t2, Map.of("name", " ", "qty", 1)).status()).as("ni nom ni code-barres").isEqualTo(400);
        assertThat(phone("POST", "/current", t2, Map.of("label", name)).ok()).isTrue();
        assertThat(phone("POST", "/sale-answer", t2, null).ok()).isTrue();

        JsonNode phones = call("GET", "/api/v1/inventories/" + invId + "/phones", "titulaire", null).body();
        assertThat(phones.path("qrActive").asBoolean()).isTrue();
        assertThat(phones.path("counters").size()).as("deux compteurs, dont un reconnecté").isEqualTo(3);
        String unk = phones.at("/unknowns/0/UnkID").asText();
        String c2 = null;
        for (JsonNode c : phones.path("counters")) {
            if ("Compteur 2".equals(c.path("Name").asText())) {
                c2 = c.path("CounterID").asText();
            }
        }
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/unknowns/" + unk, "titulaire",
                Map.of("action", "link", "productId", pid))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/unknowns/" + unk, "titulaire", Map.of("action", "dismiss")).ok())
                .as("déjà relié à un article").isFalse();
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/unknowns/" + unk, "titulaire", Map.of("action", "create")).ok()).isFalse();
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/unknowns", "assistant",
                Map.of("name", "Inconnu poste", "barcode", "123", "qty", 2))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/counters/self", "assistant", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/counters/" + c2 + "/part", "titulaire",
                Map.of("zones", List.of("R1"), "rangeFrom", "A", "rangeTo", "M"))).matches(Res::ok, "réponse 2xx").isNotNull();
        String countId = call("GET", "/api/v1/inventories/" + invId + "/counts", "titulaire", null).body().at("/0/id").asText();
        if (!countId.isBlank()) {
            assertThat(call("PUT", "/api/v1/inventories/" + invId + "/counts/" + countId, "titulaire",
                    Map.of("qty", 2, "mode", "correct"))).matches(Res::ok, "réponse 2xx").isNotNull();
        }
        assertThat(phone("POST", "/finish", t2, Map.of("done", true)).ok()).isTrue();
        assertThat(call("DELETE", "/api/v1/inventories/" + invId + "/counters/" + c2, "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(phone("GET", "/state", t2, null).status()).as("téléphone déconnecté").isEqualTo(401);
        assertThat(call("DELETE", "/api/v1/inventories/" + invId + "/phone-session", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(phone("POST", "/join", null, Map.of("token", qrToken, "name", "Compteur 3")).status()).isEqualTo(401);
        assertThat(phone("GET", "/state", t1, null).ok()).as("déjà relié : continue").isTrue();
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/phones/disconnect", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(phone("GET", "/state", t1, null).status()).isEqualTo(401);
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/cancel", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
    }

    @Test
    void inventoryPhoneCountsExpiryAndStaysConnectedUntilValidation() throws Exception {
        String name = "Parité péremption " + UUID.randomUUID().toString().substring(0, 6);
        UUID pid = product(name, 3);
        Res inv = call("POST", "/api/v1/inventories", "titulaire", Map.of("name", name, "location", "SALES_FLOOR", "scope", "PARTIAL"));
        String invId = inv.body().path("id").asText();
        assertThat(inv.body().path("defaultExpiry").asText()).as("péremption proposée par défaut").isNotBlank();
        assertThat(call("PUT", "/api/v1/inventories/" + invId + "/default-expiry", "titulaire",
                Map.of("defaultExpiry", "2028-12-31")).body().path("defaultExpiry").asText()).isEqualTo("2028-12-31");
        assertThat(call("PUT", "/api/v1/inventories/" + invId + "/default-expiry", "caissier",
                Map.of("defaultExpiry", "2028-12-31")).status()).isEqualTo(403);
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/start", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        String qrToken = call("POST", "/api/v1/inventories/" + invId + "/phone-session", "titulaire", null).body().path("token").asText();
        String t1 = phone("POST", "/join", null, Map.of("token", qrToken, "name", "Compteur péremption")).body().path("counterToken").asText();
        assertThat(phone("GET", "/state", t1, null).body().at("/inventory/DefaultExpiry").asText()).isEqualTo("2028-12-31");
        String itemId = null;
        for (JsonNode it : phone("GET", "/catalog", t1, null).body().path("items")) {
            if (it.path("itemId").asText().startsWith(pid.toString())) {
                itemId = it.path("itemId").asText();
            }
        }
        assertThat(itemId).isNotNull();

        // péremption lue sur la boîte : mois seul (fin du mois) ou date complète ; une saisie illisible est refusée
        assertThat(phone("POST", "/entries", t1, Map.of("itemId", itemId, "qty", 1, "clientKey", "e1", "expiryDate", "2027-05")).ok()).isTrue();
        assertThat(phone("POST", "/entries", t1, Map.of("itemId", itemId, "qty", 1, "clientKey", "e2", "expiryDate", "31/05/2027")).status()).isEqualTo(400);
        JsonNode mine = phone("GET", "/state", t1, null).body().path("mine");
        assertThat(mine.size()).isEqualTo(1);
        assertThat(mine.at("/0/ExpiryDate").asText()).isEqualTo("2027-05-31");
        String entryId = mine.at("/0/EntryID").asText();

        // comptage terminé : il corrige encore (quantité et péremption), reprend et compte d'autres boîtes
        assertThat(phone("POST", "/finish", t1, Map.of("done", true)).ok()).isTrue();
        assertThat(phone("GET", "/state", t1, null).body().at("/counter/finished").asBoolean()).isTrue();
        assertThat(phone("PUT", "/entries/" + entryId, t1, Map.of("qty", 3, "mode", "correct", "expiryDate", "2027-06-30")).ok()).isTrue();
        assertThat(phone("POST", "/finish", t1, Map.of("done", false)).ok()).isTrue();
        assertThat(phone("POST", "/entries", t1, Map.of("itemId", itemId, "qty", 1, "clientKey", "e3", "expiryDate", "2027-06-30")).ok()).isTrue();
        assertThat(phone("GET", "/state", t1, null).body().at("/mine/1/ExpiryDate").asText()).isEqualTo("2027-06-30");

        // même compteur, même lot, même date, deux quantités : signalé, la validation attend une confirmation
        JsonNode dups = call("GET", "/api/v1/inventories/" + invId + "/duplicates", "titulaire", null).body();
        assertThat(dups.size()).isEqualTo(1);
        assertThat(dups.at("/0/kind").asText()).isEqualTo("SAME_PLACE");
        Res refused = call("POST", "/api/v1/inventories/" + invId + "/close", "titulaire", null);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.body().path("code").asText()).isEqualTo("INVENTORY_DUPLICATES");
        // validation sur l'ordinateur : le téléphone est déconnecté, le QR code ne relie plus personne
        assertThat(call("POST", "/api/v1/inventories/" + invId + "/close", "titulaire", Map.of("confirmDuplicates", true)))
                .matches(Res::ok, "réponse 2xx").isNotNull();
        Res after = phone("GET", "/state", t1, null);
        assertThat(after.status()).isEqualTo(401);
        assertThat(after.body().path("reason").asText()).isEqualTo("INVENTORY_CLOSED");
        assertThat(phone("POST", "/join", null, Map.of("token", qrToken, "name", "Retardataire")).status()).isEqualTo(401);
        // le lot (daté dans 2 ans) prend la date lue sur les boîtes : 4 boîtes de juin 2027
        var lots = as(() -> stock.productStock(pid)).batches();
        assertThat(lots).hasSize(1);
        assertThat(lots.getFirst().expiryDate()).isEqualTo(LocalDate.of(2027, 6, 30));
        assertThat(lots.getFirst().sealedBoxes()).isEqualTo(4);
    }

    @Test
    void officeDeskMailAndFinancialAudit() throws Exception {
        // produits demandés
        Res pr = call("POST", "/api/v1/product-requests", "caissier", Map.of("productName", "Produit demandé", "qty", 2,
                "customer", "Client", "phone", "771234567", "note", "Ordonnance"));
        assertThat(pr.body().path("status").asText()).isEqualTo("OPEN");
        String prId = pr.body().path("id").asText();
        assertThat(call("GET", "/api/v1/product-requests", "titulaire", null).body().toString()).contains(prId);
        assertThat(call("GET", "/api/v1/product-requests?status=OPEN&q=Produit", "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("PUT", "/api/v1/product-requests/" + prId, "titulaire", Map.of("status", "ORDERED", "note", "Commandé"))
                .body().path("status").asText()).isEqualTo("ORDERED");
        assertThat(call("PUT", "/api/v1/product-requests/" + prId, "titulaire", Map.of("status", "DONE"))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("POST", "/api/v1/product-requests", "comptable", Map.of("productName", "x")).status()).isEqualTo(403);
        assertThat(call("POST", "/api/v1/product-requests", "caissier", Map.of("qty", 1)).ok()).as("sans produit").isFalse();

        // cartes de visite
        assertThat(call("GET", "/api/v1/cards", "caissier", null).body().size()).isGreaterThanOrEqualTo(3);
        assertThat(call("PUT", "/api/v1/cards/me", "caissier", Map.of("theme", "emeraude", "title", "Caissière", "showPhone", true))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/cards/me", "caissier", null).body().at("/data/title").asText()).isEqualTo("Caissière");
        assertThat(call("PUT", "/api/v1/cards/" + ids.get("titulaire"), "caissier", Map.of("theme", "x")).status()).isEqualTo(403);
        assertThat(call("PUT", "/api/v1/cards/" + ids.get("caissier"), "rh", Map.of("theme", "nuit", "title", "Caisse principale"))).matches(Res::ok, "réponse 2xx").isNotNull();

        // Mon espace et bureau RH
        assertThat(call("GET", "/api/v1/me/desk/profile", "stagiaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        Long staffRecord = as(() -> jdbc.queryForObject("select count(*) from employees where user_id = ?", Long.class, ids.get("stagiaire")));
        Res contact = call("PUT", "/api/v1/me/desk/contact", "stagiaire", Map.of("phone", "770000099", "email", "stagiaire@example.com"));
        if (staffRecord != null && staffRecord > 0) {
            assertThat(contact.ok()).as("%s", contact).isTrue();
        } else {
            assertThat(contact.status()).isEqualTo(400);
            assertThat(contact.body().toString()).contains("fiche du personnel");
        }
        assertThat(call("PUT", "/api/v1/me/desk/contact", "stagiaire", Map.of("email", "pas-un-email")).status()).isEqualTo(400);
        Res req = call("POST", "/api/v1/me/desk/requests", "stagiaire", Map.of("type", "ATTESTATION", "body", "Attestation de stage"));
        assertThat(req.ok()).isTrue();
        String reqId = req.body().path("id").asText();
        assertThat(call("GET", "/api/v1/staff-desk/requests", "rh", null).body().toString()).contains(reqId);
        assertThat(call("GET", "/api/v1/staff-desk/requests?status=OPEN", "rh", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/staff-desk/requests", "caissier", null).status()).isEqualTo(403);
        assertThat(call("PUT", "/api/v1/staff-desk/requests/" + reqId, "rh", Map.of("status", "DONE", "reply", "Prête"))).matches(Res::ok, "réponse 2xx").isNotNull();
        JsonNode mine = call("GET", "/api/v1/me/desk/requests", "stagiaire", null).body();
        assertThat(mine.toString()).contains("Prête");
        assertThat(call("PUT", "/api/v1/me/desk/requests/" + reqId + "/seen", "stagiaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("PUT", "/api/v1/me/desk/requests/" + reqId + "/seen", "caissier", null).ok()).as("demande d'un autre").isFalse();
        String today = LocalDate.now(DAKAR).toString();
        Res note = call("POST", "/api/v1/staff-desk/notes", "rh", Map.of("title", "Note de service", "body", "Inventaire samedi",
                "level", "warning", "startsOn", today));
        assertThat(note.ok()).isTrue();
        String noteId = note.body().path("id").asText();
        assertThat(call("GET", "/api/v1/me/desk/notes", "stagiaire", null).body().toString()).contains("Note de service");
        assertThat(call("PUT", "/api/v1/staff-desk/notes/" + noteId, "rh", Map.of("title", "Note modifiée", "body", "Inventaire dimanche",
                "level", "info", "startsOn", today, "endsOn", today))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/staff-desk/notes", "rh", null).body().toString()).contains("Note modifiée");
        assertThat(call("DELETE", "/api/v1/staff-desk/notes/" + noteId, "rh", null)).matches(Res::ok, "réponse 2xx").isNotNull();

        // registre du courrier
        Res mail = call("POST", "/api/v1/mail-register", "titulaire", Map.of("direction", "IN", "correspondent", "Direction de la Pharmacie",
                "subject", "Inspection", "reference", "DPM/1", "dueDate", LocalDate.now(DAKAR).minusDays(3).toString(), "channel", "Courrier"));
        assertThat(mail.ok()).isTrue();
        assertThat(mail.body().path("number").asText()).isNotBlank();
        Res out = call("POST", "/api/v1/mail-register", "titulaire", Map.of("direction", "OUT", "correspondent", "Grossiste", "subject", "Réclamation"));
        assertThat(out.body().path("number").asText()).isNotEqualTo(mail.body().path("number").asText());
        JsonNode mails = call("GET", "/api/v1/mail-register?direction=IN&q=Inspection", "titulaire", null).body();
        assertThat(mails.toString()).contains("\"late\":true");
        String mailId = mail.body().path("id").asText();
        assertThat(call("PUT", "/api/v1/mail-register/" + mailId, "titulaire", Map.of("direction", "IN", "correspondent", "Direction de la Pharmacie",
                "subject", "Inspection", "status", "DONE")).body().path("status").asText()).isEqualTo("DONE");
        assertThat(call("GET", "/api/v1/mail-register", "caissier", null).status()).isEqualTo(403);
        assertThat(call("DELETE", "/api/v1/mail-register/" + mailId, "comptable", null).status()).isEqualTo(403);
        assertThat(call("DELETE", "/api/v1/mail-register/" + mailId, "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("DELETE", "/api/v1/mail-register/" + out.body().path("id").asText(), "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();

        // numérotation des factures
        Res nums = call("POST", "/api/v1/documents/numbers", "titulaire", Map.of("type", "FAC", "count", 2));
        assertThat(nums.ok()).isTrue();
        assertThat(call("POST", "/api/v1/documents/numbers", "titulaire", Map.of("type", "XYZ", "count", 1)).status()).isEqualTo(400);

        // audit financier : note, vérification commentée puis annulée, refus au caissier
        String month = YearMonth.now(DAKAR).toString();
        JsonNode report = call("GET", "/api/v1/financial-audit?month=" + month, "comptable", null).body();
        assertThat(report.path("score").asInt()).isBetween(0, 100);
        assertThat(report.path("checks").size()).isGreaterThan(0);
        String checkId = report.at("/checks/0/id").asText();
        assertThat(call("POST", "/api/v1/financial-audit/reviews", "comptable", Map.of("month", month, "checkId", checkId, "note", "Vu"))).matches(Res::ok, "réponse 2xx").isNotNull();
        JsonNode again = call("GET", "/api/v1/financial-audit?month=" + month, "comptable", null).body();
        boolean reviewed = false;
        for (JsonNode c : again.path("checks")) {
            reviewed |= checkId.equals(c.path("id").asText()) && "Vu".equals(c.at("/review/note").asText());
        }
        assertThat(reviewed).isTrue();
        assertThat(call("POST", "/api/v1/financial-audit/reviews", "comptable", Map.of("month", month, "checkId", checkId, "undo", true))).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/financial-audit?month=" + YearMonth.now(DAKAR).minusMonths(1), "titulaire", null)).matches(Res::ok, "réponse 2xx").isNotNull();
        assertThat(call("GET", "/api/v1/financial-audit", "caissier", null).status()).isEqualTo(403);
        assertThat(call("POST", "/api/v1/financial-audit/reviews", "comptable", Map.of("month", "2026-13x", "checkId", checkId)).status()).isEqualTo(400);
    }

    @Test
    void officeDocumentsAndPharmaMlRespectRights() throws Exception {
        // position : lue par toute l'équipe, changée par le pharmacien ; version obligatoire pour ne rien écraser
        Res pos = call("GET", "/api/v1/office/documents/position", "caissier", null);
        assertThat(pos.status()).isEqualTo(200);
        int v = pos.body().path("version").asInt();
        assertThat(call("PUT", "/api/v1/office/documents/position", "caissier",
                Map.of("data", Map.of("lat", 14.69), "version", v)).status()).isEqualTo(403);
        Res saved = call("PUT", "/api/v1/office/documents/position", "titulaire", Map.of("data", Map.of("lat", 14.69, "lng", -17.44), "version", v));
        assertThat(saved.status()).isEqualTo(200);
        assertThat(saved.body().path("version").asInt()).isEqualTo(v + 1);
        assertThat(saved.body().path("data").path("lng").asDouble()).isEqualTo(-17.44);
        assertThat(call("PUT", "/api/v1/office/documents/position", "titulaire", Map.of("data", Map.of("lat", 1), "version", v)).status())
                .isEqualTo(409);
        assertThat(call("GET", "/api/v1/office/documents/inconnu", "titulaire", null).status()).isEqualTo(404);
        // signature : réservée à ceux qui signent ; secrets Pharma ML : jamais par l'API documents
        assertThat(call("GET", "/api/v1/office/documents/signature", "caissier", null).status()).isEqualTo(403);
        assertThat(call("GET", "/api/v1/office/documents/signature", "titulaire", null).status()).isEqualTo(200);
        // le pharmacien assistant appose la signature mais ne la remplace pas (titulaire seul)
        Res sig = call("GET", "/api/v1/office/documents/signature", "assistant", null);
        assertThat(sig.status()).isEqualTo(200);
        assertThat(call("PUT", "/api/v1/office/documents/signature", "assistant",
                Map.of("data", Map.of("sign", Map.of("data", "x")), "version", sig.body().path("version").asInt())).status()).isEqualTo(403);
        assertThat(call("PUT", "/api/v1/office/documents/letterhead", "assistant", Map.of("data", Map.of("model", "moderne"), "version", 0)).status())
                .isEqualTo(200);
        assertThat(call("GET", "/api/v1/office/documents/pharmaml_secrets", "titulaire", null).status()).isEqualTo(403);
        assertThat(call("PUT", "/api/v1/office/documents/pharmaml_secrets", "titulaire", Map.of("data", Map.of())).status()).isEqualTo(403);

        // Pharma ML : mot de passe chiffré, jamais renvoyé ; adresse interne refusée
        String secret = "pml-" + UUID.randomUUID();
        UUID laborex = as(() -> jdbc.queryForObject("select id from suppliers where code = 'LABOREX'", UUID.class));
        Res cfg = call("PUT", "/api/v1/pharmaml/config/" + laborex, "titulaire", Map.of("pwd", secret, "key", "k-" + secret));
        assertThat(cfg.status()).isEqualTo(200);
        assertThat(cfg.body().path(laborex.toString()).path("hasPwd").asBoolean()).isTrue();
        assertThat(call("PUT", "/api/v1/pharmaml/config/" + UUID.randomUUID(), "titulaire", Map.of("pwd", "x")).status()).isEqualTo(404);
        assertThat(cfg.body().toString()).doesNotContain(secret);
        assertThat(as(() -> jdbc.queryForObject("select data::text from office_documents where kind = 'pharmaml_secrets'", String.class)))
                .doesNotContain(secret);
        assertThat(call("GET", "/api/v1/pharmaml/config", "caissier", null).status()).isEqualTo(403);
        // codes des articles chez le répartiteur (appris des BL) : acheteurs seulement, fournisseur de la pharmacie
        assertThat(call("GET", "/api/v1/pharmaml/codes?supplierId=" + laborex, "titulaire", null).status()).isEqualTo(200);
        assertThat(call("GET", "/api/v1/pharmaml/codes?supplierId=" + UUID.randomUUID(), "titulaire", null).status()).isEqualTo(404);
        assertThat(call("GET", "/api/v1/pharmaml/codes?supplierId=" + laborex, "caissier", null).status()).isEqualTo(403);
        Res internal = call("POST", "/api/v1/pharmaml/send", "titulaire", Map.of("sup", laborex, "kind", "test",
                "lines", List.of(), "cfg", Map.of("mode", "reel", "url", "https://127.0.0.1/pharmaml")));
        assertThat(internal.status()).isEqualTo(400);
        assertThat(internal.body().toString()).contains("interne");
        Res plainHttp = call("POST", "/api/v1/pharmaml/send", "titulaire", Map.of("sup", laborex, "kind", "test",
                "lines", List.of(), "cfg", Map.of("mode", "reel", "url", "http://example.com/pharmaml")));
        assertThat(plainHttp.status()).isEqualTo(400);
        assertThat(plainHttp.body().toString()).contains("Serveur en http");
        // http admis pour ce répartiteur (case cochée) : il faut encore ses identifiants ; interrogation de disponibilité refusée
        Res noIds = call("POST", "/api/v1/pharmaml/send", "titulaire", Map.of("sup", laborex, "kind", "test",
                "lines", List.of(), "cfg", Map.of("mode", "reel", "http", true, "url", "http://example.com/pharmaml")));
        assertThat(noIds.status()).isEqualTo(400);
        assertThat(noIds.body().toString()).contains("Identifiant officine");
        assertThat(call("POST", "/api/v1/pharmaml/send", "titulaire", Map.of("sup", laborex, "kind", "dispo",
                "lines", List.of(), "cfg", Map.of("mode", "reel", "url", "https://example.com/pharmaml"))).body().toString()).contains("disponibilité");
        assertThat(cfg.body().path(laborex.toString()).path("hasKey").asBoolean()).isTrue();
        assertThat(cfg.body().path(laborex.toString()).path("sig").isTextual()).as("aucune formule de signature avant le test").isFalse();
        assertThat(call("GET", "/api/v1/geo/route?from=abc&to=1,2", "caissier", null).status()).isEqualTo(400);
    }
}
