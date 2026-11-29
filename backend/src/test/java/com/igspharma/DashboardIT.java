package com.igspharma;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.dashboard.DashboardService;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tableau de bord : les requêtes s'exécutent sur la démo (indépendamment de l'ordre des autres tests). */
class DashboardIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired DashboardService dashboard;

    private Tenant demo;
    private final LocalDate today = LocalDate.now(ZoneId.of("Africa/Dakar"));

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T asDemo(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                TenantContext.ActorType.SYSTEM, null, "test"), action);
    }

    @Test
    void overviewAlertsAndStatistics() {
        var o = asDemo(() -> dashboard.overview(today));
        assertThat(o.comparisons()).hasSize(3);
        assertThat(o.alerts().expiredBatches()).isGreaterThanOrEqualTo(1); // lot de Vitamine C périmé de la démo
        assertThat(o.teams().date()).isEqualTo(today);
        assertThat(asDemo(() -> dashboard.hourly(today, today))).hasSize(24);
        assertThat(asDemo(() -> dashboard.series(today.minusDays(30), today, DashboardService.Granularity.DAY))).isNotNull();
        assertThat(asDemo(() -> dashboard.topProducts(today.minusDays(30), today, DashboardService.TopBy.MARGIN, 10)))
                .hasSizeLessThanOrEqualTo(10);
        assertThat(asDemo(() -> dashboard.cashiers(today.minusDays(30), today))).isNotNull();
        var stock = asDemo(() -> dashboard.stockValue(90));
        assertThat(stock.valueAtCost()).isPositive();
        assertThat(stock.valueAtSalePrice()).isGreaterThanOrEqualTo(stock.valueAtCost());
        assertThat(stock.expiredValueAtCost()).isPositive();
        var csv = asDemo(() -> dashboard.export("cashiers", today.minusDays(30), today, "CSV"));
        assertThat(new String(csv.content(), StandardCharsets.UTF_8)).contains("Caissier");
        assertThatThrownBy(() -> asDemo(() -> dashboard.series(today, today.minusDays(1), DashboardService.Granularity.DAY)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void whatsappReminderLink() {
        Tenant t = new Tenant();
        t.setName("Pharmacie Test");
        String link = DashboardService.whatsapp("77 123 45 67", "Awa", 12500, t);
        assertThat(link).startsWith("https://wa.me/221771234567?text=");
        assertThat(java.net.URLDecoder.decode(link.substring(link.indexOf('=') + 1), StandardCharsets.UTF_8))
                .contains("12 500 F").contains("Pharmacie Test");
    }
}
