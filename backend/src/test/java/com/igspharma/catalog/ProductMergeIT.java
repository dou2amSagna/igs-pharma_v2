package com.igspharma.catalog;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.customfield.CustomFieldDefinition.FieldType;
import com.igspharma.customfield.CustomFieldService;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.JwtService;
import com.igspharma.stock.ShelfReserveService;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Fusion d'articles en double : rattachement du stock et de l'historique, contrôles, droits. */
class ProductMergeIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired CatalogService catalog;
    @Autowired ProductMergeService merges;
    @Autowired StockService stock;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired CustomFieldService fields;
    @Autowired ShelfReserveService shelfReserve;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        asDemo(() -> fields.list().stream().filter(f -> f.code().equals("note")).findFirst()
                .orElseGet(() -> fields.create(new CustomFieldService.FieldRequest("note", "Note", FieldType.TEXT,
                        null, false, false, false, 0, true))));
    }

    private <T> T asDemo(Supplier<T> action) {
        return TenantContext.asTenant(demo.getId(), null, action::get);
    }

    private UUID product(String name, String ean, int unitsPerBox, int boxes, int looseUnits, String dci) {
        UUID id = asDemo(() -> catalog.create(new CatalogDtos.ProductRequest(name, null, dci, null, null, null, null,
                null, null, null, null, null, false, null, 2000L, 3000L, unitsPerBox > 1, unitsPerBox,
                unitsPerBox > 1 ? "plaquette" : null, unitsPerBox > 1 ? 1200L : null, 0, 0, true, Map.of("note", name),
                ean == null ? List.of() : List.of(new CatalogDtos.BarcodeDto(CodeType.EAN, ean)), null)).id());
        if (boxes > 0 || looseUnits > 0) {
            asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + name.hashCode(),
                    LocalDate.now().plusYears(2), boxes, looseUnits, null, null, MovementType.RECEIPT, null, null)));
        }
        return id;
    }

    private int units(UUID id) {
        return asDemo(() -> stock.productStock(id)).totalUnits();
    }

    @Test
    void everyForeignKeyToProductsIsHandledByTheMerge() {
        Set<String> referencing = new TreeSet<>(jdbc.queryForList("""
                select distinct cl.relname from pg_constraint c
                join pg_class cl on cl.oid = c.conrelid
                join pg_attribute a on a.attrelid = c.conrelid and a.attnum = any(c.conkey)
                where c.contype = 'f' and c.confrelid = 'products'::regclass and a.attname = 'product_id'
                """, String.class));
        assertThat(referencing).as("Nouvelle table liée aux articles : l'ajouter à ProductMergeService.REFERENCING_TABLES")
                .isEqualTo(new TreeSet<>(java.util.stream.Stream.of(ProductMergeService.REFERENCING_TABLES,
                        ProductMergeService.HISTORICAL_TABLES, ProductMergeService.CUMULATED_TABLES)
                        .flatMap(List::stream).toList()));
    }

    @Test
    void duplicatesAreMergedWithTheirStockAndHistory() {
        UUID target = product("Paracétamol 500 mg cp B/20", "6111000000017", 1, 3, 0, null);
        UUID dup = product("PARACETAMOL 500MG CP", "6111000000024", 1, 2, 0, "paracétamol");
        assertThat(units(target)).isEqualTo(3);

        var result = asDemo(() -> merges.merge(target, new ProductMergeService.MergeRequest(List.of(dup), "doublon v1")));

        assertThat(result.mergedIds()).containsExactly(dup);
        assertThat(result.moved()).containsEntry("batches", 1).containsEntry("product_barcodes", 1);
        assertThat(result.target().dci()).as("informations manquantes reprises").isEqualTo("paracétamol");
        assertThat(result.target().attributes()).containsEntry("note", "Paracétamol 500 mg cp B/20");
        assertThat(units(target)).as("stock cumulé").isEqualTo(5);
        assertThat(units(dup)).isZero();
        // Le code-barres du doublon désigne désormais l'article conservé
        assertThat(asDemo(() -> catalog.lookup("6111000000024")).id()).isEqualTo(target);
        var merged = asDemo(() -> catalog.get(dup));
        assertThat(merged.status()).isEqualTo(ProductStatus.INACTIVE);
        assertThat(merged.mergedIntoId()).isEqualTo(target);
        Long movements = asDemo(() -> jdbc.queryForObject(
                "select count(*) from stock_movements where product_id = ?", Long.class, dup));
        assertThat(movements).isZero();
        Long audited = asDemo(() -> jdbc.queryForObject(
                "select count(*) from audit_log where action = 'PRODUCT_MERGED' and entity_id = ?", Long.class,
                target.toString()));
        assertThat(audited).isEqualTo(1);

        // Un doublon fusionné ne revient pas et ne se fusionne pas deux fois
        assertThatThrownBy(() -> asDemo(() -> catalog.setStatus(dup, ProductStatus.ACTIVE)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> asDemo(() -> merges.merge(target, new ProductMergeService.MergeRequest(List.of(dup), null))))
                .isInstanceOf(ApiException.class).hasMessageContaining("déjà été fusionné");
    }

    @Test
    void reservesOfDuplicatesAreAddedToTheKeptProduct() {
        UUID target = product("Amoxicilline 500 mg gél B/12", "6111000000031", 1, 3, 0, null);
        UUID dup = product("AMOXICILLINE 500MG GEL", "6111000000048", 1, 2, 0, null);
        asDemo(() -> shelfReserve.transfer(target, new ShelfReserveService.TransferRequest(2,
                ShelfReserveService.Direction.TO_RESERVE, "Magasin A", "test", null)));
        asDemo(() -> shelfReserve.transfer(dup, new ShelfReserveService.TransferRequest(1,
                ShelfReserveService.Direction.TO_RESERVE, "Magasin B", "test", null)));

        var result = asDemo(() -> merges.merge(target, new ProductMergeService.MergeRequest(List.of(dup), "doublon")));

        assertThat(result.moved()).containsEntry("product_reserves", 1).containsEntry("reserve_transfers", 1);
        var row = asDemo(() -> shelfReserve.rowsFor(java.util.Set.of(target))).get(target);
        assertThat(row.reserve()).as("boîtes en réserve cumulées").isEqualTo(3);
        assertThat(row.total()).isEqualByComparingTo("5");
        assertThat(row.shelf()).as("au rayon = total - réserve").isEqualByComparingTo("2");
        assertThat(row.location()).as("emplacement de l'article conservé gardé").isEqualTo("Magasin A");
        Long left = asDemo(() -> jdbc.queryForObject("select count(*) from product_reserves where product_id = ?", Long.class, dup));
        assertThat(left).isZero();
        Long history = asDemo(() -> jdbc.queryForObject("select count(*) from reserve_transfers where product_id = ?", Long.class, target));
        assertThat(history).as("historique des transferts rattaché").isEqualTo(2);
    }

    @Test
    void invalidMergesAreRefused() {
        UUID a = product("Merge A", null, 1, 1, 0, null);
        UUID b = product("Merge B détail ouvert", null, 3, 1, 2, null);
        assertThatThrownBy(() -> asDemo(() -> merges.merge(a, new ProductMergeService.MergeRequest(List.of(a), null))))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.VALIDATION_FAILED);
        // Unités au détail ouvertes avec un conditionnement différent : conversion impossible
        assertThatThrownBy(() -> asDemo(() -> merges.merge(a, new ProductMergeService.MergeRequest(List.of(b), null))))
                .isInstanceOf(ApiException.class).hasMessageContaining("conditionnement différent");
        assertThat(units(b)).isEqualTo(5);
        assertThat(asDemo(() -> catalog.get(b)).mergedIntoId()).isNull();
    }

    @Test
    void onlyCatalogManagersCanMerge() throws Exception {
        UUID a = product("Merge droits A", null, 1, 0, 0, null);
        UUID b = product("Merge droits B", null, 1, 0, 0, null);
        String body = "{\"sourceIds\":[\"" + b + "\"]}";
        UUID userId = UUID.randomUUID();
        String cashier = TestTokens.app(jwtService, demo.getId(), demo.getCode(), userId, List.of("pos:sell", "catalog:read"));
        String owner = TestTokens.app(jwtService, demo.getId(), demo.getCode(), userId, List.of("catalog:write"));
        int denied = mvc.perform(post("/api/v1/catalog/products/" + a + "/merge").header("Authorization", cashier)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
        int ok = mvc.perform(post("/api/v1/catalog/products/" + a + "/merge").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
        assertThat(denied).isEqualTo(403);
        assertThat(ok).isEqualTo(200);
    }
}
