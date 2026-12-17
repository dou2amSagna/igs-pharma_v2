package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.inventory.InventoryService;
import com.igspharma.inventory.domain.InventoryCampaign;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Accès concurrents à la caisse : plusieurs postes vendent en même temps sur les mêmes lots,
 * un poste hors ligne renvoie deux fois la même vente, la numérotation reste continue.
 */
class ConcurrencyIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired InventoryService inventory;

    private Tenant demo;
    private SellerContext cashier1;
    private SellerContext cashier2;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        // Caissiers dédiés : les sessions ouvertes ici ne gênent pas les autres scénarios
        cashier1 = seller(cashierAccount("conc.caisse1"));
        cashier2 = seller(cashierAccount("conc.caisse2"));
        ensureSession(cashier1);
        ensureSession(cashier2);
    }

    private <T> T as(SellerContext seller, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                seller == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                seller == null ? null : seller.userId(), seller == null ? "test" : seller.name()), action);
    }

    private String cashierAccount(String username) {
        as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            if (users.findByUsernameIgnoreCase(username).isEmpty()) {
                User u = new User();
                u.setUsername(username);
                u.setFirstName("Caisse");
                u.setLastName(username);
                u.setTeam("MATIN");
                u.setPasswordHash("{noop}inutilisé");
                u.setMustChangePassword(false);
                u.setRoles(new HashSet<>(Set.of(roles.findByCode("CAISSIER").orElseThrow())));
                users.save(u);
            }
            return null;
        }));
        return username;
    }

    private SellerContext seller(String username) {
        return as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
    }

    private void ensureSession(SellerContext s) {
        as(s, () -> {
            try {
                return sessions.current(s);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), s);
            }
        });
    }

    /** Article à 4 500 la boîte, avec {@code boxes} boîtes en stock. */
    private UUID product(String code, int boxes) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("CONC " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, 3000L, 4500L, true, 3, "plaquette", 1600L, 2, 10,
                true, null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + code, LocalDate.now().plusYears(1), boxes,
                0, null, null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private SaleDtos.SaleRequest sale(UUID clientUuid, UUID productId) {
        return new SaleDtos.SaleRequest(clientUuid, SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(productId, null, SaleMode.BOX, 1, null, null, null)), null, null, null,
                null, null, null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4500, null)),
                null, null, null, null, null, null);
    }

    private int units(UUID productId) {
        return as(null, () -> stock.productStock(productId)).totalUnits();
    }

    /** Lance les tâches au même instant et renvoie leurs résultats (ou l'exception levée). */
    private List<Object> race(List<Callable<Object>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> t : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return t.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> out = new ArrayList<>();
            for (Future<Object> f : futures) {
                out.add(f.get(60, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void lastBoxCannotBeSoldTwice() throws Exception {
        UUID pid = product("LAST", 1);
        assertThat(units(pid)).isEqualTo(3);
        List<Object> results = race(List.of(
                () -> as(cashier1, () -> sales.complete(sale(UUID.randomUUID(), pid), cashier1)),
                () -> as(cashier2, () -> sales.complete(sale(UUID.randomUUID(), pid), cashier2))));

        long ok = results.stream().filter(SaleDtos.SaleResponse.class::isInstance).count();
        assertThat(ok).as("une seule vente aboutit : " + results).isEqualTo(1);
        Object refused = results.stream().filter(r -> !(r instanceof SaleDtos.SaleResponse)).findFirst().orElseThrow();
        assertThat(refused).isInstanceOf(ApiException.class);
        assertThat(((ApiException) refused).code()).isEqualTo(ErrorCode.STOCK_INSUFFICIENT);
        assertThat(units(pid)).isZero();
    }

    @Test
    void concurrentSalesNeverDriveStockNegative() throws Exception {
        UUID pid = product("MANY", 5);
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            SellerContext s = i % 2 == 0 ? cashier1 : cashier2;
            tasks.add(() -> as(s, () -> sales.complete(sale(UUID.randomUUID(), pid), s)));
        }
        List<Object> results = race(tasks);
        long ok = results.stream().filter(SaleDtos.SaleResponse.class::isInstance).count();
        assertThat(ok).as(results.toString()).isEqualTo(5);
        assertThat(units(pid)).isZero();
        Long negative = as(null, () -> jdbc.queryForObject(
                "select count(*) from batches where product_id = ? and (sealed_boxes < 0 or loose_units < 0)", Long.class, pid));
        assertThat(negative).isZero();
    }

    @Test
    void duplicateOfflineSubmissionCreatesASingleSale() throws Exception {
        UUID pid = product("DUP", 3);
        UUID clientUuid = UUID.randomUUID();
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> as(cashier1, () -> sales.complete(sale(clientUuid, pid), cashier1)));
        }
        List<Object> results = race(tasks);
        assertThat(results).as("chaque renvoi reçoit la même vente : " + results)
                .allMatch(SaleDtos.SaleResponse.class::isInstance);
        Set<UUID> ids = new HashSet<>();
        results.forEach(r -> ids.add(((SaleDtos.SaleResponse) r).id()));
        assertThat(ids).hasSize(1);
        assertThat(units(pid)).as("le stock n'est décrémenté qu'une fois").isEqualTo(9 - 3);
    }

    @Test
    void documentNumbersStayUniqueAndContiguous() throws Exception {
        UUID pid = product("NUM", 20);
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            SellerContext s = i % 2 == 0 ? cashier1 : cashier2;
            tasks.add(() -> as(s, () -> sales.complete(sale(UUID.randomUUID(), pid), s)));
        }
        List<Object> results = race(tasks);
        assertThat(results).as(results.toString()).allMatch(SaleDtos.SaleResponse.class::isInstance);
        List<Integer> numbers = results.stream().map(r -> ((SaleDtos.SaleResponse) r).number())
                .map(n -> Integer.parseInt(n.substring(n.lastIndexOf('-') + 1))).sorted().toList();
        assertThat(new HashSet<>(numbers)).hasSize(12);
        assertThat(numbers.get(11) - numbers.get(0)).as("pas de trou : " + numbers).isEqualTo(11);
    }

    @Test
    void sameCountsSentByTwoDevicesAreRecordedOnce() throws Exception {
        UUID pid = product("INV", 4);
        var campaign = as(null, () -> inventory.create(new InventoryService.CampaignRequest("Concurrence",
                InventoryCampaign.Location.ALL, InventoryCampaign.Scope.PARTIAL, null, null)));
        as(null, () -> inventory.start(campaign.id()));
        List<InventoryService.CountRequest> batch = List.of(
                new InventoryService.CountRequest(UUID.randomUUID(), pid, null, null, 2, 0, null),
                new InventoryService.CountRequest(UUID.randomUUID(), pid, null, null, 2, 0, null));
        List<Object> results = race(List.of(
                () -> as(cashier1, () -> inventory.addCounts(campaign.id(), batch)),
                () -> as(cashier2, () -> inventory.addCounts(campaign.id(), batch.reversed()))));
        assertThat(results).as(results.toString()).allMatch(InventoryService.CountsResponse.class::isInstance);
        int accepted = results.stream().mapToInt(r -> ((InventoryService.CountsResponse) r).accepted()).sum();
        assertThat(accepted).isEqualTo(2);
        Long stored = as(null, () -> jdbc.queryForObject(
                "select count(*) from inventory_counts where campaign_id = ?", Long.class, campaign.id()));
        assertThat(stored).isEqualTo(2);
        // deux saisies identiques (2 boîtes chacune) : signalées comme doublon, validées après confirmation
        assertThat(as(null, () -> inventory.duplicates(campaign.id()))).hasSize(1);
        as(null, () -> inventory.close(campaign.id(), new InventoryService.CloseRequest(null, true)));
    }
}
