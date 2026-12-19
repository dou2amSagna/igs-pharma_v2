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
import com.igspharma.iam.UserRepository;
import com.igspharma.notification.NotificationRepository;
import com.igspharma.platform.ThresholdService;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.CustomerCreditCorrectionService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import com.igspharma.purchasing.PurchaseEntryService;
import com.igspharma.purchasing.PurchaseOrderService;
import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.purchasing.SupplierService;
import com.igspharma.stock.ProductAlertService;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Lot 2 de la parité : avoir gardé pour un client de passage (nom + téléphone), crédits clients corrigés (ajustement,
 * versement modifié ou supprimé avec la caisse clôturée recalculée), alertes produits (à zéro non commandés,
 * dormants, à retourner avec pastille).
 */
class CreditsAvoirsProductAlertsIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired TenantDenominationRepository denominations;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired CashSessionRepository sessionRepo;
    @Autowired AccountService accounts;
    @Autowired CustomerCreditCorrectionService creditCorrections;
    @Autowired com.igspharma.pos.CustomerOrderService customerOrders;
    @Autowired ProductAlertService alerts;
    @Autowired PurchaseOrderService orders;
    @Autowired PurchaseEntryService purchases;
    @Autowired SupplierService suppliers;
    @Autowired ThresholdService thresholds;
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

    private UUID product(String code, int boxes, LocalDate expiry) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("ALERTE " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, 3000L, 4500L, false, 1, null, null, 0, 0,
                true, null, List.of(), null)).id());
        if (boxes > 0) {
            as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L1", expiry, boxes, 0, null, null,
                    MovementType.RECEIPT, null, null)));
        }
        return id;
    }

    /** Caisse du titulaire (une caisse restée ouverte par un autre test est reprise) : hors transaction du test. */
    private CashSessionService.SessionResponse openSession(SellerContext owner) {
        try {
            return as(owner, () -> sessions.current(owner));
        } catch (ApiException e) {
            return as(owner, () -> sessions.open(new CashSessionService.OpenRequest("SOIR", null, counts(Map.of(5000L, 1))), owner));
        }
    }

    private static String phone() {
        return "77" + (1_000_000 + ThreadLocalRandom.current().nextInt(8_999_999));
    }

    @Test
    void moneyAvoirForAWalkInCustomer() {
        SellerContext owner = seller("titulaire");
        SellerContext cashier = seller("caissier");
        openSession(owner);
        String tel = phone();

        // argent laissé par un client de passage : fiche créée par le téléphone, avoir à son nom
        var a = as(owner, () -> customerOrders.addMoneyAvoir(new com.igspharma.pos.CustomerOrderService.MoneyAvoirRequest(null,
                "Passage Avoir", tel, 3000, true, PaymentMethod.CASH, null, "Acompte du client"), owner));
        assertThat(a.avoir()).isEqualTo(3000);
        assertThat(a.debtSettled()).isZero();
        assertThat(a.name()).isEqualTo("Passage Avoir");

        // même téléphone : même client ; avoir accordé sans encaissement par le titulaire
        var b = as(owner, () -> customerOrders.addMoneyAvoir(new com.igspharma.pos.CustomerOrderService.MoneyAvoirRequest(null,
                "Passage Avoir", tel, 1000, false, null, null, "Geste commercial"), owner));
        assertThat(b.customerId()).isEqualTo(a.customerId());
        assertThat(b.avoir()).isEqualTo(4000);
        assertThat(as(owner, () -> accounts.balance(AccountType.CUSTOMER, a.customerId()))).isEqualTo(-4000);

        // un caissier n'accorde pas d'avoir sans encaissement ; sans nom ni téléphone : refusé
        assertThatThrownBy(() -> as(cashier, () -> customerOrders.addMoneyAvoir(new com.igspharma.pos.CustomerOrderService.MoneyAvoirRequest(
                null, "Passage Avoir", tel, 500, false, null, null, "Geste"), cashier))).extracting("code").isEqualTo(ErrorCode.FORBIDDEN);
        assertThatThrownBy(() -> as(owner, () -> customerOrders.addMoneyAvoir(new com.igspharma.pos.CustomerOrderService.MoneyAvoirRequest(
                null, "Passage", "12", 500, true, PaymentMethod.WAVE, null, "Acompte"), owner))).extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(as(owner, () -> accounts.balance(AccountType.CUSTOMER, a.customerId()))).isEqualTo(-4000);
    }

    private long unread(SellerContext u) {
        return as(u, () -> notificationRepo.countByUserIdAndReadAtIsNull(u.userId()));
    }

    @Test
    void walkInAvoirAndCreditCorrectionsRecomputeClosedSession() {
        SellerContext owner = seller("titulaire");
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID p = product("AV-" + tag, 10, LocalDate.now().plusYears(2));
        var session = openSession(owner);

        // 1) avoir gardé sur une vente sans client : nom et téléphone demandés, client retrouvé ou créé
        var sale = as(owner, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(p, null, SaleMode.BOX, 2, null, null, null)), null, null, null, null, null,
                null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 9000, null)), null, null, null,
                null, null, null), owner));
        var line = List.of(new SaleDtos.ReturnLineRequest(sale.lines().get(0).id(), 1));
        assertThatThrownBy(() -> as(owner, () -> sales.createReturn(sale.id(), new SaleDtos.ReturnRequest(line, "Retour",
                "CUSTOMER_CREDIT", true, null), owner))).extracting("code").isEqualTo(ErrorCode.CUSTOMER_REQUIRED);
        String tel = phone();
        var note = as(owner, () -> sales.createReturn(sale.id(), new SaleDtos.ReturnRequest(line, "Retour", "CUSTOMER_CREDIT",
                true, null, null, "Awa Passage " + tag, tel), owner));
        assertThat(note.total()).isEqualTo(4500);
        UUID walkIn = as(owner, () -> sales.get(sale.id())).customerId();
        assertThat(walkIn).isNotNull();
        assertThat(as(owner, () -> accounts.balance(AccountType.CUSTOMER, walkIn))).isEqualTo(-4500);
        // même téléphone (autre écriture) : même client, l'avoir s'ajoute
        var sale2 = as(owner, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(p, null, SaleMode.BOX, 1, null, null, null)), null, null, null, null, null,
                null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4500, null)), null, null, null,
                null, null, null), owner));
        as(owner, () -> sales.createReturn(sale2.id(), new SaleDtos.ReturnRequest(List.of(new SaleDtos.ReturnLineRequest(
                sale2.lines().get(0).id(), 1)), "Retour", "CUSTOMER_CREDIT", true, null, null, "Awa P.",
                "+221 " + tel.substring(0, 2) + " " + tel.substring(2)), owner));
        assertThat(as(owner, () -> sales.get(sale2.id())).customerId()).isEqualTo(walkIn);
        assertThat(as(owner, () -> accounts.balance(AccountType.CUSTOMER, walkIn))).isEqualTo(-9000);

        // 2) crédit : dette reprise par ajustement, versement en espèces dans la caisse
        var debtor = as(owner, () -> accounts.walkInCustomer("Moussa Crédit " + tag, phone(), null));
        as(owner, () -> creditCorrections.adjust(debtor.getId(), new CustomerCreditCorrectionService.AdjustRequest(10_000,
                "Reprise de l'ancien cahier")));
        var st = as(owner, () -> accounts.pay(AccountType.CUSTOMER, debtor.getId(), new AccountService.PaymentRequest(3000,
                PaymentMethod.CASH, null, "Versement"), owner));
        assertThat(st.balance()).isEqualTo(7000);
        UUID paymentId = st.lines().stream().filter(l -> l.type() == AccountMovementType.PAYMENT).findFirst().orElseThrow().id();
        UUID adjustmentId = st.lines().stream().filter(l -> l.type() == AccountMovementType.ADJUSTMENT).findFirst().orElseThrow().id();
        assertThatThrownBy(() -> as(owner, () -> creditCorrections.deletePayment(debtor.getId(), adjustmentId,
                new CustomerCreditCorrectionService.DeleteRequest("Erreur")))).extracting("code").isEqualTo(ErrorCode.VALIDATION_FAILED);

        // 3) caisse clôturée, puis versement corrigé : l'attendu et l'écart de la caisse suivent
        var readings = List.of(new ReadingService.ReadingRequest("TEMP_SALLE", new BigDecimal("24"), null),
                new ReadingService.ReadingRequest("TEMP_FRIGO", new BigDecimal("5"), null),
                new ReadingService.ReadingRequest("WOYOFAL", new BigDecimal("100"), null));
        var closed = as(owner, () -> sessions.close(session.id(), new CashSessionService.CloseRequest(
                counts(Map.of(5000L, 1)), readings, "Contrôle des versements", null), owner));
        assertThat(closed.status()).isEqualTo(SessionStatus.CLOSED);
        long expected0 = closed.expectedCash();
        long gap0 = closed.cashDifference();

        var up = as(owner, () -> creditCorrections.updatePayment(debtor.getId(), paymentId,
                new CustomerCreditCorrectionService.PaymentUpdate(2000, PaymentMethod.CASH, null, "Versement", "Montant mal saisi")));
        assertThat(up.balance()).isEqualTo(8000);
        var s1 = as(owner, () -> sessionRepo.findById(session.id()).orElseThrow());
        assertThat(s1.getExpectedCash()).isEqualTo(expected0 - 1000);
        assertThat(s1.getCashDifference()).isEqualTo(gap0 + 1000);
        assertThat((List<?>) s1.getSummary().get("corrections")).isNotEmpty();

        var del = as(owner, () -> creditCorrections.deletePayment(debtor.getId(), paymentId,
                new CustomerCreditCorrectionService.DeleteRequest("Versement saisi deux fois")));
        assertThat(del.balance()).isEqualTo(10_000);
        assertThat(del.lines()).noneMatch(l -> l.type() == AccountMovementType.PAYMENT);
        assertThat(as(owner, () -> sessionRepo.findById(session.id()).orElseThrow()).getExpectedCash()).isEqualTo(expected0 - 3000);

        // ajustement à la baisse (geste commercial)
        var down = as(owner, () -> creditCorrections.adjust(debtor.getId(), new CustomerCreditCorrectionService.AdjustRequest(-1500,
                "Geste commercial")));
        assertThat(down.balance()).isEqualTo(8500);
    }

    @Test
    void zeroNotOrderedDormantAndProductsToReturn() {
        SellerContext owner = seller("titulaire");
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        var sup = as(null, () -> suppliers.list()).stream().filter(s -> s.code().equals("LABOREX")).findFirst().orElseThrow();
        assertThat(as(null, () -> thresholds.get()).dormantMonths()).isEqualTo(6);

        // 1) produit épuisé depuis 2 jours, sur aucune commande : listé et signalé une seule fois
        UUID zero = product("ZERO-" + tag, 3, LocalDate.now().plusYears(2));
        as(null, () -> {
            stock.setTotalUnits(zero, u -> 0, "Casse", "Test", null, null);
            return jdbc.update("update stock_movements set created_at = now() - interval '2 days' where product_id = ?", zero);
        });
        assertThat(as(null, () -> alerts.zeroNotOrdered())).anyMatch(r -> r.productId().equals(zero));
        long before = unread(owner);
        assertThat(as(null, () -> alerts.alertZeroNotOrdered())).isGreaterThanOrEqualTo(1);
        assertThat(unread(owner)).isEqualTo(before + 1);
        assertThat(as(null, () -> alerts.alertZeroNotOrdered())).isZero();
        // commandé (BC envoyé) : sort de la liste
        var order = as(null, () -> orders.create(new PurchasingDtos.OrderRequest(sup.id(), null, null,
                List.of(new PurchasingDtos.OrderLineRequest(zero, 5, null)))));
        as(null, () -> orders.send(order.id()));
        assertThat(as(null, () -> alerts.zeroNotOrdered())).noneMatch(r -> r.productId().equals(zero));

        // 2) produit en stock, reçu il y a 8 mois et jamais vendu : dormant (titulaire prévenu une fois)
        UUID dormant = product("DORM-" + tag, 4, LocalDate.now().plusYears(2));
        as(null, () -> jdbc.update("update batches set received_at = now() - interval '8 months' where product_id = ?", dormant));
        assertThat(as(null, () -> alerts.dormant())).anyMatch(r -> r.productId().equals(dormant) && r.units() == 4);
        assertThat(as(null, () -> alerts.alertDormant())).isGreaterThanOrEqualTo(1);
        assertThat(as(null, () -> alerts.alertDormant())).isZero();
        // dormant commandé : « à retourner », pastille gardée jusqu'au traitement
        var order2 = as(null, () -> orders.create(new PurchasingDtos.OrderRequest(sup.id(), null, null,
                List.of(new PurchasingDtos.OrderLineRequest(dormant, 2, null)))));
        long beforeFlag = unread(owner);
        as(null, () -> orders.send(order2.id()));
        assertThat(unread(owner)).isEqualTo(beforeFlag + 1);
        var flag = as(null, () -> alerts.flags()).stream().filter(f -> f.productId().equals(dormant)).findFirst().orElseThrow();
        assertThat(flag.kind()).isEqualTo(ProductAlertService.DORMANT_ORDERED);
        assertThat(flag.refNumber()).isEqualTo(order2.number());
        assertThat(as(null, () -> alerts.dormant())).anyMatch(r -> r.productId().equals(dormant) && r.toReturn());

        // 3) BL avec une péremption à moins de 6 mois ; le dormant reçu n'est pas signalé une deuxième fois
        UUID shortExp = product("PEREMP-" + tag, 0, null);
        LocalDate soon = LocalDate.now().plusMonths(3);
        var bl = as(null, () -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-RET-" + tag, null,
                List.of(new PurchasingDtos.DeliveryLineRequest(shortExp, null, null, 6, 0, "LCOURT", soon, 1000L, null, null, null, null),
                        new PurchasingDtos.DeliveryLineRequest(dormant, null, null, 2, 0, "LDORM", LocalDate.now().plusYears(2), 1000L,
                                null, null, null, null)), null)));
        var flags = as(null, () -> alerts.flags());
        assertThat(flags).filteredOn(f -> f.productId().equals(shortExp)).singleElement().satisfies(f -> {
            assertThat(f.kind()).isEqualTo(ProductAlertService.SHORT_EXPIRY);
            assertThat(f.refNumber()).isEqualTo(bl.number());
            assertThat(f.expiryDate()).isEqualTo(soon);
            assertThat(f.quantity()).isEqualTo(6);
        });
        assertThat(flags).filteredOn(f -> f.productId().equals(dormant)).hasSize(1);

        // traité : la pastille disparaît
        as(owner, () -> {
            alerts.resolve(flag.id(), new ProductAlertService.ResolveRequest("Retourné au grossiste"));
            return null;
        });
        assertThat(as(null, () -> alerts.flags())).noneMatch(f -> f.id().equals(flag.id()));
        assertThatThrownBy(() -> as(owner, () -> {
            alerts.resolve(flag.id(), null);
            return null;
        })).isInstanceOf(ApiException.class);
        assertThat(as(null, () -> alerts.summary()).toReturn()).isGreaterThanOrEqualTo(1);
    }
}
