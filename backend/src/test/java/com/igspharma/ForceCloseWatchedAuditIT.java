package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.finance.FinancialAuditService;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.notification.NotificationRepository;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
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
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Caisse restée ouverte fermée par le titulaire ; produit suivi (plus de 5 000 F par défaut, titulaire prévenu à chaque
 * vente) ; audit financier : une vente au détail est comparée au coût d'une unité, pas à celui de la boîte.
 */
class ForceCloseWatchedAuditIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired TenantDenominationRepository denominations;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired CashSessionRepository sessionRepo;
    @Autowired FinancialAuditService audit;
    @Autowired NotificationRepository notificationRepo;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T as(SellerContext seller, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                seller == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                seller == null ? null : seller.userId(), seller == null ? "test" : seller.name()),
                () -> new TransactionTemplate(txManager).execute(s -> action.get()));
    }

    private SellerContext seller(String username) {
        return as(null, () -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        });
    }

    private List<CashSessionService.CountLineRequest> counts(Map<Long, Integer> qty) {
        List<CurrencyDenomination> all = as(null, () -> denominations.findEnabledForTenant(demo.getId()));
        return qty.entrySet().stream().map(e -> new CashSessionService.CountLineRequest(all.stream()
                .filter(d -> d.getValue() == e.getKey()).findFirst().orElseThrow().getId(), e.getValue())).toList();
    }

    /** Boîte de 10 plaquettes : achat {@code purchase}, vente {@code sale}, plaquette à {@code retail}. */
    private UUID product(String code, long purchase, long sale, long retail) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("SUIVI " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, purchase, sale, true, 10, "plaquette", retail, 0, 0,
                true, null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L1", LocalDate.now().plusYears(2), 10, 0, null, null,
                MovementType.RECEIPT, null, null)));
        return id;
    }

    private CashSessionService.SessionResponse openSession(SellerContext s) {
        try {
            return as(s, () -> sessions.current(s));
        } catch (ApiException e) {
            return as(s, () -> sessions.open(new CashSessionService.OpenRequest("MATIN", null, counts(Map.of(5000L, 1))), s));
        }
    }

    private SaleDtos.SaleResponse sell(SellerContext s, SaleDtos.LineRequest line, long amount) {
        return as(s, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, List.of(line), null,
                null, null, null, null, null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, amount, null)),
                null, null, null, null, null, null), s));
    }

    private long unread(SellerContext u) {
        return as(u, () -> notificationRepo.countByUserIdAndReadAtIsNull(u.userId()));
    }

    @Test
    void watchedProductsForceCloseAndRetailCostAudit() {
        SellerContext owner = seller("titulaire");
        SellerContext cashier = seller("caissier");
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        // 1) produit suivi par défaut au-delà de 5 000 F la boîte ; modifiable ensuite
        UUID dear = product("CHER-" + tag, 10_000, 12_000, 1_200);
        UUID cheap = product("BAS-" + tag, 3_000, 4_500, 500);
        assertThat(as(null, () -> catalog.get(dear)).watched()).isTrue();
        assertThat(as(null, () -> catalog.get(cheap)).watched()).isFalse();

        // 2) vente d'un produit suivi par un caissier : le titulaire est prévenu ; produit non suivi : rien
        boolean ownerHadSession = hasSession(owner);
        var session = openSession(cashier);
        long before = unread(owner);
        sell(cashier, new SaleDtos.LineRequest(cheap, null, SaleMode.BOX, 1, null, null, null), 4_500);
        assertThat(unread(owner)).isEqualTo(before);
        var retailSale = sell(cashier, new SaleDtos.LineRequest(dear, null, SaleMode.UNIT, 1, null, null, null), 1_200);
        assertThat(unread(owner)).isEqualTo(before + 1);
        as(null, () -> catalog.setWatched(dear, false));
        sell(cashier, new SaleDtos.LineRequest(dear, null, SaleMode.UNIT, 1, null, null, null), 1_200);
        assertThat(unread(owner)).isEqualTo(before + 1);

        // 3) audit : plaquette vendue 1 200 pour un coût unitaire de 1 000 = pas une vente à perte, même avec le coût de
        //    la boîte resté sur la ligne (reprise) ; une boîte vendue sous son prix d'achat reste signalée
        as(null, () -> jdbc.update("update sale_lines set unit_cost = 10000 where sale_id = ?", retailSale.id()));
        openSession(owner);
        var boxLoss = sell(owner, new SaleDtos.LineRequest(dear, null, SaleMode.BOX, 1, 9_000L, null, null, "Prix étiquette"), 9_000);
        var report = as(owner, () -> audit.report(YearMonth.now(ZoneId.of("Africa/Dakar"))));
        var below = report.checks().stream().filter(c -> c.id().equals("souspa")).findFirst().orElseThrow();
        assertThat(below.items()).noneMatch(i -> i.ref().equals(retailSale.number()));
        assertThat(below.items()).anyMatch(i -> i.ref().equals(boxLoss.number()) && i.amount() == 1_000);

        // 4) caisse du caissier restée ouverte : fermée par le titulaire, sans comptage (aucun écart), caissier prévenu
        long cashierBefore = unread(cashier);
        assertThatThrownBy(() -> as(cashier, () -> sessions.forceClose(session.id(),
                new CashSessionService.ForceCloseRequest(null, "Oubli"), cashier))).extracting("code").isEqualTo(ErrorCode.FORBIDDEN);
        var closed = as(owner, () -> sessions.forceClose(session.id(), new CashSessionService.ForceCloseRequest(null,
                "Oubli de fermeture"), owner));
        assertThat(closed.status()).isEqualTo(SessionStatus.CLOSED);
        assertThat(closed.cashDifference()).isZero();
        var s = as(null, () -> sessionRepo.findById(session.id()).orElseThrow());
        assertThat(s.getSummary()).containsEntry("forcedClose", true).containsEntry("countedUnknown", true);
        assertThat(s.getDifferenceReason()).contains("Oubli de fermeture");
        assertThat(unread(cashier)).isEqualTo(cashierBefore + 1);
        assertThatThrownBy(() -> as(owner, () -> sessions.forceClose(session.id(), new CashSessionService.ForceCloseRequest(0L,
                "Encore"), owner))).extracting("code").isEqualTo(ErrorCode.CASH_SESSION_STATE);
        // le caissier peut rouvrir une caisse ; caisses ouvertes par ce test refermées (données de démo partagées)
        var reopened = openSession(cashier);
        assertThat(reopened.id()).isNotEqualTo(session.id());
        as(owner, () -> sessions.forceClose(reopened.id(), new CashSessionService.ForceCloseRequest(null, "Fin du test"), owner));
        if (!ownerHadSession) {
            var mine = as(owner, () -> sessions.current(owner));
            as(owner, () -> sessions.forceClose(mine.id(), new CashSessionService.ForceCloseRequest(null, "Fin du test"), owner));
        }
    }

    private boolean hasSession(SellerContext s) {
        try {
            as(s, () -> sessions.current(s));
            return true;
        } catch (ApiException e) {
            return false;
        }
    }
}
