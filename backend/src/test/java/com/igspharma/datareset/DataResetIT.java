package com.igspharma.datareset;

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
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.security.JwtService;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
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
import java.time.Year;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Administration › Réinitialiser les données, sur une pharmacie neuve : seul le titulaire réinitialise (mot de passe
 * redemandé), les caisses ouvertes l'empêchent, les sessions ne partent qu'avec les ventes ; après la réinitialisation
 * ventes, caisses et stock sont à zéro, la dépense gardée perd son lien vers la caisse puis le retrouve quand la caisse
 * revient ; une restauration est refusée sans rien changer si la numérotation repartie à 1 a déjà repris un numéro ou
 * si le stock a bougé ; l'archive expirée est effacée.
 */
class DataResetIT extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwtService;
    @Autowired TenantAdminService tenantAdmin;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired CashSessionService sessions;
    @Autowired SaleService sales;
    @Autowired DataResetService service;

    record Res(int status, JsonNode body) {
        boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    private Tenant tenant;
    private UUID ownerId;
    private String ownerToken;
    private String password;
    private SellerContext seller;

    private <T> T as(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(tenant.getId(), tenant.getCode(), false,
                TenantContext.ActorType.USER, ownerId, "Titulaire RAZ"), action);
    }

    private long n(String sql, Object... args) {
        return as(() -> jdbc.queryForObject(sql, Long.class, args));
    }

    private Res call(String method, String path, String token, Object body) throws Exception {
        MockHttpServletRequestBuilder rq = request(HttpMethod.valueOf(method), path).header("Authorization", token);
        if (body != null) {
            rq.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        MvcResult r = mvc.perform(rq).andReturn();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new Res(r.getResponse().getStatus(), text.isBlank() ? json.nullNode() : json.readTree(text));
    }

    private void newPharmacy() {
        String code = "PH-RAZ-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        var created = TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                new TenantDtos.CreateTenantRequest(code, new TenantDtos.TenantInfoRequest("Pharmacie Réinitialisation",
                        null, null, null, null, null, null, null, "Dakar", null, null, null, null, null, null, null),
                        null, null, null, null, null, null, null,
                        new TenantDtos.OwnerRequest("titulaire", "Awa", "Raz", null, null))));
        tenant = tenants.findByCodeIgnoreCase(code).orElseThrow();
        ownerId = created.owner().user().id();
        password = created.owner().temporaryPassword();
        Set<String> perms = as(() -> new TransactionTemplate(txManager).execute(s ->
                new HashSet<>(permissionResolver.effective(users.findById(ownerId).orElseThrow(), PermissionResolver.Channel.WEB))));
        assertThat(perms).contains("stock:reset");
        ownerToken = TestTokens.app(jwtService, tenant.getId(), tenant.getCode(), ownerId, perms);
        seller = new SellerContext(ownerId, "Awa Raz", perms, "WEB", null);
    }

    private UUID productWithStock(String code, int boxes) {
        UUID id = as(() -> catalog.create(new CatalogDtos.ProductRequest("RAZ " + code, code, null, null, null, null, null,
                null, null, null, null, null, false, null, 3000L, 4500L, true, 3, "plaquette", 1600L, 2, 10, true, null,
                List.of(), null)).id());
        as(() -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + code, LocalDate.now().plusYears(1), boxes, 0, null,
                null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private SaleDtos.SaleResponse sell(UUID product, int boxes) {
        return as(() -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(product, null, SaleMode.BOX, boxes, null, null, null)), null, null, null,
                null, null, null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4500L * boxes, null)),
                null, null, null, null, null, null), seller));
    }

    private UUID openSession() {
        return as(() -> sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), seller)).id();
    }

    private void closeSessions() {
        as(() -> jdbc.update("update cash_sessions set status = 'CLOSED', closed_at = now() where tenant_id = ? and status = 'OPEN'",
                tenant.getId()));
    }

    private static Map<String, Object> resetBody(List<String> categories, String password) {
        return Map.of("categories", categories, "restartNumbering", true, "reason", "Démarrage officiel", "password", password);
    }

    @Test
    void everyPharmacyTableIsClassified() {
        Set<String> tenantTables = new TreeSet<>(jdbc.queryForList("""
                select c.relname::text from pg_class c
                where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p')
                  and exists (select 1 from information_schema.columns k where k.table_schema = 'public'
                              and k.table_name = c.relname and k.column_name = 'tenant_id')""", String.class));
        Set<String> plan = DataResetPlan.resetTables();
        Set<String> unclassified = new TreeSet<>(tenantTables);
        unclassified.removeAll(plan);
        unclassified.removeAll(DataResetPlan.KEPT_TABLES);
        assertThat(unclassified).as("Nouvelle table de pharmacie : la classer dans DataResetPlan (un groupe ou KEPT_TABLES)")
                .isEmpty();
        Set<String> both = new TreeSet<>(plan);
        both.retainAll(DataResetPlan.KEPT_TABLES);
        assertThat(both).as("Table à la fois gardée et effacée").isEmpty();
        Set<String> unknown = new TreeSet<>(plan);
        unknown.addAll(DataResetPlan.KEPT_TABLES);
        unknown.removeAll(tenantTables);
        assertThat(unknown).as("Table disparue du schéma : la retirer de DataResetPlan").isEmpty();
    }

    @Test
    void ownerResetsTrialDataThenRestoresWhatCanBeRestored() throws Exception {
        newPharmacy();
        UUID tid = tenant.getId();
        UUID product = productWithStock("A", 10);
        UUID session = openSession();
        var sale = sell(product, 2);
        int year = Year.now().getValue();
        assertThat(sale.number()).isEqualTo("V-" + year + "-000001");
        // dépense payée depuis la caisse : groupe « Dépenses » gardé, son lien vers la caisse doit survivre
        UUID expense = UUID.randomUUID();
        as(() -> jdbc.update("""
                insert into expenses (id, tenant_id, number, expense_date, category_id, label, amount, payment_method, paid_from, session_id)
                values (?, ?, 'DP-RAZ-1', current_date, (select id from expense_categories where tenant_id = ? limit 1),
                        'Eau', 1500, 'CASH', 'CASH_REGISTER', ?)""", expense, tid, tid, session));

        // lecture : chiffres clés et blocage par la caisse ouverte
        Res view = call("GET", "/api/v1/data-reset", ownerToken, null);
        assertThat(view.ok()).as(view.body().toString()).isTrue();
        JsonNode salesGroup = group(view.body().path("categories"), "SALES");
        assertThat(headline(salesGroup, "Ventes")).isEqualTo(1);
        assertThat(headline(salesGroup, "Chiffre d'affaires")).isEqualTo(9000);
        assertThat(salesGroup.path("blocker").asText()).contains("caisse(s) encore ouverte(s)");
        assertThat(headline(group(view.body().path("categories"), "STOCK"), "Boîtes en stock")).isEqualTo(8);
        assertThat(view.body().path("retentionDays").asInt()).isEqualTo(30);

        // réservé au titulaire, même avec le droit ; mot de passe redemandé ; sessions seulement avec les ventes
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        UUID cashier = TenantContext.call(TenantContext.system(demo.getId(), demo.getCode()),
                () -> users.findByUsernameIgnoreCase("caissier").orElseThrow().getId());
        String cashierToken = TestTokens.app(jwtService, demo.getId(), demo.getCode(), cashier, List.of("stock:reset"));
        assertThat(call("GET", "/api/v1/data-reset", cashierToken, null).status()).isEqualTo(403);
        assertThat(call("GET", "/api/v1/data-reset", TestTokens.app(jwtService, tid, tenant.getCode(), ownerId,
                List.of("settings:write")), null).status()).isEqualTo(403);
        List<String> all = List.of("ALERTS", "SALES", "APPRO", "ORDERS", "INVENTORIES", "SESSIONS", "STOCK");
        Res wrong = call("POST", "/api/v1/data-reset", ownerToken, resetBody(all, "pas-le-bon"));
        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.body().path("detail").asText()).contains("Mot de passe incorrect");
        Res onlySessions = call("POST", "/api/v1/data-reset", ownerToken, resetBody(List.of("SESSIONS"), password));
        assertThat(onlySessions.status()).isEqualTo(400);
        Res blocked = call("POST", "/api/v1/data-reset", ownerToken, resetBody(all, password));
        assertThat(blocked.status()).as(blocked.body().toString()).isEqualTo(409);
        assertThat(n("select count(*) from sales where tenant_id = ?", tid)).isEqualTo(1);

        // réinitialisation : ventes, caisses et stock à zéro, dépense gardée sans lien, numérotation repartie à 1
        closeSessions();
        Res done = call("POST", "/api/v1/data-reset", ownerToken, resetBody(all, password));
        assertThat(done.ok()).as(done.body().toString()).isTrue();
        UUID resetId = UUID.fromString(done.body().path("id").asText());
        assertThat(done.body().path("status").asText()).isEqualTo("ARCHIVED");
        assertThat(n("select count(*) from sales where tenant_id = ?", tid)).isZero();
        assertThat(n("select count(*) from sale_lines where tenant_id = ?", tid)).isZero();
        assertThat(n("select count(*) from cash_sessions where tenant_id = ?", tid)).isZero();
        assertThat(n("select count(*) from batches where tenant_id = ?", tid)).isZero();
        assertThat(n("select count(*) from stock_movements where tenant_id = ?", tid)).isZero();
        assertThat(n("select count(*) from products where tenant_id = ?", tid)).as("catalogue gardé").isEqualTo(1);
        assertThat(n("select count(*) from users where tenant_id = ?", tid)).as("comptes gardés").isEqualTo(1);
        assertThat(n("select count(*) from expenses where id = ? and session_id is null", expense)).isEqualTo(1);
        assertThat(n("select count(*) from document_sequences where tenant_id = ? and doc_type in ('V', 'SH')", tid)).isZero();
        assertThat(as(() -> stock.productStock(product)).totalUnits()).isZero();
        JsonNode summary = group(done.body().path("categories"), "SALES");
        assertThat(summary.path("state").asText()).isEqualTo("ARCHIVED");
        assertThat(summary.path("rows").asLong()).isGreaterThanOrEqualTo(3);
        assertThat(summary.path("restoreWith").toString()).contains("SESSIONS");
        assertThat(n("select count(*) from audit_log where action = 'DATA_RESET' and entity_id = ?", resetId.toString())).isEqualTo(1);

        // les sessions de caisse reviennent seules : la dépense retrouve sa caisse
        Res sessionsBack = call("POST", "/api/v1/data-reset/" + resetId + "/restore", ownerToken,
                Map.of("categories", List.of("SESSIONS"), "password", password));
        assertThat(sessionsBack.ok()).as(sessionsBack.body().toString()).isTrue();
        assertThat(sessionsBack.body().path("status").asText()).isEqualTo("PARTIAL");
        assertThat(n("select count(*) from cash_sessions where id = ?", session)).isEqualTo(1);
        assertThat(n("select count(*) from expenses where id = ? and session_id = ?", expense, session)).isEqualTo(1);

        // exploitation officielle : nouveau stock, nouvelle caisse, nouvelle vente n° 1
        UUID fresh = productWithStock("B", 5);
        openSession();
        assertThat(sell(fresh, 1).number()).isEqualTo("V-" + year + "-000001");
        closeSessions();

        // les ventes ne reviennent pas par-dessus le numéro repris ; l'ancien stock pas par-dessus le nouveau
        Res salesBack = call("POST", "/api/v1/data-reset/" + resetId + "/restore", ownerToken,
                Map.of("categories", List.of("SALES"), "password", password));
        assertThat(salesBack.status()).as(salesBack.body().toString()).isEqualTo(409);
        assertThat(salesBack.body().path("detail").asText()).contains("V-" + year + "-000001");
        assertThat(n("select count(*) from sales where tenant_id = ?", tid)).isEqualTo(1);
        Res stockBack = call("POST", "/api/v1/data-reset/" + resetId + "/restore", ownerToken,
                Map.of("categories", List.of("STOCK"), "password", password));
        assertThat(stockBack.status()).isEqualTo(409);
        assertThat(stockBack.body().path("detail").asText()).contains("Le stock a changé");

        // le reste revient : alertes, BL, commandes, inventaires (vides ici) ; l'archive reste partielle
        Res rest = call("POST", "/api/v1/data-reset/" + resetId + "/restore", ownerToken,
                Map.of("categories", List.of("ALERTS", "APPRO", "ORDERS", "INVENTORIES"), "password", password));
        assertThat(rest.ok()).as(rest.body().toString()).isTrue();
        assertThat(group(rest.body().path("categories"), "APPRO").path("state").asText()).isEqualTo("RESTORED");
        assertThat(group(rest.body().path("categories"), "SALES").path("state").asText()).isEqualTo("ARCHIVED");
        assertThat(n("select count(*) from audit_log where action = 'DATA_RESTORE' and entity_id = ?", resetId.toString())).isEqualTo(2);

        // durée de conservation dépassée : la copie est effacée, plus de restauration
        as(() -> jdbc.update("update data_resets set expires_at = now() - interval '1 day' where id = ?", resetId));
        Integer purged = TenantContext.call(TenantContext.system(null, null),
                () -> new TransactionTemplate(txManager).execute(s -> service.purge(java.time.Instant.now())));
        assertThat(purged).isGreaterThanOrEqualTo(1);
        assertThat(n("select count(*) from data_reset_rows where reset_id = ?", resetId)).isZero();
        Res expired = call("POST", "/api/v1/data-reset/" + resetId + "/restore", ownerToken,
                Map.of("categories", List.of("STOCK"), "password", password));
        assertThat(expired.status()).isEqualTo(409);
        JsonNode archives = call("GET", "/api/v1/data-reset", ownerToken, null).body().path("archives");
        assertThat(archives.get(0).path("status").asText()).isEqualTo("EXPIRED");
        assertThat(group(archives.get(0).path("categories"), "STOCK").path("state").asText()).isEqualTo("EXPIRED");
    }

    private static JsonNode group(JsonNode list, String code) {
        for (JsonNode g : list) {
            if (code.equals(g.path("code").asText())) {
                return g;
            }
        }
        throw new AssertionError("Groupe absent : " + code + " dans " + list);
    }

    private static long headline(JsonNode group, String label) {
        for (JsonNode h : group.path("headlines")) {
            if (label.equals(h.path("label").asText())) {
                return h.path("value").asLong();
            }
        }
        throw new AssertionError("Chiffre absent : " + label + " dans " + group);
    }
}
