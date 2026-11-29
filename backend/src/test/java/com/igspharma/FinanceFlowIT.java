package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.documents.PurchasingDocumentService;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.FinanceReportService;
import com.igspharma.finance.OpeningBalanceService;
import com.igspharma.finance.PayablesService;
import com.igspharma.finance.PayerBillingService;
import com.igspharma.finance.TreasuryService;
import com.igspharma.finance.domain.FinanceEnums.BankTxType;
import com.igspharma.finance.domain.FinanceEnums.ChequeStatus;
import com.igspharma.finance.domain.FinanceEnums.DepositKind;
import com.igspharma.finance.domain.FinanceEnums.ExpenseMethod;
import com.igspharma.finance.domain.FinanceEnums.PaidFrom;
import com.igspharma.finance.domain.FinanceEnums.PayerInvoiceStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierInvoiceStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierPaymentMethod;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.purchasing.DeliveryService;
import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.purchasing.SupplierService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Finance de bout en bout : banque, chèques, dépenses, factures fournisseurs, bordereaux IPM, rapports, ouverture. */
class FinanceFlowIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired TreasuryService treasury;
    @Autowired PayablesService payables;
    @Autowired PayerBillingService payerBilling;
    @Autowired FinanceReportService reports;
    @Autowired OpeningBalanceService openings;
    @Autowired PurchasingDocumentService documents;
    @Autowired CatalogService catalog;
    @Autowired SupplierService suppliers;
    @Autowired DeliveryService deliveries;
    @Autowired CashSessionService sessions;
    @Autowired SaleService sales;
    @Autowired AccountService accounts;

    private Tenant demo;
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

    private CashSessionService.SessionResponse session(SellerContext s) {
        return as(s, () -> {
            try {
                return sessions.current(s);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), s);
            }
        });
    }

    @Test
    void treasuryExpensesAndPayables() {
        SellerContext owner = seller("titulaire");
        var account = as(owner, () -> treasury.saveAccount(null, new FinanceDtos.BankAccountRequest("CBAO principal", "CBAO",
                "SN012-0001", 100_000L, today, true)));
        as(owner, () -> treasury.addChequeBook(account.id(), new FinanceDtos.ChequeBookRequest(5001, 5025, null)));
        as(owner, () -> treasury.operation(account.id(), new FinanceDtos.BankOperationRequest(BankTxType.DEPOSIT,
                DepositKind.RECETTE, today, today, 50_000, "Versement recette", "REC-1", null, null)));
        as(owner, () -> treasury.operation(account.id(), new FinanceDtos.BankOperationRequest(BankTxType.FEE, null, today,
                null, 1_500, "Frais de tenue", null, null, null)));
        assertThat(balance(owner, account.id())).isEqualTo(148_500);

        // Dépense payée par chèque : numéro attribué automatiquement, compte débité ; annulation = chèque annulé
        var cat = as(owner, () -> treasury.listCategories()).stream().filter(c -> c.code().equals("LOYER")).findFirst().orElseThrow();
        var rent = as(owner, () -> treasury.createExpense(new FinanceDtos.ExpenseRequest(today, cat.id(), "Loyer novembre",
                "SCI Plateau", 40_000, null, ExpenseMethod.CHEQUE, PaidFrom.BANK, account.id(), null, null, null), owner));
        assertThat(rent.chequeNumber()).isEqualTo(5001);
        assertThat(balance(owner, account.id())).isEqualTo(108_500);
        var other = as(owner, () -> treasury.createExpense(new FinanceDtos.ExpenseRequest(today, cat.id(), "Erreur",
                null, 5_000, null, ExpenseMethod.CHEQUE, PaidFrom.BANK, account.id(), null, null, null), owner));
        as(owner, () -> treasury.cancelExpense(other.id(), "Saisie en double", owner));
        assertThat(balance(owner, account.id())).isEqualTo(108_500);
        assertThat(as(owner, () -> treasury.cheques(account.id()))).anyMatch(c -> c.number() == 5002
                && c.status() == ChequeStatus.CANCELLED);

        // Petite dépense prise dans la caisse : sortie d'espèces de la session ouverte
        var s = session(owner);
        as(owner, () -> sessions.addMovement(s.id(), new CashSessionService.MovementRequest(
                com.igspharma.pos.domain.PosEnums.CashMovementType.CASH_IN, 1_000, "Monnaie"), owner));
        long before = ((Number) as(owner, () -> sessions.report(s.id(), owner)).live().get("expectedCash")).longValue();
        var petty = as(owner, () -> treasury.listCategories()).stream().filter(c -> c.code().equals("PETITES_DEPENSES"))
                .findFirst().orElseThrow();
        as(owner, () -> treasury.createExpense(new FinanceDtos.ExpenseRequest(today, petty.id(), "Eau minérale", null,
                500, null, ExpenseMethod.CASH, PaidFrom.CASH_REGISTER, null, null, null, null), owner));
        long after = ((Number) as(owner, () -> sessions.report(s.id(), owner)).live().get("expectedCash")).longValue();
        assertThat(after).isEqualTo(before - 500);
        assertThatThrownBy(() -> as(owner, () -> treasury.createExpense(new FinanceDtos.ExpenseRequest(today, petty.id(),
                "Mauvais mode", null, 500, null, ExpenseMethod.WAVE, PaidFrom.CASH_REGISTER, null, null, null, null), owner)))
                .isInstanceOf(ApiException.class);

        // Facture fournisseur rapprochée du BL de la période, réglée par virement puis par chèque
        var laborex = as(owner, () -> suppliers.list()).stream().filter(x -> x.code().equals("LABOREX")).findFirst().orElseThrow();
        UUID pid = as(owner, () -> catalog.create(new CatalogDtos.ProductRequest("FIN Produit", null, null, null, null, null,
                null, null, null, null, null, null, false, null, 2000L, 3000L, false, 1, null, null, 0, 0, true, null,
                List.of(), null)).id());
        var bl = as(owner, () -> deliveries.create(new PurchasingDtos.DeliveryRequest(laborex.id(), null, "BL-FIN-1", today,
                null, List.of(new PurchasingDtos.DeliveryLineRequest(pid, null, null, 10, 0, "F1", today.plusYears(1), 2000L,
                        null, false, null, false)))));
        as(owner, () -> deliveries.validate(bl.id(), null));
        var invoice = as(owner, () -> payables.create(new FinanceDtos.SupplierInvoiceRequest(laborex.id(), "FA-2026-881",
                today, null, today.minusDays(1), today, 20_000, 0, null, true, null, null)));
        assertThat(invoice.deliveryIds()).contains(bl.id());
        assertThat(invoice.gapWithDeliveries()).isLessThanOrEqualTo(0);
        assertThat(invoice.dueDate()).isEqualTo(today.plusDays(30));
        assertThatThrownBy(() -> as(owner, () -> payables.create(new FinanceDtos.SupplierInvoiceRequest(laborex.id(),
                "FA-2026-881", today, null, null, null, 1, 0, List.of(), false, null, null)))).isInstanceOf(ApiException.class);
        as(owner, () -> payables.pay(invoice.id(), new FinanceDtos.SupplierPaymentRequest(today, 12_000,
                SupplierPaymentMethod.TRANSFER, account.id(), null, "VIR-77")));
        var paid = as(owner, () -> payables.pay(invoice.id(), new FinanceDtos.SupplierPaymentRequest(today, 8_000,
                SupplierPaymentMethod.CHEQUE, account.id(), null, null)));
        assertThat(paid.status()).isEqualTo(SupplierInvoiceStatus.PAID);
        assertThat(paid.payments()).hasSize(2);
        assertThat(balance(owner, account.id())).isEqualTo(108_500 - 20_000);
        assertThat(as(owner, () -> payables.debts())).noneMatch(d -> d.supplierId().equals(laborex.id())
                && d.invoicesDue() > 0 && d.deliveriesNotInvoiced() >= 20_000);

        // Rapports
        var daily = as(owner, () -> reports.daily(today));
        assertThat(daily.cashDeposited()).isGreaterThanOrEqualTo(50_000);
        var declared = as(owner, () -> reports.declare(today, new FinanceDtos.DeclareRequest(List.of(
                new FinanceDtos.DeclaredAmount("WAVE", 12_345, "Relevé Wave")))));
        assertThat(declared.methods()).anyMatch(m -> m.method().equals("WAVE") && m.declared() == 12_345);
        var summary = as(owner, () -> reports.summary(today.withDayOfMonth(1), today));
        assertThat(summary.expenses()).isGreaterThanOrEqualTo(40_000);
        assertThat(summary.purchasesTtc()).isGreaterThanOrEqualTo(20_000);
        assertThat(summary.monthly()).hasSize(12);
        var csv = as(owner, () -> reports.journal(FinanceReportService.Journal.EXPENSES, today, today, "CSV"));
        assertThat(new String(csv.content(), StandardCharsets.UTF_8)).contains("Loyer novembre");
        var xlsx = as(owner, () -> reports.journal(FinanceReportService.Journal.SALES, today, today, "XLSX"));
        assertThat(new String(xlsx.content(), 0, 2, StandardCharsets.US_ASCII)).isEqualTo("PK");
    }

    @Test
    void payerBillingWithRejection() {
        SellerContext owner = seller("titulaire");
        session(owner);
        var ipm = as(owner, () -> accounts.listPayers()).stream().filter(p -> "IPM-SAHEL".equals(p.shortName())).findFirst()
                .orElseThrow();
        var member = as(owner, () -> accounts.searchMembers(ipm.id(), "IPM-0001",
                org.springframework.data.domain.PageRequest.of(0, 5))).content().getFirst();
        UUID pid = as(owner, () -> catalog.create(new CatalogDtos.ProductRequest("FIN IPM", null, null, null, null, null,
                null, null, null, null, null, null, false, null, 1000L, 5000L, false, 1, null, null, 0, 0, false, null,
                List.of(), null)).id());
        var sale = as(owner, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 2, null, null, null)), null, null, null, null, null,
                ipm.id(), member.id(), null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 2000, null)), null, null,
                null, null, null, null), owner));
        assertThat(sale.payerAmount()).isEqualTo(8000);

        var inv = as(owner, () -> payerBilling.create(new FinanceDtos.PayerInvoiceRequest(ipm.id(), today.minusDays(30), today, null)));
        assertThat(inv.number()).startsWith("FT-");
        var line = inv.lines().stream().filter(l -> l.saleId().equals(sale.id())).findFirst().orElseThrow();
        assertThat(line.amount()).isEqualTo(8000);
        assertThat(line.memberNumber()).isEqualTo("IPM-0001");
        assertThatThrownBy(() -> as(owner, () -> payerBilling.create(new FinanceDtos.PayerInvoiceRequest(ipm.id(),
                today.minusDays(30), today, null)))).isInstanceOf(ApiException.class); // déjà facturées
        byte[] pdf = as(owner, () -> documents.payerInvoice(inv.id()));
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");

        long balanceBefore = as(owner, () -> accounts.balance(AccountType.PAYER, ipm.id()));
        as(owner, () -> payerBilling.send(inv.id()));
        as(owner, () -> payerBilling.reject(inv.id(), line.id(), new FinanceDtos.RejectRequest(1000, "Médicament non couvert", false)));
        var settled = as(owner, () -> payerBilling.pay(inv.id(), new FinanceDtos.PayerPaymentRequest(inv.total() - 1000,
                "TRANSFER", null, "VIR-IPM-11", today)));
        assertThat(settled.status()).isEqualTo(PayerInvoiceStatus.PAID);
        assertThat(settled.remaining()).isZero();
        assertThat(as(owner, () -> accounts.balance(AccountType.PAYER, ipm.id()))).isEqualTo(balanceBefore - inv.total());
    }

    @Test
    void openingBalancesImportIsAllOrNothing() {
        SellerContext owner = seller("titulaire");
        String month = YearMonth.now().minusMonths(3).toString();
        String ok = "type;code;nom;montant;date;nombre\n"
                + "CUSTOMER;CLI-OUV;Clinique Ouverture;75000;2026-01-01;\n"
                + "PAYER;IPM-SAHEL;;120000;2026-01-01;\n"
                + "SUPPLIER;LABOREX;;300000;2026-01-01;\n"
                + "BANK;BHS;Compte BHS;250000;2026-01-01;\n"
                + "SALES_MONTH;" + month + ";;4500000;;380\n";
        var dry = as(owner, () -> openings.importFile(ok.getBytes(StandardCharsets.UTF_8), "ouverture.csv", true));
        assertThat(dry.dryRun()).isTrue();
        assertThat(dry.errors()).isEmpty();
        assertThat(as(owner, () -> treasury.listAccounts())).noneMatch(a -> a.name().equals("Compte BHS"));

        var real = as(owner, () -> openings.importFile(ok.getBytes(StandardCharsets.UTF_8), "ouverture.csv", false));
        assertThat(real.applied()).isEqualTo(5);
        assertThat(as(owner, () -> treasury.listAccounts())).anyMatch(a -> a.name().equals("Compte BHS") && a.balance() == 250_000);
        assertThat(as(owner, () -> reports.monthly(12))).anyMatch(m -> m.month().equals(month) && m.imported()
                && m.revenue() == 4_500_000);
        assertThat(as(owner, () -> payables.debts())).anyMatch(d -> d.invoicesDue() >= 300_000);

        String bad = "type;code;nom;montant\nCUSTOMER;CLI-X;Client X;1000\nPAYER;INCONNU;;5000\n";
        var rejected = as(owner, () -> openings.importFile(bad.getBytes(StandardCharsets.UTF_8), "ouverture.csv", false));
        assertThat(rejected.errors()).singleElement().asString().contains("tiers payant inconnu");
        assertThat(rejected.applied()).isZero();
        assertThat(as(owner, () -> accounts.searchCustomers("Client X", null,
                org.springframework.data.domain.PageRequest.of(0, 5))).content()).isEmpty();
    }

    private long balance(SellerContext s, UUID accountId) {
        return as(s, () -> treasury.listAccounts()).stream().filter(a -> a.id().equals(accountId)).findFirst().orElseThrow().balance();
    }
}
