package com.igspharma.migration;

import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.CustomerKind;
import com.igspharma.pos.domain.PosEnums.PayerKind;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** Reprise d'une pharmacie IGS v1 depuis une extraction MySQL fictive (src/test/resources/igs-v1/dump-test.sql). */
class IgsV1MigrationIT extends IntegrationTest {

    @Autowired IgsV1MigrationService migration;
    @Autowired TenantRepository tenants;
    @Autowired TenantAdminService tenantAdmin;
    @Autowired ProductRepository products;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired AccountService accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired com.igspharma.security.JwtService jwtService;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;

    private Tenant tenant;
    private byte[] dump;

    @BeforeEach
    void setUp() throws Exception {
        tenant = tenants.findByCodeIgnoreCase("PH-MIG-0001").orElseGet(() -> {
            TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                    new TenantDtos.CreateTenantRequest("PH-MIG-0001", new TenantDtos.TenantInfoRequest("Pharmacie Reprise",
                            null, null, null, null, null, null, null, "Bakel", null, null, null, null, null, null, null),
                            null, null, null, null, null, null, null,
                            new TenantDtos.OwnerRequest("titulaire", "Fadel", "Test", null, null))));
            return tenants.findByCodeIgnoreCase("PH-MIG-0001").orElseThrow();
        });
        dump = new ClassPathResource("igs-v1/dump-test.sql").getContentAsByteArray();
    }

    private <T> T in(Supplier<T> action) {
        return TenantContext.asTenant(tenant.getId(), tenant.getCode(), action);
    }

    private long count(String sql, Object... args) {
        return in(() -> jdbc.queryForObject(sql, Long.class, args));
    }

    private Product product(String legacy) {
        return in(() -> new TransactionTemplate(txManager).execute(s -> products.findByLegacyRef(legacy).orElseThrow()));
    }

    @Test
    void dryRunReportsWithoutWritingThenApplyMigratesAndRerunIsIdempotent() {
        // 1) Contrôle à blanc : rapport complet, rien n'est enregistré
        var dry = in(() -> migration.run(dump, false));
        assertThat(dry.applied()).isFalse();
        assertThat(dry.result()).containsEntry("articlesCrees", 4L).containsEntry("lotsOuverture", 2L);
        assertThat(dry.anomalies()).anyMatch(a -> a.contains("Stock négatif"))
                .anyMatch(a -> a.contains("Prix d'achat 5000 > prix de vente 3000"))
                .anyMatch(a -> a.contains("min 10 > max 2"))
                .anyMatch(a -> a.contains("vente 404 introuvable"))
                .anyMatch(a -> a.contains("sans tiers payant"))
                .anyMatch(a -> a.contains("1 vente(s) v1 sans ligne"));
        assertThat(dry.pharmacy()).containsEntry("denomination", "PHARMACIE MIGTEST").containsEntry("ninea", "000000001");
        assertThat(dry.usersToCreate()).extracting(IgsV1MigrationService.V1User::login).containsExactly("admin", "2CAISSECAI@pm");
        assertThat(count("select count(*) from products where legacy_ref is not null")).isZero();

        // 2) Reprise
        var applied = in(() -> migration.run(dump, true));
        assertThat(applied.applied()).isTrue();
        assertThat(applied.result()).containsEntry("articlesCrees", 4L).containsEntry("fournisseursCrees", 1L)
                .containsEntry("clientsCrees", 2L).containsEntry("tiersPayantsCrees", 1L).containsEntry("adherentsCrees", 1L)
                .containsEntry("moisHistorique", 2L).containsEntry("creancesClients", 1500L).containsEntry("avancesClients", 500L);
        assertThat(applied.result()).containsEntry("couvertureCommandeJours", 8L);
        assertThat(count("select order_cover_days from tenants where id = ?", tenant.getId())).isEqualTo(8);

        // Boîte + détail CH fusionnés : 5 boîtes et 3 unités, péremption du stock v1
        Product para = product("v1:1");
        assertThat(para.isRetailEnabled()).isTrue();
        assertThat(para.getUnitsPerBox()).isEqualTo(8);
        assertThat(para.getRetailPrice()).isEqualTo(300L);
        assertThat(para.getSalePriceBox()).isEqualTo(2000L);
        assertThat(para.getPurchasePriceBox()).isEqualTo(1400L);
        assertThat(para.getProductFamily()).isEqualTo("MEDICAMENT");
        assertThat(para.getDrugSchedule()).isEqualTo(DrugSchedule.ST);
        var paraStock = in(() -> stock.productStock(para.getId()));
        assertThat(paraStock.totalUnits()).isEqualTo(5 * 8 + 3);
        assertThat(in(() -> jdbc.queryForObject("select expiry_date from batches where product_id = ?", LocalDate.class,
                para.getId()))).isEqualTo(LocalDate.of(2028, 5, 1));
        assertThat(in(() -> jdbc.queryForList("select code from product_barcodes where product_id = ? order by code",
                String.class, para.getId()))).containsExactly("3400930000123");
        // codeSOD : code article du grossiste (bon de commande), pas un code-barres
        assertThat(in(() -> jdbc.queryForList("select s.code || ':' || c.code from product_supplier_codes c "
                + "join suppliers s on s.id = c.supplier_id where c.product_id = ?", String.class, para.getId())))
                .containsExactly("SODIPHARM:1234567");
        assertThat(in(() -> jdbc.queryForObject("select c.name from categories c join products p on p.category_id = c.id "
                + "where p.id = ?", String.class, para.getId()))).isEqualTo("SIROPS");
        assertThat(count("select count(*) from categories c join global_categories g on g.id = c.global_category_id "
                + "where c.name = 'SIROPS'")).isEqualTo(1);

        // Texte réparé, famille, TVA
        Product creme = product("v1:3");
        assertThat(creme.getName()).isEqualTo("MIGTEST crème HYDRA 50ML");
        assertThat(creme.getProductFamily()).isEqualTo("PARAPHARMACIE");
        assertThat(creme.getVatRate()).isEqualByComparingTo(new BigDecimal("18"));
        assertThat(count("select count(*) from batches where product_id = ?", creme.getId())).isZero();

        // Stock négatif : pas de lot ; péremption reprise du dernier BL ; seuils inversés corrigés
        assertThat(count("select count(*) from batches where product_id = ?", product("v1:4").getId())).isZero();
        assertThat(product("v1:4").getDrugSchedule()).isEqualTo(DrugSchedule.C);
        Product prix = product("v1:5");
        assertThat(prix.getReorderMin()).isEqualTo(2);
        assertThat(prix.getReorderMax()).isEqualTo(10);
        assertThat(in(() -> jdbc.queryForObject("select expiry_date from batches where product_id = ?", LocalDate.class,
                prix.getId()))).isEqualTo(LocalDate.of(2027, 3, 1));

        // Clients et soldes des bons (bons − versements)
        var customers = in(() -> accounts.searchCustomers("MIGTEST", null, PageRequest.of(0, 5))).content();
        assertThat(customers).hasSize(1);
        assertThat(customers.get(0).kind()).isEqualTo(CustomerKind.COMPANY);
        assertThat(in(() -> accounts.balance(AccountType.CUSTOMER, customers.get(0).id()))).isEqualTo(1500L);
        var awa = in(() -> accounts.searchCustomers("KANE", null, PageRequest.of(0, 5))).content().get(0);
        assertThat(awa.email()).isNull();
        assertThat(in(() -> accounts.balance(AccountType.CUSTOMER, awa.id()))).isEqualTo(-500L);

        // Tiers payant et adhérent
        var payer = in(() -> accounts.listPayers()).stream().filter(p -> p.name().equals("MUSUSEP MIGTEST")).findFirst()
                .orElseThrow();
        assertThat(payer.kind()).isEqualTo(PayerKind.MUTUELLE);
        var member = in(() -> accounts.searchMembers(payer.id(), "A-77", PageRequest.of(0, 5))).content().get(0);
        assertThat(member.coveragePct()).isEqualByComparingTo("80");
        assertThat(member.familyCode()).isEqualTo("F-1");

        // Fournisseurs : grossiste du référentiel retrouvé, autre fournisseur créé
        assertThat(count("select count(*) from suppliers where code = 'SODIPHARM'")).isEqualTo(1);
        assertThat(in(() -> jdbc.queryForObject("select name from suppliers where code = 'TB'", String.class)))
                .isEqualTo("TOUBA TEST BAZAR");

        // Historique mensuel : août 4 000 F (1 vente) ; septembre 1 500 + 1 000 F (2 ventes, vente vide exclue)
        List<Map<String, Object>> months = in(() -> jdbc.queryForList(
                "select to_char(month, 'YYYY-MM') m, revenue, sales_count from sales_history_months order by month"));
        assertThat(months).hasSize(2);
        assertThat(months.get(0)).containsEntry("m", "2026-08").containsEntry("revenue", 4000L).containsEntry("sales_count", 1);
        assertThat(months.get(1)).containsEntry("m", "2026-09").containsEntry("revenue", 2500L).containsEntry("sales_count", 2);

        // 3) Rejeu : aucun doublon, stock et soldes non repris deux fois
        long batchesBefore = count("select count(*) from batches");
        var again = in(() -> migration.run(dump, true));
        assertThat(again.result()).containsEntry("articlesMisAJour", 4L).doesNotContainKey("articlesCrees")
                .containsEntry("clientsExistants", 2L).containsEntry("adherentsExistants", 1L)
                .containsEntry("moisHistoriqueDejaPresents", 2L).doesNotContainKey("creancesClients");
        assertThat(count("select count(*) from products where legacy_ref is not null")).isEqualTo(4);
        assertThat(count("select count(*) from batches")).isEqualTo(batchesBefore);
        assertThat(in(() -> accounts.balance(AccountType.CUSTOMER, customers.get(0).id()))).isEqualTo(1500L);
        assertThat(count("select count(*) from audit_log where action = 'IGS_V1_MIGRATION'")).isEqualTo(2);
        assertThat(UUID.fromString(tenant.getId().toString())).isNotNull();
    }

    @Test
    void consoleRunsTheMigrationAsABackgroundJob() throws Exception {
        String console = "Bearer " + jwtService.issue(com.igspharma.security.JwtService.AUD_CONSOLE, UUID.randomUUID(),
                Map.of(com.igspharma.security.Claims.PLATFORM_ROLE, "SUPER_ADMIN", "mfa", true,
                        com.igspharma.security.Claims.NAME, "Console test")).value();
        var file = new org.springframework.mock.web.MockMultipartFile("file", "dump-test.sql", "application/sql", dump);
        var started = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .multipart("/api/console/v1/tenants/" + tenant.getId() + "/migrations/igs-v1").file(file)
                .header("Authorization", console)).andReturn().getResponse();
        assertThat(started.getStatus()).isEqualTo(202);
        String jobId = mapper.readTree(started.getContentAsString()).get("id").asText();
        com.fasterxml.jackson.databind.JsonNode job = null;
        for (int i = 0; i < 120; i++) {
            job = mapper.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .get("/api/console/v1/tenants/" + tenant.getId() + "/migrations/" + jobId)
                    .header("Authorization", console)).andReturn().getResponse().getContentAsString());
            if (!"RUNNING".equals(job.get("status").asText())) {
                break;
            }
            Thread.sleep(250);
        }
        assertThat(job.get("status").asText()).isEqualTo("DONE");
        assertThat(job.get("report").get("applied").asBoolean()).isFalse();
        assertThat(job.get("report").get("source").get("article").asInt()).isEqualTo(5);
        assertThat(job.get("startedBy").asText()).isEqualTo("Console test");
        // Une autre pharmacie ne voit pas cette reprise
        int foreign = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/console/v1/tenants/" + UUID.randomUUID() + "/migrations/" + jobId)
                .header("Authorization", console)).andReturn().getResponse().getStatus();
        assertThat(foreign).isEqualTo(404);
    }

    @Test
    void articleExportWithoutScheduleTakesItFromTheReference() {
        Tenant other = tenants.findByCodeIgnoreCase("PH-MIG-0002").orElseGet(() -> {
            TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                    new TenantDtos.CreateTenantRequest("PH-MIG-0002", new TenantDtos.TenantInfoRequest("Pharmacie Export",
                            null, null, null, null, null, null, null, "Ziguinchor", null, null, null, null, null, null, null),
                            null, null, null, null, null, null, null,
                            new TenantDtos.OwnerRequest("titulaire", "Export", "Test", null, null))));
            return tenants.findByCodeIgnoreCase("PH-MIG-0002").orElseThrow();
        });
        UUID global = UUID.randomUUID();
        jdbc.update("insert into global_products (id, designation, drug_schedule, rx_required, vat_applicable, social_list) "
                + "values (?, 'ZQEXPORT AMOXI 500MG GLLE B/12', 'A', false, true, true)", global);
        // Export CSV des articles converti (scripts/v1/csv-articles-to-dump.mjs) : ni tableau, ni liste sociale, ni TVA
        byte[] export = ("INSERT INTO `article` (`articleID`, `nom`, `idCH`, `codeArticle`, `codeSOD`, `codeUBI`, `codeLBX`, `codeDUO`) VALUES "
                + "(1, 'ZQEXPORT AMOXI 500MG GLLE B/12', 0, '', '7654321', '3401234567890', '', ''), "
                + "(2, 'ZQEXPORT ARTICLE LIBRE', 0, '', '', '', '', ''); "
                + "INSERT INTO `stock` (`idarticle`, `qteTot`, `pcuDefaut`, `ppuDefaut`) VALUES (1, 3, 1000, 1500), (2, 0, 100, 200); ")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Supplier<IgsV1MigrationService.Report> run = () -> migration.run(export, true);
        var report = TenantContext.asTenant(other.getId(), other.getCode(), run);
        assertThat(report.result()).containsEntry("articlesCrees", 2L).containsEntry("codesGrossistes", 1L)
                .containsEntry("codesBarres", 1L).containsEntry("lotsOuverture", 1L);
        TenantContext.asTenant(other.getId(), other.getCode(), () -> new TransactionTemplate(txManager).execute(s -> {
            Product amoxi = products.findByLegacyRef("v1:1").orElseThrow();
            assertThat(amoxi.getGlobalProductId()).isEqualTo(global);
            assertThat(amoxi.getDrugSchedule()).isEqualTo(DrugSchedule.A);
            assertThat(amoxi.isRxRequired()).isFalse();
            assertThat(amoxi.isSocialList()).isTrue();
            assertThat(amoxi.getVatRate()).isEqualByComparingTo(new BigDecimal("18"));
            assertThat(jdbc.queryForList("select code from product_barcodes where product_id = ?", String.class, amoxi.getId()))
                    .containsExactly("3401234567890");
            assertThat(jdbc.queryForList("select s.code || ':' || c.code from product_supplier_codes c join suppliers s "
                    + "on s.id = c.supplier_id where c.product_id = ?", String.class, amoxi.getId())).containsExactly("SODIPHARM:7654321");
            Product libre = products.findByLegacyRef("v1:2").orElseThrow();
            assertThat(libre.getDrugSchedule()).isEqualTo(DrugSchedule.NONE);
            assertThat(libre.getVatRate()).isEqualByComparingTo(BigDecimal.ZERO);
            return null;
        }));
        // Classement fait dans IGS après la reprise (catégorie, rubrique, seuils) : un rejeu le garde, rien en double
        UUID cat = UUID.randomUUID();
        TenantContext.asTenant(other.getId(), other.getCode(), () -> {
            jdbc.update("insert into categories (id, tenant_id, name) values (?, ?, 'SOLIDES')", cat, other.getId());
            return jdbc.update("update products set category_id = ?, rubric = 'R1', reorder_min = 2, reorder_max = 6 "
                    + "where legacy_ref = 'v1:1'", cat);
        });
        var again = TenantContext.asTenant(other.getId(), other.getCode(), run);
        assertThat(again.result()).containsEntry("articlesMisAJour", 2L).doesNotContainKey("codesGrossistes")
                .containsEntry("stocksDejaRepris", 1L);
        TenantContext.asTenant(other.getId(), other.getCode(), () -> new TransactionTemplate(txManager).execute(s -> {
            Product amoxi = products.findByLegacyRef("v1:1").orElseThrow();
            assertThat(amoxi.getCategoryId()).isEqualTo(cat);
            assertThat(amoxi.getRubric()).isEqualTo("R1");
            assertThat(amoxi.getReorderMin()).isEqualTo(2);
            assertThat(amoxi.getReorderMax()).isEqualTo(6);
            return null;
        }));
    }

    @Test
    void parserReadsQuotesEscapesNullsAndRepairsEncoding() {
        MysqlDump d = MysqlDump.parse(("INSERT INTO `t` (`a`, `b`, `c`) VALUES\n(1, 'l\\'aspirine; 1g', NULL),"
                + "(2, 'O''Neil', 'Ã©tÃ©');\n").getBytes(java.nio.charset.StandardCharsets.UTF_8), List.of());
        assertThat(d.rows("t")).hasSize(2);
        assertThat(d.rows("t").get(0)).containsEntry("b", "l'aspirine; 1g").containsEntry("c", null);
        assertThat(d.rows("t").get(1).get("b")).isEqualTo("O'Neil");
        assertThat(MysqlDump.repair(d.rows("t").get(1).get("c"))).isEqualTo("été");
        assertThat(MysqlDump.repair("0000-00-00")).isNull();
    }
}
