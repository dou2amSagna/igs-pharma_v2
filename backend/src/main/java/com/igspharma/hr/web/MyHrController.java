package com.igspharma.hr.web;

import com.igspharma.hr.AdvanceService;
import com.igspharma.hr.EmployeeService;
import com.igspharma.hr.HrAttendanceService;
import com.igspharma.hr.LeaveService;
import com.igspharma.hr.PayrollService;
import com.igspharma.hr.HolidayService;
import com.igspharma.hr.PlanningService;
import com.igspharma.hr.domain.Employee;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.time.ZoneId;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;

/**
 * Espace personnel : chaque salarié connecté ne voit et ne modifie que sa propre fiche (planning publié, demandes,
 * pointage). Chaque compte d'une pharmacie a sa fiche, créée d'office avec le compte (voir StaffFileService).
 */
@RestController
@RequestMapping("/api/v1/me")
@RequiredArgsConstructor
@Tag(name = "Mon espace", description = "Planning publié, disponibilités, demandes de changement du salarié connecté")
@SecurityRequirement(name = "bearer")
public class MyHrController {

    public record MyPlanning(String employeeName, YearMonth month, List<PlanningService.Row> rows) {
    }

    private final EmployeeService employees;
    private final PlanningService planning;
    private final HolidayService holidays;
    private final LeaveService leaves;
    private final AdvanceService advances;
    private final PayrollService payroll;
    private final HrAttendanceService attendance;
    private final com.igspharma.attendance.AttendanceService clock;

    @Operation(summary = "Mon espace : fiche, solde de congés, heures du mois, congés, avances, épargne, bulletins")
    @GetMapping("/hr")
    public Map<String, Object> summary(@RequestParam(required = false) YearMonth month) {
        Map<String, Object> out = new LinkedHashMap<>();
        Employee e = employees.mineOptional().orElse(null);
        if (e == null) {
            out.put("linked", false);
            return out;
        }
        ZoneId z = ZoneId.of("Africa/Dakar");
        YearMonth m = month == null ? YearMonth.now(z) : month;
        LocalDate today = LocalDate.now(z);
        out.put("linked", true);
        out.put("month", m.toString());
        Map<String, Object> emp = new LinkedHashMap<>();
        emp.put("id", e.getId());
        emp.put("name", e.fullName());
        emp.put("position", e.getPosition());
        emp.put("leaveBalance", leaves.balance(e));
        out.put("employee", emp);
        out.put("attendance", attendance.attendance(m.atDay(1), m.atEndOfMonth(), e.getId(), false).rows().stream().findFirst().orElse(null));
        out.put("today", attendance.attendance(today, today, e.getId(), false).rows().stream().findFirst().flatMap(r -> r.days().stream().findFirst()).orElse(null));
        out.put("leaves", leaves.list(e.getId()));
        out.put("leaveTypes", LeaveService.TYPES.stream().filter(t -> !"Absence injustifiée".equals(t)).toList());
        out.put("advances", advances.list(e.getId()));
        Map<String, Object> sav = new LinkedHashMap<>();
        sav.put("monthly", e.getSavingsMonthly());
        sav.put("balance", advances.savingsBalance(e.getId()));
        sav.put("moves", advances.movesOf(e.getId()));
        out.put("savings", sav);
        out.put("payslips", payroll.slipsOf(e.getId()));
        out.put("planning", planning.publishedFor(e.getId(), today.with(java.time.DayOfWeek.MONDAY), today.with(java.time.DayOfWeek.MONDAY).plusDays(13)));
        out.put("holidays", holidays.confirmedBetween(today, today.plusDays(60)));
        // pointage : QR de la caisse principale ou position du téléphone, dans le rayon du repère (rayon non
        // communiqué au salarié : en cas de refus, seule sa distance à la pharmacie lui est donnée)
        var ref = clock.referencePoint();
        Map<String, Object> ck = new LinkedHashMap<>();
        ck.put("reference", ref.source());
        out.put("clock", ck);
        return out;
    }

    @Operation(summary = "Demander un congé (le responsable est prévenu)")
    @PostMapping("/leaves")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveService.LeaveResult askLeave(@Valid @RequestBody LeaveService.LeaveRequest req) {
        return leaves.request(req, true);
    }

    @Operation(summary = "Demander une avance (le responsable est prévenu)")
    @PostMapping("/advances")
    @ResponseStatus(HttpStatus.CREATED)
    public AdvanceService.AdvanceResult askAdvance(@Valid @RequestBody AdvanceService.AdvanceRequest req) {
        return advances.request(req, true);
    }

    @GetMapping("/slips")
    public List<PayrollService.MySlip> slips() {
        return payroll.slipsOf(employees.mine().getId());
    }

    @Operation(summary = "Mon bulletin validé (impression)")
    @GetMapping("/slips/{id}")
    public PayrollService.SlipDocument slip(@PathVariable UUID id) {
        return payroll.document(id, employees.mine().getId());
    }

    @Operation(summary = "Jours fériés de l'année (calendrier de Mon espace)")
    @GetMapping("/holidays")
    public List<HolidayService.HolidayView> holidays(@RequestParam(required = false) Integer year) {
        return holidays.year(year == null ? java.time.LocalDate.now(ZoneId.of("Africa/Dakar")).getYear() : year);
    }

    @Operation(summary = "Mon planning publié du mois")
    @GetMapping("/planning")
    public MyPlanning planning(@RequestParam(required = false) YearMonth month) {
        Employee e = employees.mine();
        YearMonth m = month == null ? YearMonth.now(ZoneId.of("Africa/Dakar")) : month;
        return new MyPlanning(e.fullName(), m, planning.publishedFor(e.getId(), m.atDay(1), m.atEndOfMonth()));
    }

    @GetMapping("/availability")
    public Map<String, Object> availability() {
        return employees.mine().getAvailability();
    }

    @PutMapping("/availability")
    public Map<String, Object> saveAvailability(@RequestBody Map<String, Object> availability) {
        return employees.saveAvailability(employees.mine().getId(), availability);
    }

    @GetMapping("/planning-requests")
    public List<PlanningService.RequestView> requests() {
        return planning.requests(employees.mine().getId());
    }

    @PostMapping("/planning-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public PlanningService.RequestView request(@Valid @RequestBody PlanningService.RequestCreate req) {
        return planning.request(employees.mine().getId(), req);
    }
}
