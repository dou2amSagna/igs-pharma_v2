package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.dashboard.DashboardService;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.finance.FinanceReportService;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.ThresholdService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.PaymentMethodService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.reference.domain.ReferenceValueRepository;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Frais de transfert Wave / Orange Money (1 % en IGS v1, à la charge de la pharmacie), moyens de paiement
 * actifs, rapprochement net de frais, indicateurs du CRJ, seuils et listes complétées.
 */
class PaymentFeesIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired PaymentMethodService methods;
    @Autowired FinanceReportService finance;
    @Autowired DashboardService dashboard;
    @Autowired ThresholdService thresholds;
    @Autowired ReadingService readings;
    @Autowired ReferenceValueRepository referenceValues;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcTemplate jdbc;

    private Tenant demo;
    private SellerContext cashier;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        String username = "frais.caisse";
        as(null, () -> new TransactionTemplate(txManager).execute(s -> users.findByUsernameIgnoreCase(username).orElseGet(() -> {
            User u = new User();
            u.setUsername(username);
            u.setFirstName("Caisse");
            u.setLastName("Frais");
            u.setTeam("MATIN");
            u.setPasswordHash("{noop}inutilisé");
            u.setMustChangePassword(false);
            u.setRoles(new HashSet<>(Set.of(roles.findByCode("CAISSIER").orElseThrow())));
            return users.save(u);
        })));
        cashier = as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
        as(cashier, () -> {
            try {
                return sessions.current(cashier);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), cashier);
            }
        });
    }

    private <T> T as(SellerContext s, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                s == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                s == null ? null : s.userId(), s == null ? "test" : s.name()), action);
    }

    private UUID product(String code) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("FRAIS " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, 3000L, 4500L, false, 1, null, null, 0, 0, true,
                null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + code, LocalDate.now().plusYears(1), 10, 0,
                null, null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private SaleDtos.SaleResponse sell(UUID pid, List<SaleDtos.PaymentRequest> payments) {
        return as(cashier, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 1, null, null, null)), null, null, null, null,
                null, null, null, null, payments, null, null, null, null, null, null), cashier));
    }

    private static SaleDtos.PaymentRequest pay(PaymentMethod m, long amount) {
        return new SaleDtos.PaymentRequest(m, amount, null);
    }

    @Test
    void mobileMoneyFeesAreComputedAndDeductedFromExpectedSettlement() {
        var defaults = as(null, () -> methods.list());
        assertThat(defaults).anyMatch(m -> m.method() == PaymentMethod.WAVE && m.feePct().compareTo(BigDecimal.ONE) == 0)
                .anyMatch(m -> m.method() == PaymentMethod.CASH && m.feePct().signum() == 0 && m.active());
        as(null, () -> methods.update(PaymentMethod.ORANGE_MONEY,
                new PaymentMethodService.UpdateRequest(true, new BigDecimal("1.50"))));
        UUID pid = product("FEE-1");

        // Paiement combiné : 1 % sur la part Wave seulement (2 345 F -> 23 F)
        var mixed = sell(pid, List.of(pay(PaymentMethod.WAVE, 2345), pay(PaymentMethod.CASH, 2155)));
        assertThat(mixed.payments()).filteredOn(p -> p.method() == PaymentMethod.WAVE)
                .extracting(SaleDtos.PaymentResponse::feeAmount).containsExactly(23L);
        assertThat(mixed.payments()).filteredOn(p -> p.method() == PaymentMethod.CASH)
                .extracting(SaleDtos.PaymentResponse::feeAmount).containsExactly(0L);
        assertThat(mixed.total()).as("le client ne paie pas les frais").isEqualTo(4500);
        // Orange Money à 1,5 % : 67,5 -> 68 F
        var om = sell(pid, List.of(pay(PaymentMethod.ORANGE_MONEY, 4500)));
        assertThat(om.payments().get(0).feeAmount()).isEqualTo(68L);

        // Moyen désactivé : refusé
        as(null, () -> methods.update(PaymentMethod.FREE_MONEY, new PaymentMethodService.UpdateRequest(false, BigDecimal.ZERO)));
        try {
            assertThatThrownBy(() -> sell(pid, List.of(pay(PaymentMethod.FREE_MONEY, 4500))))
                    .isInstanceOf(ApiException.class).hasMessageContaining("désactivé");
        } finally {
            as(null, () -> methods.update(PaymentMethod.FREE_MONEY, new PaymentMethodService.UpdateRequest(true, BigDecimal.ZERO)));
        }
        assertThatThrownBy(() -> as(null, () -> methods.update(PaymentMethod.CASH,
                new PaymentMethodService.UpdateRequest(false, BigDecimal.ZERO)))).isInstanceOf(ApiException.class);

        // Rapprochement : le relevé Wave est comparé au montant net des frais
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Dakar"));
        long waveFees = as(null, () -> jdbc.queryForObject("""
                select coalesce(sum(p.fee_amount), 0) from sale_payments p join sales s on s.id = p.sale_id
                where p.method = 'WAVE' and s.status = 'COMPLETED' and s.completed_at >= ?
                """, Long.class, java.sql.Timestamp.from(today.atStartOfDay(ZoneId.of("Africa/Dakar")).toInstant())));
        var wave = as(null, () -> finance.daily(today)).methods().stream().filter(m -> m.method().equals("WAVE"))
                .findFirst().orElseThrow();
        assertThat(wave.fees()).isEqualTo(waveFees).isGreaterThanOrEqualTo(23);
        assertThat(wave.expectedNet()).isEqualTo(wave.expected() - wave.fees());

        // Résumé financier et CRJ : frais en charges, articles, variété
        var summary = as(null, () -> finance.summary(today, today));
        assertThat(summary.paymentFees()).isGreaterThanOrEqualTo(23 + 68);
        assertThat(summary.expensesByCategory()).containsKey("Frais des paiements mobiles (Wave, Orange Money…)");
        var kpis = as(null, () -> dashboard.kpis(today, today));
        assertThat(kpis.paymentFees()).isEqualTo(summary.paymentFees());
        assertThat(kpis.itemsSold()).isGreaterThanOrEqualTo(2);
        assertThat(kpis.variety()).isGreaterThanOrEqualTo(1);
        assertThat(kpis.prescriptions()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void thresholdsListsAndReadingsFromIgsV1AreAvailable() {
        var t = as(null, () -> thresholds.get());
        assertThat(t.expiryWarningDays()).isPositive();
        var saved = as(null, () -> thresholds.update(new ThresholdService.Thresholds(120, 45, 8, 30)));
        assertThat(saved.orderCoverDays()).isEqualTo(8);
        as(null, () -> thresholds.update(t));

        assertThat(referenceValues.existsByListTypeAndCode("ADJUSTMENT_REASON", "DONATION")).isTrue();
        assertThat(referenceValues.existsByListTypeAndCode("SUPPLIER_RETURN_REASON", "UNDER_DELIVERED")).isTrue();
        assertThat(as(null, () -> readings.listTypes())).extracting(ReadingService.TypeResponse::code)
                .contains("LUMINOSITE", "INDEX_COMPTEUR");
        assertThat(as(null, () -> jdbc.queryForList("select code from expense_categories", String.class)))
                .contains("ASSURANCE", "SECURITE_SOCIALE", "ORDRE");
    }
}
