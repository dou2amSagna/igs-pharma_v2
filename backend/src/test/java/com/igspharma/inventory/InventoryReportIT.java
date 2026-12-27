package com.igspharma.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.inventory.domain.InventoryCampaign;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Rapport d'inventaire : chiffres figés à la validation (comptages, variétés, boîtes, prix public, prix de cession,
 * péremptions, marge), comparaison d'un inventaire global avec le précédent, ou avec les chiffres de l'ancien logiciel
 * pour l'inventaire de démarrage, et PDF au format des rapports. Une pharmacie neuve par test.
 */
class InventoryReportIT extends IntegrationTest {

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
    @Autowired InventoryService inventory;
    @Autowired InventoryReportService reports;

    private Tenant tenant;
    private UUID ownerId;
    private String ownerToken;

    @BeforeEach
    void newPharmacy() {
        String code = "PH-RAP-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        var created = TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                new TenantDtos.CreateTenantRequest(code, new TenantDtos.TenantInfoRequest("Pharmacie Rapport",
                        null, null, null, null, null, null, null, "Dakar", null, null, null, null, null, null, null),
                        null, null, null, null, null, null, null,
                        new TenantDtos.OwnerRequest("titulaire", "Awa", "Rapport", null, null))));
        tenant = tenants.findByCodeIgnoreCase(code).orElseThrow();
        ownerId = created.owner().user().id();
        Set<String> perms = as(() -> new TransactionTemplate(txManager).execute(s ->
                new HashSet<>(permissionResolver.effective(users.findById(ownerId).orElseThrow(), PermissionResolver.Channel.WEB))));
        assertThat(perms).contains("inventory:validate");
        ownerToken = TestTokens.app(jwtService, tenant.getId(), tenant.getCode(), ownerId, perms);
    }

    private <T> T as(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(tenant.getId(), tenant.getCode(), false,
                TenantContext.ActorType.USER, ownerId, "Awa Rapport"), action);
    }

    /** Boîte de 3 plaquettes : prix de cession 3 000 F, prix public 4 500 F. */
    private UUID product(String code) {
        return as(() -> catalog.create(new CatalogDtos.ProductRequest("RAP " + code, code, null, null, null, null, null,
                null, null, null, null, null, false, null, 3000L, 4500L, true, 3, "plaquette", 1600L, 2, 10, true, null,
                List.of(), null)).id());
    }

    private UUID campaign(String name, String kind, InventoryCampaign.Scope scope, List<String> zones) {
        UUID id = as(() -> inventory.create(new InventoryService.CampaignRequest(name, InventoryCampaign.Location.ALL, scope,
                null, null, kind, zones, false, null, null, null))).id();
        as(() -> inventory.start(id));
        return id;
    }

    private void count(UUID campaign, UUID product, int boxes, int units, LocalDate expiry) {
        as(() -> inventory.addCounts(campaign, List.of(new InventoryService.CountRequest(UUID.randomUUID(), product, null, null,
                boxes, units, null, expiry))));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> m(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> l(Object o) {
        return (List<Map<String, Object>>) o;
    }

    private static Map<String, Object> rowOf(Map<String, Object> cmp, String key) {
        return l(cmp.get("rows")).stream().filter(r -> key.equals(r.get("key"))).findFirst().orElseThrow();
    }

    private static double d(Object o) {
        return ((Number) o).doubleValue();
    }

    @Test
    void openingReportComparesWithTheLegacySoftwareThenTheNextGlobalInventoryComparesWithIt() throws Exception {
        UUID p1 = product("RAP-1");
        UUID p2 = product("RAP-2");
        LocalDate soon = LocalDate.now().plusMonths(2);
        LocalDate late = LocalDate.now().plusMonths(30);

        // ---- inventaire de démarrage : pas d'inventaire global avant lui, l'ancien logiciel est proposé
        UUID opening = campaign("Démarrage", "OPENING", InventoryCampaign.Scope.FULL, List.of());
        count(opening, p1, 4, 0, soon);
        count(opening, p2, 2, 1, late);
        var base = as(() -> reports.base(opening));
        assertThat(base.global()).isTrue();
        assertThat(base.legacyAsked()).isTrue();
        assertThat(base.previous()).isNull();
        assertThat(base.available()).isFalse();
        assertThatThrownBy(() -> as(() -> reports.report(opening)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));

        as(() -> inventory.close(opening, new InventoryService.CloseRequest(null, false,
                new InventoryReportService.LegacyFigures("PillTrack", 2, new BigDecimal("7"), 30_000L, 20_000L, null))));
        Map<String, Object> r = as(() -> reports.report(opening));
        Map<String, Object> f = m(r.get("figures"));
        assertThat(f.get("pricesAt")).isEqualTo("CLOSE");
        assertThat(f).containsEntry("entries", 2).containsEntry("varieties", 2).containsEntry("lots", 2);
        assertThat(d(f.get("boxes"))).isEqualTo(6);
        assertThat(d(f.get("looseUnits"))).isEqualTo(1);
        assertThat(d(f.get("quantity"))).isEqualTo(6.33);
        // 4 boîtes + 2 boîtes 1 plaquette (7 plaquettes) : public 18 000 + 10 500, cession 12 000 + 7 000
        assertThat(d(f.get("publicValue"))).isEqualTo(28_500);
        assertThat(d(f.get("costValue"))).isEqualTo(19_000);
        assertThat(d(f.get("margin"))).isEqualTo(9_500);
        assertThat(d(f.get("marginRate"))).isEqualTo(33.3);
        assertThat(d(f.get("coefficient"))).isEqualTo(1.5);
        Map<String, Object> exp = m(f.get("expiry"));
        Map<String, Object> m3 = l(exp.get("buckets")).stream().filter(b -> "M3".equals(b.get("key"))).findFirst().orElseThrow();
        assertThat(d(m3.get("lots"))).isEqualTo(1);
        assertThat(d(m3.get("cost"))).isEqualTo(12_000);
        assertThat(d(exp.get("within6Pct"))).isEqualTo(63.2);
        assertThat(exp.get("nextExpiry")).isEqualTo(soon.toString());
        assertThat(l(exp.get("soon"))).hasSize(1).first().satisfies(s -> assertThat(s.get("name")).isEqualTo("RAP RAP-1"));

        Map<String, Object> cmp = m(r.get("comparison"));
        assertThat(cmp.get("source")).isEqualTo("LEGACY");
        assertThat(cmp.get("name")).isEqualTo("PillTrack");
        assertThat(d(rowOf(cmp, "varieties").get("delta"))).isZero();
        assertThat(d(rowOf(cmp, "publicValue").get("delta"))).isEqualTo(-1_500);
        assertThat(d(rowOf(cmp, "publicValue").get("deltaPct"))).isEqualTo(-5.0);
        assertThat(d(rowOf(cmp, "grossMargin").get("previous"))).isEqualTo(10_000);
        assertThat(m(r.get("legacy"))).containsEntry("software", "PillTrack").containsEntry("enteredBy", "Awa Rapport");

        // chiffres de l'ancien logiciel corrigés après coup (tracé dans le journal)
        as(() -> reports.saveLegacy(opening, new InventoryReportService.LegacyFigures("PillTrack", 3, null, 31_000L, null, "Relevé du 01/12")));
        Map<String, Object> cmp2 = m(as(() -> reports.report(opening)).get("comparison"));
        assertThat(d(rowOf(cmp2, "varieties").get("previous"))).isEqualTo(3);
        assertThat(rowOf(cmp2, "grossMargin").get("previous")).isNull();
        assertThat(as(() -> jdbc.queryForObject("select count(*) from audit_log where action = 'INVENTORY_LEGACY_FIGURES' and entity_id = ?",
                Long.class, opening.toString()))).isEqualTo(1L);

        byte[] pdf = as(() -> reports.pdf(opening)).content();
        assertThat(new String(pdf, 0, 4, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF");

        // ---- inventaire global suivant (de stock, sans restriction de rayon) : comparé au démarrage
        UUID next = campaign("Inventaire de fin d'année", "STOCK", InventoryCampaign.Scope.PARTIAL, List.of());
        count(next, p1, 3, 0, soon);
        var base2 = as(() -> reports.base(next));
        assertThat(base2.global()).isTrue();
        assertThat(base2.legacyAsked()).isFalse();
        assertThat(base2.previous()).containsEntry("name", "Démarrage");
        // les chiffres de l'ancien logiciel ne sont plus demandés : ils sont ignorés à la validation, refusés ensuite
        as(() -> inventory.close(next, new InventoryService.CloseRequest(null, false,
                new InventoryReportService.LegacyFigures("Autre", 1, null, null, null, null))));
        assertThatThrownBy(() -> as(() -> reports.saveLegacy(next, new InventoryReportService.LegacyFigures("Autre", 1, null, null, null, null))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
        Map<String, Object> r2 = as(() -> reports.report(next));
        assertThat(r2.get("legacy")).isNull();
        Map<String, Object> f2 = m(r2.get("figures"));
        assertThat(f2).containsEntry("varieties", 1);
        assertThat(d(f2.get("publicValue"))).isEqualTo(13_500);
        // l'article non compté garde son stock : signalé à part, hors du rapport
        assertThat(m(f2.get("uncounted"))).containsEntry("products", 1);
        assertThat(d(m(f2.get("uncounted")).get("costValue"))).isEqualTo(7_000);
        assertThat(d(m(f2.get("gaps")).get("missingValue"))).isEqualTo(-3_000);
        Map<String, Object> c2 = m(r2.get("comparison"));
        assertThat(c2.get("source")).isEqualTo("INVENTORY");
        assertThat(c2.get("name")).isEqualTo("Démarrage");
        assertThat(d(rowOf(c2, "varieties").get("delta"))).isEqualTo(-1);
        assertThat(d(rowOf(c2, "publicValue").get("previous"))).isEqualTo(28_500);
        assertThat(d(rowOf(c2, "margin").get("delta"))).isEqualTo(4_500 - 9_500);

        // ---- par l'API : rapport JSON et PDF
        MvcResult json1 = mvc.perform(get("/api/v1/inventories/" + next + "/report").header("Authorization", ownerToken)).andReturn();
        assertThat(json1.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(json1.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("comparison").path("source").asText()).isEqualTo("INVENTORY");
        MvcResult pdf2 = mvc.perform(get("/api/v1/inventories/" + next + "/report/pdf").header("Authorization", ownerToken)).andReturn();
        assertThat(pdf2.getResponse().getStatus()).isEqualTo(200);
        assertThat(pdf2.getResponse().getContentType()).isEqualTo("application/pdf");
        assertThat(pdf2.getResponse().getHeader("Content-Disposition")).contains("Rapport_inventaire_INV-");
        assertThat(pdf2.getResponse().getContentAsByteArray().length).isGreaterThan(1000);
    }

    @Test
    void aPartialInventoryHasNoComparisonAndAnOldInventoryIsComputedOnDemand() {
        UUID p = product("RAP-P");
        UUID partial = campaign("Rayon R19", "STOCK", InventoryCampaign.Scope.PARTIAL, List.of("R19"));
        count(partial, p, 5, 0, null);
        var base = as(() -> reports.base(partial));
        assertThat(base.global()).isFalse();
        assertThat(base.legacyAsked()).isFalse();
        as(() -> inventory.close(partial));
        Map<String, Object> r = as(() -> reports.report(partial));
        assertThat(m(r.get("comparison")).get("source")).isEqualTo("PARTIAL");
        assertThat(d(m(r.get("figures")).get("costValue"))).isEqualTo(15_000);
        Map<String, Object> none = l(m(m(r.get("figures")).get("expiry")).get("buckets")).stream()
                .filter(b -> "NONE".equals(b.get("key"))).findFirst().orElseThrow();
        assertThat(d(none.get("lots"))).isEqualTo(1);

        // inventaire validé avant cette version (sans chiffres figés) : calculé à la demande, aux prix du jour
        as(() -> jdbc.update("update inventory_campaigns set report = null where id = ?", partial));
        Map<String, Object> again = as(() -> reports.report(partial));
        assertThat(m(again.get("figures")).get("pricesAt")).isEqualTo("NOW");
        assertThat(d(m(again.get("figures")).get("costValue"))).isEqualTo(15_000);
        assertThat(as(() -> reports.pdf(partial)).content().length).isGreaterThan(1000);
    }

    @Test
    void anInventoryImportedFromTheOldSoftwareIsComputedFromItsCountsAndAnInventoryWithoutCountedLotStillHasAReport() {
        UUID p = product("RAP-I");
        LocalDate soon = LocalDate.now().plusMonths(2);

        // reprise d'un inventaire global de l'ancien logiciel : des comptages, sans résultat de validation (ni chiffres figés)
        UUID imported = campaign("Inventaire du 9 août 2025", "OPENING", InventoryCampaign.Scope.FULL, List.of());
        count(imported, p, 2, 1, soon);
        count(imported, p, 1, 0, soon);
        as(() -> inventory.close(imported, new InventoryService.CloseRequest(null, true, null)));
        as(() -> jdbc.update("delete from inventory_results where campaign_id = ?", imported));
        as(() -> jdbc.update("update inventory_campaigns set report = null, legacy_figures = null, legacy_ref = 'MD-INV-1' where id = ?", imported));

        var base = as(() -> reports.base(imported));
        assertThat(base.global()).isTrue();
        assertThat(base.legacyAsked()).isFalse();
        Map<String, Object> r = as(() -> reports.report(imported));
        Map<String, Object> f = m(r.get("figures"));
        assertThat(f).containsEntry("basis", "COUNTS").containsEntry("entries", 2).containsEntry("varieties", 1).containsEntry("lots", 1);
        // le même lot compté deux fois : 3 boîtes et 1 plaquette (10 plaquettes), cession 10 000, public 15 000
        assertThat(d(f.get("boxes"))).isEqualTo(3);
        assertThat(d(f.get("looseUnits"))).isEqualTo(1);
        assertThat(d(f.get("costValue"))).isEqualTo(10_000);
        assertThat(d(f.get("publicValue"))).isEqualTo(15_000);
        assertThat(d(m(f.get("expiry")).get("within6Pct"))).isEqualTo(100);
        assertThat(m(f.get("gaps")).get("available")).isEqualTo(false);
        assertThat(m(r.get("comparison")).get("source")).isEqualTo("IMPORTED");
        assertThatThrownBy(() -> as(() -> reports.saveLegacy(imported,
                new InventoryReportService.LegacyFigures("Meditect", 1, null, 1L, 1L, null))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(as(() -> reports.pdf(imported)).content().length).isGreaterThan(1000);

        // un inventaire repris sans rayon mais partiel dans l'ancien logiciel reste partiel
        as(() -> jdbc.update("update inventory_campaigns set scope = 'PARTIAL' where id = ?", imported));
        assertThat(as(() -> reports.base(imported)).global()).isFalse();
        Map<String, Object> asPartial = as(() -> reports.report(imported));
        assertThat(m(asPartial.get("comparison")).get("source")).isEqualTo("PARTIAL");
        assertThat(m(asPartial.get("campaign")).get("scopeLabel")).isEqualTo("Inventaire partiel");

        // le premier inventaire global fait dans IGS ne se compare pas à une reprise : l'ancien logiciel est proposé
        UUID next = campaign("Inventaire annuel", "STOCK", InventoryCampaign.Scope.PARTIAL, List.of());
        assertThat(as(() -> reports.base(next)).legacyAsked()).isTrue();

        // inventaire validé sans aucun lot compté avec une quantité : rapport vide, sans erreur (part « sous 6 mois » absente)
        UUID empty = campaign("Rayon R20", "STOCK", InventoryCampaign.Scope.PARTIAL, List.of("R20"));
        count(empty, p, 1, 0, null);
        as(() -> inventory.close(empty));
        as(() -> jdbc.update("delete from inventory_results where campaign_id = ?", empty));
        as(() -> jdbc.update("update inventory_campaigns set report = null where id = ?", empty));
        Map<String, Object> none = m(as(() -> reports.report(empty)).get("figures"));
        assertThat(none).containsEntry("basis", "RESULTS").containsEntry("lots", 0);
        assertThat(m(none.get("expiry")).get("within6Pct")).isNull();
        assertThat(as(() -> reports.pdf(empty)).content().length).isGreaterThan(1000);
    }
}
