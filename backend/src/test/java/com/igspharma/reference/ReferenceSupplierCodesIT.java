package com.igspharma.reference;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V45 (codes des grossistes et CIP repris des extranets) rejouée sur des fiches du référentiel dans leur état d'avant :
 * fiche retrouvée par ses codes ou par sa désignation, codes ajoutés, report sur les fiches de la pharmacie, code en
 * vigueur à la place d'un code pré-rempli absent du catalogue du grossiste, code saisi par la pharmacie jamais touché,
 * rejeu sans effet.
 */
class ReferenceSupplierCodesIT extends IntegrationTest {

    private static final String MIGRATION = "db/migration/V45__reference_supplier_codes.sql";

    @Autowired TenantRepository tenants;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager txManager;

    private <T> T platform(Supplier<T> action) {
        return TenantContext.asPlatform(action);
    }

    private UUID globalSupplier(String code) {
        return platform(() -> jdbc.queryForObject("select id from global_suppliers where code = ?", UUID.class, code));
    }

    private UUID ref(String designation, String[]... codes) {
        UUID id = UUID.randomUUID();
        platform(() -> {
            jdbc.update("insert into global_products (id, designation) values (?, ?)", id, designation);
            for (String[] c : codes) {
                jdbc.update("insert into global_product_codes (id, global_product_id, code_type, code, supplier_id) values (?, ?, ?, ?, ?)",
                        UUID.randomUUID(), id, c[0], c[1], c.length > 2 ? globalSupplier(c[2]) : null);
            }
            return null;
        });
        return id;
    }

    private List<String> codes(UUID globalId, String type, String supplier) {
        return platform(() -> jdbc.queryForList("""
                select c.code from global_product_codes c left join global_suppliers s on s.id = c.supplier_id
                where c.global_product_id = ? and c.code_type = ? and (cast(? as text) is null or s.code = ?) order by c.code
                """, String.class, globalId, type, supplier, supplier));
    }

    private void runMigration() {
        platform(() -> new TransactionTemplate(txManager).execute(s -> {
            ScriptUtils.executeSqlScript(DataSourceUtils.getConnection(dataSource),
                    new EncodedResource(new ClassPathResource(MIGRATION), StandardCharsets.UTF_8));
            return null;
        }));
    }

    @Test
    void referenceCodesFromWholesalerCatalogues() {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        // État d'avant, tel que catalogue-base.csv l'avait chargé
        UUID aciclovir = ref("ACICLOVIR ARROW cp 200MG B/25", new String[]{"CIP", "3593058"},
                new String[]{"SUPPLIER", "3593058", "SODIPHARM"}, new String[]{"SUPPLIER", "3400930174425", "UBIPHARM"});
        UUID aglip = ref("A-GLIP 100MG CPR B/56");
        UUID litacold = ref("LITACOLD CPR B/80", new String[]{"SUPPLIER", "8081802", "UBIPHARM"});
        UUID cimetidine = ref("cimetidine cp 400mg b/100", new String[]{"CIP", "2029580"}, new String[]{"EAN", "8311679"},
                new String[]{"SUPPLIER", "2029580", "SODIPHARM"}, new String[]{"SUPPLIER", "8311679", "SODIPHARM"});

        UUID sodipharm = globalSupplier("SODIPHARM");
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID pAciclovir = UUID.randomUUID();
        UUID pCimetidine = UUID.randomUUID();
        TenantContext.asTenant(demo.getId(), demo.getCode(), () -> {
            for (UUID s : List.of(s1, s2)) {
                jdbc.update("insert into suppliers (id, tenant_id, global_supplier_id, code, name) values (?, ?, ?, ?, ?)",
                        s, demo.getId(), sodipharm, "ZV" + s.toString().substring(0, 8), "Sodipharm V45");
            }
            jdbc.update("insert into products (id, tenant_id, name, global_product_id) values (?, ?, ?, ?)",
                    pAciclovir, demo.getId(), "ACICLOVIR ARROW 200", aciclovir);
            jdbc.update("insert into products (id, tenant_id, name, global_product_id) values (?, ?, ?, ?)",
                    pCimetidine, demo.getId(), "CIMETIDINE 400", cimetidine);
            // même code chez deux fournisseurs liés à Sodipharm : pré-rempli par V40 (plus petit code, absent du
            // catalogue Sodipharm) chez l'un, saisi par la pharmacie chez l'autre
            jdbc.update("insert into product_supplier_codes (id, tenant_id, product_id, supplier_id, code, updated_by) values (?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID(), demo.getId(), pCimetidine, s1, "2029580", "Référentiel IGS");
            jdbc.update("insert into product_supplier_codes (id, tenant_id, product_id, supplier_id, code, updated_by) values (?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID(), demo.getId(), pCimetidine, s2, "2029580", "pharmacien");
        });

        runMigration();

        // fiche retrouvée par son CIP : code Sodipharm ajouté, l'ancien gardé
        assertThat(codes(aciclovir, "SUPPLIER", "SODIPHARM")).containsExactly("3400930174425", "3593058");
        // fiche sans aucun code : retrouvée par sa désignation
        assertThat(codes(aglip, "SUPPLIER", "SODIPHARM")).containsExactly("2486442");
        assertThat(codes(aglip, "SUPPLIER", "UBIPHARM")).containsExactly("3000001235309");
        // fiche retrouvée par son code Ubipharm : CIP déduit
        assertThat(codes(litacold, "CIP", null)).containsExactly("8081802");

        TenantContext.asTenant(demo.getId(), demo.getCode(), () -> {
            String sql = "select code from product_supplier_codes where product_id = ? and supplier_id = ?";
            // report sur la fiche de la pharmacie
            assertThat(jdbc.queryForList(sql, String.class, pAciclovir, s1)).containsExactly("3400930174425");
            // code pré-rempli remplacé par le code en vigueur ; code saisi par la pharmacie intact
            assertThat(jdbc.queryForList(sql, String.class, pCimetidine, s1)).containsExactly("8311679");
            assertThat(jdbc.queryForList(sql, String.class, pCimetidine, s2)).containsExactly("2029580");
        });

        // rejeu sans effet
        long before = platform(() -> jdbc.queryForObject("select count(*) from global_product_codes", Long.class));
        runMigration();
        assertThat(platform(() -> jdbc.queryForObject("select count(*) from global_product_codes", Long.class))).isEqualTo(before);
    }
}
