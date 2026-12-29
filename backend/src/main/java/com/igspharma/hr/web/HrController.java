package com.igspharma.hr.web;

import com.igspharma.hr.EmployeeService;
import com.igspharma.hr.HolidayService;
import com.igspharma.hr.HrSettingsService;
import com.igspharma.hr.PlanningService;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.HrSettings;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hr")
@RequiredArgsConstructor
@Tag(name = "Espace RH", description = "Personnel, jours fériés, planning (proposition, publication, demandes)")
@SecurityRequirement(name = "bearer")
public class HrController {

    public record ExitRequest(LocalDate date, String reason) {
    }

    public record ReasonRequest(String reason) {
    }

    public record HolidayRequest(@NotNull LocalDate date, String name, String action) {
    }

    public record WeekRequest(@NotNull LocalDate monday, @Valid List<PlanningService.Row> rows) {
    }

    public record MonthRequest(@NotNull YearMonth month, @Valid List<PlanningService.Row> rows) {
    }

    public record TemplatesRequest(@NotNull LocalDate from, @NotNull LocalDate to, boolean keepExisting) {
    }

    public record FillRequest(@NotNull YearMonth month, LocalDate monday, boolean overwrite) {
    }

    public record ProposeRequest(@NotNull LocalDate monday, List<PlanningService.Constraint> constraints) {
    }

    public record SettingsView(List<HrSettings.Need> planningNeeds, Map<String, List<String>> openingHours,
                               boolean notifyEmail, boolean notifyWhatsapp, int leaveAlertThreshold, List<String> posts,
                               List<String> contracts) {
    }

    private final EmployeeService employees;
    private final HolidayService holidays;
    private final PlanningService planning;
    private final HrSettingsService settings;

    /** Rémunération et situation familiale : RH ou paie. */
    private static boolean full() {
        return CurrentUser.permissions().contains("hr:manage") || CurrentUser.permissions().contains("payroll:read");
    }

    // ------------------------------------------------------------------ personnel

    @GetMapping("/employees")
    @PreAuthorize("hasAnyAuthority('PERM_hr:manage','PERM_payroll:read')")
    public List<EmployeeService.EmployeeResponse> employees(@RequestParam(defaultValue = "false") boolean all) {
        return employees.list(all, full());
    }

    @Operation(summary = "Tâches RH en attente : fiches du personnel créées avec les comptes, à compléter")
    @GetMapping("/todo")
    @PreAuthorize("hasAnyAuthority('PERM_hr:manage','PERM_payroll:read')")
    public Map<String, Object> todo() {
        return Map.of("employeesToComplete", employees.toCompleteCount());
    }

    @GetMapping("/employees/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_hr:manage','PERM_payroll:read')")
    public EmployeeService.EmployeeResponse employee(@PathVariable UUID id) {
        return employees.get(id, full());
    }

    @PostMapping("/employees")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public EmployeeService.EmployeeResponse create(@Valid @RequestBody EmployeeService.EmployeeData d) {
        return employees.save(null, d, true);
    }

    @PutMapping("/employees/{id}")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public EmployeeService.EmployeeResponse update(@PathVariable UUID id, @Valid @RequestBody EmployeeService.EmployeeData d) {
        return employees.save(id, d, true);
    }

    @PostMapping("/employees/{id}/exit")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public EmployeeService.EmployeeResponse exit(@PathVariable UUID id, @RequestBody ExitRequest req) {
        return employees.exit(id, req.date(), req.reason());
    }

    @PostMapping("/employees/{id}/reinstate")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public EmployeeService.EmployeeResponse reinstate(@PathVariable UUID id, @RequestBody ReasonRequest req) {
        return employees.reinstate(id, req.reason());
    }

    @PostMapping("/employees/{id}/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public void delete(@PathVariable UUID id, @RequestBody ReasonRequest req) {
        employees.delete(id, req.reason());
    }

    @PostMapping("/employees/{id}/duplicate")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public EmployeeService.EmployeeResponse duplicate(@PathVariable UUID id) {
        return employees.duplicate(id);
    }

    @PostMapping("/employees/{id}/documents")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<Employee.Document> addDocument(@PathVariable UUID id, @Valid @RequestBody EmployeeService.DocumentRequest req) {
        return employees.addDocument(id, req);
    }

    @DeleteMapping("/employees/{id}/documents/{index}")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<Employee.Document> removeDocument(@PathVariable UUID id, @PathVariable int index) {
        return employees.removeDocument(id, index);
    }

    @PutMapping("/employees/{id}/availability")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public Map<String, Object> availability(@PathVariable UUID id, @RequestBody Map<String, Object> availability) {
        return employees.saveAvailability(id, availability);
    }

    // ------------------------------------------------------------------ jours fériés

    @GetMapping("/holidays")
    @PreAuthorize("hasAnyAuthority('PERM_hr:manage','PERM_payroll:read')")
    public List<HolidayService.HolidayView> holidays(@RequestParam(required = false) Integer year) {
        return holidays.year(year == null ? LocalDate.now().getYear() : year);
    }

    @PostMapping("/holidays")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<HolidayService.HolidayView> saveHoliday(@Valid @RequestBody HolidayRequest req) {
        return holidays.save(req.date(), req.name(), req.action());
    }

    // ------------------------------------------------------------------ planning

    @Operation(summary = "Planning de la semaine (brouillon), contrôles, besoins, état de la publication")
    @GetMapping("/planning/week")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PlanningService.Planning week(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return planning.week(date);
    }

    @GetMapping("/planning/month")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PlanningService.Planning month(@RequestParam(required = false) YearMonth month) {
        return planning.month(month);
    }

    @PutMapping("/planning/week")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PlanningService.Planning saveWeek(@Valid @RequestBody WeekRequest req) {
        return planning.saveWeek(req.monday(), req.rows());
    }

    @PutMapping("/planning/month")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PlanningService.Planning saveMonth(@Valid @RequestBody MonthRequest req) {
        return planning.saveMonth(req.month(), req.rows());
    }

    @Operation(summary = "Remplir avec les semaines types (rien n'est enregistré)")
    @PostMapping("/planning/templates")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<PlanningService.Row> templates(@Valid @RequestBody TemplatesRequest req) {
        return planning.fromTemplates(req.from(), req.to(), req.keepExisting());
    }

    @Operation(summary = "Copier la semaine précédente (rien n'est enregistré)")
    @PostMapping("/planning/copy")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<PlanningService.Row> copy(@Valid @RequestBody ProposeRequest req) {
        return planning.copyPrevious(req.monday());
    }

    @Operation(summary = "Remplir le mois en répétant une semaine (rien n'est enregistré)")
    @PostMapping("/planning/month/fill")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PlanningService.Proposal fill(@Valid @RequestBody FillRequest req) {
        return planning.fillMonthFromWeek(req.month(), req.monday(), req.overwrite());
    }

    @Operation(summary = "Planning proposé selon les besoins, contrats, congés, disponibilités et l'équité (rien n'est enregistré)")
    @PostMapping("/planning/propose")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PlanningService.Proposal propose(@Valid @RequestBody ProposeRequest req) {
        return planning.propose(req.monday(), req.constraints());
    }

    @Operation(summary = "Publier la période : mail automatique et lien WhatsApp à chaque salarié concerné")
    @PostMapping("/planning/publish")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PlanningService.PublishResult publish(@Valid @RequestBody PlanningService.PublishRequest req) {
        return planning.publish(req);
    }

    @GetMapping("/planning/requests")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<PlanningService.RequestView> requests() {
        return planning.requests(null);
    }

    @Operation(summary = "Répondre à une demande (le salarié est prévenu : mail, notification, lien WhatsApp)")
    @PostMapping("/planning/requests/{id}/decide")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PlanningService.RequestView decide(@PathVariable UUID id, @Valid @RequestBody PlanningService.RequestDecision req) {
        return planning.decide(id, req);
    }

    // ------------------------------------------------------------------ réglages RH

    @GetMapping("/settings")
    @PreAuthorize("hasAnyAuthority('PERM_hr:manage','PERM_payroll:read')")
    public SettingsView settings() {
        HrSettings s = settings.current();
        return new SettingsView(s.getPlanningNeeds(), s.getOpeningHours(), s.isNotifyEmail(), s.isNotifyWhatsapp(),
                s.getLeaveAlertThreshold(), PlanningService.POSTS, EmployeeService.CONTRACTS);
    }

    @PutMapping("/settings/needs")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<HrSettings.Need> needs(@RequestBody List<HrSettings.Need> needs) {
        return planning.saveNeeds(needs);
    }

    @PutMapping("/settings/opening-hours")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public Map<String, List<String>> openingHours(@RequestBody Map<String, List<String>> hours) {
        return settings.saveOpeningHours(hours).getOpeningHours();
    }

    @Operation(summary = "Canaux de notification du personnel : mail automatique, WhatsApp")
    @PutMapping("/settings/notifications")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public SettingsView notifications(@RequestBody HrSettingsService.NotificationSettings req) {
        settings.saveNotifications(req);
        return settings();
    }
}
