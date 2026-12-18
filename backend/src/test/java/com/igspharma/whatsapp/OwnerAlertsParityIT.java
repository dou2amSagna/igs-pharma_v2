package com.igspharma.whatsapp;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.finance.MonthlyStatementJob;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Alertes au titulaire ajoutées avec la parité du template : produits surveillés à la vente (à chaque vente ou à partir
 * d'une quantité, ou tous les produits sur liste) et résumé financier du mois envoyé une seule fois.
 */
class OwnerAlertsParityIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired CatalogService catalog;
    @Autowired ProductRepository products;
    @Autowired WatchedProductService watched;
    @Autowired MonthlyStatementJob monthly;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcTemplate jdbc;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    @AfterEach
    void clearWatched() {
        asDemo(() -> watched.save(new WatchedProductService.Request(false, List.of())));
    }

    private <T> T asDemo(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                TenantContext.ActorType.SYSTEM, null, "test"), action);
    }

    private UUID product(String name) {
        return asDemo(() -> catalog.create(new CatalogDtos.ProductRequest(name, null, null, null, null, null, null, null,
                null, null, null, null, false, null, 1000L, 1500L, false, 10, null, null, 0, 0, true, null, List.of(),
                null)).id());
    }

    private Map<UUID, Product> load(UUID... ids) {
        return asDemo(() -> products.findAllById(List.of(ids))).stream().collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    @Test
    void watchedProductsAlertAtEachSaleOrFromAQuantity() {
        UUID each = product("SURV À chaque vente");
        UUID fromThree = product("SURV À partir de 3");
        UUID other = product("SURV Non surveillé");
        var saved = asDemo(() -> watched.save(new WatchedProductService.Request(false, List.of(
                new WatchedProductService.Item(each, 0), new WatchedProductService.Item(fromThree, 3)))));
        assertThat(saved.items()).extracting(WatchedProductService.ItemRow::productId).containsExactly(each, fromThree);
        assertThat(saved.items().get(1).minQty()).isEqualTo(3);

        Map<UUID, Product> prods = load(each, fromThree, other);
        Map<UUID, Integer> small = new LinkedHashMap<>();
        small.put(each, 1);
        small.put(fromThree, 2);
        small.put(other, 5);
        assertThat(asDemo(() -> watched.matches(small, prods))).containsExactly("SURV À chaque vente ×1");

        Map<UUID, Integer> big = new LinkedHashMap<>();
        big.put(fromThree, 3);
        assertThat(asDemo(() -> watched.matches(big, prods))).containsExactly("SURV À partir de 3 ×3");

        // plus rien de suivi : aucune alerte (fiches relues, comme à chaque vente)
        asDemo(() -> watched.save(new WatchedProductService.Request(false, List.of())));
        assertThat(asDemo(() -> watched.matches(small, load(each, fromThree, other)))).isEmpty();
    }

    @Test
    void monthlyStatementIsSentOncePerMonth() {
        YearMonth month = YearMonth.of(2020, 1);
        Supplier<Boolean> send = () -> asDemo(() -> new TransactionTemplate(txManager).execute(s -> monthly.sendFor(demo.getId(), month)));
        long before = asDemo(() -> jdbc.queryForObject("select count(*) from notifications where message_type = 'MONTHLY_STATEMENT'", Long.class));
        assertThat(send.get()).isTrue();
        assertThat(send.get()).isFalse();
        assertThat(asDemo(() -> jdbc.queryForObject("select count(*) from notifications where message_type = 'MONTHLY_STATEMENT'", Long.class)))
                .isGreaterThan(before);
    }
}
