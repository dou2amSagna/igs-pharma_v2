package com.igspharma.reference;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.Claims;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Classement du catalogue d'une pharmacie reprise selon le référentiel : chaque méthode de rapprochement, contrôle à
 * blanc sans écriture, champs déjà remplis jamais remplacés, rejeu sans effet, appel par la console.
 */
class CatalogClassifyIT extends IntegrationTest {

    @Autowired CatalogClassifyService classifier;
    @Autowired TenantRepository tenants;
    @Autowired TenantAdminService tenantAdmin;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;

    private Tenant tenant;
    private final Map<String, UUID> gcat = new HashMap<>();

    private <T> T in(Supplier<T> action) {
        return TenantContext.asTenant(tenant.getId(), tenant.getCode(), action);
    }

    private UUID ref(String designation, String cat, String family, String code) {
        UUID id = UUID.randomUUID();
        TenantContext.call(TenantContext.system(null, null), () -> {
            jdbc.update("insert into global_products (id, designation, category_id, rubric, product_family) values (?, ?, ?, ?, ?)",
                    id, designation, cat == null ? null : gcat.get(cat), cat, family);
            if (code != null) {
                jdbc.update("insert into global_product_codes (id, global_product_id, code_type, code) values (?, ?, 'EAN', ?)",
                        UUID.randomUUID(), id, code);
            }
            return null;
        });
        return id;
    }

    private UUID product(String name, UUID globalId, String barcode) {
        UUID id = UUID.randomUUID();
        in(() -> {
            jdbc.update("insert into products (id, tenant_id, name, global_product_id) values (?, ?, ?, ?)",
                    id, tenant.getId(), name, globalId);
            if (barcode != null) {
                jdbc.update("insert into product_barcodes (id, tenant_id, product_id, code_type, code) values (?, ?, ?, 'EAN', ?)",
                        UUID.randomUUID(), tenant.getId(), id, barcode);
            }
            return null;
        });
        return id;
    }

    private Map<String, Object> row(UUID productId) {
        return in(() -> jdbc.queryForMap("""
                select p.category_id, c.name as category, p.rubric, p.product_family, s.code as shelf, p.version
                from products p left join categories c on c.id = p.category_id left join shelves s on s.id = p.shelf_id
                where p.id = ?
                """, productId));
    }

    @Test
    void classifiesARecoveredCatalogFromTheReferenceWithoutOverwriting() throws Exception {
        tenant = TenantContext.call(TenantContext.system(null, null), () -> {
            tenantAdmin.create(new TenantDtos.CreateTenantRequest("PH-CLS-0001", new TenantDtos.TenantInfoRequest(
                    "Pharmacie Classement", null, null, null, null, null, null, null, "Dakar", null, null, null, null, null,
                    null, null), null, null, null, null, null, null, null,
                    new TenantDtos.OwnerRequest("titulaire", "Awa", "Classement", null, null)));
            return tenants.findByCodeIgnoreCase("PH-CLS-0001").orElseThrow();
        });
        jdbc.query("select code, id from global_categories where active", rs -> {
            gcat.put(rs.getString(1), rs.getObject(2, UUID.class));
        });
        assertThat(gcat).containsKeys("R1", "R4", "R7", "R14", "R17");

        // Référentiel (fiches de test, préfixe ZQ)
        UUID gLink = ref("ZQLINK cp 10MG B/20", "R1", "MEDICAMENT", null);
        ref("ZQCODE SP 100ML", "R4", "MEDICAMENT", "3999000000011");
        ref("ZQNOM CREME T/30G", "R14", "PARAPHARMACIE", null);
        ref("ZQAPPRO cp 500MG B/30", "R2", "MEDICAMENT", null);
        for (int i = 1; i <= 16; i++) {
            ref("ZQS SUPPO ADULTE " + i, "R17", "MEDICAMENT", null);
        }
        ref("ZQBRAND GEL 10G", "R14", null, null);
        ref("ZQBRAND LOTION 50ML", "R14", null, null);

        // Articles de la pharmacie (repris sans classement)
        UUID pLinked = product("Nom libre de la fiche liée", gLink, null);
        UUID pCode = product("Article au code connu", null, "3999000000011");
        UUID pName = product("zqnom crème t/30g", null, null);
        UUID pCh = product("ZQLINK CP 10MG B/20 CH", null, null);
        UUID pApprox = product("ZQAPPRO 500MG CPR B/30", null, null);
        UUID pForm = product("ZQNEW SUPPO ENFANT", null, null);
        UUID pBrand = product("ZQBRAND SHAMPOING 200ML", null, null);
        UUID pNone = product("ZQRIEN 250MG GLLE", null, null);
        // déjà classé par la pharmacie (rayon de base R3, rubrique, famille, rayon physique) : rien ne doit changer
        UUID pDone = product("ZQLINK cp 10MG B/20", null, null);
        UUID own = UUID.randomUUID();
        UUID r3 = UUID.randomUUID();
        UUID shelf = UUID.randomUUID();
        in(() -> {
            jdbc.update("insert into categories (id, tenant_id, global_category_id, name) values (?, ?, ?, 'Conseil maison')",
                    r3, tenant.getId(), gcat.get("R3"));
            jdbc.update("insert into categories (id, tenant_id, name) values (?, ?, 'Ma catégorie')", own, tenant.getId());
            jdbc.update("insert into shelves (id, tenant_id, code, name) values (?, ?, 'ETAG-A', 'Étagère A')", shelf, tenant.getId());
            jdbc.update("update products set category_id = ?, rubric = 'R3', product_family = 'MEDICAMENT', shelf_id = ? where id = ?",
                    r3, shelf, pDone);
            return null;
        });
        // catégorie personnelle sans rubrique : la catégorie reste, la rubrique et la famille sont complétées
        UUID pOwn = product("zqcode sp 100ml", null, null);
        in(() -> jdbc.update("update products set category_id = ? where id = ?", own, pOwn));
        // rubrique déjà saisie (ex. reprise IGS v1) sans catégorie
        UUID pRubric = product("Sirop sans référence", null, null);
        in(() -> jdbc.update("update products set rubric = 'R4' where id = ?", pRubric));

        // ---------------------------------------------------------------- contrôle à blanc : aucune écriture
        long categoriesBefore = in(() -> jdbc.queryForObject("select count(*) from categories", Long.class));
        long shelvesBefore = in(() -> jdbc.queryForObject("select count(*) from shelves", Long.class));
        CatalogClassifyService.Report dry = in(() -> classifier.classify(new CatalogClassifyService.Options(false, true)));
        assertThat(dry.applied()).isFalse();
        assertThat(dry.products()).isEqualTo(11);
        assertThat(dry.alreadyClassified()).isEqualTo(1);
        Map<UUID, CatalogClassifyService.Line> lines = new HashMap<>();
        dry.lines().forEach(l -> lines.put(l.productId(), l));
        assertThat(lines.get(pLinked).method()).isEqualTo("LIEE");
        assertThat(lines.get(pLinked).code()).isEqualTo("R1");
        assertThat(lines.get(pCode).method()).isEqualTo("CODE");
        assertThat(lines.get(pCode).code()).isEqualTo("R4");
        assertThat(lines.get(pName).method()).isEqualTo("NOM");
        assertThat(lines.get(pName).code()).isEqualTo("R14");
        assertThat(lines.get(pName).family()).isEqualTo("PARAPHARMACIE");
        assertThat(lines.get(pCh).method()).isEqualTo("CH_IB");
        assertThat(lines.get(pCh).code()).isEqualTo("R7");
        assertThat(lines.get(pApprox).method()).isEqualTo("APPROCHE");
        assertThat(lines.get(pApprox).code()).isEqualTo("R2");
        assertThat(lines.get(pApprox).reference()).isEqualTo("ZQAPPRO cp 500MG B/30");
        assertThat(lines.get(pForm).method()).isEqualTo("FORME");
        assertThat(lines.get(pForm).code()).isEqualTo("R17");
        assertThat(lines.get(pBrand).method()).isEqualTo("MARQUE");
        assertThat(lines.get(pBrand).code()).isEqualTo("R14");
        assertThat(lines.get(pNone).method()).isEqualTo("NON_CLASSE");
        assertThat(lines.get(pOwn).method()).isEqualTo("NOM");
        assertThat(lines.get(pOwn).fields()).doesNotContain("catégorie").contains("rubrique", "famille");
        assertThat(lines.get(pRubric).method()).isEqualTo("RUBRIQUE");
        assertThat(lines.get(pRubric).code()).isEqualTo("R4");
        assertThat(lines).doesNotContainKey(pDone);
        assertThat(dry.unclassified()).isEqualTo(1);
        assertThat(dry.categoriesCreated()).isPositive();
        assertThat(dry.shelvesCreated()).isPositive();
        // rien n'a été écrit
        assertThat(row(pLinked).get("category_id")).isNull();
        assertThat(in(() -> jdbc.queryForObject("select count(*) from categories", Long.class))).isEqualTo(categoriesBefore);
        assertThat(in(() -> jdbc.queryForObject("select count(*) from shelves", Long.class))).isEqualTo(shelvesBefore);

        // ---------------------------------------------------------------- application par la console
        String console = "Bearer " + jwtService.issue(JwtService.AUD_CONSOLE, UUID.randomUUID(),
                Map.of(Claims.PLATFORM_ROLE, "SUPER_ADMIN", "mfa", true, Claims.NAME, "Console test")).value();
        var res = mvc.perform(MockMvcRequestBuilders.post("/api/console/v1/tenants/" + tenant.getId()
                + "/catalog/classify?apply=true&shelves=true").header("Authorization", console)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(res.getContentAsString()).contains("\"applied\":true");

        assertThat(row(pLinked)).containsEntry("category", "TABLEAU A : SOLIDES (LISTE I)").containsEntry("rubric", "R1")
                .containsEntry("product_family", "MEDICAMENT").containsEntry("shelf", "R1");
        assertThat(row(pCode)).containsEntry("rubric", "R4").containsEntry("shelf", "R4");
        assertThat(row(pCh)).containsEntry("rubric", "R7").containsEntry("shelf", "R7");
        assertThat(row(pForm)).containsEntry("rubric", "R17");
        assertThat(row(pNone).get("category_id")).isNull();
        assertThat(row(pNone).get("rubric")).isNull();
        // déjà classé : intact (même version)
        Map<String, Object> done = row(pDone);
        assertThat(done).containsEntry("category", "Conseil maison").containsEntry("rubric", "R3").containsEntry("shelf", "ETAG-A");
        assertThat(((Number) done.get("version")).longValue()).isZero();
        // catégorie personnelle gardée
        assertThat(row(pOwn)).containsEntry("category", "Ma catégorie").containsEntry("rubric", "R4");
        assertThat(row(pRubric)).containsEntry("rubric", "R4").containsEntry("shelf", "R4");
        assertThat((String) row(pRubric).get("category")).isEqualTo("SIROPS");
        // la catégorie R3 existante de la pharmacie est réutilisée, pas recréée
        assertThat(in(() -> jdbc.queryForObject("select count(*) from categories where global_category_id = ?", Long.class,
                gcat.get("R3")))).isEqualTo(1);
        assertThat(in(() -> jdbc.queryForObject("select count(*) from audit_log where action = 'CATALOG_CLASSIFIED'",
                Long.class))).isEqualTo(1);

        // ---------------------------------------------------------------- rejeu : rien de nouveau
        CatalogClassifyService.Report again = in(() -> classifier.classify(new CatalogClassifyService.Options(true, true)));
        assertThat(again.categoriesCreated()).isZero();
        assertThat(again.shelvesCreated()).isZero();
        // seul l'article sans indice reste à classer ; ceux dont la famille est introuvable ne sont pas réécrits
        assertThat(again.examined()).isEqualTo(1);
        assertThat(((Number) row(pBrand).get("version")).longValue()).isEqualTo(1);
        assertThat(again.lines()).extracting(CatalogClassifyService.Line::productId).isEqualTo(List.of(pNone));

        // sans le droit console : refusé
        assertThat(mvc.perform(MockMvcRequestBuilders.post("/api/console/v1/tenants/" + tenant.getId() + "/catalog/classify"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void brandRuleGivesWayToAContradictingFormWord() {
        Map<String, Map<String, Integer>> byWord = Map.of("CAPS", Map.of("R1", 12, "R2", 8), "FL", Map.of("R4", 10, "R1", 9));
        assertThat(CatalogClassifyService.contradicted("R4", List.of("FLUDOL", "300MG", "CAPS"), byWord)).isTrue();
        assertThat(CatalogClassifyService.contradicted("R4", List.of("FLUDOL", "FL"), byWord)).isFalse();
        assertThat(CatalogClassifyService.contradicted("R1", List.of("FLUDOL", "CAPS"), byWord)).isFalse();
    }

    @Test
    void rubricSwapMigrationMovesOnlyClearlyNamedReferenceRows() throws Exception {
        jdbc.query("select code, id from global_categories where active", rs -> {
            gcat.put(rs.getString(1), rs.getObject(2, UUID.class));
        });
        UUID collyre = ref("ZQV CY 0,5% F/5ML", "R14", null, null);
        UUID creme = ref("ZQV CR DERM T/30G", "R15", null, null);
        UUID ambigu = ref("ZQV PDE OPHT CR T/5G", "R14", null, null);
        UUID gel = ref("ZQV GEL T/50G", "R14", null, null);
        UUID buvable = ref("ZQV GTTE BUV F/30ML", "R11", null, null);
        UUID auric = ref("ZQV GTTE AURC F/10ML", "R12", null, null);
        UUID crOk = ref("ZQV CRÈME DERMIQUE T/40G", "R14", null, null);
        String sql = new String(new org.springframework.core.io.ClassPathResource(
                "db/migration/V29__reference_rubric_swaps.sql").getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        TenantContext.call(TenantContext.system(null, null), () -> {
            jdbc.execute(sql);
            return null;
        });
        Map<UUID, String> expected = Map.of(collyre, "R15", creme, "R14", ambigu, "R14", gel, "R14", buvable, "R12",
                auric, "R11", crOk, "R14");
        expected.forEach((id, code) -> {
            Map<String, Object> r = jdbc.queryForMap("select c.code, gp.rubric from global_products gp "
                    + "join global_categories c on c.id = gp.category_id where gp.id = ?", id);
            assertThat(r.get("code")).as(id.toString()).isEqualTo(code);
            assertThat(r.get("rubric")).as(id.toString()).isEqualTo(code);
        });
    }
}
