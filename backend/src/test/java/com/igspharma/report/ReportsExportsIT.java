package com.igspharma.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Rapports serveur, export complet, statistiques, lots bloqués, scanner mobile, charges récurrentes et
 * nettoyage du catalogue, sur les données de démonstration (chaque requête SQL est jouée sur le vrai schéma).
 */
class ReportsExportsIT extends IntegrationTest {

    static final List<String> OWNER = List.of("finance:read", "finance:write", "cash:validate", "stock:read", "stock:adjust",
            "audit:read", "credit:manage", "export:run", "catalog:read", "catalog:write", "pos:sell");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwtService;
    @Autowired TenantRepository tenants;

    private Tenant demo;
    private String owner;
    private final LocalDate today = LocalDate.now(ZoneId.of("Africa/Dakar"));

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        owner = token(OWNER);
    }

    private String token(List<String> perms) {
        return TestTokens.app(jwtService, demo.getId(), demo.getCode(), UUID.randomUUID(), perms);
    }

    private JsonNode json(String method, String url, String auth, Object body, int expected) throws Exception {
        var req = switch (method) {
            case "POST" -> post(url);
            case "PUT" -> put(url);
            case "DELETE" -> delete(url);
            default -> get(url);
        };
        if (auth != null) {
            req.header("Authorization", auth);
        }
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        }
        var res = mvc.perform(req).andReturn().getResponse();
        assertThat(res.getStatus()).as(method + " " + url + " -> " + res.getContentAsString()).isEqualTo(expected);
        String s = res.getContentAsString(StandardCharsets.UTF_8);
        return s.isBlank() ? mapper.nullNode() : mapper.readTree(s);
    }

    @Test
    void everyServerReportRunsOnTheRealSchema() throws Exception {
        JsonNode catalog = json("GET", "/api/v1/reports", owner, null, 200);
        assertThat(catalog.size()).isGreaterThanOrEqualTo(20);
        String from = today.minusDays(400).toString();
        for (JsonNode info : catalog) {
            String key = info.get("key").asText();
            JsonNode r = json("GET", "/api/v1/reports/" + key + "?from=" + from + "&to=" + today, owner, null, 200);
            assertThat(r.get("columns").size()).as(key).isPositive();
            assertThat(r.get("title").asText()).isNotBlank();
            // chaque valeur d'une ligne correspond à une colonne déclarée (les valeurs nulles sont omises du JSON)
            List<String> columns = new ArrayList<>();
            r.get("columns").forEach(c -> columns.add(c.get("key").asText()));
            for (JsonNode row : r.get("rows")) {
                row.fieldNames().forEachRemaining(f -> assertThat(columns).as(key + " : valeur sans colonne " + f).contains(f));
            }
        }
        // export CSV : BOM UTF-8, séparateur « ; », en-têtes en français
        var csv = mvc.perform(get("/api/v1/reports/stock_lots/export?format=CSV").header("Authorization", owner)).andReturn().getResponse();
        assertThat(csv.getStatus()).isEqualTo(200);
        byte[] bytes = csv.getContentAsByteArray();
        assertThat(bytes[0]).isEqualTo((byte) 0xEF);
        assertThat(new String(bytes, StandardCharsets.UTF_8)).contains("Article;").contains("Péremption");
        var xlsx = mvc.perform(get("/api/v1/reports/monthly_pnl/export?format=XLSX&from=" + from).header("Authorization", owner)).andReturn().getResponse();
        assertThat(xlsx.getStatus()).isEqualTo(200);
        assertThat(xlsx.getContentAsByteArray()).startsWith((byte) 'P', (byte) 'K');
        json("GET", "/api/v1/reports/inconnu", owner, null, 404);
        json("GET", "/api/v1/reports/rotation?from=" + today + "&to=" + today.minusDays(1), owner, null, 400);
    }

    @Test
    void reportsAreFilteredByPermission() throws Exception {
        String stockOnly = token(List.of("stock:read"));
        List<String> keys = new ArrayList<>();
        json("GET", "/api/v1/reports", stockOnly, null, 200).forEach(n -> keys.add(n.get("key").asText()));
        assertThat(keys).contains("stock_lots", "stock_by_category", "price_history").doesNotContain("monthly_pnl", "cash_sessions");
        json("GET", "/api/v1/reports/stock_lots", stockOnly, null, 200);
        json("GET", "/api/v1/reports/monthly_pnl", stockOnly, null, 403);
        json("GET", "/api/v1/reports/full-export", stockOnly, null, 403);
    }

    @Test
    void fullExportIsAZipOfCsvWithAReadme() throws Exception {
        var res = mvc.perform(get("/api/v1/reports/full-export").header("Authorization", owner)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(res.getContentType()).isEqualTo("application/zip");
        Map<String, String> files = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(res.getContentAsByteArray()), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                files.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertThat(files).containsKeys("LISEZ-MOI.txt", "catalogue.csv", "stock.csv", "ventes.csv", "journal.csv", "pointages.csv");
        assertThat(files).hasSize(FullExportService.PARTS.size() + 1);
        assertThat(files.get("catalogue.csv")).startsWith("﻿").contains("Article;Dosage;DCI");
        assertThat(files.get("catalogue.csv").lines().count()).as("au moins une fiche de démo").isGreaterThan(1);
        assertThat(files.get("LISEZ-MOI.txt")).contains("catalogue.csv").contains("Aucun mot de passe");
        assertThat(String.join("\n", files.values()).toLowerCase()).doesNotContain("$argon2");
    }

    @Test
    void statisticsComparePeriods() throws Exception {
        JsonNode s = json("GET", "/api/v1/dashboard/stats?from=" + today.minusDays(29) + "&to=" + today, owner, null, 200);
        assertThat(s.get("heatmap").get("cells").size()).isEqualTo(7);
        assertThat(s.get("heatmap").get("cells").get(0).size()).isEqualTo(24);
        assertThat(s.get("previousTo").asText()).isEqualTo(today.minusDays(30).toString());
        assertThat(s.get("deltas").size()).isEqualTo(10);
        assertThat(s.get("granularity").asText()).isEqualTo("DAY");
        assertThat(json("GET", "/api/v1/dashboard/stats?from=" + today.minusDays(365) + "&to=" + today, owner, null, 200)
                .get("granularity").asText()).isEqualTo("MONTH");
    }

    @Test
    void blockedLotIsTracedAndListed() throws Exception {
        JsonNode levels = json("GET", "/api/v1/stock/levels?size=100", owner, null, 200);
        String batchId = null;
        for (JsonNode l : levels.get("content")) {
            JsonNode p = json("GET", "/api/v1/stock/products/" + l.get("productId").asText(), owner, null, 200);
            for (JsonNode b : p.get("batches")) {
                if (!b.get("expired").asBoolean() && b.get("sealedBoxes").asInt() > 0) {
                    batchId = b.get("id").asText();
                    break;
                }
            }
            if (batchId != null) {
                break;
            }
        }
        assertThat(batchId).as("un lot vendable dans la démo").isNotNull();
        json("POST", "/api/v1/stock/batches/" + batchId + "/block", owner, Map.of("blocked", true), 400); // motif obligatoire
        JsonNode b = json("POST", "/api/v1/stock/batches/" + batchId + "/block", owner, Map.of("blocked", true, "reason", "Rappel fabricant"), 200);
        assertThat(b.get("blocked").asBoolean()).isTrue();
        assertThat(b.get("blockedReason").asText()).isEqualTo("Rappel fabricant");
        JsonNode trace = json("GET", "/api/v1/stock/batches/" + batchId + "/sales", owner, null, 200);
        assertThat(trace.get("batch").get("id").asText()).isEqualTo(batchId);
        JsonNode blocked = json("GET", "/api/v1/reports/blocked_lots", owner, null, 200);
        assertThat(blocked.get("rows").size()).isPositive();
        b = json("POST", "/api/v1/stock/batches/" + batchId + "/block", owner, Map.of("blocked", false), 200);
        assertThat(b.get("blocked").asBoolean()).isFalse();
        json("POST", "/api/v1/stock/batches/" + batchId + "/block", token(List.of("stock:read")), Map.of("blocked", true, "reason", "x"), 403);
    }

    @Test
    void phoneScannerPairsAndPushesScans() throws Exception {
        JsonNode products = json("GET", "/api/v1/catalog/products?size=200", owner, null, 200);
        String barcode = null;
        for (JsonNode p : products.get("content")) {
            if (p.has("barcodes") && p.get("barcodes").size() > 0) {
                barcode = p.get("barcodes").get(0).get("code").asText();
                break;
            }
        }
        String code = barcode;
        JsonNode pair = json("POST", "/api/v1/scanner/pairings", owner, Map.of(), 201);
        String t = pair.get("token").asText();
        assertThat(pair.get("code").asText()).matches("\\d{6}");
        assertThat(pair.get("streamKey").asText()).isNotBlank();
        // le téléphone n'a pas de compte : le code à 6 chiffres donne le jeton
        JsonNode joined = json("POST", "/api/v1/public/scanner/join", null, Map.of("code", pair.get("code").asText()), 200);
        assertThat(joined.get("token").asText()).isEqualTo(t);
        json("POST", "/api/v1/public/scanner/join", null, Map.of("code", "000000".equals(pair.get("code").asText()) ? "111111" : "000000"), 404);
        JsonNode hello = json("POST", "/api/v1/public/scanner/" + t + "/hello", null, Map.of("deviceId", "tel-1", "label", "Android · Chrome"), 200);
        assertThat(hello.get("phoneNumber").asInt()).isEqualTo(1);
        assertThat(hello.get("pharmacy").asText()).isNotBlank();
        JsonNode unknown = json("POST", "/api/v1/public/scanner/" + t + "/scan", null, Map.of("code", "0000000000000", "deviceId", "tel-1"), 200);
        assertThat(unknown.get("state").asText()).isEqualTo("unknown");
        if (code != null) {
            JsonNode scan = json("POST", "/api/v1/public/scanner/" + t + "/scan", null, Map.of("code", code, "deviceId", "tel-1"), 200);
            assertThat(scan.get("state").asText()).isIn("ok", "out", "expired");
            assertThat(scan.get("productId").asText()).isNotBlank();
        }
        // téléphone inconnu, puis appairage fermé : refus
        json("POST", "/api/v1/public/scanner/" + t + "/scan", null, Map.of("code", "123", "deviceId", "tel-x"), 404);
        json("POST", "/api/v1/scanner/pairings/" + t + "/code", owner, Map.of(), 200);
        json("DELETE", "/api/v1/scanner/pairings/" + t, owner, null, 204);
        json("POST", "/api/v1/public/scanner/" + t + "/hello", null, Map.of("deviceId", "tel-1"), 404);
        // le flux de la caisse exige la clé d'appairage
        assertThat(mvc.perform(get("/api/v1/public/scanner/" + t + "/events?k=faux")).andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void recurringChargesAreBookedOncePerMonth() throws Exception {
        JsonNode cats = json("GET", "/api/v1/finance/expense-categories", owner, null, 200);
        // première catégorie active : un autre test a pu en désactiver une
        String cat = null;
        for (JsonNode x : cats) {
            if (cat == null && x.get("active").asBoolean()) {
                cat = x.get("id").asText();
            }
        }
        String start = today.minusMonths(2).toString().substring(0, 7);
        JsonNode c = json("POST", "/api/v1/finance/recurring-charges", owner, Map.of("label", "Loyer test " + UUID.randomUUID(),
                "categoryId", cat, "amount", 150000, "vatAmount", 0, "dayOfMonth", 1, "startMonth", start, "active", true), 201);
        String id = c.get("id").asText();
        int expected = 3; // jour 1 : les deux mois passés et le mois en cours
        JsonNode list = json("GET", "/api/v1/finance/recurring-charges", owner, null, 200);
        assertThat(find(list, id).get("periods").asInt()).isEqualTo(expected);
        assertThat(find(json("GET", "/api/v1/finance/recurring-charges", owner, null, 200), id).get("periods").asInt())
                .as("rien de plus à la deuxième ouverture").isEqualTo(expected);
        assertThat(find(list, id).get("lastPeriod").asText()).isEqualTo(today.toString().substring(0, 7));
        json("PUT", "/api/v1/finance/recurring-charges/" + id, owner, Map.of("label", "Loyer test arrêté", "categoryId", cat,
                "amount", 150000, "dayOfMonth", 1, "startMonth", start, "active", false), 200);
        json("POST", "/api/v1/finance/recurring-charges", owner, Map.of("label", "X", "categoryId", cat, "amount", 10,
                "dayOfMonth", 31, "startMonth", start, "active", true), 400);
    }

    private static JsonNode find(JsonNode list, String id) {
        for (JsonNode n : list) {
            if (n.get("id").asText().equals(id)) {
                return n;
            }
        }
        throw new AssertionError("charge " + id + " absente");
    }

    @Test
    void unusedCatalogEntriesAreCountedBeforeDeactivation() throws Exception {
        JsonNode dry = json("POST", "/api/v1/catalog/products/deactivate-unused", owner, Map.of(), 200);
        assertThat(dry.get("dryRun").asBoolean()).isTrue();
        assertThat(dry.get("deactivated").asInt()).isZero();
        JsonNode report = json("GET", "/api/v1/reports/never_received", owner, null, 200);
        assertThat(report.get("rows").size()).isEqualTo(dry.get("candidates").asInt());
    }
}
