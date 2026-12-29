package com.igspharma.stock;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Rapport de stock : état du jour (valeurs, péremptions comme le rapport d'inventaire, ruptures, stock bas, surstock)
 * et période (mouvements valorisés, ventes, pertes par péremption, stock sans vente). Une pharmacie neuve par test.
 */
class StockReportIT extends IntegrationTest {

    @Autowired TenantAdminService tenantAdmin;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired StockReportService reports;

    private Tenant tenant;
    private UUID ownerId;

    @BeforeEach
    void newPharmacy() {
        String code = "PH-STK-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        var created = TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                new TenantDtos.CreateTenantRequest(code, new TenantDtos.TenantInfoRequest("Pharmacie Stock",
                        null, null, null, null, null, null, null, "Dakar", null, null, null, null, null, null, null),
                        null, null, null, null, null, null, null,
                        new TenantDtos.OwnerRequest("titulaire", "Awa", "Stock", null, null))));
        tenant = tenants.findByCodeIgnoreCase(code).orElseThrow();
        ownerId = created.owner().user().id();
    }

    private <T> T as(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(tenant.getId(), tenant.getCode(), false,
                TenantContext.ActorType.USER, ownerId, "Awa Stock"), action);
    }

    /** Boîte de 3 plaquettes : prix de cession 3 000 F, prix public 4 500 F ; minimum 2, maximum 10. */
    private UUID product(String code, String lot, LocalDate expiry, int boxes) {
        UUID id = as(() -> catalog.create(new CatalogDtos.ProductRequest("STK " + code, code, null, null, null, null, null,
                null, null, null, null, null, false, null, 3000L, 4500L, true, 3, "plaquette", 1600L, 2, 10, true, null,
                List.of(), null)).id());
        as(() -> stock.receive(new StockDtos.ReceiptRequest(id, lot, expiry, boxes, 0, null, null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private void sellOneBox(UUID productId) {
        SellerContext seller = as(() -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findById(ownerId).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
        as(() -> sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), seller));
        as(() -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(productId, null, SaleMode.BOX, 1, null, null, null)), null, null, null,
                null, null, null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4500, null)),
                null, null, null, null, null, null), seller));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object o) {
        return (List<Map<String, Object>>) o;
    }

    private static long lng(Object o) {
        return ((Number) o).longValue();
    }

    @Test
    void theReportGivesTheStockValueItsExpiryProfileAndThePeriodMovementsSalesAndLosses() {
        LocalDate today = LocalDate.now(java.time.ZoneId.of(tenant.getTimezone()));
        UUID soon = product("A", "A1", today.plusMonths(2), 4);      // vendu 1 : reste 3, se périme sous 3 mois
        UUID later = product("B", "B1", today.plusMonths(20), 12);   // surstock (maximum 10)
        UUID removed = product("C", "C1", today.minusDays(10), 1);   // périmé, retiré : rupture
        UUID expired = product("D", "D1", today.minusDays(5), 2);    // périmé encore en stock, stock bas (minimum 2)
        as(() -> stock.adjust(new StockDtos.AdjustmentRequest(removed, null, -1, 0, "EXPIRED", "Produit périmé retiré du rayon")));
        sellOneBox(soon);

        Map<String, Object> r = as(() -> reports.report(today, today));

        // état du stock : 3 + 12 + 2 boîtes à 3 000 F (prix de cession) et 4 500 F (prix public)
        Map<String, Object> st = map(r.get("stock"));
        assertThat(lng(st.get("products"))).isEqualTo(3);
        assertThat(lng(st.get("lots"))).isEqualTo(3);
        assertThat(lng(st.get("boxes"))).isEqualTo(17);
        assertThat(lng(st.get("costValue"))).isEqualTo(51_000);
        assertThat(lng(st.get("publicValue"))).isEqualTo(76_500);
        assertThat(lng(st.get("tracked"))).isEqualTo(4);
        assertThat(lng(st.get("outOfStock"))).isEqualTo(1);
        assertThat(lng(st.get("lowStock"))).isEqualTo(1);
        assertThat(lng(st.get("overStock"))).isEqualTo(1);

        // péremptions : même calcul que le rapport d'inventaire
        Map<String, Object> exp = map(r.get("expiry"));
        assertThat(lng(exp.get("expiredLots"))).isEqualTo(1);
        assertThat(lng(exp.get("expiredCost"))).isEqualTo(6_000);
        assertThat(lng(exp.get("within6Cost"))).isEqualTo(15_000);
        assertThat(((Number) exp.get("within6Pct")).doubleValue()).isEqualTo(29.4);
        assertThat(exp.get("nextExpiry")).isEqualTo(today.plusMonths(2).toString());
        assertThat(list(exp.get("soon"))).extracting(s -> s.get("lot")).containsExactly("D1", "A1");
        Map<String, Object> m24 = list(exp.get("buckets")).stream().filter(b -> "M24".equals(b.get("key"))).findFirst().orElseThrow();
        assertThat(lng(m24.get("cost"))).isEqualTo(36_000);
        List<Map<String, Object>> calendar = list(r.get("calendar"));
        assertThat(calendar).hasSize(12);
        assertThat(lng(calendar.get(2).get("cost"))).isEqualTo(9_000);
        // le périmé D1 (même s'il tombe ce mois-ci) reste dans sa tranche, pas dans le calendrier
        assertThat(calendar.stream().mapToLong(c -> lng(c.get("cost"))).sum()).isEqualTo(9_000);
        assertThat(list(r.get("shelves"))).singleElement().satisfies(s -> {
            assertThat(s.get("name")).isEqualTo("Sans rayon");
            assertThat(lng(s.get("within6Cost"))).isEqualTo(15_000);
        });

        // période : entrées, vente, retrait pour péremption ; la variation retombe sur la valeur du stock
        Map<String, Object> mv = map(r.get("movements"));
        Map<String, Object> in = list(mv.get("rows")).stream().filter(x -> "MANUAL_IN".equals(x.get("key"))).findFirst().orElseThrow();
        assertThat(((Number) in.get("quantity")).doubleValue()).isEqualTo(19.0);
        Map<String, Object> sold = list(mv.get("rows")).stream().filter(x -> "SALE".equals(x.get("key"))).findFirst().orElseThrow();
        assertThat(lng(sold.get("cost"))).isEqualTo(3_000);
        assertThat(lng(mv.get("lossCost"))).isEqualTo(3_000);
        assertThat(lng(mv.get("netCost"))).isEqualTo(51_000);
        Map<String, Object> sa = map(r.get("sales"));
        assertThat(lng(sa.get("tickets"))).isEqualTo(1);
        assertThat(lng(sa.get("revenue"))).isEqualTo(4_500);
        assertThat(lng(sa.get("margin"))).isEqualTo(1_500);
        assertThat(lng(sa.get("coverageDays"))).isEqualTo(17);
        Map<String, Object> lost = map(map(r.get("periodExpiry")).get("lost"));
        assertThat(lng(lost.get("cost"))).isEqualTo(3_000);
        assertThat(list(lost.get("top"))).singleElement().satisfies(x -> assertThat(x.get("lot")).isEqualTo("C1"));
        Map<String, Object> dormant = map(r.get("dormant"));
        assertThat(lng(dormant.get("products"))).isEqualTo(2);
        assertThat(lng(dormant.get("cost"))).isEqualTo(42_000);
        assertThat(list(r.get("topSold"))).singleElement().satisfies(x -> assertThat(lng(x.get("coverageDays"))).isEqualTo(3));

        // une période passée sans mouvement : rien sur la période, l'état du stock reste celui du jour
        Map<String, Object> old = as(() -> reports.report(today.minusMonths(3), today.minusMonths(2)));
        assertThat(lng(map(old.get("movements")).get("netCost"))).isZero();
        assertThat(lng(map(old.get("sales")).get("tickets"))).isZero();
        assertThat(map(old.get("sales")).get("coverageDays")).isNull();
        assertThat(lng(map(old.get("stock")).get("costValue"))).isEqualTo(51_000);

        // PDF au format des rapports ; dates inversées refusées
        StockReportService.Pdf pdf = as(() -> reports.pdf(today.withDayOfMonth(1), today));
        assertThat(new String(pdf.content(), 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(pdf.fileName()).isEqualTo("Rapport_stock_" + today.withDayOfMonth(1) + "_" + today + ".pdf");
        assertThatThrownBy(() -> as(() -> reports.report(today, today.minusDays(1))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
