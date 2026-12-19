package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.inventory.InventoryPhoneService;
import com.igspharma.inventory.InventoryService;
import com.igspharma.inventory.domain.InventoryCampaign;
import com.igspharma.platform.SettingsController;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.platform.tenant.Tenant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Retours du 19/12/2026 : vente hors stock d'un médicament sur ordonnance par un caissier sans PIN (titulaire prévenu),
 * fiche de la pharmacie enregistrée depuis Administration › Organisation, plusieurs postes qui comptent sous le même compte.
 */
class UrgentFixesDec19IT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired TenantDenominationRepository denominations;
    @Autowired CatalogService catalog;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired SettingsController settings;
    @Autowired InventoryService inventory;
    @Autowired InventoryPhoneService phones;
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

    private long alerts(SellerContext owner, String type) {
        return as(null, () -> jdbc.queryForObject("select count(*) from notifications where user_id = ? and message_type = ?",
                Long.class, owner.userId(), type));
    }

    private CashSessionService.SessionResponse openSession(SellerContext s) {
        try {
            return as(s, () -> sessions.current(s));
        } catch (ApiException e) {
            List<CurrencyDenomination> all = as(null, () -> denominations.findEnabledForTenant(demo.getId()));
            var line = new CashSessionService.CountLineRequest(all.stream().filter(d -> d.getValue() == 5000L).findFirst()
                    .orElseThrow().getId(), 1);
            return as(s, () -> sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of(line)), s));
        }
    }

    private SaleDtos.SaleRequest rxSale(UUID productId, SaleDtos.PrescriptionRequest rx) {
        return new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(productId, null, SaleMode.BOX, 1, null, null, null, null, true)), null, null,
                null, null, null, null, null, rx, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 3_000, null)),
                null, null, null, null, null, null);
    }

    @Test
    void cashierSellsAnOutOfStockPrescriptionDrugWithoutPin() {
        SellerContext owner = seller("titulaire");
        SellerContext cashier = seller("caissier");
        assertThat(cashier.has(SaleService.PERM_RX)).isFalse();
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        // médicament sur ordonnance, jamais reçu : stock à 0
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("INSULINE " + tag, "INS-" + tag, null, null,
                null, null, null, null, null, null, null, null, true, null, 2_000L, 3_000L, false, 1, null, null, 0, 0,
                true, null, List.of(), null)).id());
        var session = openSession(cashier);
        try {
            // ordonnance non cochée : toujours refusée
            assertThatThrownBy(() -> as(cashier, () -> sales.complete(rxSale(id, null), cashier)))
                    .extracting("code").isEqualTo(ErrorCode.PRESCRIPTION_REQUIRED);
            long oos = alerts(owner, "OUT_OF_STOCK_SALE");
            long rx = alerts(owner, "RX_SELF_CHECKED");
            // ordonnance cochée par le caissier, « Vendre quand même » : vente enregistrée sans PIN, stock négatif
            var sale = as(cashier, () -> sales.complete(rxSale(id, new SaleDtos.PrescriptionRequest(true, null, null)), cashier));
            assertThat(sale.number()).isNotBlank();
            assertThat(alerts(owner, "OUT_OF_STOCK_SALE")).isEqualTo(oos + 1);
            assertThat(alerts(owner, "RX_SELF_CHECKED")).isEqualTo(rx + 1);
            Long stockUnits = as(null, () -> jdbc.queryForObject(
                    "select coalesce(sum(sealed_boxes), 0) from batches where product_id = ?", Long.class, id));
            assertThat(stockUnits).isEqualTo(-1L);
        } finally {
            as(owner, () -> sessions.forceClose(session.id(), new CashSessionService.ForceCloseRequest(null, "Fin du test"), owner));
        }
    }

    @Test
    @org.springframework.security.test.context.support.WithMockUser(authorities = "PERM_settings:write")
    void ownerSavesThePharmacyIdentity() {
        SellerContext owner = seller("titulaire");
        Tenant before = as(null, () -> tenants.findById(demo.getId()).orElseThrow());
        try {
            var r = as(owner, () -> settings.updatePharmacy(new SettingsController.PharmacyIdentityRequest(
                    "Pharmacie Test 19/12", "Pharmacie Test SARL", "NINEA-123", "SN-DKR-2026-B-1", "Rue 10", "Ziguinchor",
                    "+221 77 000 00 00", "contact@example.test", null)));
            assertThat(r.name()).isEqualTo("Pharmacie Test 19/12");
            Tenant after = as(null, () -> tenants.findById(demo.getId()).orElseThrow());
            assertThat(after.getNinea()).isEqualTo("NINEA-123");
            assertThat(after.getRcNumber()).isEqualTo("SN-DKR-2026-B-1");
            assertThat(after.getCity()).isEqualTo("Ziguinchor");
            assertThat(after.getCode()).isEqualTo(demo.getCode());
        } finally {
            as(owner, () -> settings.updatePharmacy(new SettingsController.PharmacyIdentityRequest(before.getName(),
                    before.getLegalName(), before.getNinea(), before.getRcNumber(), before.getAddress(), before.getCity(),
                    before.getPhone(), before.getEmail(), before.getWebsite())));
        }
    }

    @Test
    void twoPostsCountUnderTheSameAccountWithoutKickingEachOther() {
        SellerContext owner = seller("titulaire");
        var campaign = as(owner, () -> inventory.create(new InventoryService.CampaignRequest("IT deux postes",
                InventoryCampaign.Location.ALL, InventoryCampaign.Scope.PARTIAL, null, null)));
        try {
            as(owner, () -> inventory.start(campaign.id()));
            Map<String, Object> first = as(owner, () -> phones.joinSelf(campaign.id(), null));
            // le même poste revient (jeton gardé) : même compteur, même jeton
            Map<String, Object> again = as(owner, () -> phones.joinSelf(campaign.id(), (String) first.get("counterToken")));
            assertThat(again.get("counterToken")).isEqualTo(first.get("counterToken"));
            // un second poste sous le même compte : nouveau compteur, le premier reste relié
            Map<String, Object> second = as(owner, () -> phones.joinSelf(campaign.id(), null));
            assertThat(second.get("counterToken")).isNotEqualTo(first.get("counterToken"));
            assertThat((String) second.get("name")).contains("(poste 2)");
            assertThat(phones.state((String) first.get("counterToken"))).containsEntry("ok", true);
            assertThat(phones.state((String) second.get("counterToken"))).containsEntry("ok", true);
        } finally {
            as(owner, () -> inventory.cancel(campaign.id()));
        }
    }
}
