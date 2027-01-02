package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.documents.PosDocumentService;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.CounterService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.Tills;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Caisse commune (une seule ouverte par pharmacie, tout vendeur y encaisse) et stock avant/après de chaque ligne vendue. */
class SharedTillIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired ReadingService readings;
    @Autowired CounterService counters;
    @Autowired PosDocumentService documents;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcTemplate jdbc;

    private Tenant demo;
    private SellerContext opener;
    private SellerContext colleague;
    private SellerContext owner;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        opener = seller("caissier");
        colleague = seller("caissier2");
        owner = seller("titulaire");
        as(null, () -> Tills.closeAll(jdbc));
    }

    @AfterEach
    void tearDown() {
        as(null, () -> Tills.closeAll(jdbc));
    }

    private <T> T as(SellerContext s, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                s == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                s == null ? null : s.userId(), s == null ? "test" : s.name()), action);
    }

    private SellerContext seller(String username) {
        return as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
    }

    private CashSessionService.SessionResponse open(SellerContext s) {
        return as(s, () -> sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), s));
    }

    /** Boîte de 3 plaquettes : 4 500 la boîte, 1 600 la plaquette. */
    private UUID product(int boxes) {
        String code = "TILL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("CAISSE " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, 3000L, 4500L, true, 3, "plaquette", 1600L, 2, 10,
                true, null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L1", LocalDate.now().plusYears(1), boxes, 0, null,
                null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private SaleDtos.SaleResponse sell(SellerContext s, UUID product, SaleMode mode, int qty) {
        long due = (mode == SaleMode.BOX ? 4500L : 1600L) * qty;
        return as(s, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(product, null, mode, qty, null, null, null)), null, null, null, null, null,
                null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, due, null)), null, null, null,
                null, null, null), s));
    }

    private CashSessionService.CloseRequest closing() {
        var values = as(null, () -> readings.requiredAtClose()).stream()
                .map(code -> new ReadingService.ReadingRequest(code, new BigDecimal("20"), null)).toList();
        return new CashSessionService.CloseRequest(List.of(), values, "Test caisse commune", null);
    }

    @Test
    void onlyOneTillIsOpenAtATimeForThePharmacy() {
        var first = open(opener);
        // ni un collègue, ni le titulaire, ni la même personne n'en ouvre une deuxième
        for (SellerContext s : List.of(colleague, owner, opener)) {
            assertThatThrownBy(() -> open(s)).isInstanceOf(ApiException.class)
                    .hasMessageContaining(first.number()).hasMessageContaining(opener.name())
                    .extracting("code").isEqualTo(ErrorCode.CASH_SESSION_ALREADY_OPEN);
        }
        // un collègue vend dans la caisse mais ne la clôture pas ; une fois clôturée, une nouvelle s'ouvre
        assertThatThrownBy(() -> as(colleague, () -> sessions.close(first.id(), closing(), colleague)))
                .isInstanceOf(ApiException.class);
        as(opener, () -> sessions.close(first.id(), closing(), opener));
        var second = open(colleague);
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(as(opener, () -> sessions.current(opener)).id()).isEqualTo(second.id());
    }

    @Test
    void twoStationsOpeningAtTheSameInstantGetOneTill() throws Exception {
        var team = List.of(opener, colleague, owner, opener, colleague, owner);
        var start = new CountDownLatch(1);
        int opened = 0;
        try (var pool = Executors.newFixedThreadPool(team.size())) {
            List<Future<Boolean>> tries = new ArrayList<>();
            for (SellerContext s : team) {
                tries.add(pool.submit(() -> {
                    start.await();
                    try {
                        open(s);
                        return true;
                    } catch (ApiException e) {
                        assertThat(e).extracting("code").isEqualTo(ErrorCode.CASH_SESSION_ALREADY_OPEN);
                        return false;
                    }
                }));
            }
            start.countDown();
            for (Future<Boolean> t : tries) {
                opened += t.get() ? 1 : 0;
            }
        }
        assertThat(opened).isEqualTo(1);
        assertThat(as(null, () -> jdbc.queryForObject("select count(*) from cash_sessions where status = 'OPEN' and tenant_id = ?",
                Integer.class, demo.getId()))).isEqualTo(1);
    }

    @Test
    void everySellerSellsInTheCurrentTillUnderTheirOwnName() {
        UUID p = product(10);
        // personne n'a ouvert la caisse : pas de vente
        assertThatThrownBy(() -> sell(colleague, p, SaleMode.BOX, 1)).extracting("code").isEqualTo(ErrorCode.CASH_SESSION_REQUIRED);

        var till = open(opener);
        var mine = sell(opener, p, SaleMode.BOX, 1);
        var theirs = sell(colleague, p, SaleMode.BOX, 2);
        assertThat(mine.sessionId()).isEqualTo(till.id());
        assertThat(theirs.sessionId()).isEqualTo(till.id());
        assertThat(mine.cashierName()).isEqualTo(opener.name());
        assertThat(theirs.cashierName()).isEqualTo(colleague.name());
        assertThat(theirs.cashierId()).isEqualTo(colleague.userId());

        // l'argent des deux vendeurs est dans le même tiroir, le détail par vendeur est gardé à la clôture
        var closed = as(opener, () -> sessions.close(till.id(), closing(), opener));
        assertThat(closed.expectedCash()).isEqualTo(4500 * 3);
        var report = as(owner, () -> sessions.report(till.id(), owner)).session();
        assertThat((List<?>) report.summary().get("bySeller")).extracting(x -> String.valueOf(((Map<?, ?>) x).get("name")))
                .containsExactlyInAnyOrder(opener.name(), colleague.name());
        assertThat(as(owner, () -> documents.cashReport(till.id(), owner))).startsWith("%PDF".getBytes());
        assertThatThrownBy(() -> sell(colleague, p, SaleMode.BOX, 1)).extracting("code").isEqualTo(ErrorCode.CASH_SESSION_REQUIRED);
    }

    @Test
    void eachSoldLineKeepsTheStockBeforeAndAfterTheSale() {
        UUID p = product(10);
        open(opener);
        // 10 boîtes de 3 = 30 unités ; le même produit revendu a son propre avant/après
        assertStock(sell(opener, p, SaleMode.BOX, 2), 30, 24);
        assertStock(sell(colleague, p, SaleMode.UNIT, 1), 24, 23);
        assertStock(sell(opener, p, SaleMode.BOX, 1), 23, 20);

        // même produit deux fois dans une vente (boîte et plaquette) : les lignes se suivent
        var both = as(opener, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, List.of(
                new SaleDtos.LineRequest(p, null, SaleMode.BOX, 1, null, null, null),
                new SaleDtos.LineRequest(p, null, SaleMode.UNIT, 2, null, null, null)), null, null, null, null, null, null, null,
                null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4500 + 3200, null)), null, null, null, null, null,
                null), opener));
        assertThat(both.lines()).extracting(SaleDtos.LineResponse::stockBefore).containsExactlyInAnyOrder(20, 17);
        assertThat(both.lines()).extracting(SaleDtos.LineResponse::stockAfter).containsExactlyInAnyOrder(17, 15);
        assertThat(as(null, () -> stock.productStock(p)).totalUnits()).isEqualTo(15);

        // relu plus tard (liste des ventes de la caisse) : mêmes chiffres
        var again = as(opener, () -> sales.get(both.id()));
        assertThat(again.lines()).extracting(SaleDtos.LineResponse::stockUnitsPerBox).containsOnly(3);
        assertThat(again.lines()).extracting(SaleDtos.LineResponse::stockAfter).containsExactlyInAnyOrder(17, 15);
    }

    private static void assertStock(SaleDtos.SaleResponse sale, int before, int after) {
        assertThat(sale.lines()).singleElement().satisfies(l -> {
            assertThat(l.stockBefore()).isEqualTo(before);
            assertThat(l.stockAfter()).isEqualTo(after);
        });
    }

    @Test
    void basketOfACounterIsCashedOnceByAnySellerAndARemovedCounterComesBack() {
        UUID p = product(5);
        open(opener);
        String name = "P-" + (System.nanoTime() % 1_000_000);
        var counter = as(opener, () -> counters.save(null, new CounterService.CounterRequest(name, null, 1, null, null)));
        var held = as(opener, () -> sales.hold(basket(p, null, null), opener));
        as(opener, () -> counters.assign(counter.id(), held.id()));

        var pay = List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4500, null));
        var sold = as(colleague, () -> sales.complete(basket(p, held.id(), pay), colleague));
        assertThat(sold.cashierName()).isEqualTo(colleague.name());
        // l'autre poste avait encore le même panier à l'écran : il n'est pas encaissé deux fois
        assertThatThrownBy(() -> as(opener, () -> sales.complete(basket(p, held.id(), pay), opener)))
                .isInstanceOf(ApiException.class).hasMessageContaining("déjà été encaissé");
        assertThat(as(null, () -> stock.productStock(p)).totalUnits()).isEqualTo(12);

        as(owner, () -> counters.save(counter.id(), new CounterService.CounterRequest(name, null, 1, null, false)));
        var back = as(colleague, () -> counters.save(null, new CounterService.CounterRequest(name, null, 1, null, null)));
        assertThat(back.id()).isEqualTo(counter.id());
        assertThat(back.active()).isTrue();
    }

    private SaleDtos.SaleRequest basket(UUID p, UUID heldId, List<SaleDtos.PaymentRequest> payments) {
        return new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, "COMPTOIR",
                List.of(new SaleDtos.LineRequest(p, null, SaleMode.BOX, 1, null, null, null)), null, null, null, null, null,
                null, null, null, payments, null, null, heldId, null, null, null);
    }
}
