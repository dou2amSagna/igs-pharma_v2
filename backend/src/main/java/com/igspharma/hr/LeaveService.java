package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.HrSettings;
import com.igspharma.hr.domain.Leave;
import com.igspharma.hr.domain.LeaveRepository;
import com.igspharma.hr.domain.Schedule;
import com.igspharma.hr.domain.ScheduleRepository;
import com.igspharma.pos.DocumentNumberService;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Congés et absences : jours ouvrables (dimanches et jours fériés exclus), solde de congés payés (reprise + 2 jours par
 * mois depuis l'entrée − congés accordés), accord ou refus notifiés au salarié (mail, notification, lien WhatsApp), et
 * horaires du planning retirés sur la période accordée.
 */
@Service
@RequiredArgsConstructor
public class LeaveService {

    public static final List<String> TYPES = List.of("Congé payé", "Maladie", "Permission (événement familial)",
            "Congé de maternité", "Congé sans solde", "Absence injustifiée", "Autre absence");
    public static final List<String> UNPAID = List.of("Congé sans solde", "Absence injustifiée");
    public static final String PAID_LEAVE = "Congé payé";
    private static final DateTimeFormatter FR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);

    public record LeaveRequest(UUID employeeId, @NotNull String type, @NotNull LocalDate from, @NotNull LocalDate to,
                               @Size(max = 500) String reason, Boolean approve, boolean force) {
    }

    public record DecideRequest(boolean approve, @Size(max = 500) String note, boolean force) {
    }

    public record LeaveView(UUID id, String number, UUID employeeId, String employeeName, String type, LocalDate from,
                            LocalDate to, BigDecimal days, boolean paid, String status, String reason, boolean selfRequest,
                            String decidedBy, Instant decidedAt, String decisionNote, BigDecimal balanceAfter,
                            Instant createdAt) {
    }

    /** Résultat : {@code needForce} quand le congé payé dépasse le solde (à confirmer). */
    public record LeaveResult(LeaveView leave, boolean needForce, BigDecimal balance, BigDecimal days, int removed,
                              HrNotifier.Delivery delivery) {
    }

    public record Balance(UUID employeeId, String name, BigDecimal acquired, BigDecimal taken, BigDecimal asked,
                          BigDecimal balance, boolean toTake) {
    }

    public record Balances(int threshold, List<Balance> rows) {
    }

    private final LeaveRepository leaves;
    private final EmployeeService employees;
    private final ScheduleRepository schedules;
    private final HolidayService holidays;
    private final HrSettingsService settings;
    private final PayrollParams payrollParams;
    private final HrNotifier notifier;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ calculs

    /** Jours ouvrables : du lundi au samedi, jours fériés confirmés exclus. */
    public int workingDays(LocalDate from, LocalDate to) {
        Map<LocalDate, String> hols = holidays.confirmedBetween(from, to);
        int n = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SUNDAY && !hols.containsKey(d)) {
                n++;
            }
        }
        return n;
    }

    /** Solde de congés payés aujourd'hui ; null sans date d'entrée. */
    public BigDecimal balance(Employee e) {
        if (e.getHireDate() == null) {
            return null;
        }
        LocalDate now = LocalDate.now(ZoneId.of("Africa/Dakar"));
        long months = ChronoUnit.MONTHS.between(e.getHireDate().withDayOfMonth(1), now.withDayOfMonth(1));
        if (now.getDayOfMonth() < e.getHireDate().getDayOfMonth()) {
            months--;
        }
        BigDecimal perMonth = BigDecimal.valueOf(payrollParams.current().leaveDaysPerMonth());
        return e.getLeaveDaysTaken0().add(perMonth.multiply(BigDecimal.valueOf(Math.max(0, months))))
                .subtract(sum(e.getId(), Leave.Status.APPROVED)).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private BigDecimal sum(UUID employeeId, Leave.Status st) {
        BigDecimal v = jdbc.queryForObject("SELECT COALESCE(SUM(days),0) FROM hr_leaves WHERE employee_id = ? AND type = ? AND status = ?",
                BigDecimal.class, employeeId, PAID_LEAVE, st.name());
        return v == null ? BigDecimal.ZERO : v;
    }

    // ------------------------------------------------------------------ lecture

    @Transactional(readOnly = true)
    public List<LeaveView> list(UUID employeeId) {
        List<Leave> all = employeeId == null ? leaves.findAllByOrderByDateFromDesc() : leaves.findByEmployeeIdOrderByDateFromDesc(employeeId);
        Map<UUID, Employee> emps = employees.byId();
        return all.stream().map(l -> view(l, emps.get(l.getEmployeeId()))).toList();
    }

    @Transactional(readOnly = true)
    public Balances balances() {
        int thr = settings.current().getLeaveAlertThreshold();
        List<Balance> rows = new ArrayList<>();
        for (Employee e : employees.active()) {
            BigDecimal taken = sum(e.getId(), Leave.Status.APPROVED);
            BigDecimal asked = sum(e.getId(), Leave.Status.PENDING);
            BigDecimal bal = balance(e);
            rows.add(new Balance(e.getId(), e.fullName(), bal == null ? null : bal.add(taken).stripTrailingZeros(),
                    taken.stripTrailingZeros(), asked.stripTrailingZeros(), bal,
                    thr > 0 && bal != null && bal.compareTo(BigDecimal.valueOf(thr)) > 0));
        }
        return new Balances(thr, rows);
    }

    @Transactional
    public Balances setThreshold(int threshold) {
        HrSettings s = settings.current();
        s.setLeaveAlertThreshold(Math.max(0, threshold));
        settings.save(s);
        return balances();
    }

    // ------------------------------------------------------------------ écriture

    /** Congé saisi par la RH (accordé tout de suite par défaut) ou demandé par le salarié ({@code self}). */
    @Transactional
    public LeaveResult request(LeaveRequest r, boolean self) {
        Employee e = self ? employees.mine() : employees.load(r.employeeId());
        if (!TYPES.contains(r.type())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Type d'absence invalide");
        }
        if (self && "Absence injustifiée".equals(r.type())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Type réservé au responsable");
        }
        if (r.to().isBefore(r.from())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Dates invalides");
        }
        boolean overlap = leaves.overlapping(List.of(Leave.Status.APPROVED, Leave.Status.PENDING), r.from(), r.to()).stream()
                .anyMatch(l -> l.getEmployeeId().equals(e.getId()));
        if (overlap) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ces dates chevauchent un autre congé de la même personne");
        }
        int days = workingDays(r.from(), r.to());
        if (days == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Aucun jour ouvrable sur cette période (dimanches et jours fériés ne comptent pas)");
        }
        boolean approve = !self && !Boolean.FALSE.equals(r.approve());
        BigDecimal bal = balance(e);
        if (approve && PAID_LEAVE.equals(r.type()) && !r.force() && bal != null && bal.compareTo(BigDecimal.valueOf(days)) < 0) {
            return new LeaveResult(null, true, bal, BigDecimal.valueOf(days), 0, null);
        }
        Leave l = new Leave();
        l.setId(UUID.randomUUID());
        l.setNumber(numbers.next(DocumentNumberService.DocType.CG));
        l.setEmployeeId(e.getId());
        l.setType(r.type());
        l.setDateFrom(r.from());
        l.setDateTo(r.to());
        l.setDays(BigDecimal.valueOf(days));
        l.setPaid(!UNPAID.contains(r.type()));
        l.setReason(blank(r.reason()));
        l.setSelfRequest(self);
        l.setCreatedBy(TenantContext.actorName());
        int removed = 0;
        HrNotifier.Delivery delivery = null;
        if (approve) {
            l.setStatus(Leave.Status.APPROVED);
            l.setDecidedBy(TenantContext.actorName());
            l.setDecidedAt(Instant.now());
            removed = clearSchedules(e.getId(), r.from(), r.to());
            l.setRemovedSchedules(removed);
        }
        leaves.save(l);
        audit.record(self ? "LEAVE_REQUESTED" : "LEAVE_RECORDED", "Leave", l.getId(),
                Map.of("employee", e.fullName(), "type", l.getType(), "from", l.getDateFrom().toString(),
                        "to", l.getDateTo().toString(), "days", days));
        if (approve) {
            delivery = notifyDecision(e, l, true, null);
        } else if (self) {
            notifyManagers(e, l);
            acknowledge(e, l);
        }
        return new LeaveResult(view(l, e), false, bal, BigDecimal.valueOf(days), removed, delivery);
    }

    @Transactional
    public LeaveResult decide(UUID id, DecideRequest r) {
        Leave l = leaves.findById(id).orElseThrow(() -> ApiException.notFound("Demande de congé"));
        if (l.getStatus() != Leave.Status.PENDING) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Demande déjà traitée");
        }
        Employee e = employees.load(l.getEmployeeId());
        BigDecimal bal = balance(e);
        if (r.approve() && PAID_LEAVE.equals(l.getType()) && !r.force() && bal != null && bal.compareTo(l.getDays()) < 0) {
            return new LeaveResult(null, true, bal, l.getDays(), 0, null);
        }
        l.setStatus(r.approve() ? Leave.Status.APPROVED : Leave.Status.REFUSED);
        l.setDecidedBy(TenantContext.actorName());
        l.setDecidedAt(Instant.now());
        l.setDecisionNote(blank(r.note()));
        int removed = r.approve() ? clearSchedules(l.getEmployeeId(), l.getDateFrom(), l.getDateTo()) : 0;
        l.setRemovedSchedules(removed);
        leaves.save(l);
        audit.record(r.approve() ? "LEAVE_APPROVED" : "LEAVE_REFUSED", "Leave", l.getId(),
                Map.of("number", l.getNumber(), "note", String.valueOf(r.note())));
        HrNotifier.Delivery d = notifyDecision(e, l, r.approve(), r.note());
        return new LeaveResult(view(l, e), false, bal, l.getDays(), removed, d);
    }

    @Transactional
    public LeaveView cancel(UUID id, String reason) {
        Leave l = leaves.findById(id).orElseThrow(() -> ApiException.notFound("Absence"));
        if (l.getStatus() == Leave.Status.CANCELLED || l.getStatus() == Leave.Status.REFUSED) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Absence déjà annulée ou refusée");
        }
        l.setStatus(Leave.Status.CANCELLED);
        l.setDecidedBy(TenantContext.actorName());
        l.setDecidedAt(Instant.now());
        l.setDecisionNote(blank(reason));
        leaves.save(l);
        audit.record("LEAVE_CANCELLED", "Leave", l.getId(), Map.of("number", l.getNumber(), "reason", String.valueOf(reason)));
        Employee e = employees.load(l.getEmployeeId());
        String period = "du " + FR.format(l.getDateFrom()) + " au " + FR.format(l.getDateTo());
        String intro = "Votre " + l.getType().toLowerCase(Locale.FRENCH) + " " + period + " a été annulé.";
        notifier.notify(e, new HrNotifier.Message("LEAVE_CANCELLED", "Absence annulée : " + l.getType().toLowerCase(Locale.FRENCH),
                intro, List.of(), List.of(List.of("Type", l.getType()), List.of("Période", period)), blank(reason),
                intro + (blank(reason) == null ? "" : "\nMotif : " + reason.trim()), "/me", "Voir mes congés")
                .wa(com.igspharma.whatsapp.WaTemplates.LEAVE, HrNotifier.FIRST_NAME, l.getType().toLowerCase(Locale.FRENCH), FR.format(l.getDateFrom()),
                        FR.format(l.getDateTo()), HrNotifier.PHARMACY, "absence annulée",
                        blank(reason) == null ? "aucun" : reason.trim()));
        return view(l, e);
    }

    /** Accusé de réception d'une demande faite par le salarié lui-même (e-mail seul). */
    private void acknowledge(Employee e, Leave l) {
        String period = "du " + FR.format(l.getDateFrom()) + " au " + FR.format(l.getDateTo());
        String intro = "Votre demande de " + l.getType().toLowerCase(Locale.FRENCH) + " " + period
                + " a bien été transmise. Vous serez prévenu(e) dès qu'elle sera traitée.";
        notifier.emailOnly(e, new HrNotifier.Message("LEAVE_REQUEST_RECEIVED", "Demande de congé reçue", intro, List.of(),
                List.of(List.of("Type", l.getType()), List.of("Période", period),
                        List.of("Jours ouvrables", l.getDays().stripTrailingZeros().toPlainString()), List.of("N°", l.getNumber())),
                null, intro, "/me", "Suivre ma demande"));
    }

    /** Lien WhatsApp (sans renvoyer de mail) pour prévenir le salarié de la décision. */
    @Transactional(readOnly = true)
    public HrNotifier.Delivery whatsapp(UUID id) {
        Leave l = leaves.findById(id).orElseThrow(() -> ApiException.notFound("Congé"));
        return notifier.preview(employees.load(l.getEmployeeId()), message(l, l.getStatus() == Leave.Status.APPROVED, l.getDecisionNote()));
    }

    /** Jours d'absence non payés (sans solde, injustifiée) du mois, pour le bulletin. */
    @Transactional(readOnly = true)
    public int unpaidDays(UUID employeeId, LocalDate from, LocalDate to) {
        int n = 0;
        for (Leave l : leaves.overlapping(List.of(Leave.Status.APPROVED), from, to)) {
            if (l.getEmployeeId().equals(employeeId) && !l.isPaid()) {
                n += workingDays(l.getDateFrom().isBefore(from) ? from : l.getDateFrom(), l.getDateTo().isAfter(to) ? to : l.getDateTo());
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ interne

    private int clearSchedules(UUID employeeId, LocalDate from, LocalDate to) {
        List<Schedule> list = schedules.findByEmployeeIdAndDateBetweenOrderByDateAscStartTimeAsc(employeeId, from, to);
        schedules.deleteAll(list);
        return list.size();
    }

    private HrNotifier.Delivery notifyDecision(Employee e, Leave l, boolean approved, String note) {
        return notifier.notify(e, message(l, approved, note));
    }

    private HrNotifier.Message message(Leave l, boolean approved, String note) {
        String period = "du " + FR.format(l.getDateFrom()) + " au " + FR.format(l.getDateTo());
        String subject = (approved ? "Congé accordé : " : "Demande de congé refusée : ") + l.getType().toLowerCase(Locale.FRENCH);
        String intro = approved
                ? "Votre " + l.getType().toLowerCase(Locale.FRENCH) + " " + period + " est accordé (" + l.getDays().stripTrailingZeros().toPlainString() + " jour(s) ouvrable(s))."
                : "Votre demande de " + l.getType().toLowerCase(Locale.FRENCH) + " " + period + " n'a pas été accordée.";
        List<List<String>> table = List.of(
                List.of("Type", l.getType()),
                List.of("Période", period),
                List.of("Jours ouvrables", l.getDays().stripTrailingZeros().toPlainString()),
                List.of("Décision", approved ? "Accordé" : "Refusé"));
        String text = intro + (note == null || note.isBlank() ? "" : "\nNote : " + note);
        return new HrNotifier.Message(approved ? "LEAVE_APPROVED" : "LEAVE_REFUSED", subject, intro, List.of(), table,
                note, text, "/me", "Voir mes congés")
                .wa(com.igspharma.whatsapp.WaTemplates.LEAVE, HrNotifier.FIRST_NAME, l.getType().toLowerCase(Locale.FRENCH), FR.format(l.getDateFrom()),
                        FR.format(l.getDateTo()), HrNotifier.PHARMACY, approved
                                ? "demande accordée (" + l.getDays().stripTrailingZeros().toPlainString() + " jour(s) ouvrable(s))"
                                : "demande non accordée", note == null || note.isBlank() ? "aucun" : note);
    }

    private void notifyManagers(Employee e, Leave l) {
        String text = e.fullName() + " demande un " + l.getType().toLowerCase(Locale.FRENCH) + " du " + FR.format(l.getDateFrom())
                + " au " + FR.format(l.getDateTo()) + " (" + l.getDays().stripTrailingZeros().toPlainString() + " j ouvrable(s))."
                + (l.getReason() == null ? "" : "\nMotif : " + l.getReason());
        notifier.notifyManagers("LEAVE_REQUESTED", "Demande de congé", text, "/hr?tab=leave");
    }

    LeaveView view(Leave l, Employee e) {
        BigDecimal after = null;
        if (e != null && PAID_LEAVE.equals(l.getType()) && l.getStatus() == Leave.Status.PENDING) {
            BigDecimal b = balance(e);
            after = b == null ? null : b.subtract(l.getDays()).stripTrailingZeros();
        }
        return new LeaveView(l.getId(), l.getNumber(), l.getEmployeeId(), e == null ? "" : e.fullName(), l.getType(),
                l.getDateFrom(), l.getDateTo(), l.getDays().stripTrailingZeros(), l.isPaid(), l.getStatus().name(),
                l.getReason(), l.isSelfRequest(), l.getDecidedBy(), l.getDecidedAt(), l.getDecisionNote(), after, l.getCreatedAt());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
