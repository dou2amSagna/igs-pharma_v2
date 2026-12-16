package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.PromotionService;
import com.igspharma.catalog.ShelfBoardService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.PayerBillingService;
import com.igspharma.finance.domain.FinanceEnums.PayerInvoiceStatus;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.CustomerOrderService;
import com.igspharma.pos.MarketingService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CustomerOrder;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.PayerKind;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V47 : avoirs clients (paiement d'avance, disponibilité, remise en plusieurs fois), promotions appliquées par la
 * caisse, classement par rayon, relances et vœux, règlement direct du tiers payant.
 */
class AvoirsPromotionsIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired AccountService accounts;
    @Autowired CustomerOrderService orders;
    @Autowired PromotionService promotions;
    @Autowired ShelfBoardService shelfBoard;
    @Autowired MarketingService marketing;
    @Autowired PayerBillingService payerBilling;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    private Tenant demo;
    private SellerContext owner;
    private String k;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        owner = as(null, () -> new TransactionTemplate(txManager).execute(st -> {
            var u = users.findByUsernameIgnoreCase("titulaire").orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
        as(owner, () -> {
            try {
                return sessions.current(owner);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), owner);
            }
        });
        k = String.valueOf(System.nanoTime() % 1_000_000);
    }

    private <T> T as(SellerContext s, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                s == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                s == null ? null : s.userId(), s == null ? "test" : s.name()), action);
    }

    private UUID product(String name, long price, boolean rx, int boxes) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest(name, null, null, null, null,
                null, null, null, null, null, null, null, rx, null, 1000L, price, false, 1, null, null, 0, 0, true,
                null, List.of(), null)).id());
        if (boxes > 0) {
            receive(id, boxes);
        }
        return id;
    }

    private void receive(UUID id, int boxes) {
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + UUID.randomUUID().toString().substring(0, 8),
                LocalDate.now().plusYears(1), boxes, 0, null, null, MovementType.RECEIPT, null, null)));
    }

    private SaleDtos.SaleResponse sell(UUID customerId, UUID payerId, List<SaleDtos.LineRequest> lines,
                                       List<SaleDtos.PaymentRequest> payments) {
        return as(owner, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, lines, null,
                null, customerId, null, null, payerId, null, null, payments, null, null, null, null, null, null), owner));
    }

    private static SaleDtos.LineRequest box(UUID pid, int qty) {
        return new SaleDtos.LineRequest(pid, null, SaleMode.BOX, qty, null, null, null);
    }

    @Test
    void avoirIsPaidInAdvanceToldAndServedInSeveralTimes() {
        UUID p1 = product("AVOIR UN " + k, 3000, false, 0);
        UUID p2 = product("AVOIR DEUX " + k, 3000, false, 0);
        String phone = "+221 76" + String.format("%07d", Long.parseLong(k));

        var a = as(owner, () -> orders.createAvoir(new CustomerOrderService.AvoirRequest(null, "Awa Avoir " + k, phone,
                List.of(new CustomerOrderService.LineRequest(p1, 1), new CustomerOrderService.LineRequest(p2, 2)), 9000L,
                PaymentMethod.CASH, null, "Revient vendredi", CustomerOrder.Delivery.PICKUP, null), owner));
        assertThat(a.kind()).isEqualTo(CustomerOrder.Kind.AVOIR);
        assertThat(a.number()).startsWith("BAV-");
        assertThat(a.total()).isEqualTo(9000);
        assertThat(a.deposit()).isEqualTo(9000);
        assertThat(a.state()).isEqualTo("WAIT");
        assertThat(a.waitMessage()).contains("Nous vous prévenons sur WhatsApp");
        assertThat(as(null, () -> accounts.balance(AccountType.CUSTOMER, a.customerId()))).isEqualTo(-9000);
        // le même numéro retrouve le même client
        var again = as(owner, () -> orders.createAvoir(new CustomerOrderService.AvoirRequest(null, "Awa", phone,
                List.of(new CustomerOrderService.LineRequest(p1, 1)), 0L, null, null, null, null, null), owner));
        assertThat(again.customerId()).isEqualTo(a.customerId());
        as(owner, () -> orders.cancel(again.id(), new CustomerOrderService.CancelRequest("Erreur de saisie", false), owner));
        // téléphone obligatoire
        assertThatThrownBy(() -> as(owner, () -> orders.createAvoir(new CustomerOrderService.AvoirRequest(null, "Sans Numéro",
                "77", List.of(new CustomerOrderService.LineRequest(p1, 1)), 0L, null, null, null, null, null), owner)))
                .isInstanceOf(ApiException.class).hasMessageContaining("WhatsApp");

        // un produit arrive : en partie disponible ; il est remis tout de suite
        receive(p1, 1);
        assertThat(as(owner, () -> orders.get(a.id())).state()).isEqualTo("PART");
        var s1 = sell(a.customerId(), null, List.of(box(p1, 1)), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CREDIT, 3000, null)));
        var part = as(owner, () -> orders.collect(a.id(), s1.id()));
        assertThat(part.status()).isEqualTo(CustomerOrder.Status.PENDING);
        assertThat(part.lines()).filteredOn(l -> l.productId().equals(p1)).first()
                .satisfies(l -> assertThat(l.remaining()).isZero());
        assertThat(part.served()).isEqualTo(3000);
        assertThat(part.contacts()).extracting(CustomerOrder.Contact::how).contains("PAY", "SERVE");
        // la même vente ne se décompte pas deux fois
        assertThat(as(owner, () -> orders.collect(a.id(), s1.id())).served()).isEqualTo(3000);

        // le reste arrive : à prévenir (WhatsApp automatique indisponible en test) ; le message parle du retrait
        receive(p2, 5);
        var ready = as(owner, () -> orders.list(CustomerOrder.Kind.AVOIR, true)).stream().filter(o -> o.id().equals(a.id()))
                .findFirst().orElseThrow();
        assertThat(ready.state()).isEqualTo("READY");
        assertThat(ready.readyAt()).isNotNull();
        assertThat(ready.readyMessage()).contains("2 × AVOIR DEUX").contains("Déjà réglé").contains("livrer");
        var told = as(owner, () -> orders.contact(a.id(), new CustomerOrderService.ContactRequest("WHATSAPP", null), owner));
        assertThat(told.state()).isEqualTo("TOLD");
        assertThat(told.contacts()).last().satisfies(c -> assertThat(c.ok()).isTrue());

        var s2 = sell(a.customerId(), null, List.of(box(p2, 2)), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CREDIT, 6000, null)));
        var done = as(owner, () -> orders.collect(a.id(), s2.id()));
        assertThat(done.status()).isEqualTo(CustomerOrder.Status.COLLECTED);
        assertThat(done.state()).isEqualTo("DONE");
        assertThat(done.saleIds()).containsExactly(s1.id(), s2.id());
        assertThat(as(null, () -> accounts.balance(AccountType.CUSTOMER, a.customerId()))).isZero();
        // les commandes clients ne mélangent pas les avoirs
        assertThat(as(owner, () -> orders.list(false))).extracting(CustomerOrderService.OrderResponse::id).doesNotContain(a.id());
    }

    @Test
    void avoirCancelledKeepsOnlyWhatWasNotServed() {
        UUID p1 = product("AVOIR ANNULE " + k, 2000, false, 1);
        UUID p2 = product("AVOIR RUPTURE " + k, 2000, false, 0);
        var a = as(owner, () -> orders.createAvoir(new CustomerOrderService.AvoirRequest(null, "Moussa Annule " + k,
                "+221 78" + String.format("%07d", Long.parseLong(k)), List.of(new CustomerOrderService.LineRequest(p1, 1),
                new CustomerOrderService.LineRequest(p2, 1)), 1000L, PaymentMethod.CASH, null, null,
                CustomerOrder.Delivery.DELIVERY, "Parcelles U17"), owner));
        assertThat(a.deliveryAddress()).isEqualTo("Parcelles U17");
        var paid = as(owner, () -> orders.deposit(a.id(), new CustomerOrderService.DepositRequest(10_000, PaymentMethod.WAVE, "W-1"), owner));
        assertThat(paid.deposit()).isEqualTo(4000); // le paiement s'arrête au total de l'avoir
        var s1 = sell(a.customerId(), null, List.of(box(p1, 1)), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CREDIT, 2000, null)));
        as(owner, () -> orders.collect(a.id(), s1.id()));
        var cancelled = as(owner, () -> orders.cancel(a.id(), new CustomerOrderService.CancelRequest("Le client a renoncé", true), owner));
        assertThat(cancelled.status()).isEqualTo(CustomerOrder.Status.CANCELLED);
        assertThat(cancelled.cancelReason()).contains("remboursé 2");
        assertThat(as(null, () -> accounts.balance(AccountType.CUSTOMER, a.customerId()))).isZero();
    }

    @Test
    void promotionPriceIsAppliedByTheTill() {
        UUID p = product("PROMO CREME " + k, 3000, false, 10);
        UUID rx = product("PROMO RX " + k, 3000, true, 10);
        assertThatThrownBy(() -> as(owner, () -> promotions.save(null, new PromotionService.PromotionRequest("Interdite", "PCT",
                BigDecimal.TEN, null, null, true, true, List.of(new PromotionService.ItemRequest(rx, null))))))
                .isInstanceOf(ApiException.class).hasMessageContaining("ordonnance");
        // tableau A, B ou C : sur ordonnance, refusé ; ST (sans liste) : accepté comme un produit conseil
        UUID listA = product("PROMO LISTE A " + k, 3000, false, 0);
        UUID st = product("PROMO ST " + k, 3000, false, 0);
        as(null, () -> jdbc.update("update products set drug_schedule = case when id = ? then 'A' else 'ST' end where id in (?, ?)",
                listA, listA, st));
        assertThatThrownBy(() -> as(owner, () -> promotions.save(null, new PromotionService.PromotionRequest("Liste A", "PCT",
                BigDecimal.TEN, null, null, false, true, List.of(new PromotionService.ItemRequest(listA, null))))))
                .isInstanceOf(ApiException.class).hasMessageContaining("ordonnance");
        assertThat(as(owner, () -> promotions.save(null, new PromotionService.PromotionRequest("Sans liste " + k, "PCT",
                BigDecimal.TEN, null, null, false, false, List.of(new PromotionService.ItemRequest(st, null))))).items())
                .singleElement().satisfies(i -> assertThat(i.price()).isEqualTo(2700));
        assertThatThrownBy(() -> as(owner, () -> promotions.save(null, new PromotionService.PromotionRequest("Trop chère", "PRICE",
                null, null, null, true, true, List.of(new PromotionService.ItemRequest(p, 3000L))))))
                .isInstanceOf(ApiException.class).hasMessageContaining("inférieur");

        var promo = as(owner, () -> promotions.save(null, new PromotionService.PromotionRequest("Fête des mères " + k, "PCT",
                new BigDecimal("20"), LocalDate.now().minusDays(1), LocalDate.now().plusDays(7), true, true,
                List.of(new PromotionService.ItemRequest(p, null)))));
        assertThat(promo.number()).startsWith("PR-");
        assertThat(promo.state()).isEqualTo("LIVE");
        assertThat(promo.items()).singleElement().satisfies(i -> {
            assertThat(i.price()).isEqualTo(2400);
            assertThat(i.pct()).isEqualTo(20);
            assertThat(i.loss()).isFalse();
        });
        assertThat(as(owner, () -> promotions.activeFor(List.of(p, rx)))).containsOnlyKeys(p);

        var sale = sell(null, null, List.of(box(p, 2)), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4800, null)));
        assertThat(sale.total()).isEqualTo(4800);
        assertThat(sale.lines()).singleElement().satisfies(l -> {
            assertThat(l.unitPrice()).isEqualTo(2400);
            assertThat(l.promotionId()).isEqualTo(promo.id());
            assertThat(l.promoBasePrice()).isEqualTo(3000);
            assertThat(l.listPrice()).isNull(); // pas un prix modifié à la caisse
        });
        var stats = as(owner, () -> promotions.get(promo.id())).stats();
        assertThat(stats.quantity()).isEqualTo(2);
        assertThat(stats.amount()).isEqualTo(4800);
        assertThat(stats.discount()).isEqualTo(1200);

        // suspendue : prix normal
        as(owner, () -> promotions.setActive(promo.id(), false));
        var normal = sell(null, null, List.of(box(p, 1)), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 3000, null)));
        assertThat(normal.lines().get(0).unitPrice()).isEqualTo(3000);
        assertThat(normal.lines().get(0).promotionId()).isNull();
        as(owner, () -> {
            promotions.delete(promo.id());
            return null;
        });
        assertThat(as(owner, () -> promotions.list())).extracting(PromotionService.PromotionResponse::id).doesNotContain(promo.id());
    }

    @Test
    void productsAreSortedIntoShelvesAndReleasedOnDelete() {
        UUID p1 = product("RAYON A " + k, 1500, false, 0);
        UUID p2 = product("RAYON B " + k, 1500, false, 0);
        var shelf = as(owner, () -> catalog.saveShelf(null, new CatalogDtos.ShelfRequest("R" + k, "Vitrine " + k, null, true,
                "VITRINE", "#2563eb", 3)));
        assertThat(shelf.kind()).isEqualTo("VITRINE");
        assertThat(shelf.color()).isEqualTo("#2563EB");
        assertThat(as(owner, () -> shelfBoard.assign(new ShelfBoardService.AssignRequest(shelf.id(), List.of(p1, p2)))).moved()).isEqualTo(2);
        assertThat(as(owner, () -> shelfBoard.products())).filteredOn(b -> b.id().equals(p1)).first()
                .satisfies(b -> assertThat(b.shelfId()).isEqualTo(shelf.id()));
        var del = as(owner, () -> shelfBoard.delete(shelf.id()));
        assertThat(del.deleted()).isTrue();
        assertThat(del.released()).isEqualTo(2);
        assertThat(as(owner, () -> shelfBoard.products())).filteredOn(b -> b.id().equals(p2)).first()
                .satisfies(b -> assertThat(b.shelfId()).isNull());
    }

    @Test
    void debtorsAreRemindedAndContactsImported() {
        UUID p = product("RELANCE " + k, 5000, false, 5);
        UUID cid = as(null, () -> accounts.saveCustomer(null, new AccountService.CustomerRequest("Fatou Relance " + k, null,
                "+221 70" + String.format("%07d", Long.parseLong(k)), null, null, null, null, 50_000L, true, null), true).id());
        var sale = sell(cid, null, List.of(box(p, 1)), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CREDIT, 5000, null)));
        var debtor = as(owner, () -> marketing.debtors()).rows().stream().filter(d -> d.customerId().equals(cid)).findFirst().orElseThrow();
        assertThat(debtor.rest()).isEqualTo(5000);
        assertThat(debtor.bons()).extracting(MarketingService.OpenBon::number).containsExactly(sale.number());
        assertThat(debtor.dueDate()).isAfter(LocalDate.now());
        assertThat(debtor.lateDays()).isZero();
        as(owner, () -> {
            marketing.remind(new MarketingService.ReminderRequest(cid, "WHATSAPP", null, null));
            return null;
        });
        assertThat(as(owner, () -> marketing.debtors()).rows()).filteredOn(d -> d.customerId().equals(cid)).first()
                .satisfies(d -> assertThat(d.reminders()).isEqualTo(1));

        String num = "77" + String.format("%07d", Long.parseLong(k));
        var imported = as(owner, () -> marketing.importContacts(new MarketingService.ImportRequest(
                "Awa Import " + k + " ; " + num + "\nligne sans numéro\n" + num + " ; Doublon", false)));
        assertThat(imported.created()).isEqualTo(1);
        assertThat(imported.invalid()).isEqualTo(1);
        var again = as(owner, () -> marketing.importContacts(new MarketingService.ImportRequest("Awa ; " + num, false)));
        assertThat(again.existing()).isEqualTo(1);
        UUID awa = imported.ids().get(0);
        var stop = as(owner, () -> marketing.updateContact(awa, new MarketingService.ContactUpdate(null, null, true)));
        assertThat(stop.optOut()).isTrue();

        var guided = as(owner, () -> marketing.createCampaign(new MarketingService.CampaignRequest("REMINDER", "Rappel courtois",
                "Bonjour {client}", null, "GUIDED", List.of(new MarketingService.Recipient(cid, "Bonjour Fatou")))));
        assertThat(guided.recipients()).isEqualTo(1);
        var progressed = as(owner, () -> marketing.progress(guided.id(), new MarketingService.ProgressRequest(cid, "SENT")));
        assertThat(progressed.sent()).isEqualTo(1);
        assertThat(as(owner, () -> marketing.debtors()).rows()).filteredOn(d -> d.customerId().equals(cid)).first()
                .satisfies(d -> assertThat(d.reminders()).isEqualTo(2));
        // pas de WhatsApp Business configuré : pas d'envoi automatique
        assertThatThrownBy(() -> as(owner, () -> marketing.createCampaign(new MarketingService.CampaignRequest("GREETING",
                "Noël", "Joyeux Noël", null, "AUTO", List.of(new MarketingService.Recipient(awa, "Joyeux Noël"))))))
                .isInstanceOf(ApiException.class).hasMessageContaining("guidé");
    }

    @Test
    void payerSalesAreSettledDirectlyAndReverted() {
        var payer = as(owner, () -> accounts.savePayer(null, new AccountService.PayerRequest("IPM Règlement " + k, "IPMR" + k,
                PayerKind.IPM, new BigDecimal("80"), null, null, null, true)));
        UUID p = product("TIERS " + k, 5000, false, 10);
        var s1 = sell(null, payer.id(), List.of(box(p, 1)), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 1000, null)));
        var s2 = sell(null, payer.id(), List.of(box(p, 2)), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 2000, null)));
        assertThat(s1.payerAmount() + s2.payerAmount()).isEqualTo(12_000);
        LocalDate today = LocalDate.now();
        var rec = as(owner, () -> payerBilling.receivables(today.minusDays(1), today, payer.id()));
        assertThat(rec).hasSize(2).allSatisfy(r -> assertThat(r.state()).isEqualTo("UNBILLED"));

        long before = as(owner, () -> accounts.balance(AccountType.PAYER, payer.id()));
        var inv = as(owner, () -> payerBilling.settle(new FinanceDtos.SettleRequest(payer.id(), List.of(s1.id(), s2.id()),
                11_500, "TRANSFER", null, "VIR-" + k, today, true, null)));
        assertThat(inv.settlement()).isTrue();
        assertThat(inv.status()).isEqualTo(PayerInvoiceStatus.PAID);
        assertThat(inv.settleExpected()).isEqualTo(12_000);
        assertThat(inv.rejectedAmount()).isEqualTo(500);
        assertThat(as(owner, () -> accounts.balance(AccountType.PAYER, payer.id()))).isEqualTo(before - 12_000);
        assertThat(as(owner, () -> payerBilling.receivables(today.minusDays(1), today, payer.id())))
                .allSatisfy(r -> assertThat(r.state()).isIn("PAID", "REJECTED"));
        // une vente déjà réglée ne se règle pas deux fois
        assertThatThrownBy(() -> as(owner, () -> payerBilling.settle(new FinanceDtos.SettleRequest(payer.id(), List.of(s1.id()),
                100, "CASH", null, null, null, false, null)))).isInstanceOf(ApiException.class).hasMessageContaining("bordereau");

        as(owner, () -> {
            payerBilling.revertSettlement(inv.id(), "Virement rejeté");
            return null;
        });
        assertThat(as(owner, () -> accounts.balance(AccountType.PAYER, payer.id()))).isEqualTo(before);
        assertThat(as(owner, () -> payerBilling.receivables(today.minusDays(1), today, payer.id())))
                .allSatisfy(r -> assertThat(r.state()).isEqualTo("UNBILLED"));
        // reçu en partie, sans abandonner l'écart : il reste dû
        var partial = as(owner, () -> payerBilling.settle(new FinanceDtos.SettleRequest(payer.id(), List.of(s1.id(), s2.id()),
                6000, "WAVE", null, null, today, false, null)));
        assertThat(partial.status()).isEqualTo(PayerInvoiceStatus.PARTIAL);
        assertThat(partial.remaining()).isEqualTo(6000);
        Integer lines = as(null, () -> jdbc.queryForObject("select count(*) from payer_invoice_lines where invoice_id = ?",
                Integer.class, partial.id()));
        assertThat(lines).isEqualTo(2);
    }
}
