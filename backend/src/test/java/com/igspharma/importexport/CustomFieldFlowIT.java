package com.igspharma.importexport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.customfield.CustomFieldDefinition.FieldType;
import com.igspharma.customfield.CustomFieldService;
import com.igspharma.customfield.CustomFieldService.FieldRequest;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Champs personnalisés des articles : définitions, contrôle des valeurs, recherche, filtres, import / export. */
class CustomFieldFlowIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired CustomFieldService fields;
    @Autowired CatalogService catalog;
    @Autowired ImportProcessor importer;
    @Autowired ExportService exporter;
    @Autowired PlatformTransactionManager txManager;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired ObjectMapper mapper;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        ensure(new FieldRequest("origine", "Origine", FieldType.TEXT, null, false, true, true, 1, true));
        ensure(new FieldRequest("zone", "Zone de stockage", FieldType.LIST, List.of("Frigo", "Coffre", "Rayon"),
                false, true, false, 2, true));
        ensure(new FieldRequest("fragile", "Fragile", FieldType.BOOLEAN, null, false, false, false, 3, true));
        ensure(new FieldRequest("temp_max", "Température max", FieldType.NUMBER, null, false, false, false, 4, true));
        ensure(new FieldRequest("revision", "Date de révision", FieldType.DATE, null, false, false, false, 5, true));
    }

    private <T> T asDemo(Supplier<T> action) {
        return TenantContext.asTenant(demo.getId(), null, action::get);
    }

    private void ensure(FieldRequest req) {
        asDemo(() -> fields.list().stream().filter(f -> f.code().equals(req.code())).findFirst()
                .orElseGet(() -> fields.create(req)));
    }

    private CatalogDtos.ProductResponse product(String name, Map<String, Object> attributes) {
        return asDemo(() -> catalog.create(new CatalogDtos.ProductRequest(name, null, null, null, null, null, null,
                null, null, null, null, null, false, null, 1000L, 1500L, false, 1, null, null, 0, 0, true,
                attributes, List.of(), null)));
    }

    @Test
    void valuesAreValidatedAndTyped() {
        var p = product("CF typé", Map.of("origine", "  Inde ", "zone", "frigo", "fragile", "oui",
                "temp_max", "8,5", "revision", "2027-01-31"));
        assertThat(p.attributes()).containsEntry("origine", "Inde").containsEntry("zone", "Frigo")
                .containsEntry("fragile", true).containsEntry("revision", "2027-01-31");
        assertThat(new BigDecimal(p.attributes().get("temp_max").toString())).isEqualByComparingTo("8.5");

        assertThatThrownBy(() -> product("CF inconnu", Map.of("inconnu", "x")))
                .isInstanceOf(ApiException.class).hasMessageContaining("inconnu");
        assertThatThrownBy(() -> product("CF liste", Map.of("zone", "Cave")))
                .isInstanceOf(ApiException.class).hasMessageContaining("Frigo");
        assertThatThrownBy(() -> product("CF nombre", Map.of("temp_max", "huit")))
                .isInstanceOf(ApiException.class).hasMessageContaining("nombre");
        assertThatThrownBy(() -> product("CF date", Map.of("revision", "31/01/2027")))
                .isInstanceOf(ApiException.class).hasMessageContaining("date");
    }

    @Test
    void requiredFieldsAreEnforcedOnUserEntryOnly() {
        var req = new FieldRequest("obligatoire", "Référence interne labo", FieldType.TEXT, null, true, false,
                false, 9, true);
        var def = asDemo(() -> fields.list().stream().filter(f -> f.code().equals("obligatoire")).findFirst()
                .orElseGet(() -> fields.create(req)));
        asDemo(() -> fields.update(def.id(), req));
        try {
            assertThatThrownBy(() -> product("CF sans obligatoire", Map.of()))
                    .isInstanceOf(ApiException.class).hasMessageContaining("Référence interne labo");
            assertThat(product("CF avec obligatoire", Map.of("obligatoire", "LB-1")).attributes())
                    .containsEntry("obligatoire", "LB-1");
            // Code et type figés
            assertThatThrownBy(() -> asDemo(() -> fields.update(def.id(), new FieldRequest("obligatoire", "X",
                    FieldType.NUMBER, null, true, false, false, 9, true)))).isInstanceOf(ApiException.class);
        } finally {
            // Désactivé : ne gêne pas les autres scénarios qui créent des articles
            asDemo(() -> fields.update(def.id(), new FieldRequest("obligatoire", "Référence interne labo",
                    FieldType.TEXT, null, true, false, false, 9, false)));
        }
        assertThat(product("CF après désactivation", Map.of()).name()).isEqualTo("CF après désactivation");
    }

    @Test
    void customFieldsAreSearchableAndFilterable() throws Exception {
        String origin = "Origine-" + UUID.randomUUID().toString().substring(0, 8);
        var a = product("CF recherche A", Map.of("origine", origin, "zone", "Coffre"));
        var b = product("CF recherche B", Map.of("origine", "Autre", "zone", "Rayon"));

        var found = asDemo(() -> catalog.search(origin.toLowerCase(), null, null, null, CatalogService.page(0, 50)));
        assertThat(found.content()).extracting(CatalogDtos.ProductResponse::id).containsExactly(a.id());

        String token = TestTokens.app(jwtService, demo.getId(), demo.getCode(), UUID.randomUUID(), List.of("catalog:read"));
        var r = mvc.perform(get("/api/v1/catalog/products").param("q", "CF recherche").param("cf.zone", "coffre")
                .header("Authorization", token)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        JsonNode content = mapper.readTree(r.getContentAsString()).get("content");
        assertThat(content).hasSize(1);
        assertThat(content.get(0).get("id").asText()).isEqualTo(a.id().toString());
        assertThat(b.id()).isNotEqualTo(a.id());

        int unknown = mvc.perform(get("/api/v1/catalog/products").param("cf.nope", "1").header("Authorization", token))
                .andReturn().getResponse().getStatus();
        assertThat(unknown).isEqualTo(400);
    }

    @Test
    void importAndExportCarryCustomFieldColumns() throws Exception {
        String name = "CF import " + UUID.randomUUID().toString().substring(0, 6);
        var stats = asDemo(() -> new TransactionTemplate(txManager).execute(s -> importer.process(ImportJob.Type.PRODUCTS,
                List.of(Map.of("nom", name, "prix_vente", "2500", "cf_zone", "Frigo", "cf_fragile", "non",
                        "cf_temp_max", "8")), "test")));
        assertThat(stats.errors()).isEmpty();
        var imported = asDemo(() -> catalog.search(name, null, null, null, CatalogService.page(0, 5))).content().get(0);
        assertThat(imported.attributes()).containsEntry("zone", "Frigo").containsEntry("fragile", false);

        var bad = asDemo(() -> new TransactionTemplate(txManager).execute(s -> importer.process(ImportJob.Type.PRODUCTS,
                List.of(Map.of("nom", name + " bis", "prix_vente", "2500", "cf_zone", "Cave")), "test")));
        assertThat(bad.skipped()).isEqualTo(1);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        asDemo(() -> new TransactionTemplate(txManager).execute(s -> {
            try {
                exporter.products(Tabular.Format.CSV, out);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
            return null;
        }));
        String csv = out.toString(StandardCharsets.UTF_8);
        String header = csv.lines().findFirst().orElseThrow();
        assertThat(header).contains("cf_zone", "cf_fragile", "cf_temp_max").doesNotContain("cf_obligatoire");
        assertThat(csv.lines().filter(l -> l.contains(name)).findFirst().orElseThrow()).contains("Frigo").contains("non");
    }
}
