package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.hr.domain.Advance;
import com.igspharma.hr.domain.AdvanceRepository;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.PayRun;
import com.igspharma.hr.domain.PayRunRepository;
import com.igspharma.hr.domain.Payslip;
import com.igspharma.hr.domain.PayslipRepository;
import com.igspharma.hr.domain.SavingsMove;
import com.igspharma.hr.domain.SavingsMoveRepository;
import com.igspharma.pos.DocumentNumberService;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Avances sur salaire (versées puis retenues sur le bulletin) et épargne du personnel (déposée par la paie, remise). */
@Service
@RequiredArgsConstructor
public class AdvanceService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    public record AdvanceRequest(UUID employeeId, @Positive long amount, @Size(max = 500) String reason, boolean pay,
                                 String accountId, LocalDate date) {
    }

    public record PayRequest(Long amount, String accountId, LocalDate date) {
    }

    public record AdvanceView(UUID id, String number, UUID employeeId, String employeeName, long amount, String reason,
                              String status, boolean selfRequest, LocalDate paidDate, String source, UUID slipId,
                              String decidedBy, String note, Instant createdAt) {
    }

    public record AdvanceResult(AdvanceView advance, HrNotifier.Delivery delivery) {
    }

    public record SavingsRow(UUID employeeId, String name, long monthly, long balance) {
    }

    public record SavingsMoveView(UUID id, UUID employeeId, String name, LocalDate date, String kind, long amount,
                                  boolean cancelled, String cancelReason) {
    }

    public record Savings(List<SavingsRow> rows, List<SavingsMoveView> moves) {
    }

    public record GiveRequest(UUID employeeId, @Positive long amount, String accountId, LocalDate date) {
    }

    private final AdvanceRepository advances;
    private final SavingsMoveRepository savings;
    private final PayslipRepository slips;
    private final PayRunRepository runs;
    private final EmployeeService employees;
    private final HrMoney money;
    private final HrNotifier notifier;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    // ------------------------------------------------------------------ avances

    @Transactional(readOnly = true)
    public List<AdvanceView> list(UUID employeeId) {
        Map<UUID, Employee> emps = employees.byId();
        List<Advance> all = employeeId == null ? advances.findAllByOrderByCreatedAtDesc() : advances.findByEmployeeIdOrderByCreatedAtDesc(employeeId);
        return all.stream().map(a -> view(a, emps.get(a.getEmployeeId()))).toList();
    }

    /** Avance saisie par le responsable (versée tout de suite si {@code pay}) ou demandée par le salarié. */
    @Transactional
    public AdvanceResult request(AdvanceRequest r, boolean self) {
        Employee e = self ? employees.mine() : employees.load(r.employeeId());
        Advance a = new Advance();
        a.setId(UUID.randomUUID());
        a.setNumber(numbers.next(DocumentNumberService.DocType.AVS));
        a.setEmployeeId(e.getId());
        a.setAmount(r.amount());
        a.setReason(blank(r.reason()));
        a.setSelfRequest(self);
        a.setCreatedBy(TenantContext.actorName());
        advances.save(a);
        audit.record("ADVANCE_REQUESTED", "Advance", a.getId(), Map.of("employee", e.fullName(), "amount", r.amount()));
        if (self) {
            notifier.notifyManagers("ADVANCE_REQUESTED", "Demande d'avance",
                    e.fullName() + " demande une avance de " + fmt(r.amount()) + " FCFA.", "/hr?tab=pay");
            return new AdvanceResult(view(a, e), null);
        }
        if (r.pay()) {
            return pay(a.getId(), new PayRequest(r.amount(), r.accountId(), r.date()));
        }
        return new AdvanceResult(view(a, e), null);
    }

    @Transactional
    public AdvanceResult pay(UUID id, PayRequest r) {
        Advance a = advances.findById(id).orElseThrow(() -> ApiException.notFound("Avance"));
        if (a.getStatus() != Advance.Status.REQUESTED) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Avance déjà traitée");
        }
        long amt = r.amount() == null || r.amount() <= 0 ? a.getAmount() : r.amount();
        Employee e = employees.load(a.getEmployeeId());
        LocalDate date = r.date() == null ? LocalDate.now(DAKAR) : r.date();
        HrMoney.Out out = money.pay(r.accountId(), amt, date, "Avance sur salaire " + a.getNumber() + " " + e.fullName());
        a.setAmount(amt);
        a.setStatus(Advance.Status.PAID);
        a.setPaidDate(date);
        a.setSource(out.source());
        a.setBankAccountId(out.bankAccountId());
        a.setSessionId(out.sessionId());
        a.setDecidedBy(TenantContext.actorName());
        advances.save(a);
        audit.record("ADVANCE_PAID", "Advance", a.getId(), Map.of("number", a.getNumber(), "amount", amt, "source", out.source().name()));
        return new AdvanceResult(view(a, e), notifier.notify(e, paidMessage(a)));
    }

    @Transactional
    public AdvanceResult refuse(UUID id, String note) {
        Advance a = advances.findById(id).orElseThrow(() -> ApiException.notFound("Avance"));
        if (a.getStatus() != Advance.Status.REQUESTED) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Demande déjà traitée");
        }
        a.setStatus(Advance.Status.REFUSED);
        a.setDecidedBy(TenantContext.actorName());
        a.setNote(blank(note));
        advances.save(a);
        audit.record("ADVANCE_REFUSED", "Advance", a.getId(), Map.of("number", a.getNumber(), "note", String.valueOf(note)));
        Employee e = employees.load(a.getEmployeeId());
        String text = "Votre demande d'avance de " + fmt(a.getAmount()) + " FCFA n'a pas été accordée." + (note == null || note.isBlank() ? "" : "\nNote : " + note);
        HrNotifier.Delivery d = notifier.notify(e, new HrNotifier.Message("ADVANCE_REFUSED", "Demande d'avance refusée",
                "Votre demande d'avance de " + fmt(a.getAmount()) + " FCFA n'a pas été accordée.", List.of(), List.of(), note, text, "/me", "Ouvrir Mon espace")
                .wa(com.igspharma.whatsapp.WaTemplates.ADVANCE, HrNotifier.FIRST_NAME, fmt(a.getAmount()) + " FCFA", HrNotifier.PHARMACY,
                        "demande non accordée", note == null || note.isBlank() ? "aucune" : note));
        return new AdvanceResult(view(a, e), d);
    }

    @Transactional
    public AdvanceView cancel(UUID id, String reason) {
        Advance a = advances.findById(id).orElseThrow(() -> ApiException.notFound("Avance"));
        if (a.getStatus() != Advance.Status.PAID) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Seule une avance versée s'annule");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Motif obligatoire");
        }
        if (a.getSlipId() != null && locked(a.getSlipId())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Avance déjà retenue sur un bulletin validé : rouvrez la paie du mois");
        }
        money.cancel(a.getSource(), a.getBankAccountId(), a.getSessionId(), a.getAmount(), "avance " + a.getNumber());
        a.setStatus(Advance.Status.CANCELLED);
        a.setNote(reason.trim());
        a.setSlipId(null);
        advances.save(a);
        audit.record("ADVANCE_CANCELLED", "Advance", a.getId(), Map.of("number", a.getNumber(), "reason", reason));
        return view(a, employees.load(a.getEmployeeId()));
    }

    @Transactional(readOnly = true)
    public HrNotifier.Delivery whatsapp(UUID id) {
        Advance a = advances.findById(id).orElseThrow(() -> ApiException.notFound("Avance"));
        return notifier.preview(employees.load(a.getEmployeeId()), paidMessage(a));
    }

    private boolean locked(UUID slipId) {
        return slips.findById(slipId).flatMap(s -> runs.findById(s.getRunId())).map(r -> r.getStatus() != PayRun.Status.DRAFT).orElse(false);
    }

    private HrNotifier.Message paidMessage(Advance a) {
        String intro = "Une avance sur salaire de " + fmt(a.getAmount()) + " FCFA vous a été versée"
                + (a.getPaidDate() == null ? "" : " le " + a.getPaidDate()) + ". Elle sera retenue sur votre prochain bulletin.";
        List<List<String>> table = List.of(List.of("Montant", fmt(a.getAmount()) + " FCFA"),
                List.of("Versée le", a.getPaidDate() == null ? "" : a.getPaidDate().toString()),
                List.of("Référence", a.getNumber()));
        return new HrNotifier.Message("ADVANCE_PAID", "Avance sur salaire versée", intro, List.of(), table, null, intro, "/me", "Ouvrir Mon espace")
                .wa(com.igspharma.whatsapp.WaTemplates.ADVANCE, HrNotifier.FIRST_NAME, fmt(a.getAmount()) + " FCFA", HrNotifier.PHARMACY,
                        "avance versée" + (a.getPaidDate() == null ? "" : " le " + a.getPaidDate().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))),
                        "retenue sur votre prochain bulletin de salaire");
    }

    // ------------------------------------------------------------------ épargne

    public long savingsBalance(UUID employeeId) {
        long b = 0;
        for (SavingsMove m : savings.findByEmployeeIdOrderByMoveDateDesc(employeeId)) {
            if (!m.isCancelled()) {
                b += m.getKind() == SavingsMove.Kind.DEPOSIT ? m.getAmount() : -m.getAmount();
            }
        }
        return b;
    }

    @Transactional(readOnly = true)
    public Savings savings() {
        Map<UUID, Employee> emps = employees.byId();
        List<SavingsMove> moves = savings.findTop300ByOrderByCreatedAtDesc();
        List<SavingsRow> rows = new ArrayList<>();
        emps.values().stream().filter(e -> e.getStatus() != Employee.Status.DELETED)
                .filter(e -> e.getSavingsMonthly() > 0 || moves.stream().anyMatch(m -> m.getEmployeeId().equals(e.getId())))
                .sorted((x, y) -> x.fullName().compareToIgnoreCase(y.fullName()))
                .forEach(e -> rows.add(new SavingsRow(e.getId(), e.fullName(), e.getSavingsMonthly(), savingsBalance(e.getId()))));
        return new Savings(rows, moves.stream().map(m -> moveView(m, emps.get(m.getEmployeeId()))).toList());
    }

    @Transactional(readOnly = true)
    public List<SavingsMoveView> movesOf(UUID employeeId) {
        Employee e = employees.load(employeeId);
        return savings.findByEmployeeIdOrderByMoveDateDesc(employeeId).stream().filter(m -> !m.isCancelled()).map(m -> moveView(m, e)).toList();
    }

    @Transactional
    public AdvanceResult give(GiveRequest r) {
        Employee e = employees.load(r.employeeId());
        long bal = savingsBalance(e.getId());
        if (r.amount() > bal) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Montant invalide (solde " + fmt(bal) + ")");
        }
        LocalDate date = r.date() == null ? LocalDate.now(DAKAR) : r.date();
        HrMoney.Out out = money.pay(r.accountId(), r.amount(), date, "Épargne remise " + e.fullName());
        SavingsMove m = new SavingsMove();
        m.setId(UUID.randomUUID());
        m.setEmployeeId(e.getId());
        m.setMoveDate(date);
        m.setKind(SavingsMove.Kind.WITHDRAW);
        m.setAmount(r.amount());
        m.setSource(out.source());
        m.setBankAccountId(out.bankAccountId());
        m.setSessionId(out.sessionId());
        m.setCreatedBy(TenantContext.actorName());
        savings.save(m);
        audit.record("SAVINGS_GIVEN", "SavingsMove", m.getId(), Map.of("employee", e.fullName(), "amount", r.amount()));
        String intro = "Votre épargne de " + fmt(r.amount()) + " FCFA vous a été remise le " + date + ". Solde restant : " + fmt(bal - r.amount()) + " FCFA.";
        HrNotifier.Delivery d = notifier.notify(e, new HrNotifier.Message("SAVINGS_GIVEN", "Épargne remise", intro, List.of(),
                List.of(List.of("Montant remis", fmt(r.amount()) + " FCFA"), List.of("Solde restant", fmt(bal - r.amount()) + " FCFA")),
                null, intro, "/me", "Ouvrir Mon espace")
                .wa(com.igspharma.whatsapp.WaTemplates.SAVINGS, HrNotifier.FIRST_NAME, HrNotifier.PHARMACY, fmt(r.amount()) + " FCFA",
                        date.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")), fmt(bal - r.amount()) + " FCFA"));
        return new AdvanceResult(null, d);
    }

    @Transactional
    public void cancelSavings(UUID id, String reason) {
        SavingsMove m = savings.findById(id).filter(x -> x.getKind() == SavingsMove.Kind.WITHDRAW && !x.isCancelled())
                .orElseThrow(() -> ApiException.notFound("Remise d'épargne"));
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Motif obligatoire");
        }
        money.cancel(m.getSource(), m.getBankAccountId(), m.getSessionId(), m.getAmount(), "remise d'épargne");
        m.setCancelled(true);
        m.setCancelReason(reason.trim());
        savings.save(m);
        audit.record("SAVINGS_CANCELLED", "SavingsMove", m.getId(), Map.of("reason", reason));
    }

    /** Dépôt de l'épargne retenue sur un bulletin validé. */
    void deposit(Payslip s, long amount, LocalDate date) {
        SavingsMove m = new SavingsMove();
        m.setId(UUID.randomUUID());
        m.setEmployeeId(s.getEmployeeId());
        m.setMoveDate(date);
        m.setKind(SavingsMove.Kind.DEPOSIT);
        m.setAmount(amount);
        m.setSlipId(s.getId());
        m.setCreatedBy(TenantContext.actorName());
        savings.save(m);
    }

    /** Réouverture de la paie : dépôts annulés ; refus si de l'épargne a été remise depuis la validation. */
    void undoDeposits(Payslip s, Instant validatedAt, String reason) {
        for (SavingsMove m : savings.findBySlipId(s.getId())) {
            if (m.getKind() == SavingsMove.Kind.DEPOSIT && !m.isCancelled()) {
                boolean given = savings.findByEmployeeIdOrderByMoveDateDesc(s.getEmployeeId()).stream().anyMatch(x ->
                        x.getKind() == SavingsMove.Kind.WITHDRAW && !x.isCancelled() && validatedAt != null && x.getCreatedAt().isAfter(validatedAt));
                if (given) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "De l'épargne a été remise depuis la validation : réouverture impossible");
                }
                m.setCancelled(true);
                m.setCancelReason("Paie rouverte : " + reason);
                savings.save(m);
            }
        }
    }

    // ------------------------------------------------------------------ vues

    AdvanceView view(Advance a, Employee e) {
        return new AdvanceView(a.getId(), a.getNumber(), a.getEmployeeId(), e == null ? "" : e.fullName(), a.getAmount(),
                a.getReason(), a.getStatus().name(), a.isSelfRequest(), a.getPaidDate(),
                a.getSource() == null ? null : a.getSource().name(), a.getSlipId(), a.getDecidedBy(), a.getNote(), a.getCreatedAt());
    }

    private static SavingsMoveView moveView(SavingsMove m, Employee e) {
        return new SavingsMoveView(m.getId(), m.getEmployeeId(), e == null ? "" : e.fullName(), m.getMoveDate(), m.getKind().name(),
                m.getAmount(), m.isCancelled(), m.getCancelReason());
    }

    static String fmt(long v) {
        return String.format(java.util.Locale.FRENCH, "%,d", v).replace(' ', ' ').replace(' ', ' ');
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
