package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.dashboard.DashboardService;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.documents.PosDocumentService;
import com.igspharma.iam.UserRepository;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.CustomerCreditService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CreditNote;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SaleStatus;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import com.igspharma.security.Claims;
import com.igspharma.security.JwtService;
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
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Caisse de bout en bout : session, ventes (boîte / détail), contrôles, tiers payant, annulation, avoir, clôture, PDF. */
class PosFlowIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired DashboardService dashboard;
    @Autowired com.igspharma.notification.NotificationRepository notificationRepo;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired JwtService jwtService;
    @Autowired TenantDenominationRepository denominations;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired AccountService accounts;
    @Autowired CustomerCreditService credits;
    @Autowired ReadingService readings;
    @Autowired PosDocumentService documents;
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

    private String approval(SellerContext approver, String permission) {
        return jwtService.issue("igs-approval", approver.userId(), Map.of("typ", "approval", "perm", permission,
                Claims.TENANT_ID, demo.getId().toString())).value();
    }

    /** Fond de caisse : 2 billets de 5 000 + 5 pièces de 1 000 = 15 000. */
    private List<CashSessionService.CountLineRequest> counts(Map<Long, Integer> qty) {
        List<CurrencyDenomination> all = as(null, () -> denominations.findEnabledForTenant(demo.getId()));
        return qty.entrySet().stream().map(e -> new CashSessionService.CountLineRequest(all.stream()
                .filter(d -> d.getValue() == e.getKey()).findFirst().orElseThrow().getId(), e.getValue())).toList();
    }

    private UUID product(String code, boolean rx) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("POS " + code, code, null, null, null,
                null, null, null, null, null, null, null, rx, null, 3000L, 4500L, true, 3, "plaquette", 1600L, 2, 10,
                true, null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L1", LocalDate.now().plusYears(1), 10, 0, null,
                null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private static SaleDtos.LineRequest line(UUID productId, SaleMode mode, int qty) {
        return new SaleDtos.LineRequest(productId, null, mode, qty, null, null, null);
    }

    private static SaleDtos.SaleRequest sale(List<SaleDtos.LineRequest> lines, List<SaleDtos.PaymentRequest> payments,
                                             Long cashTendered) {
        return new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, lines, null, null, null, null, null,
                null, null, null, payments, cashTendered, null, null, null, null, null);
    }

    private static SaleDtos.PaymentRequest pay(PaymentMethod m, long amount) {
        return new SaleDtos.PaymentRequest(m, amount, null);
    }

    private void ensureSession(SellerContext s) {
        as(s, () -> {
            try {
                return sessions.current(s);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), s);
            }
        });
    }

    private int units(UUID productId) {
        return as(null, () -> stock.productStock(productId)).totalUnits();
    }

    @Test
    void fullCashierDay() {
        SellerContext cashier = seller("caissier");
        SellerContext owner = seller("titulaire");
        UUID pid = product("POS-1", false);
        UUID rxId = product("POS-RX", true);

        // Pas de vente tant qu'aucune caisse n'est ouverte dans la pharmacie
        as(null, () -> Tills.closeAll(jdbc));
        assertThatThrownBy(() -> as(cashier, () -> sales.complete(sale(List.of(line(pid, SaleMode.BOX, 1)),
                List.of(pay(PaymentMethod.CASH, 4500)), null), cashier)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.CASH_SESSION_REQUIRED);

        var session = as(cashier, () -> sessions.open(new CashSessionService.OpenRequest("MATIN", null,
                counts(Map.of(5000L, 2, 1000L, 5))), cashier));
        assertThat(session.openingFloat()).isEqualTo(15_000);
        assertThatThrownBy(() -> as(cashier, () -> sessions.open(new CashSessionService.OpenRequest("MATIN", null,
                List.of()), cashier))).extracting("code").isEqualTo(ErrorCode.CASH_SESSION_ALREADY_OPEN);

        // 1) Boîte + détail CH en espèces avec monnaie rendue ; idempotence par clientUuid
        var req = sale(List.of(line(pid, SaleMode.BOX, 1), line(pid, SaleMode.UNIT, 2)),
                List.of(pay(PaymentMethod.CASH, 7700)), 10_000L);
        var s1 = as(cashier, () -> sales.complete(req, cashier));
        assertThat(s1.total()).isEqualTo(4500 + 2 * 1600);
        assertThat(s1.changeAmount()).isEqualTo(2300);
        assertThat(s1.number()).startsWith("V-");
        assertThat(s1.verificationUrl()).contains("/verif/");
        assertThat(units(pid)).isEqualTo(30 - 3 - 2);
        assertThat(as(cashier, () -> sales.complete(req, cashier)).id()).isEqualTo(s1.id());
        assertThat(units(pid)).isEqualTo(25);

        // 2) Paiements ≠ montant dû
        assertThatThrownBy(() -> as(cashier, () -> sales.complete(sale(List.of(line(pid, SaleMode.BOX, 1)),
                List.of(pay(PaymentMethod.WAVE, 4000)), null), cashier)))
                .extracting("code").isEqualTo(ErrorCode.PAYMENT_MISMATCH);

        // 3) Remise libre pour tout vendeur (plus de plafond ni de validation) ; le titulaire est prévenu de chaque remise
        var discounted = new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(line(pid, SaleMode.BOX, 2)), new BigDecimal("20"), null, null, null, null, null, null, null,
                List.of(pay(PaymentMethod.ORANGE_MONEY, 7200)), null, null, null, null, null, null);
        long notifBeforeDiscount = as(owner, () -> notificationRepo.countByUserIdAndReadAtIsNull(owner.userId()));
        var s3 = as(cashier, () -> sales.complete(discounted, cashier));
        assertThat(s3.discountTotal()).isEqualTo(1800);
        assertThat(s3.discountApprovedBy()).isNull();
        assertThat(as(owner, () -> notificationRepo.countByUserIdAndReadAtIsNull(owner.userId())))
                .as("remise accordée : le titulaire est prévenu").isEqualTo(notifBeforeDiscount + 1);
        assertThat(SaleService.discountReason("Client fidèle — Motif de remise : Fidélité — autre note")).isEqualTo("Fidélité");

        // 4) Médicament sur ordonnance : vérification obligatoire
        assertThatThrownBy(() -> as(cashier, () -> sales.complete(sale(List.of(line(rxId, SaleMode.BOX, 1)),
                List.of(pay(PaymentMethod.CASH, 4500)), null), cashier)))
                .extracting("code").isEqualTo(ErrorCode.PRESCRIPTION_REQUIRED);
        var rxSale = new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, List.of(line(rxId, SaleMode.BOX, 1)),
                null, null, null, null, null, null, null, new SaleDtos.PrescriptionRequest(true, "ORD-77", "Dr Sy"),
                List.of(pay(PaymentMethod.CASH, 4500)), null, null, null, null,
                cashier.has(SaleService.PERM_RX) ? null : Map.of(SaleService.PERM_RX, approval(owner, SaleService.PERM_RX)), null);
        var s4 = as(cashier, () -> sales.complete(rxSale, cashier));
        assertThat(s4.prescriptionNumber()).isEqualTo("ORD-77");
        assertThat(s4.prescriptionCheckedBy()).isNotBlank();

        // 5) Tiers payant IPM 80 % : le patient paie 20 %, la part IPM est portée au compte du tiers payant
        var ipm = as(cashier, () -> accounts.listPayers()).stream().filter(p -> p.shortName().equals("IPM-SAHEL"))
                .findFirst().orElseThrow();
        var member = as(cashier, () -> accounts.searchMembers(ipm.id(), "IPM-0001",
                org.springframework.data.domain.PageRequest.of(0, 5))).content().getFirst();
        long payerBefore = as(cashier, () -> accounts.balance(AccountType.PAYER, ipm.id()));
        var ipmSale = new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, List.of(line(pid, SaleMode.BOX, 2)),
                null, null, null, null, null, ipm.id(), member.id(), null, List.of(pay(PaymentMethod.CASH, 1800)), null,
                null, null, null, null, null);
        var s5 = as(cashier, () -> sales.complete(ipmSale, cashier));
        assertThat(s5.payerAmount()).isEqualTo(7200);
        assertThat(s5.patientAmount()).isEqualTo(1800);
        assertThat(s5.payments()).extracting(SaleDtos.PaymentResponse::method).contains(PaymentMethod.THIRD_PARTY);
        assertThat(as(cashier, () -> accounts.balance(AccountType.PAYER, ipm.id()))).isEqualTo(payerBefore + 7200);

        // 6) Vente hors visa : titulaire uniquement, sans mouvement de stock
        var visa = new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.VISA, null,
                List.of(new SaleDtos.LineRequest(null, "Commande spéciale", SaleMode.BOX, 1, 12_000L, null, null),
                        line(pid, SaleMode.BOX, 1)),
                null, null, null, null, null, null, null, null, List.of(pay(PaymentMethod.TRANSFER, 16_500)), null, null,
                null, null, null, null);
        assertThatThrownBy(() -> as(cashier, () -> sales.complete(visa, cashier)))
                .extracting("code").isEqualTo(ErrorCode.FORBIDDEN);
        int beforeVisa = units(pid);
        ensureSession(owner);
        var s6 = as(owner, () -> sales.complete(visa, owner));
        assertThat(s6.number()).startsWith("HV-");
        assertThat(units(pid)).isEqualTo(beforeVisa);

        // 7) Annulation : validation requise pour le caissier, remise en stock
        int beforeVoid = units(pid);
        if (!cashier.has(SaleService.PERM_VOID)) {
            assertThatThrownBy(() -> as(cashier, () -> sales.voidSale(s3.id(), new SaleDtos.VoidRequest("Erreur", null),
                    cashier))).extracting("code").isEqualTo(ErrorCode.APPROVAL_REQUIRED);
        }
        var voided = as(cashier, () -> sales.voidSale(s3.id(), new SaleDtos.VoidRequest("Erreur de saisie",
                approval(owner, SaleService.PERM_VOID)), cashier));
        assertThat(voided.status()).isEqualTo(SaleStatus.VOIDED);
        assertThat(units(pid)).isEqualTo(beforeVoid + 6);

        // 8) Avoir : retour de 2 plaquettes remboursées en espèces, remises en stock
        var unitLine = s1.lines().stream().filter(l -> l.mode() == SaleMode.UNIT).findFirst().orElseThrow();
        var note = as(cashier, () -> sales.createReturn(s1.id(), new SaleDtos.ReturnRequest(
                List.of(new SaleDtos.ReturnLineRequest(unitLine.id(), 2)), "Retour client", "CASH", true,
                approval(owner, SaleService.PERM_VOID)), cashier));
        assertThat(note.total()).isEqualTo(3200);
        assertThat(note.number()).startsWith("AV-");
        assertThat(units(pid)).isEqualTo(beforeVoid + 6 + 2);
        assertThatThrownBy(() -> as(cashier, () -> sales.createReturn(s1.id(), new SaleDtos.ReturnRequest(
                List.of(new SaleDtos.ReturnLineRequest(unitLine.id(), 1)), "Encore", "CASH", false,
                approval(owner, SaleService.PERM_VOID)), cashier))).extracting("code").isEqualTo(ErrorCode.RETURN_EXCEEDS_SALE);

        // Tableau de bord : l'avoir est déduit des ventes nettes ; l'annulation est comptée avec son montant
        var k = as(owner, () -> dashboard.kpis(LocalDate.now().minusDays(1), LocalDate.now().plusDays(1)));
        assertThat(k.refunds()).isGreaterThanOrEqualTo(1);
        assertThat(k.refundAmount()).isGreaterThanOrEqualTo(3200);
        assertThat(k.revenue()).isEqualTo(k.grossRevenue() - k.refundAmount());
        assertThat(k.voided()).isGreaterThanOrEqualTo(1);
        assertThat(k.voidedAmount()).isGreaterThanOrEqualTo(voided.total());

        // 9) Vente en attente puis encaissement ; sortie d'espèces
        var held = as(cashier, () -> sales.hold(sale(List.of(line(pid, SaleMode.UNIT, 1)), null, null), cashier));
        assertThat(as(cashier, () -> sales.held())).extracting(SaleDtos.SaleResponse::id).contains(held.id());
        var fromHeld = new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, List.of(line(pid, SaleMode.UNIT, 1)),
                null, null, null, null, null, null, null, null, List.of(pay(PaymentMethod.CASH, 1600)), null, null,
                held.id(), null, null, null);
        as(cashier, () -> sales.complete(fromHeld, cashier));
        assertThat(as(cashier, () -> sales.held())).extracting(SaleDtos.SaleResponse::id).doesNotContain(held.id());
        as(cashier, () -> sessions.addMovement(session.id(), new CashSessionService.MovementRequest(
                com.igspharma.pos.domain.PosEnums.CashMovementType.CASH_OUT, 2000, "Achat eau"), cashier));

        // Espèces théoriques : 15 000 + 7 700 + 4 500 + 1 800 + 1 600 - 3 200 (avoir) - 2 000 = 25 400
        var report = as(cashier, () -> sessions.report(session.id(), cashier));
        assertThat(report.live().get("expectedCash")).isEqualTo(25_400L);

        // 10) Clôture : relevés obligatoires, puis écart à justifier
        var closeCounts = counts(Map.of(10000L, 2, 5000L, 1));
        assertThatThrownBy(() -> as(cashier, () -> sessions.close(session.id(), new CashSessionService.CloseRequest(
                closeCounts, List.of(), null, null), cashier))).extracting("code").isEqualTo(ErrorCode.READING_REQUIRED);
        var readingValues = List.of(new ReadingService.ReadingRequest("TEMP_SALLE", new BigDecimal("24"), null),
                new ReadingService.ReadingRequest("TEMP_FRIGO", new BigDecimal("9.5"), null),
                new ReadingService.ReadingRequest("WOYOFAL", new BigDecimal("132"), null));
        assertThatThrownBy(() -> as(cashier, () -> sessions.close(session.id(), new CashSessionService.CloseRequest(
                closeCounts, readingValues, null, null), cashier)))
                .extracting("code").isEqualTo(ErrorCode.CASH_DIFFERENCE_REASON_REQUIRED);
        // fond de départ (15 000) mis de côté avant de compter : seule la recette (10 000) est comptée,
        // le fond est ajouté au comptage, l'écart reste celui du tiroir entier
        var closed = as(cashier, () -> sessions.close(session.id(), new CashSessionService.CloseRequest(
                counts(Map.of(10000L, 1)), readingValues, "Monnaie manquante", "RAS", false, null), cashier));
        assertThat(closed.status()).isEqualTo(SessionStatus.CLOSED);
        assertThat(closed.countedCash()).isEqualTo(25_000);
        assertThat(closed.cashDifference()).isEqualTo(-400);
        assertThat(closed.summary()).containsEntry("floatIncluded", false).containsEntry("floatSetAside", 15_000L)
                .containsEntry("drawerCount", 10_000L);
        var frigo = as(cashier, () -> readings.forSession(session.id())).stream()
                .filter(r -> r.typeCode().equals("TEMP_FRIGO")).findFirst().orElseThrow();
        assertThat(frigo.outOfRange()).isTrue();

        // Session clôturée : annulation impossible (il faut un avoir)
        assertThatThrownBy(() -> as(owner, () -> sales.voidSale(s4.id(), new SaleDtos.VoidRequest("x", null), owner)))
                .extracting("code").isEqualTo(ErrorCode.SALE_STATE);

        var validated = as(owner, () -> sessions.validate(session.id(), owner));
        assertThat(validated.status()).isEqualTo(SessionStatus.VALIDATED);

        // Documents PDF
        assertPdf(as(cashier, () -> documents.receipt(s1.id())));
        assertPdf(as(cashier, () -> documents.invoice(s5.id())));
        assertPdf(as(owner, () -> documents.cashReport(session.id(), owner)));

        // Compte rendu journalier
        var daily = as(owner, () -> sales.daily(LocalDate.now(java.time.ZoneId.of("Africa/Dakar"))));
        assertThat(daily.global().sales()).isGreaterThanOrEqualTo(5);
        assertThat(daily.global().visaSales()).isGreaterThanOrEqualTo(1);
        assertThat(daily.teams()).extracting(SaleDtos.TeamSummary::team).contains("MATIN");
    }

    private static long net(List<DashboardService.PaymentLine> ps, String method) {
        return ps.stream().filter(p -> p.method().equals(method)).mapToLong(DashboardService.PaymentLine::net).sum();
    }

    private static long refunded(List<DashboardService.PaymentLine> ps, String method) {
        return ps.stream().filter(p -> p.method().equals(method)).mapToLong(DashboardService.PaymentLine::refunded).sum();
    }

    private long expectedCash(UUID sessionId, SellerContext owner) {
        return ((Number) as(owner, () -> sessions.report(sessionId, owner)).live().get("expectedCash")).longValue();
    }

    @Test
    void combinedPaymentRefundSplitAndPriceOverride() {
        SellerContext cashier = seller("caissier");
        SellerContext owner = seller("titulaire");
        UUID pid = product("POS-MIX", false); // boîte à 4 500
        ensureSession(cashier);
        UUID sessionId = as(cashier, () -> sessions.current(cashier)).id();
        LocalDate d1 = LocalDate.now().minusDays(1);
        LocalDate d2 = LocalDate.now().plusDays(1);
        var before = as(owner, () -> dashboard.payments(d1, d2));
        long cashBefore = expectedCash(sessionId, owner);

        // 1) Vente combinée (1 500 Wave + 3 000 espèces) entièrement remboursée « comme le client a payé »
        var s1 = as(cashier, () -> sales.complete(sale(List.of(line(pid, SaleMode.BOX, 1)),
                List.of(pay(PaymentMethod.WAVE, 1500), pay(PaymentMethod.CASH, 3000)), null), cashier));
        var n1 = as(cashier, () -> sales.createReturn(s1.id(), new SaleDtos.ReturnRequest(
                List.of(new SaleDtos.ReturnLineRequest(s1.lines().get(0).id(), 1)), "Retour client", null, true,
                approval(owner, SaleService.PERM_VOID)), cashier));
        assertThat(n1.total()).isEqualTo(4500);
        assertThat(n1.refundMethod()).isEqualTo(CreditNote.MIXED);
        assertThat(n1.refunds()).containsExactlyInAnyOrder(new CreditNote.Refund("CASH", 3000), new CreditNote.Refund("WAVE", 1500));

        // 2) Retour en deux fois : chaque avoir suit ce qui reste à rendre dans chaque mode
        var s2 = as(cashier, () -> sales.complete(sale(List.of(line(pid, SaleMode.BOX, 2)),
                List.of(pay(PaymentMethod.WAVE, 3000), pay(PaymentMethod.CASH, 6000)), null), cashier));
        var n2 = as(cashier, () -> sales.createReturn(s2.id(), new SaleDtos.ReturnRequest(
                List.of(new SaleDtos.ReturnLineRequest(s2.lines().get(0).id(), 1)), "Retour", "ORIGINAL", true,
                approval(owner, SaleService.PERM_VOID)), cashier));
        assertThat(n2.refunds()).containsExactlyInAnyOrder(new CreditNote.Refund("CASH", 3000), new CreditNote.Refund("WAVE", 1500));
        // répartition à la main : doit égaler le montant de l'avoir
        assertThatThrownBy(() -> as(cashier, () -> sales.createReturn(s2.id(), new SaleDtos.ReturnRequest(
                List.of(new SaleDtos.ReturnLineRequest(s2.lines().get(0).id(), 1)), "Retour", null, true,
                approval(owner, SaleService.PERM_VOID), List.of(new SaleDtos.RefundPart("WAVE", 1000))), cashier)))
                .extracting("code").isEqualTo(ErrorCode.VALIDATION_FAILED);
        var n3 = as(cashier, () -> sales.createReturn(s2.id(), new SaleDtos.ReturnRequest(
                List.of(new SaleDtos.ReturnLineRequest(s2.lines().get(0).id(), 1)), "Retour", null, true,
                approval(owner, SaleService.PERM_VOID), List.of(new SaleDtos.RefundPart("WAVE", 1500),
                        new SaleDtos.RefundPart("CASH", 3000))), cashier));
        assertThat(n3.refunds()).hasSize(2);

        // Encaissements par mode : chaque vente remboursée ne laisse rien, ni en Wave ni en espèces
        var after = as(owner, () -> dashboard.payments(d1, d2));
        assertThat(net(after, "WAVE")).isEqualTo(net(before, "WAVE"));
        assertThat(net(after, "CASH")).isEqualTo(net(before, "CASH"));
        assertThat(refunded(after, "WAVE") - refunded(before, "WAVE")).isEqualTo(4500);
        assertThat(refunded(after, "CASH") - refunded(before, "CASH")).isEqualTo(9000);
        // Tiroir : 9 000 encaissés en espèces, 9 000 rendus en espèces
        assertThat(expectedCash(sessionId, owner)).isEqualTo(cashBefore);

        // 3) Prix modifié à la caisse : réservé au droit « Modifier les prix », sans PIN ; le titulaire est prévenu
        var repriced = new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 1, 4000L, null, null, "Prix étiquette");
        assertThatThrownBy(() -> as(cashier, () -> sales.complete(sale(List.of(repriced),
                List.of(pay(PaymentMethod.CASH, 4000)), null), cashier))).extracting("code").isEqualTo(ErrorCode.FORBIDDEN);
        Set<String> withPrice = new HashSet<>(cashier.permissions());
        withPrice.add(SaleService.PERM_PRICE);
        SellerContext pricer = new SellerContext(cashier.userId(), cashier.name(), withPrice, "WEB", null);
        long notifBefore = as(owner, () -> notificationRepo.countByUserIdAndReadAtIsNull(owner.userId()));
        var s4 = as(pricer, () -> sales.complete(sale(List.of(repriced), List.of(pay(PaymentMethod.CASH, 4000)), null), pricer));
        assertThat(s4.total()).isEqualTo(4000);
        assertThat(s4.lines().get(0).unitPrice()).isEqualTo(4000);
        assertThat(s4.lines().get(0).listPrice()).isEqualTo(4500L);
        assertThat(s4.lines().get(0).priceNote()).isEqualTo("Prix étiquette");
        assertThat(as(owner, () -> notificationRepo.countByUserIdAndReadAtIsNull(owner.userId()))).isEqualTo(notifBefore + 1);
        assertThat(as(owner, () -> dashboard.priceOverrides(d1, d2))).anyMatch(o -> o.saleNumber().equals(s4.number())
                && o.listPrice() == 4500 && o.unitPrice() == 4000 && o.difference() == -500 && "Prix étiquette".equals(o.note()));
        // le prix catalogue n'a pas changé ; le titulaire le change depuis la caisse (historique des prix)
        assertThat(as(owner, () -> catalog.get(pid)).salePriceBox()).isEqualTo(4500);
        var p = as(owner, () -> catalog.changeSalePrice(pid, new CatalogDtos.SalePriceRequest(4800L, null, "Hausse fournisseur")));
        assertThat(p.salePriceBox()).isEqualTo(4800);
        assertThat(as(owner, () -> catalog.priceHistory(pid))).anyMatch(h -> h.salePriceBox() == 4800);
        assertThat(as(owner, () -> notificationRepo.countByUserIdAndReadAtIsNull(owner.userId())))
                .as("le titulaire qui change lui-même le prix n'est pas prévenu").isEqualTo(notifBefore + 1);
        // un vendeur enregistre le prix sur la fiche article depuis la caisse : le titulaire est prévenu aussi
        as(pricer, () -> catalog.changeSalePrice(pid, new CatalogDtos.SalePriceRequest(4600L, null, "Erreur de prix catalogue")));
        assertThat(as(owner, () -> notificationRepo.countByUserIdAndReadAtIsNull(owner.userId()))).isEqualTo(notifBefore + 2);
        assertThat(as(owner, () -> catalog.get(pid)).salePriceBox()).isEqualTo(4600);
    }

    @Test
    void creditSaleRespectsCustomerLimitAndQuoteConversion() {
        SellerContext owner = seller("titulaire");
        UUID pid = product("POS-CR", false);
        var customer = as(owner, () -> accounts.searchCustomers("Sahel", null,
                org.springframework.data.domain.PageRequest.of(0, 5))).content().getFirst();
        as(owner, () -> {
            try {
                return sessions.current(owner);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("SOIR", null, List.of()), owner);
            }
        });
        // Bon sans client : refusé
        assertThatThrownBy(() -> as(owner, () -> sales.complete(sale(List.of(line(pid, SaleMode.BOX, 1)),
                List.of(pay(PaymentMethod.CREDIT, 4500)), null), owner)))
                .extracting("code").isEqualTo(ErrorCode.CUSTOMER_REQUIRED);

        // Proforma puis conversion en vente sur bon
        var quote = as(owner, () -> sales.createQuote(sale(List.of(line(pid, SaleMode.BOX, 2)), null, null), owner, 15));
        assertThat(quote.number()).startsWith("PF-");
        assertPdf(as(owner, () -> documents.invoice(quote.id())));
        var fromQuote = new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, List.of(line(pid, SaleMode.BOX, 2)),
                null, null, customer.id(), null, null, null, null, null, List.of(pay(PaymentMethod.CREDIT, 9000)), null,
                null, null, quote.id(), null, null);
        long before = as(owner, () -> accounts.balance(AccountType.CUSTOMER, customer.id()));
        as(owner, () -> sales.complete(fromQuote, owner));
        assertThat(as(owner, () -> accounts.balance(AccountType.CUSTOMER, customer.id()))).isEqualTo(before + 9000);
        assertThat(as(owner, () -> sales.get(quote.id())).status()).isEqualTo(SaleStatus.CONVERTED);

        // Plafond de 50 000 dépassé : un vendeur sans le droit « Crédit clients » fait valider par un responsable (PIN, comme
        // à la caisse). Vendeur bâti sur la session ouverte du titulaire (sans laisser de caisse ouverte au caissier de démo).
        Set<String> noCredit = new HashSet<>(owner.permissions());
        noCredit.remove(SaleService.PERM_CREDIT);
        SellerContext cashier = new SellerContext(owner.userId(), owner.name(), noCredit, "WEB", null);
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(pid, "L2", LocalDate.now().plusYears(1), 10, 0, null,
                null, MovementType.RECEIPT, null, null)));
        var tooMuch = new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, List.of(line(pid, SaleMode.BOX, 10)),
                null, null, customer.id(), null, null, null, null, null, List.of(pay(PaymentMethod.CREDIT, 45_000)), null,
                null, null, null, null, null);
        assertThatThrownBy(() -> as(cashier, () -> sales.complete(tooMuch, cashier)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.APPROVAL_REQUIRED);
                    assertThat(e.details()).containsEntry("permission", SaleService.PERM_CREDIT);
                });
        var approved = new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null, tooMuch.lines(), null, null,
                customer.id(), null, null, null, null, null, tooMuch.payments(), null, null, null, null,
                Map.of(SaleService.PERM_CREDIT, approval(owner, SaleService.PERM_CREDIT)), null);
        var big = as(cashier, () -> sales.complete(approved, cashier));
        assertThat(as(owner, () -> accounts.balance(AccountType.CUSTOMER, customer.id()))).isEqualTo(before + 54_000);

        // Suivi des crédits : la dette est visible, ventes à crédit restant à payer dans l'ordre (la plus ancienne d'abord)
        var row = as(owner, () -> credits.overview()).rows().stream().filter(r -> r.customerId().equals(customer.id())).findFirst().orElseThrow();
        assertThat(row.debt()).isEqualTo(Math.max(0, before + 54_000));
        var detail = as(owner, () -> credits.detail(customer.id()));
        assertThat(detail.openCredits()).extracting(CustomerCreditService.OpenCredit::saleNumber).contains(big.number());
        assertThat(detail.openCredits().stream().mapToLong(CustomerCreditService.OpenCredit::remaining).sum()).isEqualTo(detail.debt());

        // Remboursements petit à petit : espèces dans la caisse du caissier, puis Wave ; le dernier règlement solde la grosse vente
        as(cashier, () -> accounts.pay(AccountType.CUSTOMER, customer.id(),
                new AccountService.PaymentRequest(20_000, PaymentMethod.CASH, null, "Premier versement"), cashier));
        var afterWave = as(cashier, () -> accounts.pay(AccountType.CUSTOMER, customer.id(),
                new AccountService.PaymentRequest(25_000, PaymentMethod.WAVE, "W-1", "Second versement"), cashier));
        assertThat(afterWave.balance()).isEqualTo(before + 9000);
        assertThat(afterWave.lines()).anyMatch(l -> "W-1".equals(l.reference()) && cashier.name().equals(l.userName()));

        // Règlement du bon en espèces
        var st = as(owner, () -> accounts.pay(AccountType.CUSTOMER, customer.id(),
                new AccountService.PaymentRequest(9000, PaymentMethod.CASH, null, "Règlement"), owner));
        assertThat(st.balance()).isEqualTo(before);
        assertThat(st.lines()).isNotEmpty();
        assertThat(st.lines().stream().max(Comparator.comparing(AccountService.StatementLine::date))).isPresent();
    }


    /** Vente au-delà du stock (« Vendre quand même ») : stock négatif, soldé par la livraison saisie ensuite. */
    @Test
    void saleBeyondStockGoesNegativeAndNextReceiptSettlesIt() {
        SellerContext owner = seller("titulaire");
        ensureSession(owner);
        UUID pid = product("POS-OOS", false); // 10 boîtes de 3

        // Sans accord : refusé, avec l'article en détail pour proposer « Vendre quand même »
        assertThatThrownBy(() -> as(owner, () -> sales.complete(sale(List.of(line(pid, SaleMode.BOX, 12)),
                List.of(pay(PaymentMethod.CASH, 54_000)), null), owner)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.STOCK_INSUFFICIENT);
                    assertThat(e.details()).containsEntry("productId", pid);
                });
        assertThat(units(pid)).isEqualTo(30);

        // Accord donné, prix modifié à la caisse par le titulaire : la vente passe et le stock devient négatif
        var beyond = new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 12, 4000L, null, null, "Prix négocié", true);
        var s = as(owner, () -> sales.complete(sale(List.of(beyond), List.of(pay(PaymentMethod.CASH, 48_000)), null), owner));
        assertThat(s.total()).isEqualTo(48_000);
        assertThat(units(pid)).isEqualTo(-2 * 3);
        var listed = as(null, () -> stock.outOfStockSales(30)).stream().filter(o -> o.saleId().equals(s.id())).findFirst().orElseThrow();
        assertThat(listed.boxes()).isEqualTo(2);
        assertThat(listed.shortfallBoxes()).isEqualTo(2);

        // Une 2e vente au-delà, puis annulée : le manque revient à 2 boîtes
        var again = as(owner, () -> sales.complete(sale(List.of(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 1, null,
                null, null, null, true)), List.of(pay(PaymentMethod.CASH, 4_500)), null), owner));
        assertThat(units(pid)).isEqualTo(-3 * 3);
        as(owner, () -> sales.voidSale(again.id(), new SaleDtos.VoidRequest("Erreur", null), owner));
        assertThat(units(pid)).isEqualTo(-2 * 3);

        // Le BL saisi ensuite régularise : 5 reçues - 2 déjà vendues = 3 en stock, plus rien à régulariser
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(pid, "L2", LocalDate.now().plusYears(2), 5, 0, null,
                null, MovementType.RECEIPT, null, null)));
        assertThat(units(pid)).isEqualTo(3 * 3);
        assertThat(as(null, () -> stock.productStock(pid)).batches()).filteredOn(StockDtos.BatchResponse::deficit)
                .allSatisfy(b -> assertThat(b.totalUnits()).isZero());
        assertThat(as(null, () -> stock.outOfStockSales(30)).stream().filter(o -> o.saleId().equals(s.id()))
                .findFirst().orElseThrow().shortfallBoxes()).isZero();
    }

    private static void assertPdf(byte[] pdf) {
        assertThat(pdf.length).isGreaterThan(1000);
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
    }
}
