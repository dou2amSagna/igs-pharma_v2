package com.igspharma.hr;

import com.igspharma.hr.domain.Advance;
import com.igspharma.hr.domain.AdvanceRepository;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.Leave;
import com.igspharma.hr.domain.LeaveRepository;
import com.igspharma.hr.domain.PayRun;
import com.igspharma.hr.domain.PayRunRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Tableau de bord RH : effectif, congés, heures prévues et travaillées, retards, masse salariale, à surveiller. */
@Service
@RequiredArgsConstructor
public class HrDashboardService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    public record Item(String label, double value) {
    }

    private final EmployeeService employees;
    private final HrAttendanceService attendance;
    private final LeaveRepository leaves;
    private final AdvanceRepository advances;
    private final PayRunRepository runs;

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(boolean payroll) {
        LocalDate today = LocalDate.now(DAKAR);
        List<Employee> emps = employees.active();
        Map<java.util.UUID, Employee> byId = employees.byId();
        LocalDate from = today.minusMonths(5).withDayOfMonth(1);
        LocalDate weeksFrom = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(7);
        LocalDate start = weeksFrom.isBefore(from) ? weeksFrom : from;
        HrAttendanceService.Attendance att = attendance.attendance(start, today, null, false);
        List<Leave> all = leaves.findAllByOrderByDateFromDesc();
        List<Leave> approved = all.stream().filter(l -> l.getStatus() == Leave.Status.APPROVED).toList();

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("headcount", emps.size());
        List<Leave> onLeave = approved.stream().filter(l -> !today.isBefore(l.getDateFrom()) && !today.isAfter(l.getDateTo())).toList();
        kpis.put("onLeaveToday", onLeave.size());
        kpis.put("pendingLeaves", all.stream().filter(l -> l.getStatus() == Leave.Status.PENDING).count());
        LocalDate monthStart = today.withDayOfMonth(1);
        long worked = 0;
        long planned = 0;
        long late = 0;
        for (HrAttendanceService.Row r : att.rows()) {
            for (HrAttendanceService.Day d : r.days()) {
                if (!d.date().isBefore(monthStart)) {
                    worked += d.minutes();
                    planned += d.planned();
                    late += d.late() > 0 ? 1 : 0;
                }
            }
        }
        kpis.put("hoursMonth", Math.round(worked / 6.0) / 10.0);
        kpis.put("plannedMonth", Math.round(planned / 6.0) / 10.0);
        kpis.put("lateMonth", late);
        kpis.put("flagged", attendance.flaggedLastWeek());
        kpis.put("pendingAdvances", payroll ? advances.countByStatus(Advance.Status.REQUESTED) : null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kpis", kpis);
        out.put("byContract", count(emps.stream().map(e -> e.getContractType() == null ? "CDI" : e.getContractType()).toList()));
        out.put("byPosition", count(emps.stream().map(e -> e.getPosition() == null || e.getPosition().isBlank() ? "Sans poste" : e.getPosition()).toList()));

        // heures des 8 dernières semaines
        List<Map<String, Object>> hours = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            LocalDate mon = weeksFrom.plusWeeks(i);
            LocalDate sun = mon.plusDays(6);
            long p = 0;
            long w = 0;
            for (HrAttendanceService.Row r : att.rows()) {
                for (HrAttendanceService.Day d : r.days()) {
                    if (!d.date().isBefore(mon) && !d.date().isAfter(sun)) {
                        p += d.planned();
                        w += d.minutes();
                    }
                }
            }
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("label", String.format("%02d/%02d", mon.getDayOfMonth(), mon.getMonthValue()));
            h.put("planned", Math.round(p / 6.0) / 10.0);
            h.put("worked", Math.round(w / 6.0) / 10.0);
            hours.add(h);
        }
        out.put("hours", hours);

        // retards, absences, congés des 6 derniers mois
        List<Map<String, Object>> monthly = new ArrayList<>();
        for (int i = 5; i >= 0; i--) {
            YearMonth ym = YearMonth.from(today).minusMonths(i);
            long lt = 0;
            long ab = 0;
            for (HrAttendanceService.Row r : att.rows()) {
                for (HrAttendanceService.Day d : r.days()) {
                    if (YearMonth.from(d.date()).equals(ym)) {
                        lt += d.late() > 0 ? 1 : 0;
                        ab += "Absent".equals(d.state()) ? 1 : 0;
                    }
                }
            }
            double lv = approved.stream().filter(l -> YearMonth.from(l.getDateFrom()).equals(ym)).mapToDouble(l -> l.getDays().doubleValue()).sum();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("label", ym.getMonth().getDisplayName(TextStyle.SHORT, Locale.FRENCH));
            m.put("late", lt);
            m.put("absent", ab);
            m.put("leaveDays", lv);
            monthly.add(m);
        }
        out.put("monthly", monthly);

        List<Map<String, Object>> lateTop = new ArrayList<>();
        att.rows().stream().map(r -> {
            int days = 0;
            int minutes = 0;
            for (HrAttendanceService.Day d : r.days()) {
                if (!d.date().isBefore(monthStart) && d.late() > 0) {
                    days++;
                    minutes += d.late();
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("label", r.name());
            m.put("value", days);
            m.put("minutes", minutes);
            return m;
        }).filter(m -> ((Integer) m.get("value")) > 0).sorted(Comparator.comparing(m -> -((Integer) m.get("value")))).limit(8).forEach(lateTop::add);
        out.put("lateTop", lateTop);

        LocalDate yearAgo = today.minusMonths(12);
        Map<String, Double> byType = new TreeMap<>();
        approved.stream().filter(l -> l.getDateFrom().isAfter(yearAgo)).forEach(l -> byType.merge(l.getType(), l.getDays().doubleValue(), Double::sum));
        out.put("leavesByType", byType.entrySet().stream().map(x -> new Item(x.getKey(), x.getValue())).toList());

        out.put("onLeave", onLeave.stream().map(l -> {
            Employee e = byId.get(l.getEmployeeId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", e == null ? "" : e.fullName());
            m.put("type", l.getType());
            m.put("to", l.getDateTo().toString());
            return m;
        }).toList());
        LocalDate soon = today.plusDays(15);
        List<Map<String, Object>> ending = new ArrayList<>();
        for (Employee e : emps) {
            if (e.getContractEnd() != null && !e.getContractEnd().isBefore(today) && !e.getContractEnd().isAfter(soon)) {
                ending.add(Map.of("name", e.fullName(), "what", "fin de contrat", "date", e.getContractEnd().toString()));
            } else if (e.getTrialEnd() != null && !e.getTrialEnd().isBefore(today) && !e.getTrialEnd().isAfter(soon)) {
                ending.add(Map.of("name", e.fullName(), "what", "fin d'essai", "date", e.getTrialEnd().toString()));
            }
        }
        out.put("ending", ending);

        if (payroll) {
            List<PayRun> list = new ArrayList<>(runs.findAllByOrderByPeriodDesc().stream().limit(12).toList());
            list.sort(Comparator.comparing(PayRun::getPeriod));
            out.put("payroll", list.stream().map(r -> {
                Map<String, Object> m = new LinkedHashMap<>();
                YearMonth ym = YearMonth.parse(r.getPeriod());
                m.put("label", ym.getMonth().getDisplayName(TextStyle.SHORT, Locale.FRENCH) + " " + String.valueOf(ym.getYear()).substring(2));
                m.put("gross", r.getTotalGross());
                m.put("net", r.getTotalNet());
                m.put("employer", r.getTotalEmployer());
                return m;
            }).toList());
        } else {
            out.put("payroll", null);
        }
        return out;
    }

    private static List<Item> count(List<String> values) {
        Map<String, Double> m = new TreeMap<>();
        values.forEach(v -> m.merge(v, 1.0, Double::sum));
        return m.entrySet().stream().map(x -> new Item(x.getKey(), x.getValue())).sorted(Comparator.comparing(i -> -i.value())).toList();
    }
}
