package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.TreasuryService;
import com.igspharma.finance.domain.ExpenseCategoryRepository;
import com.igspharma.finance.domain.FinanceEnums.ExpenseMethod;
import com.igspharma.finance.domain.FinanceEnums.PaidFrom;
import com.igspharma.hr.domain.Advance;
import com.igspharma.hr.domain.AdvanceRepository;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.PayPayment;
import com.igspharma.hr.domain.PayPaymentRepository;
import com.igspharma.hr.domain.PayRun;
import com.igspharma.hr.domain.PayRunRepository;
import com.igspharma.hr.domain.Payslip;
import com.igspharma.hr.domain.PayslipRepository;
import com.igspharma.hr.domain.Schedule;
import com.igspharma.hr.domain.ScheduleRepository;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.pos.SellerContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Paie du mois : préparation des bulletins d'après les fiches (prorata d'entrée/sortie, absences non payées, avances
 * versées, épargne, primes de garde du planning), éléments variables, validation (charge en Finances, avances rattachées,
 * épargne déposée, bulletins visibles dans Mon espace et annoncés à chacun), paiements des salaires et des organismes,
 * déclarations (VRS, BRS).
 */
@Service
@RequiredArgsConstructor
public class PayrollService {

    public static final List<String> ORGANISMS = List.of("IPRES", "CSS", "IPM", "DGID");
    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final List<String> NUM_VARS = List.of("absenceDays", "h15", "h40", "h60", "h100", "bonus", "otherDeduction", "staffCredit");
    private static final List<String> TEXT_VARS = List.of("bonusLabel", "otherDeductionLabel", "bonusTaxable");

    public record RunCreate(@NotBlank @Pattern(regexp = "\\d{4}-\\d{2}") String period) {
    }

    public record PayRequest(List<UUID> slipIds, String accountId, LocalDate date, String reference) {
    }

    public record OrganismPayRequest(@NotBlank String organism, Long amount, String accountId, LocalDate date, String reference) {
    }

    public record SlipView(UUID id, String number, UUID runId, String period, UUID employeeId, String employeeName,
                           Map<String, Object> vars, Map<String, Object> result, long gross, long net, long netToPay,
                           long employerCost, String note, long paid, String paidStatus) {
    }

    public record PaymentView(UUID id, String kind, UUID slipId, String organism, long amount, LocalDate date,
                              String reference, String source, boolean cancelled, String cancelReason) {
    }

    public record OrganismDue(String organism, long due, long paid, long rest) {
    }

    public record RunView(UUID id, String period, String status, long totalGross, long totalNet, long totalEmployer,
                          String createdBy, Instant createdAt, String validatedBy, Instant validatedAt, LocalDate payDate,
                          String reopenReason) {
    }

    public record RunDetail(RunView run, List<SlipView> slips, List<PaymentView> payments, List<OrganismDue> organisms) {
    }

    /** Résultat d'une action qui prévient le personnel (validation, paiement). */
    public record Notified(int count, List<HrNotifier.Delivery> deliveries) {
    }

    public record DeclLine(Integer line, String organism, String label, Object value, long employee, long employer, long total,
                           boolean count, boolean text) {
    }

    public record Declarations(RunView run, int headcount, Map<String, Long> totals, List<DeclLine> rows, List<DeclLine> vrs,
                               List<DeclLine> brsLines) {
    }

    public record MySlip(UUID id, String number, String period, long gross, long net, long netToPay, String status) {
    }

    public record SlipDocument(SlipView slip, Map<String, Object> employee, String netInWords, boolean validated, String status) {
    }

    private final PayRunRepository runs;
    private final PayslipRepository slips;
    private final PayPaymentRepository payments;
    private final AdvanceRepository advances;
    private final ScheduleRepository schedules;
    private final EmployeeService employees;
    private final LeaveService leaves;
    private final AdvanceService advanceService;
    private final HolidayService holidays;
    private final PayrollParams params;
    private final HrMoney money;
    private final HrNotifier notifier;
    private final TreasuryService treasury;
    private final ExpenseCategoryRepository categories;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    // ------------------------------------------------------------------ lecture

    @Transactional(readOnly = true)
    public List<RunView> list() {
        return runs.findAllByOrderByPeriodDesc().stream().map(PayrollService::runView).toList();
    }

    @Transactional(readOnly = true)
    public RunDetail get(UUID id) {
        PayRun r = load(id);
        List<PayPayment> pays = payments.findByRunIdOrderByCreatedAtAsc(r.getId());
        List<SlipView> sv = slips.findByRunIdOrderByEmployeeNameAsc(r.getId()).stream().map(s -> slipView(s, pays)).toList();
        return new RunDetail(runView(r), sv, pays.stream().map(PayrollService::payView).toList(),
                r.getStatus() == PayRun.Status.DRAFT ? List.of() : organisms(r, pays));
    }

    // ------------------------------------------------------------------ préparation

    @Transactional
    public RunView create(RunCreate req) {
        String period = req.period();
        if (runs.findByPeriod(period).isPresent()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La paie de ce mois existe déjà");
        }
        YearMonth ym = YearMonth.parse(period);
        List<Employee> emps = employees.byId().values().stream()
                .filter(e -> e.getStatus() != Employee.Status.DELETED && e.getBaseSalary() > 0)
                .filter(e -> e.getHireDate() == null || !e.getHireDate().isAfter(ym.atEndOfMonth()))
                .filter(e -> e.getExitDate() == null || !e.getExitDate().isBefore(ym.atDay(1)))
                .filter(e -> e.getStatus() == Employee.Status.ACTIVE || e.getExitDate() != null)
                .toList();
        if (emps.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune fiche avec un salaire de base pour ce mois");
        }
        PayrollParams.P p = params.current();
        PayRun r = new PayRun();
        r.setId(UUID.randomUUID());
        r.setPeriod(period);
        r.setCreatedBy(TenantContext.actorName());
        runs.save(r);
        for (Employee e : emps) {
            Payslip s = new Payslip();
            s.setId(UUID.randomUUID());
            s.setNumber(numbers.next(DocumentNumberService.DocType.BUL));
            s.setRunId(r.getId());
            s.setPeriod(period);
            s.setEmployeeId(e.getId());
            s.setEmployeeName(e.fullName());
            Map<String, Object> v = new LinkedHashMap<>();
            for (String k : List.of("h15", "h40", "h60", "h100", "bonus", "otherDeduction")) {
                v.put(k, 0);
            }
            s.setVars(v);
            recompute(s, e, p, true);
            slips.save(s);
        }
        totals(r);
        audit.record("PAYROLL_PREPARED", "PayRun", r.getId(), Map.of("period", period, "slips", emps.size()));
        return runView(r);
    }

    @Transactional
    public SlipView updateSlip(UUID slipId, Map<String, Object> in) {
        Payslip s = slips.findById(slipId).orElseThrow(() -> ApiException.notFound("Bulletin"));
        PayRun r = load(s.getRunId());
        draft(r);
        Map<String, Object> v = new LinkedHashMap<>(s.getVars());
        for (String k : NUM_VARS) {
            if (in.containsKey(k)) {
                v.put(k, Math.max(0, PayrollEngine.rd(PayrollEngine.n(in.get(k)))));
            }
        }
        for (String k : TEXT_VARS) {
            if (in.containsKey(k)) {
                v.put(k, in.get(k) == null ? "" : String.valueOf(in.get(k)));
            }
        }
        if (in.containsKey("absenceDays")) {
            v.put("absenceManual", true);
        }
        if (in.containsKey("staffCredit")) {
            v.put("staffCreditManual", true);
        }
        if (in.containsKey("note")) {
            s.setNote(in.get("note") == null || String.valueOf(in.get("note")).isBlank() ? null : String.valueOf(in.get("note")));
        }
        s.setVars(v);
        recompute(s, employees.load(s.getEmployeeId()), params.current(), false);
        slips.save(s);
        totals(r);
        audit.record("PAYSLIP_UPDATED", "Payslip", s.getId(), Map.of("number", s.getNumber(), "vars", String.valueOf(in)));
        return slipView(s, payments.findByRunIdOrderByCreatedAtAsc(r.getId()));
    }

    @Transactional
    public void recomputeRun(UUID id) {
        PayRun r = load(id);
        draft(r);
        PayrollParams.P p = params.current();
        for (Payslip s : slips.findByRunIdOrderByEmployeeNameAsc(r.getId())) {
            recompute(s, employees.load(s.getEmployeeId()), p, true);
            slips.save(s);
        }
        totals(r);
    }

    @Transactional
    public void delete(UUID id) {
        PayRun r = load(id);
        if (r.getStatus() != PayRun.Status.DRAFT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Seule une paie en brouillon peut être supprimée");
        }
        slips.deleteRun(r.getId());
        runs.delete(r);
        audit.record("PAYROLL_DELETED", "PayRun", r.getId(), Map.of("period", r.getPeriod()));
    }

    // ------------------------------------------------------------------ validation

    /** Validation : charge du mois en Finances, avances rattachées, épargne déposée, chaque salarié prévenu. */
    @Transactional
    public Notified validate(UUID id) {
        PayRun r = load(id);
        if (r.getStatus() != PayRun.Status.DRAFT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Paie déjà validée");
        }
        YearMonth ym = YearMonth.parse(r.getPeriod());
        LocalDate end = ym.atEndOfMonth();
        List<Payslip> list = slips.findByRunIdOrderByEmployeeNameAsc(r.getId());
        long cost = 0;
        for (Payslip s : list) {
            Map<String, Object> d = detail(s);
            if (s.getVars().get("advanceIds") instanceof List<?> ids) {
                for (Object aid : ids) {
                    advances.findById(UUID.fromString(String.valueOf(aid))).filter(a -> a.getStatus() == Advance.Status.PAID)
                            .ifPresent(a -> {
                                a.setSlipId(s.getId());
                                advances.save(a);
                            });
                }
            }
            long sav = PayrollEngine.rd(PayrollEngine.n(d.get("savings")));
            if (sav > 0) {
                advanceService.deposit(s, sav, end);
            }
            cost += s.getEmployerCost();
        }
        if (cost > 0) {
            treasury.ensureDefaults();
            UUID cat = categories.findByCodeIgnoreCase("SALAIRES").orElseThrow(() -> ApiException.notFound("Catégorie Salaires")).getId();
            FinanceDtos.ExpenseResponse exp = treasury.createExpense(new FinanceDtos.ExpenseRequest(end, cat,
                    "Salaires et charges sociales de " + label(r.getPeriod()) + " (" + list.size() + " bulletins)", null, cost, 0L,
                    ExpenseMethod.TRANSFER, PaidFrom.OTHER, null, "PAIE " + r.getPeriod(), null, null), seller());
            r.setExpenseId(exp.id());
        }
        r.setStatus(PayRun.Status.VALIDATED);
        r.setValidatedBy(TenantContext.actorName());
        r.setValidatedAt(Instant.now());
        r.setReopenReason(null);
        runs.save(r);
        audit.record("PAYROLL_VALIDATED", "PayRun", r.getId(), Map.of("period", r.getPeriod(), "cost", cost));
        List<HrNotifier.Delivery> out = new ArrayList<>();
        for (Payslip s : list) {
            out.add(notifier.notify(employees.load(s.getEmployeeId()), slipMessage(s)));
        }
        return new Notified(out.size(), out);
    }

    @Transactional
    public void reopen(UUID id, String reason) {
        PayRun r = load(id);
        if (r.getStatus() == PayRun.Status.DRAFT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La paie est déjà en brouillon");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le motif est obligatoire");
        }
        if (payments.findByRunIdOrderByCreatedAtAsc(r.getId()).stream().anyMatch(p -> !p.isCancelled())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Un paiement du mois existe : annulez d'abord les paiements (salaires et organismes)");
        }
        for (Payslip s : slips.findByRunIdOrderByEmployeeNameAsc(r.getId())) {
            advanceService.undoDeposits(s, r.getValidatedAt(), reason);
            for (Advance a : advances.findBySlipId(s.getId())) {
                a.setSlipId(null);
                advances.save(a);
            }
        }
        if (r.getExpenseId() != null) {
            treasury.cancelExpense(r.getExpenseId(), "Paie rouverte : " + reason, seller());
        }
        r.setStatus(PayRun.Status.DRAFT);
        r.setValidatedBy(null);
        r.setValidatedAt(null);
        r.setExpenseId(null);
        r.setPaidAt(null);
        r.setReopenReason(reason.trim());
        runs.save(r);
        audit.record("PAYROLL_REOPENED", "PayRun", r.getId(), Map.of("period", r.getPeriod(), "reason", reason));
    }

    // ------------------------------------------------------------------ paiements

    /** Paiement des salaires (tous ceux qui restent ou une sélection) ; chaque salarié payé est prévenu. */
    @Transactional
    public Notified pay(UUID runId, PayRequest req) {
        PayRun r = load(runId);
        if (r.getStatus() == PayRun.Status.DRAFT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validez la paie avant de payer les salaires");
        }
        List<PayPayment> pays = payments.findByRunIdOrderByCreatedAtAsc(r.getId());
        LocalDate date = req.date() == null ? LocalDate.now(DAKAR) : req.date();
        List<HrNotifier.Delivery> out = new ArrayList<>();
        for (Payslip s : slips.findByRunIdOrderByEmployeeNameAsc(r.getId())) {
            if (req.slipIds() != null && !req.slipIds().isEmpty() && !req.slipIds().contains(s.getId())) {
                continue;
            }
            long rest = s.getNetToPay() - paid(s.getId(), pays);
            if (rest <= 0) {
                continue;
            }
            HrMoney.Out o = money.pay(req.accountId(), rest, date, "Salaire " + r.getPeriod() + " de " + s.getEmployeeName());
            PayPayment p = payment(r, PayPayment.Kind.SALARY, rest, date, req.reference(), o);
            p.setSlipId(s.getId());
            payments.save(p);
            pays.add(p);
            out.add(notifier.notify(employees.load(s.getEmployeeId()), paidMessage(s, rest, date)));
        }
        if (out.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Rien à payer");
        }
        if (r.getPayDate() == null) {
            r.setPayDate(date);
        }
        refreshStatus(r, pays);
        audit.record("SALARIES_PAID", "PayRun", r.getId(), Map.of("period", r.getPeriod(), "count", out.size()));
        return new Notified(out.size(), out);
    }

    @Transactional
    public PaymentView payOrganism(UUID runId, OrganismPayRequest req) {
        PayRun r = load(runId);
        if (r.getStatus() == PayRun.Status.DRAFT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Paie non validée");
        }
        if (!ORGANISMS.contains(req.organism())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Organisme invalide");
        }
        List<PayPayment> pays = payments.findByRunIdOrderByCreatedAtAsc(r.getId());
        OrganismDue o = organisms(r, pays).stream().filter(x -> x.organism().equals(req.organism())).findFirst().orElse(null);
        long amt = req.amount() == null || req.amount() <= 0 ? (o == null ? 0 : o.rest()) : req.amount();
        if (o == null || amt <= 0 || amt > o.rest()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Montant invalide : reste dû " + (o == null ? 0 : o.rest()));
        }
        LocalDate date = req.date() == null ? LocalDate.now(DAKAR) : req.date();
        HrMoney.Out out = money.pay(req.accountId(), amt, date, req.organism() + " " + r.getPeriod());
        PayPayment p = payment(r, PayPayment.Kind.ORGANISM, amt, date, req.reference(), out);
        p.setOrganism(req.organism());
        payments.save(p);
        audit.record("ORGANISM_PAID", "PayPayment", p.getId(), Map.of("organism", req.organism(), "amount", amt));
        return payView(p);
    }

    @Transactional
    public void cancelPayment(UUID id, String reason) {
        PayPayment p = payments.findById(id).filter(x -> !x.isCancelled()).orElseThrow(() -> ApiException.notFound("Paiement"));
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Motif obligatoire");
        }
        money.cancel(p.getSource(), p.getBankAccountId(), p.getSessionId(), p.getAmount(),
                p.getKind() == PayPayment.Kind.SALARY ? "paiement de salaire" : "versement " + p.getOrganism());
        p.setCancelled(true);
        p.setCancelReason(reason.trim());
        payments.save(p);
        PayRun r = load(p.getRunId());
        refreshStatus(r, payments.findByRunIdOrderByCreatedAtAsc(r.getId()));
        audit.record("PAYROLL_PAYMENT_CANCELLED", "PayPayment", p.getId(), Map.of("reason", reason));
    }

    /** Lien WhatsApp « bulletin disponible » (sans renvoyer le mail). */
    @Transactional(readOnly = true)
    public HrNotifier.Delivery whatsapp(UUID slipId) {
        Payslip s = slips.findById(slipId).orElseThrow(() -> ApiException.notFound("Bulletin"));
        return notifier.preview(employees.load(s.getEmployeeId()), slipMessage(s));
    }

    // ------------------------------------------------------------------ déclarations

    @Transactional(readOnly = true)
    public Declarations declarations(UUID runId) {
        PayRun r = load(runId);
        List<Payslip> list = slips.findByRunIdOrderByEmployeeNameAsc(r.getId());
        Map<String, Long> t = new LinkedHashMap<>();
        for (String k : List.of("ipresE", "ipresR", "cadreE", "cadreR", "cssF", "cssA", "ipmE", "ipmR", "ir", "trimf", "cfce", "brs", "gross", "taxable")) {
            t.put(k, 0L);
        }
        Map<UUID, Employee> emps = employees.byId();
        long salaried = 0;
        long foreign = 0;
        long massN = 0;
        long massF = 0;
        long presta = 0;
        long prestaGross = 0;
        for (Payslip s : list) {
            Map<String, Object> d = detail(s);
            d.forEach((k, v) -> t.computeIfPresent(k, (kk, old) -> old + PayrollEngine.rd(PayrollEngine.n(v))));
            long taxable = PayrollEngine.rd(PayrollEngine.n(s.getResult().get("taxable")));
            t.merge("gross", s.getGross(), Long::sum);
            t.merge("taxable", taxable, Long::sum);
            String c = String.valueOf(s.getResult().get("contract"));
            if (PayrollEngine.PRESTATION.equals(c)) {
                presta++;
                prestaGross += s.getGross();
            } else if (!PayrollEngine.STAGE.equals(c)) {
                Employee e = emps.get(s.getEmployeeId());
                if (e != null && e.isForeign()) {
                    foreign++;
                    massF += taxable;
                } else {
                    salaried++;
                    massN += taxable;
                }
            }
        }
        List<DeclLine> rows = new ArrayList<>();
        addRow(rows, "IPRES", "Régime général", t.get("ipresE"), t.get("ipresR"));
        addRow(rows, "IPRES", "Régime des cadres", t.get("cadreE"), t.get("cadreR"));
        addRow(rows, "CSS", "Prestations familiales", 0, t.get("cssF"));
        addRow(rows, "CSS", "Accidents du travail", 0, t.get("cssA"));
        addRow(rows, "IPM", "Maladie", t.get("ipmE"), t.get("ipmR"));
        addRow(rows, "DGID", "Impôt sur le revenu (retenue)", t.get("ir"), 0);
        addRow(rows, "DGID", "TRIMF", t.get("trimf"), 0);
        addRow(rows, "DGID", "CFCE", 0, t.get("cfce"));
        addRow(rows, "DGID", "BRS (prestations)", t.get("brs"), 0);
        List<DeclLine> vrs = List.of(
                line(10, "Effectif salarié de nationalité sénégalaise", salaried, true),
                line(20, "Effectif salarié de nationalité étrangère", foreign, true),
                line(30, "Masse salariale brute imposable (nationaux)", massN, false),
                line(40, "Masse salariale brute imposable (étrangers)", massF, false),
                line(50, "Masse salariale brute imposable totale", t.get("taxable"), false),
                line(60, "Impôt sur le revenu retenu", t.get("ir"), false),
                line(70, "TRIMF retenue", t.get("trimf"), false),
                line(80, "CFCE (3 % de la masse salariale)", t.get("cfce"), false),
                line(120, "Total à verser (IR + TRIMF + CFCE)", t.get("ir") + t.get("trimf") + t.get("cfce"), false));
        List<DeclLine> brs = List.of(
                line(10, "Nombre de prestataires", presta, true),
                line(20, "Sommes brutes versées aux prestataires", prestaGross, false),
                new DeclLine(30, null, "Taux de la retenue", PayrollEngine.rd(params.current().num("brsRate")) + " %", 0, 0, 0, false, true),
                line(40, "Retenue à la source (BRS) à verser", t.get("brs"), false));
        return new Declarations(runView(r), list.size(), t, rows, vrs, brs);
    }

    // ------------------------------------------------------------------ bulletins (Mon espace, impression)

    @Transactional(readOnly = true)
    public List<MySlip> slipsOf(UUID employeeId) {
        List<MySlip> out = new ArrayList<>();
        for (Payslip s : slips.findByEmployeeIdOrderByPeriodDesc(employeeId)) {
            PayRun r = runs.findById(s.getRunId()).orElse(null);
            if (r != null && r.getStatus() != PayRun.Status.DRAFT) {
                out.add(new MySlip(s.getId(), s.getNumber(), s.getPeriod(), s.getGross(), s.getNet(), s.getNetToPay(), r.getStatus().name()));
            }
        }
        return out;
    }

    /** Bulletin à imprimer ; {@code employeeId} non nul : seulement un bulletin validé de ce salarié (Mon espace). */
    @Transactional(readOnly = true)
    public SlipDocument document(UUID slipId, UUID employeeId) {
        Payslip s = slips.findById(slipId).orElseThrow(() -> ApiException.notFound("Bulletin"));
        PayRun r = load(s.getRunId());
        if (employeeId != null && (!s.getEmployeeId().equals(employeeId) || r.getStatus() == PayRun.Status.DRAFT)) {
            throw ApiException.notFound("Bulletin");
        }
        Object emp = s.getResult().get("employee");
        @SuppressWarnings("unchecked")
        Map<String, Object> em = emp instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        return new SlipDocument(slipView(s, payments.findByRunIdOrderByCreatedAtAsc(r.getId())), em,
                PayrollEngine.words(s.getNetToPay()), r.getStatus() != PayRun.Status.DRAFT, r.getStatus().name());
    }

    /** Simulateur : un bulletin à partir de valeurs saisies, sans rien enregistrer. */
    public Map<String, Object> simulate(PayrollEngine.PayEmployee e, Map<String, Object> vars, String period) {
        String p = period == null || period.isBlank() ? YearMonth.now(DAKAR).toString() : period;
        return PayrollEngine.compute(e, vars, params.current(), p);
    }

    // ------------------------------------------------------------------ interne

    /** Auteur des écritures en Finances (charge de la paie), sans exiger une session de caisse. */
    private static SellerContext seller() {
        return new SellerContext(TenantContext.actorId(), TenantContext.actorName(), java.util.Set.of(), null, null);
    }

    private PayRun load(UUID id) {
        return runs.findById(id).orElseThrow(() -> ApiException.notFound("Paie"));
    }

    private static void draft(PayRun r) {
        if (r.getStatus() != PayRun.Status.DRAFT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Paie validée : bulletins verrouillés (rouvrez le mois pour corriger)");
        }
    }

    /** Recalcule le bulletin ; {@code refreshAuto} : reprend prorata, absences, avances, épargne et primes de garde. */
    private void recompute(Payslip s, Employee e, PayrollParams.P p, boolean refreshAuto) {
        Map<String, Object> v = new LinkedHashMap<>(s.getVars());
        if (refreshAuto) {
            v.putAll(autoVars(e, s, v, p));
        }
        PayrollEngine.PayEmployee pe = PayrollEngine.PayEmployee.of(e);
        Map<String, Object> res = PayrollEngine.compute(pe, v, p, s.getPeriod());
        // épargne au plus ce qui reste du net
        long netToPay = PayrollEngine.rd(PayrollEngine.n(res.get("netToPay")));
        if (PayrollEngine.n(v.get("savings")) > 0 && netToPay < 0) {
            v.put("savings", Math.max(0, PayrollEngine.rd(PayrollEngine.n(v.get("savings")) + netToPay)));
            res = PayrollEngine.compute(pe, v, p, s.getPeriod());
        }
        Map<String, Object> emp = new LinkedHashMap<>();
        emp.put("EmployeeID", e.getId().toString());
        emp.put("Matricule", e.getMatricule());
        emp.put("Name", e.fullName());
        emp.put("FirstName", e.getFirstName());
        emp.put("LastName", e.getLastName());
        emp.put("Position", e.getPosition());
        emp.put("EmpCategory", e.getEmpCategory());
        emp.put("Category", e.getCategory());
        emp.put("ContractType", e.getContractType());
        emp.put("HireDate", e.getHireDate() == null ? "" : e.getHireDate().toString());
        emp.put("IpresNo", e.getIpresNo());
        emp.put("CssNo", e.getCssNo());
        emp.put("MaritalStatus", e.getMaritalStatus());
        emp.put("Children", e.getChildren());
        emp.put("PaymentMethod", e.getPaymentMethod());
        emp.put("PaymentAccount", e.getPaymentAccount());
        emp.put("Foreign", e.isForeign() ? "YES" : "NO");
        java.math.BigDecimal bal = leaves.balance(e);
        emp.put("LeaveBalance", bal == null ? null : bal.doubleValue());
        res.put("employee", emp);
        Map<String, Object> keep = new LinkedHashMap<>();
        keep.put("ipresCap", p.num("ipresCap"));
        keep.put("transportExempt", p.num("transportExempt"));
        keep.put("absenceDivisor", p.num("absenceDivisor"));
        res.put("params", keep);
        s.setVars(v);
        s.setResult(res);
        s.setEmployeeName(e.fullName());
        s.setGross(PayrollEngine.rd(PayrollEngine.n(res.get("gross"))));
        s.setNet(PayrollEngine.rd(PayrollEngine.n(res.get("net"))));
        s.setNetToPay(PayrollEngine.rd(PayrollEngine.n(res.get("netToPay"))));
        s.setEmployerCost(PayrollEngine.rd(PayrollEngine.n(res.get("employerCost"))));
        s.setUpdatedAt(Instant.now());
    }

    private Map<String, Object> autoVars(Employee e, Payslip s, Map<String, Object> old, PayrollParams.P p) {
        YearMonth ym = YearMonth.parse(s.getPeriod());
        LocalDate from = ym.atDay(1);
        LocalDate to = ym.atEndOfMonth();
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("prorata", prorata(e, from, to));
        v.put("absenceDays", Boolean.TRUE.equals(old.get("absenceManual")) ? old.get("absenceDays") : leaves.unpaidDays(e.getId(), from, to));
        long adv = 0;
        List<String> ids = new ArrayList<>();
        for (Advance a : advances.findByEmployeeIdAndStatus(e.getId(), Advance.Status.PAID)) {
            boolean free = a.getSlipId() == null || a.getSlipId().equals(s.getId());
            if (free && a.getPaidDate() != null && !a.getPaidDate().isAfter(to)) {
                adv += a.getAmount();
                ids.add(a.getId().toString());
            }
        }
        v.put("advance", adv);
        v.put("advanceIds", ids);
        v.put("savings", e.getSavingsMonthly());
        v.put("staffCredit", Boolean.TRUE.equals(old.get("staffCreditManual")) ? old.get("staffCredit") : 0);
        v.put("guardBonuses", guardBonuses(e, from, to, p));
        return v;
    }

    static double prorata(Employee e, LocalDate from, LocalDate to) {
        LocalDate a = e.getHireDate() != null && e.getHireDate().isAfter(from) ? e.getHireDate() : from;
        LocalDate b = e.getExitDate() != null && e.getExitDate().isBefore(to) ? e.getExitDate() : to;
        if (b.isBefore(a)) {
            return 0;
        }
        long total = to.getDayOfMonth();
        long days = ChronoUnit.DAYS.between(a, b) + 1;
        return days >= total ? 1 : Math.round((double) days / total * 10000) / 10000.0;
    }

    /** Primes de garde d'après le planning (dimanches, nuits, achats de nuit, fériés travaillés) si activées. */
    private List<Map<String, Object>> guardBonuses(Employee e, LocalDate from, LocalDate to, PayrollParams.P p) {
        Map<String, Object> g = p.obj("guardBonuses");
        if (!Boolean.TRUE.equals(g.get("enabled")) && !"true".equals(String.valueOf(g.get("enabled")))) {
            return List.of();
        }
        // les horaires tombant pendant un congé accordé ont été retirés du planning à l'accord du congé
        List<Schedule> sch = schedules.findByEmployeeIdAndDateBetweenOrderByDateAscStartTimeAsc(e.getId(), from, to);
        Map<LocalDate, String> hols = holidays.confirmedBetween(from, to);
        Set<LocalDate> sundays = new HashSet<>();
        Set<LocalDate> nightWeeks = new HashSet<>();
        Set<LocalDate> holWorked = new HashSet<>();
        int nights = 0;
        for (Schedule x : sch) {
            if (x.getDate().getDayOfWeek() == DayOfWeek.SUNDAY) {
                sundays.add(x.getDate());
            }
            if (x.getStartTime() != null && x.getEndTime() != null && !x.getEndTime().isAfter(x.getStartTime())) {
                nights++;
                nightWeeks.add(x.getDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
            }
            if (hols.containsKey(x.getDate())) {
                holWorked.add(x.getDate());
            }
        }
        String tax = "YES".equals(String.valueOf(g.get("taxable"))) ? "YES" : "NO";
        boolean intern = PayrollEngine.STAGE.equals(e.getContractType());
        List<Map<String, Object>> out = new ArrayList<>();
        bonus(out, "Gardes du dimanche : " + sundays.size(), sundays.size() * PayrollEngine.n(g.get(intern ? "sundayIntern" : "sundayAgent")), tax);
        bonus(out, "Nuits de garde : " + nights, nights * PayrollEngine.n(g.get("night")), tax);
        bonus(out, "Achats de nuit : " + nightWeeks.size() + " semaine(s)", nightWeeks.size() * PayrollEngine.n(g.get("nightPurchases")), "NO");
        bonus(out, "Jours fériés travaillés : " + holWorked.size(), holWorked.size() * PayrollEngine.n(g.get("holiday")), tax);
        return out;
    }

    private static void bonus(List<Map<String, Object>> out, String label, double amount, String taxable) {
        if (amount > 0) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("label", label);
            m.put("amount", PayrollEngine.rd(amount));
            m.put("taxable", taxable);
            out.add(m);
        }
    }

    private void totals(PayRun r) {
        long g = 0;
        long n = 0;
        long c = 0;
        for (Payslip s : slips.findByRunIdOrderByEmployeeNameAsc(r.getId())) {
            g += s.getGross();
            n += s.getNetToPay();
            c += s.getEmployerCost();
        }
        r.setTotalGross(g);
        r.setTotalNet(n);
        r.setTotalEmployer(c);
        runs.save(r);
    }

    private void refreshStatus(PayRun r, List<PayPayment> pays) {
        if (r.getStatus() == PayRun.Status.DRAFT) {
            return;
        }
        boolean all = slips.findByRunIdOrderByEmployeeNameAsc(r.getId()).stream().allMatch(s -> paid(s.getId(), pays) >= s.getNetToPay());
        r.setStatus(all ? PayRun.Status.PAID : PayRun.Status.VALIDATED);
        r.setPaidAt(all ? Instant.now() : null);
        runs.save(r);
    }

    private static long paid(UUID slipId, List<PayPayment> pays) {
        return pays.stream().filter(p -> p.getKind() == PayPayment.Kind.SALARY && slipId.equals(p.getSlipId()) && !p.isCancelled())
                .mapToLong(PayPayment::getAmount).sum();
    }

    private PayPayment payment(PayRun r, PayPayment.Kind kind, long amount, LocalDate date, String ref, HrMoney.Out o) {
        PayPayment p = new PayPayment();
        p.setId(UUID.randomUUID());
        p.setRunId(r.getId());
        p.setKind(kind);
        p.setAmount(amount);
        p.setPayDate(date);
        p.setReference(ref == null || ref.isBlank() ? null : ref.trim());
        p.setSource(o.source());
        p.setBankAccountId(o.bankAccountId());
        p.setSessionId(o.sessionId());
        p.setCreatedBy(TenantContext.actorName());
        return p;
    }

    private List<OrganismDue> organisms(PayRun r, List<PayPayment> pays) {
        long ipres = 0;
        long css = 0;
        long ipm = 0;
        long dgid = 0;
        for (Payslip s : slips.findByRunIdOrderByEmployeeNameAsc(r.getId())) {
            Map<String, Object> d = detail(s);
            ipres += v(d, "ipresE") + v(d, "ipresR") + v(d, "cadreE") + v(d, "cadreR");
            css += v(d, "cssF") + v(d, "cssA");
            ipm += v(d, "ipmE") + v(d, "ipmR");
            dgid += v(d, "ir") + v(d, "trimf") + v(d, "cfce") + v(d, "brs");
        }
        Map<String, Long> due = Map.of("IPRES", ipres, "CSS", css, "IPM", ipm, "DGID", dgid);
        List<OrganismDue> out = new ArrayList<>();
        for (String o : ORGANISMS) {
            long paid = pays.stream().filter(p -> p.getKind() == PayPayment.Kind.ORGANISM && o.equals(p.getOrganism()) && !p.isCancelled())
                    .mapToLong(PayPayment::getAmount).sum();
            if (due.get(o) > 0 || paid > 0) {
                out.add(new OrganismDue(o, due.get(o), paid, due.get(o) - paid));
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> detail(Payslip s) {
        Object d = s.getResult().get("detail");
        return d instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static long v(Map<String, Object> d, String k) {
        return PayrollEngine.rd(PayrollEngine.n(d.get(k)));
    }

    private static void addRow(List<DeclLine> rows, String org, String label, long employee, long employer) {
        if (employee + employer > 0) {
            rows.add(new DeclLine(null, org, label, employee + employer, employee, employer, employee + employer, false, false));
        }
    }

    private static DeclLine line(int n, String label, long value, boolean count) {
        return new DeclLine(n, null, label, value, 0, 0, 0, count, false);
    }

    private HrNotifier.Message slipMessage(Payslip s) {
        String month = label(s.getPeriod());
        String intro = "Votre bulletin de salaire de " + month + " est disponible dans Mon espace.";
        List<List<String>> table = List.of(
                List.of("Salaire brut", AdvanceService.fmt(s.getGross()) + " FCFA"),
                List.of("Net", AdvanceService.fmt(s.getNet()) + " FCFA"),
                List.of("Net à payer", AdvanceService.fmt(s.getNetToPay()) + " FCFA"));
        String text = intro + "\nNet à payer : " + AdvanceService.fmt(s.getNetToPay()) + " FCFA.";
        return new HrNotifier.Message("PAYSLIP_AVAILABLE", "Bulletin de salaire de " + month, intro, List.of(), table, null, text,
                "/me", "Voir mon bulletin")
                .wa(com.igspharma.whatsapp.WaTemplates.PAYSLIP, HrNotifier.FIRST_NAME, month, HrNotifier.PHARMACY, AdvanceService.fmt(s.getNetToPay()) + " FCFA");
    }

    private HrNotifier.Message paidMessage(Payslip s, long amount, LocalDate date) {
        String month = label(s.getPeriod());
        String intro = "Votre salaire de " + month + " a été versé le " + date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ".";
        List<List<String>> table = List.of(
                List.of("Montant versé", AdvanceService.fmt(amount) + " FCFA"),
                List.of("Net à payer du mois", AdvanceService.fmt(s.getNetToPay()) + " FCFA"));
        String text = intro + "\nMontant : " + AdvanceService.fmt(amount) + " FCFA.";
        return new HrNotifier.Message("SALARY_PAID", "Salaire de " + month + " versé", intro, List.of(), table, null, text,
                "/me", "Voir mon bulletin")
                .wa(com.igspharma.whatsapp.WaTemplates.SALARY, HrNotifier.FIRST_NAME, month, HrNotifier.PHARMACY,
                        date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")), AdvanceService.fmt(amount) + " FCFA");
    }

    static String label(String period) {
        YearMonth ym = YearMonth.parse(period);
        return ym.getMonth().getDisplayName(TextStyle.FULL, Locale.FRENCH) + " " + ym.getYear();
    }

    private static RunView runView(PayRun r) {
        return new RunView(r.getId(), r.getPeriod(), r.getStatus().name(), r.getTotalGross(), r.getTotalNet(), r.getTotalEmployer(),
                r.getCreatedBy(), r.getCreatedAt(), r.getValidatedBy(), r.getValidatedAt(), r.getPayDate(), r.getReopenReason());
    }

    private static SlipView slipView(Payslip s, List<PayPayment> pays) {
        long paid = paid(s.getId(), pays);
        String st = paid >= s.getNetToPay() ? "Payé" : paid > 0 ? "Payé en partie" : "À payer";
        return new SlipView(s.getId(), s.getNumber(), s.getRunId(), s.getPeriod(), s.getEmployeeId(), s.getEmployeeName(),
                s.getVars(), s.getResult(), s.getGross(), s.getNet(), s.getNetToPay(), s.getEmployerCost(), s.getNote(), paid, st);
    }

    private static PaymentView payView(PayPayment p) {
        return new PaymentView(p.getId(), p.getKind().name(), p.getSlipId(), p.getOrganism(), p.getAmount(), p.getPayDate(),
                p.getReference(), p.getSource().name(), p.isCancelled(), p.getCancelReason());
    }
}
