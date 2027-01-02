package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.dashboard.DashboardService;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SaleCorrectionService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.Tills;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Correction d'une vente après la clôture de sa caisse : quantité changée, article oublié ajouté, ligne retirée ; stock,
 * paiement, attendu et écart de la session suivent. Détail de la page de vente par journée, équipe et caisse.
 * Le caissier corrige les ventes de sa caisse tant qu'elle est ouverte ; ensuite, le titulaire.
 */
class SaleCorrectionIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired TenantDenominationRepository denominations;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired SaleCorrectionService corrections;
    @Autowired CashSessionService sessions;
    @Autowired DashboardService dashboard;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcTemplate jdbc;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T as(SellerContext seller, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                seller == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                seller == null ? null : seller.userId(), seller == null ? "test" : seller.name()), action);
    }

    private SellerContext seller(String username) {
        return as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
    }

    private List<CashSessionService.CountLineRequest> counts(Map<Long, Integer> qty) {
        List<CurrencyDenomination> all = as(null, () -> denominations.findEnabledForTenant(demo.getId()));
        return qty.entrySet().stream().map(e -> new CashSessionService.CountLineRequest(all.stream()
                .filter(d -> d.getValue() == e.getKey()).findFirst().orElseThrow().getId(), e.getValue())).toList();
    }

    private UUID product(String code) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("CORR " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, 3000L, 4500L, true, 3, "plaquette", 1600L, 2, 10,
                true, null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L1", LocalDate.now().plusYears(1), 10, 0, null,
                null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private int units(UUID productId) {
        return as(null, () -> stock.productStock(productId)).totalUnits();
    }

    /** Vente de boîtes à 4 500, payée en espèces. */
    private SaleDtos.SaleRequest boxes(UUID productId, int qty) {
        return new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(productId, null, SaleMode.BOX, qty, null, null, null)), null, null, null, null, null,
                null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4500L * qty, null)), null, null, null,
                null, null, null);
    }

    private CashSessionService.SessionResponse till(SellerContext s, String team) {
        return as(s, () -> {
            try {
                return sessions.current(s);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest(team, null, counts(Map.of(5000L, 1))), s);
            }
        });
    }

    @Test
    void cashierCorrectsTheSalesOfHisOpenTillOnly() {
        SellerContext owner = seller("titulaire");
        SellerContext cashier = seller("caissier2");
        assertThat(cashier.has("cash:validate")).isFalse();
        assertThat(cashier.has("price:write")).isFalse();
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID p = product("CORR-C-" + tag);
        UUID q = product("CORR-D-" + tag);
        as(null, () -> Tills.closeAll(jdbc));
        var mine = till(cashier, "SOIR");
        var sale = as(cashier, () -> sales.complete(boxes(p, 2), cashier));
        var line = sale.lines().getFirst();

        // sa caisse est ouverte : il corrige sa vente (2 → 1 boîte), le stock revient
        var r1 = as(cashier, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(line.id(), 1)), List.of(), "Une boîte en trop", null), cashier));
        assertThat(r1.totalAfter()).isEqualTo(4500);
        assertThat(r1.sessionStatus()).isEqualTo("OPEN");
        assertThat(units(p)).isEqualTo(30 - 3);

        // article oublié : au prix catalogue, sans le droit « Modifier les prix »
        assertThatThrownBy(() -> as(cashier, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(), List.of(new SaleCorrectionService.LineAdd(q, SaleMode.BOX, 1, 1000L)), "Prix changé", null), cashier)))
                .isInstanceOf(ApiException.class).hasMessageContaining("Modifier les prix");
        var r2 = as(cashier, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(), List.of(new SaleCorrectionService.LineAdd(q, SaleMode.BOX, 1, null)), "Article oublié", null), cashier));
        assertThat(r2.totalAfter()).isEqualTo(9000);
        assertThat(units(q)).isEqualTo(30 - 3);

        // caisse commune : un collègue y corrige sa propre vente, pas celle d'un autre ; qui a ouvert la caisse corrige tout
        SellerContext colleague = seller("caissier");
        assertThat(till(colleague, "MATIN").id()).isEqualTo(mine.id());
        var other = as(colleague, () -> sales.complete(boxes(q, 1), colleague));
        assertThatThrownBy(() -> as(colleague, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(line.id(), 2)), List.of(), "Pas ma vente", null), colleague)))
                .isInstanceOf(ApiException.class);
        var otherLine = other.lines().getFirst();
        var r4 = as(colleague, () -> corrections.correct(other.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(otherLine.id(), 2)), List.of(), "Ma vente", null), colleague));
        // le stock d'avant la vente reste, celui d'après suit la nouvelle quantité
        assertThat(r4.sale().lines().getFirst().stockBefore()).isEqualTo(otherLine.stockBefore());
        assertThat(r4.sale().lines().getFirst().stockAfter()).isEqualTo(otherLine.stockBefore() - 6);
        as(cashier, () -> corrections.correct(other.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(otherLine.id(), 1)), List.of(), "Ma caisse", null), cashier));

        // sa caisse clôturée : la correction revient au titulaire
        var readings = List.of(new ReadingService.ReadingRequest("TEMP_SALLE", new BigDecimal("24"), null),
                new ReadingService.ReadingRequest("TEMP_FRIGO", new BigDecimal("5"), null),
                new ReadingService.ReadingRequest("WOYOFAL", new BigDecimal("100"), null));
        as(cashier, () -> sessions.close(mine.id(), new CashSessionService.CloseRequest(counts(Map.of(5000L, 1)), readings,
                "Fin de caisse", null), cashier));
        assertThatThrownBy(() -> as(cashier, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(line.id(), 2)), List.of(), "Après clôture", null), cashier)))
                .isInstanceOf(ApiException.class).hasMessageContaining("titulaire");
        var r3 = as(owner, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(line.id(), 2)), List.of(), "Corrigé par le titulaire", null), owner));
        assertThat(r3.sessionStatus()).isNotEqualTo("OPEN");
        assertThat(r3.sale().corrections()).hasSize(3);
    }

    @Test
    void correctSaleAfterClose() {
        SellerContext owner = seller("titulaire");
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID p = product("CORR-P-" + tag);
        UUID q = product("CORR-Q-" + tag);

        // caisse du soir ouverte par le titulaire (celle restée ouverte par un autre test est refermée)
        as(null, () -> Tills.closeAll(jdbc));
        var session = till(owner, "SOIR");
        var sale = as(owner, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(p, null, SaleMode.BOX, 2, null, null, null)), null, null, null, null, null,
                null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 9000, null)), null, null, null,
                null, null, null), owner));
        assertThat(sale.total()).isEqualTo(9000);
        assertThat(units(p)).isEqualTo(30 - 6);

        var readings = List.of(new ReadingService.ReadingRequest("TEMP_SALLE", new BigDecimal("24"), null),
                new ReadingService.ReadingRequest("TEMP_FRIGO", new BigDecimal("5"), null),
                new ReadingService.ReadingRequest("WOYOFAL", new BigDecimal("100"), null));
        var closed = as(owner, () -> sessions.close(session.id(), new CashSessionService.CloseRequest(
                counts(Map.of(5000L, 1)), readings, "Contrôle de la correction", null), owner));
        assertThat(closed.status()).isEqualTo(SessionStatus.CLOSED);
        long expected0 = closed.expectedCash();
        long gap0 = closed.cashDifference();

        // 1) article compté en moins (2 → 3 boîtes) et article oublié (1 boîte) : 9 000 de plus en espèces
        var line = sale.lines().getFirst();
        var r1 = as(owner, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(line.id(), 3)),
                List.of(new SaleCorrectionService.LineAdd(q, SaleMode.BOX, 1, null)), "Article oublié au passage", null), owner));
        assertThat(r1.totalBefore()).isEqualTo(9000);
        assertThat(r1.totalAfter()).isEqualTo(18_000);
        assertThat(r1.difference()).isEqualTo(9000);
        assertThat(r1.expectedCash()).isEqualTo(expected0 + 9000);
        assertThat(r1.cashDifference()).isEqualTo(gap0 - 9000);
        assertThat(r1.sale().lines()).hasSize(2);
        assertThat(r1.sale().payments()).singleElement().satisfies(x -> assertThat(x.amount()).isEqualTo(18_000));
        assertThat(r1.sale().corrections()).hasSize(1);
        assertThat(units(p)).isEqualTo(30 - 9);
        assertThat(units(q)).isEqualTo(30 - 3);
        var after1 = as(owner, () -> sessions.report(session.id(), owner)).session();
        assertThat(after1.summary().get("corrections")).asList().anySatisfy(c ->
                assertThat(((Map<?, ?>) c).get("what")).isEqualTo("SALE"));

        // 2) l'article ajouté retiré, 3 → 1 boîte : 13 500 rendus, stock remis sur ses lots
        var added = r1.sale().lines().stream().filter(l -> l.productId().equals(q)).findFirst().orElseThrow();
        var r2 = as(owner, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(line.id(), 1), new SaleCorrectionService.LineChange(added.id(), 0)),
                List.of(), "Recompte du ticket", "CASH"), owner));
        assertThat(r2.totalAfter()).isEqualTo(4500);
        assertThat(r2.difference()).isEqualTo(-13_500);
        assertThat(r2.expectedCash()).isEqualTo(expected0 - 4500);
        assertThat(r2.sale().lines()).hasSize(1);
        assertThat(r2.sale().payments()).singleElement().satisfies(x -> assertThat(x.amount()).isEqualTo(4500));
        assertThat(r2.sale().corrections()).hasSize(2);
        assertThat(units(p)).isEqualTo(30 - 3);
        assertThat(units(q)).isEqualTo(30);

        // une vente garde au moins une ligne ; rien à corriger = refus
        assertThatThrownBy(() -> as(owner, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(line.id(), 0)), List.of(), "Tout retirer", null), owner)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> as(owner, () -> corrections.correct(sale.id(), new SaleCorrectionService.CorrectionRequest(
                List.of(new SaleCorrectionService.LineChange(line.id(), 1)), List.of(), "Rien", null), owner)))
                .isInstanceOf(ApiException.class);

        // 3) « Détails » de la page de vente : la caisse, l'équipe du soir et la journée
        LocalDate today = LocalDate.now();
        var bySession = as(owner, () -> dashboard.activity(today, null, session.id(), owner.userId(), true));
        assertThat(bySession.scope()).isEqualTo("SESSION");
        assertThat(bySession.kpis().revenue()).isGreaterThanOrEqualTo(4500);
        assertThat(bySession.recent()).extracting(SaleDtos.SaleResponse::id).contains(sale.id());
        var byTeam = as(owner, () -> dashboard.activity(today, session.team(), null, owner.userId(), true));
        assertThat(byTeam.scope()).isEqualTo("TEAM");
        assertThat(byTeam.kpis().grossRevenue()).isGreaterThanOrEqualTo(bySession.kpis().grossRevenue());
        assertThat(byTeam.recent()).extracting(SaleDtos.SaleResponse::id).contains(sale.id());
        var day = as(owner, () -> dashboard.activity(today, null, null, owner.userId(), true));
        assertThat(day.scope()).isEqualTo("DAY");
        assertThat(day.sessions()).extracting(DashboardService.ActivitySession::id).contains(session.id());
        // les onglets Matin, Soir, Garde (et sans équipe) recomposent la journée
        assertThat(day.teams().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(day.kpis().revenue());
        // un vendeur ne voit que la caisse en cours et les siennes, pas la caisse clôturée d'un autre
        SellerContext cashier = seller("caissier");
        var mine = as(cashier, () -> dashboard.activity(today, null, null, cashier.userId(), false));
        assertThat(mine.fullView()).isFalse();
        assertThat(mine.sessions()).allMatch(DashboardService.ActivitySession::mine);
        assertThatThrownBy(() -> as(cashier, () -> dashboard.activity(today, null, session.id(), cashier.userId(), false)))
                .isInstanceOf(ApiException.class);
    }
}
