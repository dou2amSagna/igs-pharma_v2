package com.igspharma.catalog;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.purchasing.ProductCodeResolver;
import com.igspharma.purchasing.domain.PurchasingEnums.MatchMethod;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Codes article de chaque grossiste : saisie dans la fiche produit, unicité par fournisseur, code du référentiel en
 * indication, bon de commande et bon de livraison, fusion de doublons, droits.
 */
class ProductSupplierCodeIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired CatalogService catalog;
    @Autowired ProductSupplierCodeService codes;
    @Autowired ProductCodeResolver resolver;
    @Autowired ProductMergeService merges;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T asDemo(Supplier<T> action) {
        return TenantContext.asTenant(demo.getId(), null, action::get);
    }

    private static String code7() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000));
    }

    private UUID product(String name, UUID globalId) {
        return asDemo(() -> catalog.create(new CatalogDtos.ProductRequest(name, null, null, null, null, null, null,
                null, null, null, null, null, false, null, 2000L, 3000L, false, 1, null, null, 0, 0, true, Map.of(),
                List.of(), globalId)).id());
    }

    private UUID supplier(String name, UUID globalSupplierId) {
        UUID id = UUID.randomUUID();
        asDemo(() -> jdbc.update("insert into suppliers (id, tenant_id, global_supplier_id, code, name) values (?, ?, ?, ?, ?)",
                id, demo.getId(), globalSupplierId, "ZQ" + id.toString().substring(0, 8), name));
        return id;
    }

    private String codeOf(List<ProductSupplierCodeService.SupplierCodeRow> rows, UUID supplierId, boolean reference) {
        var row = rows.stream().filter(r -> r.supplierId().equals(supplierId)).findFirst().orElseThrow();
        return reference ? row.referenceCode() : row.code();
    }

    @Test
    void eachWholesalerHasItsOwnCodeUsedForOrdersAndDeliveries() throws Exception {
        UUID globalSupplier = jdbc.queryForObject("select id from global_suppliers order by name limit 1", UUID.class);
        UUID laborex = supplier("ZQ Laborex", globalSupplier);
        UUID ubipharm = supplier("ZQ Ubipharm", null);
        // fiche du référentiel avec le code du grossiste
        UUID global = UUID.randomUUID();
        String refCode = code7();
        TenantContext.call(TenantContext.system(null, null), () -> {
            jdbc.update("insert into global_products (id, designation) values (?, 'ZQ AMOXICILLINE 500MG GLLE B/12')", global);
            jdbc.update("insert into global_product_codes (id, global_product_id, code_type, code, supplier_id) values (?, ?, 'SUPPLIER', ?, ?)",
                    UUID.randomUUID(), global, refCode, globalSupplier);
            return null;
        });
        UUID amox = product("ZQ Amoxicilline 500 mg gél B/12", global);
        UUID para = product("ZQ Paracétamol 500 mg cp B/16", null);

        // fiche en création (fiche du référentiel choisie) et fiche liée : code du référentiel en indication
        assertThat(codeOf(asDemo(() -> codes.list(null, global)), laborex, true)).isEqualTo(refCode);
        var rows = asDemo(() -> codes.list(amox, null));
        assertThat(codeOf(rows, laborex, true)).isEqualTo(refCode);
        assertThat(codeOf(rows, laborex, false)).isNull();
        // sans code de la pharmacie, le bon de commande prend celui du référentiel
        assertThat(asDemo(() -> resolver.codesFor(List.of(asDemoProduct(amox)), CodeType.SUPPLIER, laborex, globalSupplier)))
                .containsEntry(amox, refCode);

        // saisie : espaces retirés, un code par grossiste
        String own = code7();
        String spaced = own.substring(0, 3) + " " + own.substring(3);
        rows = asDemo(() -> codes.save(amox, List.of(new ProductSupplierCodeService.SupplierCodeInput(laborex, spaced),
                new ProductSupplierCodeService.SupplierCodeInput(ubipharm, "U-" + own))));
        assertThat(codeOf(rows, laborex, false)).isEqualTo(own);
        assertThat(codeOf(rows, ubipharm, false)).isEqualTo("U-" + own);
        // le code de la pharmacie l'emporte sur le référentiel
        assertThat(asDemo(() -> resolver.codesFor(List.of(asDemoProduct(amox)), CodeType.SUPPLIER, laborex, globalSupplier)))
                .containsEntry(amox, own);
        // même numéro chez un autre grossiste : accepté ; chez le même : refusé
        asDemo(() -> codes.save(para, List.of(new ProductSupplierCodeService.SupplierCodeInput(ubipharm, own))));
        assertThatThrownBy(() -> asDemo(() -> codes.save(para, List.of(new ProductSupplierCodeService.SupplierCodeInput(laborex, own)))))
                .isInstanceOf(ApiException.class).satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(ErrorCode.CONFLICT));
        assertThatThrownBy(() -> asDemo(() -> codes.save(para, List.of(new ProductSupplierCodeService.SupplierCodeInput(laborex, "1"),
                new ProductSupplierCodeService.SupplierCodeInput(laborex, "2"))))).isInstanceOf(ApiException.class);

        // bon de livraison : le code est lu chez le bon grossiste
        var fromLaborex = asDemo(() -> resolver.match(own, "ligne de BL", laborex, globalSupplier)).orElseThrow();
        assertThat(fromLaborex.product().getId()).isEqualTo(amox);
        assertThat(fromLaborex.method()).isEqualTo(MatchMethod.SUPPLIER);
        assertThat(asDemo(() -> resolver.match(own, "ligne de BL", ubipharm, null)).orElseThrow().product().getId()).isEqualTo(para);

        // code vidé : supprimé ; les autres grossistes ne changent pas
        rows = asDemo(() -> codes.save(amox, List.of(new ProductSupplierCodeService.SupplierCodeInput(ubipharm, " "))));
        assertThat(codeOf(rows, ubipharm, false)).isNull();
        assertThat(codeOf(rows, laborex, false)).isEqualTo(own);
        Long audited = asDemo(() -> jdbc.queryForObject(
                "select count(*) from audit_log where action = 'PRODUCT_SUPPLIER_CODES_UPDATED' and entity_id = ?", Long.class,
                amox.toString()));
        assertThat(audited).isEqualTo(2);

        // fusion : le code du doublon rejoint l'article conservé, sauf chez un grossiste où il en a déjà un
        UUID dup = product("ZQ AMOXICILLINE 500MG GLLE", null);
        String dupLaborex = code7();
        String dupUbi = "D-" + code7();
        asDemo(() -> codes.save(dup, List.of(new ProductSupplierCodeService.SupplierCodeInput(laborex, dupLaborex),
                new ProductSupplierCodeService.SupplierCodeInput(ubipharm, dupUbi))));
        var merged = asDemo(() -> merges.merge(amox, new ProductMergeService.MergeRequest(List.of(dup), "doublon")));
        assertThat(merged.moved()).containsEntry("product_supplier_codes", 1);
        rows = asDemo(() -> codes.list(amox, null));
        assertThat(codeOf(rows, laborex, false)).isEqualTo(own);
        assertThat(codeOf(rows, ubipharm, false)).isEqualTo(dupUbi);

        // API : lecture avec catalog:read, enregistrement avec catalog:write
        UUID userId = UUID.randomUUID();
        String reader = TestTokens.app(jwtService, demo.getId(), demo.getCode(), userId, List.of("catalog:read"));
        String writer = TestTokens.app(jwtService, demo.getId(), demo.getCode(), userId, List.of("catalog:read", "catalog:write"));
        var got = mvc.perform(get("/api/v1/catalog/supplier-codes").param("productId", amox.toString()).header("Authorization", reader))
                .andReturn().getResponse();
        assertThat(got.getStatus()).isEqualTo(200);
        assertThat(got.getContentAsString()).contains(own).contains(refCode);
        String body = "{\"codes\":[{\"supplierId\":\"" + laborex + "\",\"code\":\"" + own + "\"}]}";
        assertThat(mvc.perform(put("/api/v1/catalog/products/" + para + "/supplier-codes").header("Authorization", reader)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(put("/api/v1/catalog/products/" + para + "/supplier-codes").header("Authorization", writer)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus()).isEqualTo(409);
        String ok = "{\"codes\":[{\"supplierId\":\"" + laborex + "\",\"code\":\"" + code7() + "\"}]}";
        assertThat(mvc.perform(put("/api/v1/catalog/products/" + para + "/supplier-codes").header("Authorization", writer)
                .contentType(MediaType.APPLICATION_JSON).content(ok)).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Autowired com.igspharma.catalog.domain.ProductRepository productRepository;

    private com.igspharma.catalog.domain.Product asDemoProduct(UUID id) {
        return asDemo(() -> productRepository.findById(id).orElseThrow());
    }
}
