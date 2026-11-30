package com.igspharma.demo;

import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.duty.DutyService;
import com.igspharma.duty.domain.PharmacyDuty;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.TreasuryService;
import com.igspharma.finance.domain.ExpenseCategoryRepository;
import com.igspharma.finance.domain.FinanceEnums.ExpenseMethod;
import com.igspharma.finance.domain.FinanceEnums.PaidFrom;
import com.igspharma.hr.AdvanceService;
import com.igspharma.hr.LeaveService;
import com.igspharma.hr.PayrollService;
import com.igspharma.hr.PlanningService;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.EmployeeRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.purchasing.DeliveryService;
import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.purchasing.SupplierService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Jeu de démonstration complet de PH-DEMO (développement et staging, {@code igs.demo.enrich}) : fournisseurs et livraisons
 * validées (stock réel sur les articles courants), trois semaines de ventes avec caisses ouvertes et clôturées, compte
 * bancaire et dépenses, personnel relié aux comptes avec planning publié, congés, avance, paie du mois précédent, garde.
 * Chaque partie ne s'exécute que si elle est vide : ajout sans rien effacer, relances sans doublon.
 */
@Slf4j
@Component
@Order(4)
@RequiredArgsConstructor
public class DemoEnrichment implements ApplicationRunner {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    /** Articles courants à mettre en stock (recherche dans le catalogue de base). */
    private static final List<String> KEYWORDS = List.of("PARACETAMOL", "DOLIPRANE", "EFFERALGAN", "DAFALGAN", "IBUPROFENE",
            "SPASFON", "SMECTA", "MAALOX", "GAVISCON", "VITAMINE C", "FERVEX", "RHINATHIOL", "TOPLEXIL", "BIAFINE",
            "BETADINE", "DOLIRHUME", "HUMEX", "STREPSILS", "SERUM PHYSIO", "ALCOOL", "COTON", "COMPRESSE", "PANSEMENT",
            "THERMOMETRE", "SRO", "ZINC", "FER", "MAGNE", "VOGALENE", "EAU OXYGENEE");

    private final TenantRepository tenants;
    private final UserRepository users;
    private final ProductRepository products;
    private final SupplierService suppliers;
    private final DeliveryService deliveries;
    private final SaleService sales;
    private final CashSessionService cashSessions;
    private final ReadingService readings;
    private final TenantDenominationRepository denominations;
    private final TreasuryService treasury;
    private final ExpenseCategoryRepository categories;
    private final EmployeeRepository employees;
    private final PlanningService planning;
    private final LeaveService leaves;
    private final AdvanceService advances;
    private final PayrollService payroll;
    private final DutyService duties;
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager txManager;

    @Value("${igs.demo.enabled:false}")
    private boolean demoEnabled;
    @Value("${igs.demo.enrich:false}")
    private boolean enrich;

    @Override
    public void run(ApplicationArguments args) {
        if (!demoEnabled || !enrich) {
            return;
        }
        Tenant t = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElse(null);
        if (t == null) {
            return;
        }
        TenantContext.State state = new TenantContext.State(t.getId(), t.getCode(), false, TenantContext.ActorType.SYSTEM,
                null, "Démonstration IGS");
        TransactionTemplate tx = new TransactionTemplate(txManager);
        step(state, tx, "fournisseurs et livraisons", () -> count("deliveries") == 0, () -> purchases(t));
        step(state, tx, "trésorerie et dépenses", () -> count("expenses") == 0, this::expenses);
        step(state, tx, "personnel et planning", () -> count("employees") == 0, this::staff);
        step(state, tx, "congés et avance", () -> count("hr_leaves") == 0, this::leavesAndAdvance);
        step(state, tx, "paie du mois précédent", () -> count("pay_runs") == 0, this::payrollRun);
        step(state, tx, "gardes", () -> count("pharmacy_duties") == 0, this::duty);
        // les ventes : une transaction par journée (caisse ouverte, ventes, clôture)
        TenantContext.run(state, () -> {
            if (count("sales") == 0) {
                salesHistory(t, tx);
            }
        });
    }

    private void step(TenantContext.State state, TransactionTemplate tx, String what, java.util.function.BooleanSupplier todo, Runnable action) {
        TenantContext.run(state, () -> {
            try {
                if (todo.getAsBoolean()) {
                    tx.executeWithoutResult(s -> action.run());
                    log.info("Démonstration PH-DEMO : {} ajoutés", what);
                }
            } catch (RuntimeException e) {
                log.warn("Démonstration PH-DEMO : {} non ajoutés ({})", what, e.getMessage());
            }
        });
    }

    private long count(String table) {
        Long n = jdbc.queryForObject("select count(*) from " + table, Long.class);
        return n == null ? 0 : n;
    }

    private static LocalDate today() {
        return LocalDate.now(DAKAR);
    }

    // ------------------------------------------------------------------ achats et stock

    /** Articles de vente libre du catalogue, quelques-uns par mot-clé (prix connu). */
    private List<Product> stockable() {
        List<Product> all = products.findAll().stream()
                .filter(p -> p.getSalePriceBox() >= 200 && (p.getDrugSchedule() == DrugSchedule.NONE || p.getDrugSchedule() == DrugSchedule.ST) && !p.isRxRequired())
                .sorted(Comparator.comparing(Product::getName)).toList();
        List<Product> out = new ArrayList<>();
        for (String k : KEYWORDS) {
            all.stream().filter(p -> p.getName().toUpperCase().contains(k) && !out.contains(p)).limit(2).forEach(out::add);
        }
        return out;
    }

    private void purchases(Tenant t) {
        List<UUID> sups = new ArrayList<>();
        String[][] list = {{"LABOREX", "Laborex Sénégal", "+221 33 849 00 00"}, {"COPHASE", "Cophase", "+221 33 832 00 00"},
                {"SODIPHARM", "Sodipharm", "+221 33 865 00 00"}};
        for (String[] s : list) {
            UUID existing = suppliers.list().stream().filter(x -> x.code().equalsIgnoreCase(s[0])).map(PurchasingDtos.SupplierResponse::id)
                    .findFirst().orElse(null);
            sups.add(existing != null ? existing : suppliers.save(null, new PurchasingDtos.SupplierRequest(s[0], s[1], null,
                    "CLI-" + s[0].substring(0, 3), null, s[2], null, "Dakar", 1, 30, 0L, true, "Grossiste (démonstration)")).id());
        }
        List<Product> items = stockable();
        Random rnd = new Random(7);
        int[] daysAgo = {45, 28, 12};
        for (int i = 0; i < sups.size(); i++) {
            List<PurchasingDtos.DeliveryLineRequest> lines = new ArrayList<>();
            for (int j = i; j < items.size(); j += sups.size()) {
                Product p = items.get(j);
                long buy = p.getPurchasePriceBox() > 0 ? p.getPurchasePriceBox() : Math.round(p.getSalePriceBox() * 0.72);
                lines.add(new PurchasingDtos.DeliveryLineRequest(p.getId(), null, null, 8 + rnd.nextInt(22), 0,
                        "D" + (100 + j) + "-" + (24 + i), today().plusMonths(8 + rnd.nextInt(24)), buy, p.getVatRate(), false, null, false));
            }
            if (lines.isEmpty()) {
                continue;
            }
            var d = deliveries.create(new PurchasingDtos.DeliveryRequest(sups.get(i), null, "BL-DEMO-" + (i + 1),
                    today().minusDays(daysAgo[i]), "Livraison de démonstration", lines));
            deliveries.validate(d.id(), new PurchasingDtos.ValidateRequest(true));
        }
    }

    // ------------------------------------------------------------------ trésorerie

    private void expenses() {
        treasury.ensureDefaults();
        var bank = treasury.saveAccount(null, new FinanceDtos.BankAccountRequest("CBAO compte courant", "Banque",
                "SN012 01001 000000000 00", 2_500_000L, today().minusMonths(3).withDayOfMonth(1), true));
        treasury.saveAccount(null, new FinanceDtos.BankAccountRequest("Wave Business", "Wave", null, 150_000L,
                today().minusMonths(3).withDayOfMonth(1), true));
        SellerContext me = seller(null, "Démonstration IGS");
        for (int m = 2; m >= 1; m--) {
            LocalDate d = today().minusMonths(m).withDayOfMonth(5);
            expense(d, "LOYER", "Loyer de la pharmacie", "SCI Plateau", 350_000, ExpenseMethod.TRANSFER, PaidFrom.BANK, bank.id(), me);
            expense(d.plusDays(3), "WOYOFAL", "Recharge Woyofal", "Senelec", 45_000, ExpenseMethod.WAVE, PaidFrom.OTHER, null, me);
            expense(d.plusDays(8), "TELEPHONE", "Internet et téléphone", "Orange", 25_000, ExpenseMethod.TRANSFER, PaidFrom.BANK, bank.id(), me);
            expense(d.plusDays(12), "ENTRETIEN", "Nettoyage des locaux", "Clean Services", 30_000, ExpenseMethod.WAVE, PaidFrom.OTHER, null, me);
        }
    }

    private void expense(LocalDate d, String cat, String label, String who, long amount, ExpenseMethod method, PaidFrom from,
                         UUID bank, SellerContext me) {
        UUID c = categories.findByCodeIgnoreCase(cat).orElseThrow().getId();
        treasury.createExpense(new FinanceDtos.ExpenseRequest(d, c, label, who, amount, 0L, method, from, bank, null,
                "WOYOFAL".equals(cat) ? new BigDecimal("320") : null, null), me);
    }

    // ------------------------------------------------------------------ personnel

    private record Staff(String username, String first, String last, String position, String contract, long salary,
                         boolean pharmacist, boolean cadre, String team, String phone, int hiredYearsAgo) {
    }

    private static final List<Staff> STAFF = List.of(
            new Staff("assistant", "Moussa", "Ndiaye", "Pharmacien assistant", "CDI", 450_000, true, true, "MATIN", "77 410 10 01", 6),
            new Staff("caissier", "Fatou", "Sow", "Caissière", "CDI", 185_000, false, false, "MATIN", "77 410 10 02", 4),
            new Staff("caissier2", "Ibrahima", "Fall", "Caissier", "CDI", 175_000, false, false, "SOIR", "77 410 10 03", 2),
            new Staff("comptable", "Aminata", "Ba", "Comptable", "CDI", 260_000, false, false, null, "77 410 10 04", 3),
            new Staff("rh", "Ousmane", "Gueye", "Responsable RH", "CDD", 230_000, false, false, null, "77 410 10 05", 1),
            new Staff("stagiaire", "Khady", "Sarr", "Préparatrice stagiaire", "Stage", 80_000, false, false, "MATIN", "77 410 10 06", 0),
            new Staff(null, "Lamine", "Faye", "Livreur", "Journalier / temporaire", 120_000, false, false, "SOIR", "77 410 10 07", 1));

    private void staff() {
        int i = 0;
        for (Staff s : STAFF) {
            Employee e = new Employee();
            e.setId(UUID.randomUUID());
            e.setMatricule("EMP-" + String.format("%03d", ++i));
            e.setFirstName(s.first());
            e.setLastName(s.last());
            e.setPosition(s.position());
            e.setContractType(s.contract());
            e.setBaseSalary(s.salary());
            e.setTransportAllowance("Stage".equals(s.contract()) ? 0 : 26_000);
            e.setPharmacist(s.pharmacist());
            e.setCadre(s.cadre());
            e.setEmpCategory(s.cadre() ? "Cadre" : "Employé");
            e.setPhone(s.phone());
            e.setHireDate(today().minusYears(s.hiredYearsAgo()).minusMonths(2).withDayOfMonth(1));
            if ("CDD".equals(s.contract())) {
                e.setContractEnd(today().plusMonths(5));
            }
            e.setMaritalStatus(i % 2 == 0 ? "Marié(e)" : "Célibataire");
            e.setChildren(i % 3);
            e.setWorkHoursWeek(BigDecimal.valueOf("Stage".equals(s.contract()) ? 35 : 40));
            e.setSavingsMonthly(i == 2 ? 10_000 : 0);
            e.setNotifyEmail(false); // pas de mail réel depuis la démonstration
            e.setWeekTemplate(template(s.team(), s.pharmacist()));
            if (s.username() != null) {
                users.findByUsernameIgnoreCase(s.username()).map(User::getId).ifPresent(e::setUserId);
            }
            employees.save(e);
        }
        LocalDate mon = today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        for (int w = 0; w < 2; w++) {
            LocalDate m = mon.plusWeeks(w);
            planning.saveWeek(m, planning.fromTemplates(m, m.plusDays(6), false));
        }
        planning.publish(new PlanningService.PublishRequest(mon, mon.plusDays(6), "Planning de démonstration", true));
    }

    /** Semaine type : équipe du matin, du soir, ou horaires de bureau ; le pharmacien couvre aussi le samedi. */
    private static Map<String, List<List<String>>> template(String team, boolean pharmacist) {
        Map<String, List<List<String>>> t = new LinkedHashMap<>();
        List<String> slot = "MATIN".equals(team) ? List.of("08:00", "15:00") : "SOIR".equals(team) ? List.of("14:30", "21:00")
                : List.of("09:00", "17:00");
        int lastDay = team == null ? 5 : 6;
        for (int d = 1; d <= lastDay; d++) {
            if (pharmacist && d == 3) {
                continue; // jour de repos en semaine
            }
            t.put(String.valueOf(d), List.of(slot));
        }
        return t;
    }

    private void leavesAndAdvance() {
        Map<String, UUID> byName = new LinkedHashMap<>();
        employees.findAll().forEach(e -> byName.put(e.getFirstName(), e.getId()));
        UUID ibrahima = byName.get("Ibrahima");
        UUID aminata = byName.get("Aminata");
        UUID fatou = byName.get("Fatou");
        if (ibrahima != null) {
            LocalDate from = today().plusDays(21).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
            leaves.request(new LeaveService.LeaveRequest(ibrahima, "Congé payé", from, from.plusDays(5), "Congé annuel", true, true), false);
        }
        if (aminata != null) {
            LocalDate from = today().plusDays(40).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
            leaves.request(new LeaveService.LeaveRequest(aminata, "Permission (événement familial)", from, from.plusDays(1),
                    "Mariage d'un proche", false, false), false);
        }
        if (fatou != null) {
            advances.request(new AdvanceService.AdvanceRequest(fatou, 30_000, "Frais de scolarité", true, "OTHER",
                    today().minusDays(6)), false);
        }
    }

    private void payrollRun() {
        String period = YearMonth.now(DAKAR).minusMonths(1).toString();
        var run = payroll.create(new PayrollService.RunCreate(period));
        payroll.validate(run.id());
        payroll.pay(run.id(), new PayrollService.PayRequest(List.of(), "OTHER", YearMonth.parse(period).atEndOfMonth(), "VIR-DEMO"));
    }

    private void duty() {
        LocalDate sat = today().with(TemporalAdjusters.next(DayOfWeek.SATURDAY));
        duties.save(null, new DutyService.DutyRequest(PharmacyDuty.Kind.NIGHT, sat, sat, LocalTime.of(20, 0), LocalTime.of(8, 0),
                List.of("Moussa Ndiaye", "Lamine Faye"), "+221 33 800 00 00", "Garde de nuit (démonstration)"));
        LocalDate sun = sat.plusWeeks(2).plusDays(1);
        duties.save(null, new DutyService.DutyRequest(PharmacyDuty.Kind.SUNDAY, sun, sun, LocalTime.of(9, 0), LocalTime.of(21, 0),
                List.of("Moussa Ndiaye", "Fatou Sow"), "+221 33 800 00 00", "Garde du dimanche (démonstration)"));
    }

    // ------------------------------------------------------------------ ventes

    private SellerContext seller(UUID userId, String name) {
        return new SellerContext(userId, name, Set.of("pos:sell", "pos:discount", "pos:void", "cash:session", "cash:validate",
                "sale:visa", "rx:validate"), "WEB", null);
    }

    /** Trois semaines de ventes (une caisse par jour, ventes réparties dans la journée), puis dates remises au bon jour. */
    private void salesHistory(Tenant t, TransactionTemplate tx) {
        User cashier = users.findByUsernameIgnoreCase("caissier").orElse(null);
        if (cashier == null) {
            return;
        }
        SellerContext me = seller(cashier.getId(), cashier.getFirstName() + " " + cashier.getLastName());
        List<CurrencyDenomination> denoms = new ArrayList<>(denominations.findEnabledForTenant(t.getId()));
        denoms.sort(Comparator.comparingLong(CurrencyDenomination::getValue).reversed());
        UUID payerId = jdbc.query("select id from third_party_payers limit 1", (rs, i) -> rs.getObject(1, UUID.class)).stream().findFirst().orElse(null);
        UUID memberId = jdbc.query("select id from payer_members limit 1", (rs, i) -> rs.getObject(1, UUID.class)).stream().findFirst().orElse(null);
        Random rnd = new Random(42);
        int done = 0;
        for (int back = 20; back >= 1; back--) {
            LocalDate day = today().minusDays(back);
            if (day.getDayOfWeek() == DayOfWeek.SUNDAY) {
                continue;
            }
            try {
                // pas de transaction englobante : chaque ouverture, vente et clôture est validée seule, comme à la caisse
                done += oneDay(day, me, denoms, payerId, memberId, rnd);
            } catch (RuntimeException e) {
                log.warn("Démonstration PH-DEMO : ventes du {} non ajoutées ({})", day, e.getMessage());
            }
        }
        log.info("Démonstration PH-DEMO : {} ventes ajoutées sur trois semaines", done);
    }

    private int oneDay(LocalDate day, SellerContext me, List<CurrencyDenomination> denoms, UUID payerId, UUID memberId, Random rnd) {
        long float0 = 20_000;
        var session = cashSessions.open(new CashSessionService.OpenRequest("MATIN", null, counts(float0, denoms)), me);
        List<UUID> stocked = jdbc.query("""
                select p.id from products p join batches b on b.product_id = p.id
                where p.drug_schedule in ('NONE', 'ST') and not p.rx_required and p.sale_price_box > 0
                group by p.id having sum(b.sealed_boxes) > 2""", (rs, i) -> rs.getObject(1, UUID.class));
        if (stocked.isEmpty()) {
            cashSessions.close(session.id(), new CashSessionService.CloseRequest(counts(float0, denoms), closeReadings(rnd), null, null), me);
            return 0;
        }
        long cash = 0;
        int ok = 0;
        int count = 6 + rnd.nextInt(8);
        for (int i = 0; i < count; i++) {
            List<SaleDtos.LineRequest> lines = new ArrayList<>();
            int nLines = 1 + rnd.nextInt(3);
            for (int l = 0; l < nLines; l++) {
                UUID pid = stocked.get(rnd.nextInt(stocked.size()));
                if (lines.stream().noneMatch(x -> x.productId().equals(pid))) {
                    lines.add(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 1, null, null, null));
                }
            }
            boolean ipm = payerId != null && memberId != null && i == 2;
            int r = rnd.nextInt(100);
            PaymentMethod method = r < 60 ? PaymentMethod.CASH : r < 85 ? PaymentMethod.WAVE : PaymentMethod.ORANGE_MONEY;
            try {
                SaleDtos.SaleRequest probe = request(lines, ipm ? payerId : null, ipm ? memberId : null, List.of());
                long due = sales.preview(probe).patientAmount();
                List<SaleDtos.PaymentRequest> pays = due > 0
                        ? List.of(new SaleDtos.PaymentRequest(method, due, method == PaymentMethod.CASH ? null : "TX" + (100000 + rnd.nextInt(900000))))
                        : List.of();
                sales.complete(request(lines, ipm ? payerId : null, ipm ? memberId : null, pays), me);
                if (method == PaymentMethod.CASH) {
                    cash += due;
                }
                ok++;
            } catch (RuntimeException e) {
                log.debug("Vente de démonstration ignorée : {}", e.getMessage());
            }
        }
        long expected = float0 + cash;
        List<CashSessionService.CountLineRequest> closing = counts(expected, denoms);
        long counted = closing.stream().mapToLong(c -> denoms.stream().filter(d -> d.getId().equals(c.denominationId()))
                .findFirst().map(d -> d.getValue() * c.quantity()).orElse(0L)).sum();
        cashSessions.close(session.id(), new CashSessionService.CloseRequest(closing, closeReadings(rnd),
                counted == expected ? null : "Arrondi de la monnaie", null), me);
        // dates remises au jour de la démonstration (ouverture 8 h, ventes réparties, clôture 20 h)
        Timestamp open = Timestamp.from(day.atTime(8, 0).atZone(DAKAR).toInstant());
        Timestamp close = Timestamp.from(day.atTime(20, 0).atZone(DAKAR).toInstant());
        jdbc.update("update cash_sessions set opened_at = ?, closed_at = ?, created_at = ? where id = ?", open, close, open, session.id());
        jdbc.update("""
                update sales s set completed_at = cast(? as timestamptz) + (x.rn * interval '41 minutes'), created_at = cast(? as timestamptz) + (x.rn * interval '41 minutes')
                from (select id, row_number() over (order by created_at) rn from sales where session_id = ?) x where s.id = x.id""",
                open, open, session.id());
        jdbc.update("update sale_payments p set created_at = s.completed_at from sales s where s.id = p.sale_id and s.session_id = ?", session.id());
        jdbc.update("update account_movements m set created_at = s.completed_at from sales s where s.id = m.sale_id and s.session_id = ?", session.id());
        return ok;
    }

    /** Relevés exigés à la clôture (température de la salle, du réfrigérateur…) : valeurs plausibles. */
    private List<ReadingService.ReadingRequest> closeReadings(Random rnd) {
        return readings.requiredAtClose().stream().map(code -> new ReadingService.ReadingRequest(code,
                BigDecimal.valueOf(code.contains("FRIGO") || code.contains("REFRIG") ? 3 + rnd.nextInt(5) : 21 + rnd.nextInt(4)),
                "Relevé de démonstration")).toList();
    }

    private static SaleDtos.SaleRequest request(List<SaleDtos.LineRequest> lines, UUID payerId, UUID memberId,
                                                List<SaleDtos.PaymentRequest> pays) {
        return new SaleDtos.SaleRequest(null, null, null, lines, null, null, null, null, null, payerId, memberId, null, pays,
                null, null, null, null, null, null);
    }

    /** Décompte en coupures (des plus grosses aux plus petites). */
    private static List<CashSessionService.CountLineRequest> counts(long amount, List<CurrencyDenomination> denoms) {
        List<CashSessionService.CountLineRequest> out = new ArrayList<>();
        long rest = amount;
        for (CurrencyDenomination d : denoms) {
            if (d.getValue() <= 0) {
                continue;
            }
            int q = (int) (rest / d.getValue());
            if (q > 0) {
                out.add(new CashSessionService.CountLineRequest(d.getId(), q));
                rest -= q * d.getValue();
            }
        }
        if (out.isEmpty() && !denoms.isEmpty()) {
            out.add(new CashSessionService.CountLineRequest(denoms.get(denoms.size() - 1).getId(), 0));
        }
        return out;
    }
}
