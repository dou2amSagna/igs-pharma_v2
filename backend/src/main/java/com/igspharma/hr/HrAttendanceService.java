package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.PunchMark;
import com.igspharma.hr.domain.PunchMarkRepository;
import com.igspharma.hr.domain.Schedule;
import com.igspharma.hr.domain.ScheduleRepository;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Présences vues par la RH : le planning comparé aux pointages du téléphone (QR, code ou position, jamais modifiés), avec les interventions de la RH
 * (ajout d'un oubli, correction d'heure, pointage écarté, anomalie vérifiée). États : présent, en retard, absent,
 * sortie non pointée, venu hors planning, congé, repos, férié.
 */
@Service
@RequiredArgsConstructor
public class HrAttendanceService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final int LATE_GRACE = 10;

    public record Punch(String id, String time, String kind, String source, String flag, boolean verified, String edit,
                        Integer distance) {
    }

    public record Day(LocalDate date, List<Punch> punches, int minutes, int planned, List<String> plan, int late,
                      boolean open, String state, boolean flagged) {
    }

    public record Row(UUID employeeId, String name, String position, boolean canPunch, int daysPresent, int minutes,
                      int planned, int late, int lateDays, int absent, List<Day> days) {
    }

    public record Attendance(LocalDate from, LocalDate to, List<Row> rows) {
    }

    public record ManualPunch(@NotNull UUID employeeId, @NotNull LocalDateTime dateTime, @NotBlank String kind,
                              @NotBlank String reason) {
    }

    public record EditPunch(@NotNull LocalTime time, @NotBlank String reason) {
    }

    private record Raw(UUID id, UUID userId, String kind, Instant at, String location, Integer distance, String channel,
                       String method) {
    }

    private final EmployeeService employees;
    private final ScheduleRepository schedules;
    private final LeaveCalendar leaves;
    private final HolidayService holidays;
    private final PunchMarkRepository marks;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public Attendance attendance(LocalDate from, LocalDate to, UUID employeeId, boolean onlyFlagged) {
        LocalDate today = LocalDate.now(DAKAR);
        LocalDate f = from == null ? today.withDayOfMonth(1) : from;
        LocalDate t = to == null ? today : to;
        LocalDate end = t.isAfter(today) ? today : t;
        List<Employee> emps = employeeId == null ? employees.active() : List.of(employees.load(employeeId));
        Map<String, List<Punch>> punches = punches(emps, f, t);
        Map<LocalDate, String> hols = holidays.confirmedBetween(f, t);
        List<LeaveCalendar.Absence> abs = leaves.between(f, t).stream().filter(LeaveCalendar.Absence::approved).toList();
        List<Schedule> sch = schedules.findByDateBetweenOrderByDateAscStartTimeAsc(f, t);
        boolean anyPlanning = !sch.isEmpty();
        List<Row> rows = new ArrayList<>();
        for (Employee e : emps) {
            List<Day> days = new ArrayList<>();
            for (LocalDate d = f; !d.isAfter(end); d = d.plusDays(1)) {
                LocalDate day = d;
                List<Punch> ps = punches.getOrDefault(e.getId() + "|" + d, List.of());
                List<Schedule> plan = sch.stream().filter(s -> s.getEmployeeId().equals(e.getId()) && s.getDate().equals(day)).toList();
                LeaveCalendar.Absence lv = abs.stream().filter(a -> a.employeeId().equals(e.getId()) && !day.isBefore(a.from()) && !day.isAfter(a.to()))
                        .findFirst().orElse(null);
                if (ps.isEmpty() && plan.isEmpty() && lv == null) {
                    continue;
                }
                days.add(day(e, d, ps, plan, lv, hols, anyPlanning, today));
            }
            List<Day> shown = onlyFlagged ? days.stream().filter(Day::flagged).toList() : days;
            if (onlyFlagged && shown.isEmpty()) {
                continue;
            }
            rows.add(new Row(e.getId(), e.fullName(), e.getPosition(), e.getUserId() != null,
                    (int) days.stream().filter(x -> !x.punches().isEmpty()).count(),
                    days.stream().mapToInt(Day::minutes).sum(), days.stream().mapToInt(Day::planned).sum(),
                    days.stream().mapToInt(Day::late).sum(), (int) days.stream().filter(x -> x.late() > 0).count(),
                    (int) days.stream().filter(x -> "Absent".equals(x.state())).count(), shown));
        }
        return new Attendance(f, t, rows);
    }

    /** Pointages effectifs par « salarié|jour » : QR du compte relié, corrections et ajouts de la RH. */
    private Map<String, List<Punch>> punches(List<Employee> emps, LocalDate f, LocalDate t) {
        Map<UUID, Employee> byUser = new HashMap<>();
        emps.stream().filter(e -> e.getUserId() != null).forEach(e -> byUser.put(e.getUserId(), e));
        Instant from = f.atStartOfDay(DAKAR).toInstant();
        Instant to = t.plusDays(1).atStartOfDay(DAKAR).toInstant();
        List<Raw> raw = jdbc.query("""
                        SELECT id, user_id, kind, recorded_at, location_status, distance_m, channel, method FROM attendance_records
                        WHERE recorded_at >= ? AND recorded_at < ? ORDER BY recorded_at""",
                (rs, i) -> new Raw(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getString(5), (Integer) rs.getObject(6), rs.getString(7), rs.getString(8)),
                Timestamp.from(from), Timestamp.from(to));
        Map<UUID, PunchMark> edits = new HashMap<>();
        Map<UUID, PunchMark> voids = new HashMap<>();
        Map<UUID, PunchMark> verifs = new HashMap<>();
        List<PunchMark> adds = new ArrayList<>();
        for (PunchMark m : marks.findAllByOrderByCreatedAtAsc()) {
            switch (m.getAction()) {
                case ADD -> adds.add(m);
                case EDIT -> edits.put(m.getTargetId(), m);
                case VOID -> voids.put(m.getTargetId(), m);
                case VERIFY -> verifs.put(m.getTargetId(), m);
            }
        }
        Map<String, List<Punch>> out = new LinkedHashMap<>();
        Map<String, Instant> sortKey = new HashMap<>();
        for (Raw r : raw) {
            Employee e = byUser.get(r.userId());
            if (e == null || voids.containsKey(r.id())) {
                continue;
            }
            PunchMark ed = edits.get(r.id());
            Instant at = ed != null && ed.getRecordedAt() != null ? ed.getRecordedAt() : r.at();
            String flag = switch (r.location() == null ? "" : r.location()) {
                case "OUT_OF_ZONE" -> "hors de la pharmacie" + (r.distance() == null ? "" : " (" + dist(r.distance()) + ")");
                case "NO_POSITION" -> "sans position";
                case "NO_REFERENCE" -> "distance non contrôlée (repère de la pharmacie absent)";
                default -> "";
            };
            String src = switch (r.method() == null ? "" : r.method()) {
                case "GPS" -> "Téléphone (position)";
                case "CODE" -> "Téléphone (code à 6 chiffres)";
                case "QR" -> "Téléphone (QR de la caisse)";
                default -> "MOBILE".equalsIgnoreCase(r.channel()) ? "Téléphone (QR)" : "QR de la caisse";
            };
            put(out, sortKey, e.getId(), at, new Punch(r.id().toString(), time(at), "IN".equals(r.kind()) ? "in" : "out", src, flag,
                    verifs.containsKey(r.id()), ed == null ? null : ed.getReason(), r.distance()));
        }
        for (PunchMark a : adds) {
            if (voids.containsKey(a.getId()) || a.getRecordedAt() == null || a.getRecordedAt().isBefore(from) || !a.getRecordedAt().isBefore(to)) {
                continue;
            }
            if (emps.stream().noneMatch(e -> e.getId().equals(a.getEmployeeId()))) {
                continue;
            }
            PunchMark ed = edits.get(a.getId());
            Instant at = ed != null && ed.getRecordedAt() != null ? ed.getRecordedAt() : a.getRecordedAt();
            put(out, sortKey, a.getEmployeeId(), at, new Punch(a.getId().toString(), time(at), a.getKind() == PunchMark.Kind.IN ? "in" : "out",
                    "Saisi par la RH", "", true, "ajouté : " + a.getReason() + (ed == null ? "" : " · corrigé : " + ed.getReason()), null));
        }
        out.values().forEach(l -> l.sort(Comparator.comparing(Punch::time)));
        return out;
    }

    private static void put(Map<String, List<Punch>> out, Map<String, Instant> keys, UUID emp, Instant at, Punch p) {
        LocalDate d = at.atZone(DAKAR).toLocalDate();
        out.computeIfAbsent(emp + "|" + d, k -> new ArrayList<>()).add(p);
    }

    private Day day(Employee e, LocalDate d, List<Punch> ps, List<Schedule> plan, LeaveCalendar.Absence lv,
                    Map<LocalDate, String> hols, boolean anyPlanning, LocalDate today) {
        int minutes = 0;
        Integer open = null;
        for (Punch p : ps) {
            int t = hm(p.time());
            if ("in".equals(p.kind())) {
                if (open == null) {
                    open = t;
                }
            } else if (open != null) {
                minutes += Math.max(0, t - open);
                open = null;
            }
        }
        int planned = plan.stream().mapToInt(s -> {
            int st = s.getStartTime().toSecondOfDay() / 60;
            int en = s.getEndTime().toSecondOfDay() / 60;
            int m = ((en - st) % 1440 + 1440) % 1440;
            return m == 0 ? 1440 : m;
        }).sum();
        Punch first = ps.stream().filter(p -> "in".equals(p.kind())).findFirst().orElse(null);
        int late = first != null && !plan.isEmpty() ? Math.max(0, hm(first.time()) - plan.get(0).getStartTime().toSecondOfDay() / 60) : 0;
        late = late > LATE_GRACE ? late : 0;
        List<String> planTxt = plan.stream().map(s -> s.getStartTime() + "-" + s.getEndTime() + (s.isGuard() ? " (garde)" : "")).toList();
        String state;
        boolean canPunch = e.getUserId() != null;
        if (lv != null) {
            state = "Congé / absence : " + lv.kind();
        } else if (!ps.isEmpty() && plan.isEmpty() && anyPlanning) {
            state = "Venu hors planning";
        } else if (ps.isEmpty()) {
            if (plan.isEmpty()) {
                state = hols.containsKey(d) ? "Jour férié" : "Repos";
            } else if (!canPunch) {
                state = "Prévu au planning";
            } else {
                state = d.isBefore(today) ? "Absent" : "Pas encore pointé";
            }
        } else if (open != null && d.isBefore(today)) {
            state = "Sortie non pointée";
        } else {
            state = late > 0 ? "En retard (" + late + " min)" : "Présent";
        }
        boolean flagged = ps.stream().anyMatch(p -> p.flag() != null && !p.flag().isEmpty() && !p.verified());
        return new Day(d, ps, minutes, planned, planTxt, late, open != null, state, flagged);
    }

    // ------------------------------------------------------------------ interventions de la RH

    @Transactional
    public void add(ManualPunch r) {
        Employee e = employees.load(r.employeeId());
        PunchMark m = mark(e.getId(), PunchMark.Action.ADD, null, r.reason());
        m.setKind("out".equalsIgnoreCase(r.kind()) || "OUT".equals(r.kind()) ? PunchMark.Kind.OUT : PunchMark.Kind.IN);
        m.setRecordedAt(r.dateTime().atZone(DAKAR).toInstant());
        marks.save(m);
        audit.record("PUNCH_ADDED", "Employee", e.getId(), Map.of("at", r.dateTime().toString(), "kind", m.getKind().name(), "reason", r.reason()));
    }

    @Transactional
    public void edit(UUID targetId, EditPunch r) {
        Target t = target(targetId);
        LocalDate d = t.at().atZone(DAKAR).toLocalDate();
        PunchMark m = mark(t.employeeId(), PunchMark.Action.EDIT, targetId, r.reason());
        m.setRecordedAt(d.atTime(r.time()).atZone(DAKAR).toInstant());
        marks.save(m);
        audit.record("PUNCH_EDITED", "Employee", t.employeeId(), Map.of("punch", targetId.toString(), "time", r.time().toString(), "reason", r.reason()));
    }

    @Transactional
    public void voidPunch(UUID targetId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Motif obligatoire");
        }
        Target t = target(targetId);
        marks.save(mark(t.employeeId(), PunchMark.Action.VOID, targetId, reason));
        audit.record("PUNCH_VOIDED", "Employee", t.employeeId(), Map.of("punch", targetId.toString(), "reason", reason));
    }

    @Transactional
    public void verify(UUID targetId) {
        Target t = target(targetId);
        marks.save(mark(t.employeeId(), PunchMark.Action.VERIFY, targetId, null));
        audit.record("PUNCH_VERIFIED", "Employee", t.employeeId(), Map.of("punch", targetId.toString()));
    }

    /** Nombre de pointages hors zone ou sans position non vérifiés sur 7 jours. */
    @Transactional(readOnly = true)
    public int flaggedLastWeek() {
        LocalDate today = LocalDate.now(DAKAR);
        return attendance(today.minusDays(7), today, null, true).rows().stream()
                .mapToInt(r -> (int) r.days().stream().flatMap(d -> d.punches().stream()).filter(p -> !p.flag().isEmpty() && !p.verified()).count()).sum();
    }

    private record Target(UUID employeeId, Instant at) {
    }

    private Target target(UUID id) {
        PunchMark added = marks.findById(id).filter(m -> m.getAction() == PunchMark.Action.ADD).orElse(null);
        if (added != null) {
            return new Target(added.getEmployeeId(), added.getRecordedAt());
        }
        List<Target> qr = jdbc.query("SELECT user_id, recorded_at FROM attendance_records WHERE id = ?",
                (rs, i) -> new Target(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant()), id);
        if (qr.isEmpty()) {
            throw ApiException.notFound("Pointage");
        }
        UUID user = qr.get(0).employeeId();
        Employee e = employees.byId().values().stream().filter(x -> user.equals(x.getUserId())).findFirst()
                .orElseThrow(() -> ApiException.notFound("Fiche du personnel reliée au pointage"));
        return new Target(e.getId(), qr.get(0).at());
    }

    private static PunchMark mark(UUID employeeId, PunchMark.Action action, UUID target, String reason) {
        PunchMark m = new PunchMark();
        m.setId(UUID.randomUUID());
        m.setEmployeeId(employeeId);
        m.setAction(action);
        m.setTargetId(target);
        m.setReason(reason == null || reason.isBlank() ? null : reason.trim());
        m.setCreatedBy(TenantContext.actorName());
        return m;
    }

    private static int hm(String t) {
        return Integer.parseInt(t.substring(0, 2)) * 60 + Integer.parseInt(t.substring(3, 5));
    }

    private static String time(Instant at) {
        return at.atZone(DAKAR).toLocalTime().toString().substring(0, 5);
    }

    private static String dist(int m) {
        return m >= 1000 ? String.format(java.util.Locale.FRENCH, "%.1f km", m / 1000.0) : m + " m";
    }
}
