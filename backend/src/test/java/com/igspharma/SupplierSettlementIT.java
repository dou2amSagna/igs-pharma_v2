package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.PayablesService;
import com.igspharma.finance.SupplierSettlementService;
import com.igspharma.finance.TreasuryService;
import com.igspharma.finance.domain.FinanceEnums.ChequeStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierInvoiceStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierPaymentMethod;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.SellerContext;
import com.igspharma.purchasing.DeliveryService;
import com.igspharma.purchasing.PurchaseEntryService;
import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.purchasing.SupplierService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Règlement groupé : la facture récapitulative d'un fournisseur (quinzaine) payée en une fois, en partie puis en totalité,
 * sur des BL déjà facturés et des BL encore sans facture ; un seul chèque ou virement ; annulation ; BL protégé.
 */
class SupplierSettlementIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired TreasuryService treasury;
    @Autowired PayablesService payables;
    @Autowired SupplierSettlementService settlements;
    @Autowired CatalogService catalog;
    @Autowired SupplierService suppliers;
    @Autowired DeliveryService deliveries;
    @Autowired PurchaseEntryService purchases;

    private Tenant demo;
    private String recap;
    private final LocalDate today = LocalDate.now(ZoneId.of("Africa/Dakar"));

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T as(SellerContext s, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                s == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER, s == null ? null : s.userId(),
                s == null ? "test" : s.name()), action);
    }

    private SellerContext seller(String username) {
        return as(null, () -> new TransactionTemplate(txManager).execute(st -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
    }

    private UUID bl(SellerContext s, UUID supplierId, UUID productId, String ref, LocalDate day, int boxes) {
        var d = as(s, () -> deliveries.create(new PurchasingDtos.DeliveryRequest(supplierId, null, ref, day, null,
                List.of(new PurchasingDtos.DeliveryLineRequest(productId, null, null, boxes, 0, "L" + ref, today.plusYears(2),
                        1000L, null, false, null, false)))));
        as(s, () -> deliveries.validate(d.id(), null));
        return d.id();
    }

    private FinanceDtos.SupplierInvoiceResponse invoice(SellerContext s, UUID deliveryId) {
        return as(s, () -> payables.get(payables.invoiceOfDelivery(deliveryId).orElseThrow().getId()));
    }

    private long balance(SellerContext s, UUID accountId) {
        return as(s, () -> treasury.listAccounts()).stream().filter(a -> a.id().equals(accountId)).findFirst().orElseThrow().balance();
    }

    @Test
    void recapInvoicePaidInOneGoPartlyThenFully() {
        SellerContext owner = seller("titulaire");
        String k = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        recap = "REC-" + k;
        var account = as(owner, () -> treasury.saveAccount(null, new FinanceDtos.BankAccountRequest("Banque RG " + k, "BICIS",
                "SN-RG-" + k, 500_000L, today.minusMonths(1), true)));
        as(owner, () -> treasury.addChequeBook(account.id(), new FinanceDtos.ChequeBookRequest(7001, 7025, null)));
        var sup = as(owner, () -> suppliers.save(null, new PurchasingDtos.SupplierRequest("RG-" + k, "Grossiste quinzaine " + k,
                null, null, null, null, null, null, null, 30, null, true, null, null)));
        var other = as(owner, () -> suppliers.save(null, new PurchasingDtos.SupplierRequest("RGX-" + k, "Autre grossiste " + k,
                null, null, null, null, null, null, null, 30, null, true, null, null)));
        UUID pid = as(owner, () -> catalog.create(new CatalogDtos.ProductRequest("RG Produit " + k, null, null, null, null, null,
                null, null, null, null, null, null, false, null, 1000L, 1500L, false, 1, null, null, 0, 0, true, null,
                List.of(), null)).id());

        // 1re quinzaine : un BL déjà facturé (facture au BL) et deux BL sans facture
        UUID bl1 = bl(owner, sup.id(), pid, "Q1A" + k, today.minusDays(12), 20);
        UUID bl2 = bl(owner, sup.id(), pid, "Q1B" + k, today.minusDays(8), 10);
        UUID bl3 = bl(owner, sup.id(), pid, "Q1C" + k, today.minusDays(3), 6);
        var inv1 = as(owner, () -> payables.create(new FinanceDtos.SupplierInvoiceRequest(sup.id(), "Q1A" + k, today.minusDays(12),
                null, null, null, 20_000, 0, List.of(bl1), false, null, null)));
        UUID otherBl = bl(owner, other.id(), pid, "X" + k, today.minusDays(2), 1);

        // garde-fous : montant au-delà du reste dû, BL d'un autre fournisseur, sélection vide
        assertThatThrownBy(() -> as(owner, () -> settlements.create(request(sup.id(), List.of(inv1.id()), List.of(bl2), 30_001,
                SupplierPaymentMethod.CASH, null)))).isInstanceOf(ApiException.class).hasMessageContaining("supérieur");
        assertThatThrownBy(() -> as(owner, () -> settlements.create(request(sup.id(), List.of(), List.of(otherBl), 1_000,
                SupplierPaymentMethod.CASH, null)))).isInstanceOf(ApiException.class).hasMessageContaining("autre fournisseur");
        assertThatThrownBy(() -> as(owner, () -> settlements.create(request(sup.id(), List.of(), List.of(), 1_000,
                SupplierPaymentMethod.CASH, null)))).isInstanceOf(ApiException.class);

        // règlement partiel par un seul chèque : 26 000 sur 36 000, du plus ancien au plus récent
        long before = balance(owner, account.id());
        var partial = as(owner, () -> settlements.create(request(sup.id(), List.of(inv1.id()), List.of(bl3, bl2), 26_000,
                SupplierPaymentMethod.CHEQUE, account.id())));
        assertThat(partial.number()).startsWith("RG-");
        assertThat(partial.totalTtc()).isEqualTo(36_000);
        assertThat(partial.totalVat()).isZero();
        assertThat(partial.amount()).isEqualTo(26_000);
        assertThat(partial.supplierInvoiceNumber()).isEqualTo("REC-" + k);
        assertThat(partial.chequeNumber()).isNotNull();
        assertThat(partial.lines()).extracting(FinanceDtos.SettlementLine::settled).containsExactly(20_000L, 6_000L, 0L);
        assertThat(partial.lines()).extracting(FinanceDtos.SettlementLine::status)
                .containsExactly(SupplierInvoiceStatus.PAID, SupplierInvoiceStatus.PARTIAL, SupplierInvoiceStatus.UNPAID);
        assertThat(invoice(owner, bl2).payments()).singleElement().satisfies(p -> {
            assertThat(p.settlementId()).isEqualTo(partial.id());
            assertThat(p.amount()).isEqualTo(6_000);
        });
        assertThat(invoice(owner, bl3).supplierInvoiceNumber()).isEqualTo("Q1C" + k); // facture au n° du BL du fournisseur
        assertThat(as(owner, () -> treasury.cheques(account.id()))).filteredOn(c -> partial.id().equals(c.refId()))
                .singleElement().satisfies(c -> {
                    assertThat(c.amount()).isEqualTo(26_000);
                    assertThat(c.refType()).isEqualTo("SUPPLIER_SETTLEMENT");
                });
        assertThat(balance(owner, account.id())).isEqualTo(before - 26_000);

        // un BL payé dans un règlement groupé ne se supprime pas seul
        assertThat(as(owner, () -> purchases.deletionPreview(bl2)).blockers()).anyMatch(b -> b.contains(partial.number()));

        // facture récapitulative complétée après coup
        var attached = as(owner, () -> settlements.attach(partial.id(), new FinanceDtos.SettlementAttachRequest(null, "REC2-" + k, today)));
        assertThat(attached.supplierInvoiceNumber()).isEqualTo("REC2-" + k);

        // annulation : factures rouvertes, chèque annulé, compte recrédité
        var cancelled = as(owner, () -> settlements.cancel(partial.id(), "Mauvais montant"));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(cancelled.lines()).extracting(FinanceDtos.SettlementLine::settled).containsOnly(0L);
        assertThat(invoice(owner, bl1).status()).isEqualTo(SupplierInvoiceStatus.UNPAID);
        assertThat(invoice(owner, bl2).paidAmount()).isZero();
        assertThat(balance(owner, account.id())).isEqualTo(before);
        assertThat(as(owner, () -> treasury.cheques(account.id()))).filteredOn(c -> partial.id().equals(c.refId()))
                .singleElement().extracting(FinanceDtos.ChequeResponse::status).isEqualTo(ChequeStatus.CANCELLED);
        assertThatThrownBy(() -> as(owner, () -> settlements.cancel(partial.id(), "Encore"))).isInstanceOf(ApiException.class);
        assertThat(as(owner, () -> purchases.deletionPreview(bl2)).blockers()).isEmpty();

        // règlement total par virement : un seul mouvement bancaire, tout est payé
        var full = as(owner, () -> settlements.create(request(sup.id(), List.of(inv1.id()), List.of(bl2, bl3), 36_000,
                SupplierPaymentMethod.TRANSFER, account.id())));
        assertThat(full.lines()).extracting(FinanceDtos.SettlementLine::status).containsOnly(SupplierInvoiceStatus.PAID);
        assertThat(balance(owner, account.id())).isEqualTo(before - 36_000);
        assertThat(as(owner, () -> treasury.transactions(account.id(), PageRequest.of(0, 50))).content())
                .filteredOn(t -> full.id().equals(t.refId())).singleElement()
                .satisfies(t -> assertThat(t.amount()).isEqualTo(-36_000));
        assertThatThrownBy(() -> as(owner, () -> settlements.create(request(sup.id(), List.of(inv1.id()), List.of(), 1,
                SupplierPaymentMethod.CASH, null)))).isInstanceOf(ApiException.class).hasMessageContaining("déjà réglée");

        assertThat(as(owner, () -> settlements.search(sup.id(), PageRequest.of(0, 10))).content())
                .extracting(FinanceDtos.SettlementResponse::status).containsExactlyInAnyOrder("ACTIVE", "CANCELLED");
    }

    private FinanceDtos.SettlementRequest request(UUID supplierId, List<UUID> invoiceIds, List<UUID> deliveryIds, long amount,
                                                  SupplierPaymentMethod method, UUID accountId) {
        return new FinanceDtos.SettlementRequest(supplierId, invoiceIds, deliveryIds, amount, today, method, accountId, null,
                null, recap, today, today.minusDays(15), today, null, "1re quinzaine");
    }
}
