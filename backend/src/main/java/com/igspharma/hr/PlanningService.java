package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.EmployeeRepository;
import com.igspharma.hr.domain.HrSettings;
import com.igspharma.hr.domain.PlanningPublication;
import com.igspharma.hr.domain.PlanningPublicationRepository;
import com.igspharma.hr.domain.PlanningRequest;
import com.igspharma.hr.domain.PlanningRequestRepository;
import com.igspharma.hr.domain.Schedule;
import com.igspharma.hr.domain.ScheduleRepository;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Planning du personnel (semaine et mois). Contrôles : chevauchements et congés (bloquants), repos de 11 h, plus de
 * 12 h par jour, plus de 48 h ou 6 jours par semaine, heures du contrat, jours de repos de la semaine type, heures
 * d'ouverture. Proposition automatique selon les besoins de la pharmacie (effectif, pharmaciens), les contrats, les
 * congés, les disponibilités, avec une répartition équitable des gardes et des week-ends. Publication : instantané
 * envoyé au personnel concerné (mail automatique, notification, lien WhatsApp), demandes de changement.
 */
@Service
@RequiredArgsConstructor
public class PlanningService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final Locale FR = Locale.FRENCH;
    public static final List<String> POSTS = List.of("Officine", "Gardiennage", "Entretien", "Livraison");

    public record Row(@NotNull UUID employeeId, @NotNull LocalDate date, @NotBlank String start, @NotBlank String end,
                      boolean guard, String post) {
    }

    public record Issue(String level, UUID employeeId, LocalDate date, String message) {
    }

    public record Day(LocalDate date, int dow, String holiday) {
    }

    public record PlanningEmployee(UUID id, String name, String position, double workHoursWeek, boolean isPharmacist,
                                   List<String> posts, Map<String, List<List<String>>> weekTemplate, long expectedMinutes,
                                   long plannedMinutes, boolean hasEmail, boolean hasPhone) {
    }

    /** Publication couvrant la période : version, date, et « brouillon modifié depuis » (à republier). */
    public record PublicationInfo(UUID id, int version, Instant publishedAt, String publishedBy, boolean outdated) {
    }

    public record Planning(LocalDate from, LocalDate to, List<Day> days, List<PlanningEmployee> employees, List<Row> rows,
                           List<LeaveCalendar.Absence> absences, List<Issue> issues, List<HrSettings.Need> needs,
                           PublicationInfo publication, long pendingRequests) {
    }

    /** Contrainte ponctuelle pour la proposition : off, guard, prefer-morning, prefer-evening, max-hours. */
    public record Constraint(UUID employeeId, LocalDate day, String kind, Double hours) {
    }

    public record Uncovered(LocalDate date, String slot, String post, String what, String reason) {
    }

    public record Why(UUID employeeId, LocalDate date, String start, String reason) {
    }

    public record Proposal(List<Row> rows, List<Uncovered> uncovered, List<Why> why, Map<String, Long> summary,
                           List<Issue> issues, Map<String, Map<String, Integer>> fairness) {
    }

    public record PublishRequest(@NotNull LocalDate from, @NotNull LocalDate to, @Size(max = 1000) String message,
                                 boolean notifyEveryone) {
    }

    public record PublishResult(UUID publicationId, int version, int employees, int changed, int emailsQueued,
                                List<HrNotifier.Delivery> deliveries) {
    }

    public record RequestCreate(LocalDate date, PlanningRequest.Kind kind, @NotBlank @Size(max = 500) String message) {
    }

    public record RequestDecision(boolean accept, @Size(max = 500) String answer) {
    }

    public record RequestView(UUID id, UUID employeeId, String employeeName, LocalDate date, PlanningRequest.Kind kind,
                              String message, PlanningRequest.Status status, String answer, String decidedBy,
                              Instant decidedAt, Instant createdAt, HrNotifier.Delivery delivery) {
    }

    private final ScheduleRepository schedules;
    private final EmployeeRepository employees;
    private final PlanningPublicationRepository publications;
    private final PlanningRequestRepository requests;
    private final HolidayService holidays;
    private final HrSettingsService settings;
    private final LeaveCalendar leaves;
    private final HrNotifier notifier;
    private final AuditService audit;

    // ================================================================== lecture

    @Transactional(readOnly = true)
    public Planning week(LocalDate date) {
        LocalDate mon = monday(date == null ? LocalDate.now(DAKAR) : date);
        return period(mon, mon.plusDays(6));
    }

    @Transactional(readOnly = true)
    public Planning month(YearMonth m) {
        YearMonth ym = m == null ? YearMonth.now(DAKAR) : m;
        return period(ym.atDay(1), ym.atEndOfMonth());
    }

    private Planning period(LocalDate from, LocalDate to) {
        List<Employee> emps = active();
        List<Row> rows = rows(from, to);
        Map<LocalDate, String> hols = holidays.confirmedBetween(from, to);
        List<LeaveCalendar.Absence> abs = leaves.between(from, to);
        List<Day> days = from.datesUntil(to.plusDays(1)).map(d -> new Day(d, d.getDayOfWeek().getValue(), hols.getOrDefault(d, ""))).toList();
        List<PlanningEmployee> pe = emps.stream().map(e -> new PlanningEmployee(e.getId(), e.fullName(), e.getPosition(),
                e.getWorkHoursWeek().doubleValue(), e.isPharmacist(), e.getPlanningPosts(), e.getWeekTemplate(),
                expectedMinutes(e, from, to, hols, abs),
                rows.stream().filter(r -> r.employeeId().equals(e.getId())).mapToLong(r -> minutes(r.start(), r.end())).sum(),
                e.getEmail() != null && !e.getEmail().isBlank(), HrNotifier.whatsappNumber(e.getPhone()) != null)).toList();
        PublicationInfo pub = publications.overlapping(from, to).stream()
                .filter(p -> !p.getPeriodFrom().isAfter(from) && !p.getPeriodTo().isBefore(to)).findFirst()
                .map(p -> new PublicationInfo(p.getId(), p.getVersion(), p.getPublishedAt(), p.getPublishedBy(),
                        !sameRows(snapshot(p, from, to), rows)))
                .orElse(null);
        long pending = requests.findTop200ByOrderByCreatedAtDesc().stream().filter(r -> r.getStatus() == PlanningRequest.Status.PENDING).count();
        return new Planning(from, to, days, pe, rows, abs, checks(rows, from, to, emps), settings.current().getPlanningNeeds(), pub, pending);
    }

    // ============================================================== enregistrement

    @Transactional
    public Planning saveWeek(LocalDate monday, List<Row> rows) {
        LocalDate mon = monday(monday);
        save(mon, mon.plusDays(6), rows);
        return period(mon, mon.plusDays(6));
    }

    @Transactional
    public Planning saveMonth(YearMonth m, List<Row> rows) {
        save(m.atDay(1), m.atEndOfMonth(), rows);
        return period(m.atDay(1), m.atEndOfMonth());
    }

    private void save(LocalDate from, LocalDate to, List<Row> input) {
        List<Employee> emps = active();
        Set<UUID> ids = emps.stream().map(Employee::getId).collect(Collectors.toSet());
        List<Row> clean = (input == null ? List.<Row>of() : input).stream()
                .filter(r -> r != null && ids.contains(r.employeeId()) && !r.date().isBefore(from) && !r.date().isAfter(to)
                        && time(r.start()) != null && time(r.end()) != null)
                .map(r -> new Row(r.employeeId(), r.date(), r.start(), r.end(), r.guard(), r.post() == null || r.post().isBlank() ? "Officine" : r.post()))
                .toList();
        List<Issue> red = checks(clean, from, to, emps).stream().filter(i -> "red".equals(i.level())).toList();
        if (!red.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "À corriger avant d'enregistrer : "
                    + red.stream().limit(6).map(Issue::message).collect(Collectors.joining(" ; "))
                    + (red.size() > 6 ? " (et " + (red.size() - 6) + " autre(s))" : ""));
        }
        schedules.deletePeriod(from, to);
        schedules.flush();
        for (Row r : clean) {
            Schedule s = new Schedule();
            s.setId(UUID.randomUUID());
            s.setEmployeeId(r.employeeId());
            s.setDate(r.date());
            s.setStartTime(time(r.start()));
            s.setEndTime(time(r.end()));
            s.setGuard(r.guard());
            s.setPost(r.post());
            schedules.save(s);
        }
        audit.record("PLANNING_SAVED", "Planning", from.toString(), Map.of("from", from.toString(), "to", to.toString(), "rows", clean.size()));
    }

    // ============================================================ aides au remplissage

    /** Semaines types de chacun (sans les jours fériés ni les absences accordées). */
    @Transactional(readOnly = true)
    public List<Row> fromTemplates(LocalDate from, LocalDate to, boolean keepExisting) {
        Map<LocalDate, String> hols = holidays.confirmedBetween(from, to);
        List<LeaveCalendar.Absence> abs = leaves.between(from, to);
        List<Row> existing = keepExisting ? rows(from, to) : List.of();
        Set<String> has = existing.stream().map(r -> r.employeeId() + "|" + r.date()).collect(Collectors.toSet());
        List<Row> out = new ArrayList<>(existing);
        for (Employee e : active()) {
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                if (hols.containsKey(d) || absent(abs, e.getId(), d) || has.contains(e.getId() + "|" + d)) {
                    continue;
                }
                for (List<String> slot : e.getWeekTemplate().getOrDefault(String.valueOf(d.getDayOfWeek().getValue()), List.of())) {
                    if (slot.size() == 2) {
                        out.add(new Row(e.getId(), d, slot.get(0), slot.get(1), false, firstPost(e)));
                    }
                }
            }
        }
        return out;
    }

    /** Copie de la semaine précédente. */
    @Transactional(readOnly = true)
    public List<Row> copyPrevious(LocalDate monday) {
        LocalDate mon = monday(monday);
        return rows(mon.minusDays(7), mon.minusDays(1)).stream()
                .map(r -> new Row(r.employeeId(), r.date().plusDays(7), r.start(), r.end(), r.guard(), r.post())).toList();
    }

    /** Remplir le mois avec une semaine modèle (même jour de la semaine), sans fériés ni absences. */
    @Transactional(readOnly = true)
    public Proposal fillMonthFromWeek(YearMonth m, LocalDate monday, boolean overwrite) {
        LocalDate from = m.atDay(1), to = m.atEndOfMonth();
        LocalDate mon = monday(monday == null ? from : monday);
        List<Row> src = rows(mon, mon.plusDays(6));
        if (src.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La semaine choisie est vide : remplissez-la et enregistrez-la d'abord.");
        }
        Map<LocalDate, String> hols = holidays.confirmedBetween(from, to);
        List<LeaveCalendar.Absence> abs = leaves.between(from, to);
        List<Row> existing = overwrite ? List.of() : rows(from, to);
        Set<String> has = existing.stream().map(r -> r.employeeId() + "|" + r.date()).collect(Collectors.toSet());
        List<Row> out = new ArrayList<>(existing);
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            int dow = d.getDayOfWeek().getValue();
            for (Row r : src) {
                if (r.date().getDayOfWeek().getValue() != dow || has.contains(r.employeeId() + "|" + d)
                        || absent(abs, r.employeeId(), d) || (hols.containsKey(d) && !r.guard())) {
                    continue;
                }
                out.add(new Row(r.employeeId(), d, r.start(), r.end(), r.guard(), r.post()));
            }
        }
        return new Proposal(out, List.of(), List.of(), Map.of(), checks(out, from, to, active()), Map.of());
    }

    @Transactional
    public List<HrSettings.Need> saveNeeds(List<HrSettings.Need> needs) {
        List<HrSettings.Need> clean = needs.stream()
                .filter(n -> n.day() >= 1 && n.day() <= 7 && time(n.start()) != null && time(n.end()) != null)
                .map(n -> new HrSettings.Need(n.day(), n.start(), n.end(), POSTS.contains(n.post()) ? n.post() : "Officine",
                        Math.max(1, n.count()), Math.max(0, n.pharmacists()), n.guard()))
                .toList();
        return settings.saveNeeds(clean).getPlanningNeeds();
    }

    // ============================================================== proposition

    /**
     * Remplit la semaine selon les besoins : d'abord les pharmaciens exigés, puis l'effectif ; parmi les personnes
     * possibles, priorité aux heures encore dues au contrat, aux préférences, et à l'équité (moins de gardes et de
     * week-ends sur les 4 dernières semaines). Rien n'est enregistré.
     */
    @Transactional(readOnly = true)
    public Proposal propose(LocalDate monday, List<Constraint> constraints) {
        LocalDate mon = monday(monday);
        LocalDate sun = mon.plusDays(6);
        List<Constraint> extra = constraints == null ? List.of() : constraints;
        Map<LocalDate, String> hols = holidays.confirmedBetween(mon, sun);
        List<LeaveCalendar.Absence> abs = leaves.between(mon, sun);
        List<HrSettings.Need> needs = settings.current().getPlanningNeeds();
        // historique des 4 semaines précédentes : gardes, nuits et week-ends déjà faits
        Map<UUID, int[]> history = new HashMap<>();
        for (Row r : rows(mon.minusWeeks(4), mon.minusDays(1))) {
            int[] h = history.computeIfAbsent(r.employeeId(), k -> new int[2]);
            if (r.guard() || "Gardiennage".equals(r.post())) h[0]++;
            if (r.date().getDayOfWeek() == DayOfWeek.SATURDAY || r.date().getDayOfWeek() == DayOfWeek.SUNDAY) h[1]++;
        }
        class Cand {
            final Employee e;
            long minutes;
            final Set<LocalDate> days = new HashSet<>();
            final List<long[]> slots = new ArrayList<>();
            int guards;
            int weekends;

            Cand(Employee e) {
                this.e = e;
                int[] h = history.getOrDefault(e.getId(), new int[2]);
                guards = h[0];
                weekends = h[1];
            }

            long due() {
                return Math.round(e.getWorkHoursWeek().doubleValue() * 60) - minutes;
            }
        }
        List<Cand> cands = active().stream().map(Cand::new).toList();
        List<Row> rows = new ArrayList<>();
        List<Uncovered> uncovered = new ArrayList<>();
        List<Why> why = new ArrayList<>();

        for (LocalDate d = mon; !d.isAfter(sun); d = d.plusDays(1)) {
            final LocalDate day = d;
            int dow = d.getDayOfWeek().getValue();
            boolean weekend = dow >= 6;
            for (HrSettings.Need n : needs) {
                if (n.day() != dow || (hols.containsKey(day) && "Officine".equals(n.post()) && !n.guard())) {
                    continue;
                }
                long len = minutes(n.start(), n.end());
                long st = epochMinutes(day, n.start());
                boolean guardSlot = n.guard() || "Gardiennage".equals(n.post());
                Function<Cand, String> fits = c -> {
                    Employee e = c.e;
                    if (absent(abs, e.getId(), day)) return "absent (congé)";
                    Map<String, List<List<String>>> tpl = e.getWeekTemplate();
                    if (!tpl.isEmpty() && tpl.getOrDefault(String.valueOf(dow), List.of()).isEmpty() && !guardSlot) return "jour de repos";
                    if (unavailable(e, day) || extra.stream().anyMatch(x -> e.getId().equals(x.employeeId()) && day.equals(x.day()) && "off".equals(x.kind())))
                        return "indisponible";
                    for (long[] x : c.slots) {
                        if (st < x[1] && st + len > x[0]) return "déjà placé";
                        if ((st >= x[1] && st - x[1] < 11 * 60) || (x[0] >= st + len && x[0] - (st + len) < 11 * 60)) return "repos de 11 h";
                    }
                    long dayMin = c.slots.stream().filter(x -> x[2] == day.toEpochDay()).mapToLong(x -> x[1] - x[0]).sum();
                    if (dayMin + len > 720) return "plus de 12 h";
                    if (c.minutes + len > 48 * 60) return "plus de 48 h";
                    if (!c.days.contains(day) && c.days.size() >= 6) return "plus de 6 jours";
                    Constraint cap = extra.stream().filter(x -> e.getId().equals(x.employeeId()) && "max-hours".equals(x.kind())).findFirst().orElse(null);
                    if (cap != null && cap.hours() != null && c.minutes + len > cap.hours() * 60) return "plafond d'heures demandé";
                    return null;
                };
                Comparator<Cand> best = Comparator.comparingDouble(c -> -score(c.e, c.due(), c.guards, c.weekends, day, n.start(), guardSlot, weekend, extra));
                int need = n.count();
                int ph = Math.min(n.pharmacists(), need);
                for (int pass = 0; pass < 2 && need > 0; pass++) {
                    boolean pharmacistPass = pass == 0;
                    int wanted = pharmacistPass ? ph : need;
                    while (wanted > 0) {
                        Map<String, Integer> reasons = new LinkedHashMap<>();
                        List<Cand> ok = cands.stream()
                                .filter(c -> c.e.getPlanningPosts().contains(n.post()) && (!pharmacistPass || c.e.isPharmacist()))
                                .filter(c -> {
                                    String r = fits.apply(c);
                                    if (r != null) reasons.merge(r, 1, Integer::sum);
                                    return r == null;
                                })
                                .sorted(best).toList();
                        if (ok.isEmpty()) {
                            String what = pharmacistPass ? "pharmacien" : need + " personne(s)";
                            uncovered.add(new Uncovered(day, n.start() + "-" + n.end(), n.post(), what, reasons.isEmpty()
                                    ? (pharmacistPass ? "aucun pharmacien sur ce poste" : "personne sur ce poste")
                                    : reasons.entrySet().stream().map(x -> x.getKey() + " (" + x.getValue() + ")").collect(Collectors.joining(", "))));
                            if (pharmacistPass) {
                                need -= wanted;
                            }
                            break;
                        }
                        Cand c = ok.get(0);
                        c.slots.add(new long[]{st, st + len, day.toEpochDay()});
                        c.minutes += len;
                        c.days.add(day);
                        if (guardSlot) c.guards++;
                        if (weekend) c.weekends++;
                        rows.add(new Row(c.e.getId(), day, n.start(), n.end(), n.guard(), n.post()));
                        why.add(new Why(c.e.getId(), day, n.start(), (pharmacistPass ? "place pharmacien, " : "")
                                + Math.max(0, Math.round((c.due() + len) / 60.0)) + " h encore dues au contrat"
                                + (guardSlot ? ", " + (c.guards - 1) + " garde(s) récente(s)" : "")));
                        need--;
                        wanted--;
                    }
                }
            }
        }
        long needMin = rows.stream().mapToLong(r -> minutes(r.start(), r.end())).sum();
        long contractMin = cands.stream().mapToLong(c -> Math.round(c.e.getWorkHoursWeek().doubleValue() * 60)).sum();
        Map<String, Map<String, Integer>> fairness = new LinkedHashMap<>();
        for (Cand c : cands) {
            fairness.put(c.e.getId().toString(), Map.of("guards", c.guards, "weekends", c.weekends, "hours", (int) Math.round(c.minutes / 60.0)));
        }
        return new Proposal(rows, uncovered, why, Map.of("needs", Math.round(needMin / 60.0), "contracts", Math.round(contractMin / 60.0)),
                checks(rows, mon, sun, active()), fairness);
    }

    private static double score(Employee e, long due, int guards, int weekends, LocalDate d, String start, boolean guardSlot,
                                boolean weekend, List<Constraint> extra) {
        if (guardSlot && extra.stream().anyMatch(x -> e.getId().equals(x.employeeId()) && d.equals(x.day()) && "guard".equals(x.kind()))) {
            return 1e9;
        }
        double sc = due;
        int dow = d.getDayOfWeek().getValue();
        if (intList(e.getAvailability().get("prefer")).contains(dow)) sc += 300;
        if (intList(e.getAvailability().get("avoid")).contains(dow)) sc -= 300;
        Constraint pm = extra.stream().filter(x -> e.getId().equals(x.employeeId()) && x.kind() != null && x.kind().startsWith("prefer")).findFirst().orElse(null);
        if (pm != null) {
            boolean morning = time(start).isBefore(LocalTime.NOON);
            sc += ("prefer-morning".equals(pm.kind()) == morning) ? 200 : -200;
        }
        // équité : les gardes et les week-ends tournent
        if (guardSlot) sc -= 240.0 * guards;
        if (weekend) sc -= 180.0 * weekends;
        return sc;
    }

    // ============================================================== publication

    /**
     * Publie la période : instantané des horaires ; chaque salarié dont le planning a changé depuis la publication
     * précédente (ou tous, à la première publication ou si demandé) reçoit son planning personnel par mail, une
     * notification et un lien WhatsApp prêt à envoyer.
     */
    @Transactional
    public PublishResult publish(PublishRequest req) {
        LocalDate from = req.from(), to = req.to();
        if (to.isBefore(from)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période invalide.");
        }
        List<Row> rows = rows(from, to);
        List<Employee> emps = active();
        List<Issue> red = checks(rows, from, to, emps).stream().filter(i -> "red".equals(i.level())).toList();
        if (!red.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le planning contient des erreurs à corriger avant publication : "
                    + red.stream().limit(3).map(Issue::message).collect(Collectors.joining(" ; ")));
        }
        PlanningPublication prev = publications.overlapping(from, to).stream().findFirst().orElse(null);
        Map<UUID, List<Row>> before = new HashMap<>();
        if (prev != null) {
            snapshot(prev, from, to).forEach(r -> before.computeIfAbsent(r.employeeId(), k -> new ArrayList<>()).add(r));
        }
        Map<UUID, List<Row>> after = new HashMap<>();
        rows.forEach(r -> after.computeIfAbsent(r.employeeId(), k -> new ArrayList<>()).add(r));
        Set<UUID> concerned = new LinkedHashSet<>();
        concerned.addAll(after.keySet());
        concerned.addAll(before.keySet());
        List<UUID> changed = concerned.stream()
                .filter(id -> req.notifyEveryone() || prev == null || !sameRows(before.getOrDefault(id, List.of()), after.getOrDefault(id, List.of())))
                .toList();
        PlanningPublication p = new PlanningPublication();
        p.setId(UUID.randomUUID());
        p.setPeriodFrom(from);
        p.setPeriodTo(to);
        p.setVersion(prev == null ? 1 : prev.getVersion() + 1);
        p.setRows(rows.stream().map(r -> new PlanningPublication.Row(r.employeeId(), r.date().toString(), r.start(), r.end(), r.guard(), r.post())).toList());
        p.setMessage(blank(req.message()));
        p.setChanged(new ArrayList<>(changed));
        p.setPublishedBy(TenantContext.actorName());
        String period = periodLabel(from, to);
        Map<UUID, Employee> byId = emps.stream().collect(Collectors.toMap(Employee::getId, e -> e));
        List<HrNotifier.Delivery> deliveries = notifier.notifyAll(changed.stream().map(byId::get).filter(Objects::nonNull).toList(), e -> {
            List<Row> mine = after.getOrDefault(e.getId(), List.of());
            String intro = prev == null ? "Votre planning " + period + " est disponible." : "Votre planning " + period + " a été mis à jour.";
            String text = intro + "\n\n" + personal(mine) + (p.getMessage() == null ? "" : "\n\nMessage : " + p.getMessage());
            List<List<String>> table = mine.stream().sorted(Comparator.comparing(Row::date).thenComparing(Row::start))
                    .map(r -> List.of(dayLabel(r.date()), r.start() + " – " + r.end(), r.post(), r.guard() ? "garde" : "")).toList();
            String subject = (prev == null ? "Votre planning " : "Planning modifié ") + period;
            return new HrNotifier.Message("PLANNING_PUBLISHED", subject,
                    table.isEmpty() ? intro + " Vous n'êtes pas au planning sur cette période." : intro,
                    List.of("Jour", "Horaires", "Poste", ""), table, p.getMessage(), text, "/me", "Voir mon planning")
                    .wa(com.igspharma.whatsapp.WaTemplates.PLANNING, HrNotifier.FIRST_NAME, period, HrNotifier.PHARMACY,
                            prev == null ? "publié" : "mis à jour", compact(mine));
        });
        p.setEmailsSent((int) deliveries.stream().filter(HrNotifier.Delivery::emailQueued).count());
        publications.save(p);
        audit.record("PLANNING_PUBLISHED", "PlanningPublication", p.getId(), Map.of("from", from.toString(), "to", to.toString(),
                "version", p.getVersion(), "notified", changed.size()));
        return new PublishResult(p.getId(), p.getVersion(), concerned.size(), changed.size(), p.getEmailsSent(), deliveries);
    }

    /** Planning publié d'un salarié (Mon espace) : la dernière version publiée de chaque jour de la période. */
    @Transactional(readOnly = true)
    public List<Row> publishedFor(UUID employeeId, LocalDate from, LocalDate to) {
        List<PlanningPublication> pubs = publications.overlapping(from, to);
        Map<LocalDate, List<Row>> byDay = new java.util.TreeMap<>();
        Set<LocalDate> covered = new HashSet<>();
        for (PlanningPublication p : pubs) {
            for (LocalDate d = max(from, p.getPeriodFrom()); !d.isAfter(min(to, p.getPeriodTo())); d = d.plusDays(1)) {
                if (covered.add(d)) {
                    final LocalDate day = d;
                    byDay.put(d, p.getRows().stream().filter(r -> r.employeeId().equals(employeeId) && r.date().equals(day.toString()))
                            .map(r -> new Row(r.employeeId(), LocalDate.parse(r.date()), r.start(), r.end(), r.guard(), r.post())).toList());
                }
            }
        }
        return byDay.values().stream().flatMap(List::stream).toList();
    }

    // ======================================================= demandes de changement

    @Transactional
    public RequestView request(UUID employeeId, RequestCreate req) {
        PlanningRequest r = new PlanningRequest();
        r.setId(UUID.randomUUID());
        r.setEmployeeId(employeeId);
        r.setDate(req.date());
        r.setKind(req.kind() == null ? PlanningRequest.Kind.CHANGE : req.kind());
        r.setMessage(req.message().trim());
        requests.save(r);
        audit.record("PLANNING_REQUEST_CREATED", "PlanningRequest", r.getId(), Map.of("kind", r.getKind().name()));
        return view(r, null);
    }

    @Transactional(readOnly = true)
    public List<RequestView> requests(UUID employeeId) {
        List<PlanningRequest> list = employeeId == null ? requests.findTop200ByOrderByCreatedAtDesc() : requests.findByEmployeeIdOrderByCreatedAtDesc(employeeId);
        return list.stream().map(r -> view(r, null)).toList();
    }

    /** Réponse du responsable : le salarié est prévenu (mail, notification, lien WhatsApp). */
    @Transactional
    public RequestView decide(UUID id, RequestDecision d) {
        PlanningRequest r = requests.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (r.getStatus() != PlanningRequest.Status.PENDING) {
            throw new ApiException(ErrorCode.CONFLICT, "Demande déjà traitée.");
        }
        r.setStatus(d.accept() ? PlanningRequest.Status.ACCEPTED : PlanningRequest.Status.REFUSED);
        r.setAnswer(blank(d.answer()));
        r.setDecidedBy(TenantContext.actorName());
        r.setDecidedAt(Instant.now());
        requests.save(r);
        Employee e = employees.findById(r.getEmployeeId()).orElse(null);
        HrNotifier.Delivery delivery = e == null ? null : notifier.notify(e, new HrNotifier.Message("PLANNING_REQUEST_ANSWERED",
                "Votre demande de planning", "Votre demande" + (r.getDate() == null ? "" : " pour le " + dayLabel(r.getDate()))
                + " a été " + (d.accept() ? "acceptée" : "refusée") + "." + (r.getAnswer() == null ? "" : "\n" + r.getAnswer()), "/me")
                .wa(com.igspharma.whatsapp.WaTemplates.PLANNING_ANSWER, HrNotifier.FIRST_NAME,
                        r.getDate() == null ? "sans date précise" : "pour le " + dayLabel(r.getDate()), HrNotifier.PHARMACY,
                        d.accept() ? "acceptée" : "refusée", r.getAnswer() == null ? "aucune" : r.getAnswer()));
        audit.record("PLANNING_REQUEST_" + r.getStatus().name(), "PlanningRequest", r.getId(), Map.of("employee", e == null ? "" : e.fullName()));
        return view(r, delivery);
    }

    // ================================================================== contrôles

    List<Issue> checks(List<Row> rows, LocalDate from, LocalDate to, List<Employee> emps) {
        Map<String, List<String>> opening = settings.current().getOpeningHours();
        List<LeaveCalendar.Absence> abs = leaves.between(from.minusDays(7), to.plusDays(7));
        List<Issue> issues = new ArrayList<>();
        Map<UUID, Employee> byId = emps.stream().collect(Collectors.toMap(Employee::getId, e -> e));
        Map<UUID, List<Row>> byEmp = rows.stream().collect(Collectors.groupingBy(Row::employeeId, LinkedHashMap::new, Collectors.toList()));
        for (Map.Entry<UUID, List<Row>> en : byEmp.entrySet()) {
            Employee e = byId.get(en.getKey());
            if (e == null) continue;
            String name = e.fullName();
            List<Row> sorted = en.getValue().stream().sorted(Comparator.comparing((Row r) -> r.date()).thenComparing(Row::start)).toList();
            Map<LocalDate, Long> perDay = new HashMap<>();
            Map<LocalDate, Long> perWeek = new HashMap<>();
            Map<LocalDate, Set<LocalDate>> daysPerWeek = new HashMap<>();
            for (int i = 0; i < sorted.size(); i++) {
                Row r = sorted.get(i);
                long len = minutes(r.start(), r.end());
                perDay.merge(r.date(), len, Long::sum);
                perWeek.merge(monday(r.date()), len, Long::sum);
                daysPerWeek.computeIfAbsent(monday(r.date()), k -> new HashSet<>()).add(r.date());
                LocalDateTime end = LocalDateTime.of(r.date(), time(r.start())).plusMinutes(len);
                if (i + 1 < sorted.size()) {
                    Row nx = sorted.get(i + 1);
                    LocalDateTime nStart = LocalDateTime.of(nx.date(), time(nx.start()));
                    if (nStart.isBefore(end)) {
                        issues.add(new Issue("red", e.getId(), nx.date(), name + " : deux horaires se chevauchent le " + dayLabel(nx.date())));
                    } else if (Duration.between(end, nStart).toMinutes() < 11 * 60) {
                        issues.add(new Issue("ocre", e.getId(), nx.date(), name + " : moins de 11 h de repos avant le " + dayLabel(nx.date())));
                    }
                }
                if (absent(abs, e.getId(), r.date())) {
                    issues.add(new Issue("red", e.getId(), r.date(), name + " : horaire pendant une absence accordée (" + dayLabel(r.date()) + ")"));
                }
                Map<String, List<List<String>>> tpl = e.getWeekTemplate();
                String dow = String.valueOf(r.date().getDayOfWeek().getValue());
                if (!tpl.isEmpty() && tpl.getOrDefault(dow, List.of()).isEmpty() && !r.guard()) {
                    issues.add(new Issue("ocre", e.getId(), r.date(), name + " : jour de repos de sa semaine type (" + dayLabel(r.date()) + ")"));
                }
                List<String> open = opening.get(dow);
                if (open != null && open.size() == 2 && !r.guard() && "Officine".equals(r.post())) {
                    LocalTime s = time(r.start()), en2 = time(r.end());
                    if (s.isBefore(time(open.get(0))) || (en2.isAfter(time(open.get(1))) && en2.isAfter(s))) {
                        issues.add(new Issue("ocre", e.getId(), r.date(), name + " : en dehors des heures d'ouverture (" + dayLabel(r.date()) + ")"));
                    }
                }
            }
            perDay.forEach((d, m) -> {
                if (m > 720) issues.add(new Issue("ocre", e.getId(), d, name + " : plus de 12 h le " + dayLabel(d)));
            });
            double contract = e.getWorkHoursWeek().doubleValue();
            perWeek.forEach((w, m) -> {
                if (m > 48 * 60) {
                    issues.add(new Issue("ocre", e.getId(), w, name + " : " + Math.round(m / 6.0) / 10.0 + " h la semaine du " + dayLabel(w) + " (plus de 48 h)"));
                } else if (contract > 0 && m > contract * 60) {
                    issues.add(new Issue("ocre", e.getId(), w, name + " : " + Math.round(m / 6.0) / 10.0 + " h la semaine du " + dayLabel(w) + " pour un contrat de " + trim(contract) + " h"));
                }
            });
            daysPerWeek.forEach((w, ds) -> {
                if (ds.size() > 6) issues.add(new Issue("ocre", e.getId(), w, name + " : " + ds.size() + " jours travaillés la semaine du " + dayLabel(w) + " (repos hebdomadaire)"));
            });
        }
        // couverture minimale : au moins un pharmacien présent sur chaque créneau « Officine » des besoins
        Map<LocalDate, String> hols = holidays.confirmedBetween(from, to);
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            final LocalDate day = d;
            int dow = d.getDayOfWeek().getValue();
            if (hols.containsKey(d) || rows.stream().noneMatch(r -> r.date().equals(day))) continue;
            for (HrSettings.Need n : settings.current().getPlanningNeeds()) {
                if (n.day() != dow || n.pharmacists() == 0 || !"Officine".equals(n.post())) continue;
                boolean covered = rows.stream().anyMatch(r -> r.date().equals(day) && byId.containsKey(r.employeeId())
                        && byId.get(r.employeeId()).isPharmacist() && covers(r, n));
                if (!covered) {
                    issues.add(new Issue("ocre", null, d, "Aucun pharmacien de " + n.start() + " à " + n.end() + " le " + dayLabel(d)));
                }
            }
        }
        return issues;
    }

    // ================================================================== outils

    private List<Employee> active() {
        return employees.findByStatusOrderByLastNameAscFirstNameAsc(Employee.Status.ACTIVE);
    }

    private List<Row> rows(LocalDate from, LocalDate to) {
        return schedules.findByDateBetweenOrderByDateAscStartTimeAsc(from, to).stream()
                .map(s -> new Row(s.getEmployeeId(), s.getDate(), hm(s.getStartTime()), hm(s.getEndTime()), s.isGuard(), s.getPost())).toList();
    }

    private static List<Row> snapshot(PlanningPublication p, LocalDate from, LocalDate to) {
        return p.getRows().stream().map(r -> new Row(r.employeeId(), LocalDate.parse(r.date()), r.start(), r.end(), r.guard(), r.post()))
                .filter(r -> !r.date().isBefore(from) && !r.date().isAfter(to)).toList();
    }

    private static boolean sameRows(List<Row> a, List<Row> b) {
        Function<Row, String> k = r -> r.employeeId() + "|" + r.date() + "|" + r.start() + "|" + r.end() + "|" + r.guard() + "|" + r.post();
        return a.stream().map(k).sorted().toList().equals(b.stream().map(k).sorted().toList());
    }

    private static boolean covers(Row r, HrSettings.Need n) {
        long rs = time(r.start()).toSecondOfDay() / 60, re = rs + minutes(r.start(), r.end());
        long ns = time(n.start()).toSecondOfDay() / 60, ne = ns + minutes(n.start(), n.end());
        return rs <= ns && re >= ne;
    }

    private static String firstPost(Employee e) {
        return e.getPlanningPosts().isEmpty() ? "Officine" : e.getPlanningPosts().get(0);
    }

    private static boolean absent(List<LeaveCalendar.Absence> abs, UUID employeeId, LocalDate d) {
        return abs.stream().anyMatch(a -> a.approved() && a.employeeId().equals(employeeId) && !d.isBefore(a.from()) && !d.isAfter(a.to()));
    }

    private static boolean unavailable(Employee e, LocalDate d) {
        Map<String, Object> av = e.getAvailability();
        if (intList(av.get("off")).contains(d.getDayOfWeek().getValue())) return true;
        Object imp = av.get("impossible");
        return imp instanceof List<?> l && l.stream().anyMatch(x -> d.toString().equals(String.valueOf(x)));
    }

    private static List<Integer> intList(Object o) {
        if (!(o instanceof List<?> l)) return List.of();
        List<Integer> out = new ArrayList<>();
        for (Object x : l) {
            try {
                out.add(Integer.parseInt(String.valueOf(x).replace(".0", "")));
            } catch (NumberFormatException ignored) {
                // valeur non numérique ignorée
            }
        }
        return out;
    }

    /** Heures attendues sur la période d'après la semaine type (repos, fériés et absences exclus). */
    private static long expectedMinutes(Employee e, LocalDate from, LocalDate to, Map<LocalDate, String> hols, List<LeaveCalendar.Absence> abs) {
        Map<String, List<List<String>>> tpl = e.getWeekTemplate();
        long total = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (hols.containsKey(d) || absent(abs, e.getId(), d)) continue;
            if (!tpl.isEmpty()) {
                for (List<String> s : tpl.getOrDefault(String.valueOf(d.getDayOfWeek().getValue()), List.of())) {
                    if (s.size() == 2) total += minutes(s.get(0), s.get(1));
                }
            } else if (d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                total += Math.round(e.getWorkHoursWeek().doubleValue() * 60 / 6);
            }
        }
        return total;
    }

    /** Planning personnel lisible (mail, WhatsApp). */
    static String personal(List<Row> mine) {
        if (mine.isEmpty()) {
            return "Vous n'êtes pas au planning sur cette période.";
        }
        return mine.stream().sorted(Comparator.comparing(Row::date).thenComparing(Row::start))
                .map(r -> "• " + dayLabel(r.date()) + " : " + r.start() + " - " + r.end()
                        + (!"Officine".equals(r.post()) ? " (" + r.post() + ")" : "") + (r.guard() ? " — garde" : ""))
                .collect(Collectors.joining("\n"));
    }

    /**
     * Horaires d'un salarié sur une ligne (variable du modèle WhatsApp, 300 caractères au plus) :
     * « lun. 29/12 08:00-14:00, mer. 31/12 14:00-21:00 (garde) » ; au-delà, nombre de créneaux et renvoi à Mon espace.
     */
    static String compact(List<Row> mine) {
        if (mine.isEmpty()) {
            return "aucun créneau sur cette période";
        }
        java.time.format.DateTimeFormatter day = java.time.format.DateTimeFormatter.ofPattern("EEE dd/MM", FR);
        List<String> parts = mine.stream().sorted(Comparator.comparing(Row::date).thenComparing(Row::start))
                .map(r -> day.format(r.date()) + " " + r.start() + "-" + r.end()
                        + (!"Officine".equals(r.post()) ? " " + r.post() : "") + (r.guard() ? " (garde)" : ""))
                .toList();
        String all = String.join(", ", parts);
        if (all.length() <= 280) {
            return all;
        }
        StringBuilder b = new StringBuilder();
        int shown = 0;
        for (String p : parts) {
            if (b.length() + p.length() > 200) {
                break;
            }
            b.append(shown++ == 0 ? "" : ", ").append(p);
        }
        return b + " et " + (parts.size() - shown) + " autre(s) créneau(x)";
    }

    static String dayLabel(LocalDate d) {
        return d.getDayOfWeek().getDisplayName(TextStyle.FULL, FR) + " " + d.getDayOfMonth() + " " + d.getMonth().getDisplayName(TextStyle.FULL, FR);
    }

    private static String periodLabel(LocalDate from, LocalDate to) {
        if (from.getDayOfMonth() == 1 && to.equals(YearMonth.from(from).atEndOfMonth())) {
            return "de " + from.getMonth().getDisplayName(TextStyle.FULL, FR) + " " + from.getYear();
        }
        return "du " + dayLabel(from) + " au " + dayLabel(to);
    }

    private RequestView view(PlanningRequest r, HrNotifier.Delivery delivery) {
        String name = employees.findById(r.getEmployeeId()).map(Employee::fullName).orElse("");
        return new RequestView(r.getId(), r.getEmployeeId(), name, r.getDate(), r.getKind(), r.getMessage(), r.getStatus(),
                r.getAnswer(), r.getDecidedBy(), r.getDecidedAt(), r.getCreatedAt(), delivery);
    }

    static LocalDate monday(LocalDate d) {
        return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    static LocalTime time(String s) {
        if (s == null || !s.matches("\\d{2}:\\d{2}")) return null;
        try {
            return LocalTime.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    static String hm(LocalTime t) {
        return String.format("%02d:%02d", t.getHour(), t.getMinute());
    }

    /** Durée d'un créneau ; fin avant le début : le lendemain ; même heure : 24 h. */
    static long minutes(String start, String end) {
        long s = time(start).toSecondOfDay() / 60, e = time(end).toSecondOfDay() / 60;
        long d = (e - s + 1440) % 1440;
        return d == 0 ? 1440 : d;
    }

    private static long epochMinutes(LocalDate d, String hhmm) {
        return d.toEpochDay() * 1440 + time(hhmm).toSecondOfDay() / 60;
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static String trim(double h) {
        return h == Math.floor(h) ? String.valueOf((long) h) : String.valueOf(h);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
