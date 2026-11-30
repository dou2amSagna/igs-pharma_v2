package com.igspharma.hr.web;

import com.igspharma.hr.AdvanceService;
import com.igspharma.hr.ContractService;
import com.igspharma.hr.HrAttendanceService;
import com.igspharma.hr.HrDashboardService;
import com.igspharma.hr.HrNotifier;
import com.igspharma.hr.LeaveService;
import com.igspharma.hr.PayrollEngine;
import com.igspharma.hr.PayrollParams;
import com.igspharma.hr.PayrollService;
import com.igspharma.hr.domain.Employee;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Espace RH, lots 3 et 4 : congés, présences, contrats, avances, épargne, paie, déclarations, tableau de bord. */
@RestController
@RequestMapping("/api/v1/hr")
@RequiredArgsConstructor
@Tag(name = "Espace RH : congés et paie", description = "Congés, présences, contrats, avances, épargne, paie du Sénégal")
@SecurityRequirement(name = "bearer")
public class HrPayController {

    private static final String HR = "hasAuthority('PERM_hr:manage')";
    private static final String PAY_READ = "hasAnyAuthority('PERM_payroll:read','PERM_payroll:manage')";
    private static final String PAY = "hasAuthority('PERM_payroll:manage')";

    public record ReasonRequest(String reason) {
    }

    public record NoteRequest(String note) {
    }

    public record ThresholdRequest(int threshold) {
    }

    public record StatusRequest(@NotBlank String status, LocalDate date, String ref, String reason) {
    }

    public record ExtendRequest(String kind, LocalDate endDate, LocalDate startDate, String reason) {
    }

    public record CheckRequest(Map<String, Object> contract, Map<String, Object> employee) {
    }

    public record SimulateRequest(Long baseSalary, Long sursalaire, Long transportAllowance, Long housingAllowance,
                                  List<Employee.Allowance> otherAllowances, String maritalStatus, Integer children,
                                  Boolean spouseWorks, BigDecimal parts, Boolean isCadre, Boolean ipmMember,
                                  LocalDate hireDate, String contractType, String period, Map<String, Object> vars) {
    }

    private final LeaveService leaves;
    private final AdvanceService advances;
    private final PayrollService payroll;
    private final PayrollParams params;
    private final HrAttendanceService attendance;
    private final ContractService contracts;
    private final HrDashboardService dashboard;

    private static boolean payrollAccess() {
        return CurrentUser.permissions().contains("payroll:read") || CurrentUser.permissions().contains("payroll:manage");
    }

    // ------------------------------------------------------------------ tableau de bord

    @Operation(summary = "Tableau de bord RH (masse salariale si droit paie)")
    @GetMapping("/dashboard")
    @PreAuthorize("hasAnyAuthority('PERM_hr:manage','PERM_payroll:read','PERM_payroll:manage')")
    public Map<String, Object> dashboard() {
        return dashboard.dashboard(payrollAccess());
    }

    // ------------------------------------------------------------------ congés

    @GetMapping("/leaves")
    @PreAuthorize(HR)
    public List<LeaveService.LeaveView> leaves(@RequestParam(required = false) UUID employeeId) {
        return leaves.list(employeeId);
    }

    @Operation(summary = "Enregistrer un congé ou une absence (accordé tout de suite par défaut, salarié prévenu)")
    @PostMapping("/leaves")
    @PreAuthorize(HR)
    public LeaveService.LeaveResult recordLeave(@Valid @RequestBody LeaveService.LeaveRequest req) {
        return leaves.request(req, false);
    }

    @Operation(summary = "Accorder ou refuser une demande (salarié prévenu par mail, lien WhatsApp)")
    @PostMapping("/leaves/{id}/decide")
    @PreAuthorize(HR)
    public LeaveService.LeaveResult decide(@PathVariable UUID id, @Valid @RequestBody LeaveService.DecideRequest req) {
        return leaves.decide(id, req);
    }

    @PostMapping("/leaves/{id}/cancel")
    @PreAuthorize(HR)
    public LeaveService.LeaveView cancelLeave(@PathVariable UUID id, @RequestBody ReasonRequest req) {
        return leaves.cancel(id, req.reason());
    }

    @Operation(summary = "Lien WhatsApp pour prévenir de la décision (rien n'est renvoyé par mail)")
    @GetMapping("/leaves/{id}/whatsapp")
    @PreAuthorize(HR)
    public HrNotifier.Delivery leaveWhatsapp(@PathVariable UUID id) {
        return leaves.whatsapp(id);
    }

    @GetMapping("/leave-balances")
    @PreAuthorize(HR)
    public LeaveService.Balances balances() {
        return leaves.balances();
    }

    @PutMapping("/leave-threshold")
    @PreAuthorize(HR)
    public LeaveService.Balances threshold(@RequestBody ThresholdRequest req) {
        return leaves.setThreshold(req.threshold());
    }

    // ------------------------------------------------------------------ présences

    @Operation(summary = "Présences : planning comparé aux pointages, sur une période")
    @GetMapping("/attendance")
    @PreAuthorize(HR)
    public HrAttendanceService.Attendance attendance(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID employeeId, @RequestParam(defaultValue = "false") boolean onlyFlagged) {
        return attendance.attendance(from, to, employeeId, onlyFlagged);
    }

    @Operation(summary = "Ajouter un pointage oublié (motif obligatoire)")
    @PostMapping("/punches")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(HR)
    public void addPunch(@Valid @RequestBody HrAttendanceService.ManualPunch req) {
        attendance.add(req);
    }

    @PutMapping("/punches/{id}")
    @PreAuthorize(HR)
    public void editPunch(@PathVariable UUID id, @Valid @RequestBody HrAttendanceService.EditPunch req) {
        attendance.edit(id, req);
    }

    @PostMapping("/punches/{id}/delete")
    @PreAuthorize(HR)
    public void voidPunch(@PathVariable UUID id, @RequestBody ReasonRequest req) {
        attendance.voidPunch(id, req.reason());
    }

    @PostMapping("/punches/{id}/verify")
    @PreAuthorize(HR)
    public void verifyPunch(@PathVariable UUID id) {
        attendance.verify(id);
    }

    // ------------------------------------------------------------------ contrats

    @GetMapping("/contracts/options")
    @PreAuthorize(HR)
    public Map<String, Object> contractOptions() {
        return contracts.options();
    }

    @Operation(summary = "Contrôles légaux d'un contrat avant enregistrement (Code du travail 2026)")
    @PostMapping("/contracts/check")
    @PreAuthorize(HR)
    public ContractService.Check checkContract(@RequestBody CheckRequest req) {
        return contracts.check(req.contract() == null ? Map.of() : req.contract(), req.employee());
    }

    @PostMapping("/contracts")
    @PreAuthorize(HR)
    public ContractService.SaveResult saveContract(@RequestBody Map<String, Object> req) {
        return contracts.save(req, CurrentUser.permissions().contains("hr:manage"));
    }

    @GetMapping("/employees/{id}/contracts")
    @PreAuthorize(HR)
    public List<Map<String, Object>> employeeContracts(@PathVariable UUID id) {
        return contracts.of(id);
    }

    @PostMapping("/contracts/{id}/status")
    @PreAuthorize(HR)
    public Map<String, Object> contractStatus(@PathVariable UUID id, @Valid @RequestBody StatusRequest req) {
        return contracts.setStatus(id, req.status(), req.date(), req.ref(), req.reason());
    }

    @PostMapping("/contracts/{id}/extend")
    @PreAuthorize(HR)
    public ContractService.SaveResult extend(@PathVariable UUID id, @RequestBody ExtendRequest req) {
        return contracts.extend(id, req.kind(), req.endDate(), req.startDate(), req.reason());
    }

    @GetMapping("/contracts/{id}/document")
    @PreAuthorize(HR)
    public Map<String, Object> contractDocument(@PathVariable UUID id) {
        return contracts.document(id);
    }

    @Operation(summary = "Données du certificat de travail")
    @GetMapping("/employees/{id}/certificate")
    @PreAuthorize(HR)
    public Map<String, Object> certificate(@PathVariable UUID id) {
        return contracts.certificate(id);
    }

    // ------------------------------------------------------------------ avances et épargne

    @GetMapping("/advances")
    @PreAuthorize(PAY_READ)
    public List<AdvanceService.AdvanceView> advances() {
        return advances.list(null);
    }

    @Operation(summary = "Saisir (et verser) une avance ; le salarié est prévenu du versement")
    @PostMapping("/advances")
    @PreAuthorize(PAY)
    public AdvanceService.AdvanceResult newAdvance(@Valid @RequestBody AdvanceService.AdvanceRequest req) {
        return advances.request(req, false);
    }

    @PostMapping("/advances/{id}/pay")
    @PreAuthorize(PAY)
    public AdvanceService.AdvanceResult payAdvance(@PathVariable UUID id, @RequestBody AdvanceService.PayRequest req) {
        return advances.pay(id, req);
    }

    @PostMapping("/advances/{id}/refuse")
    @PreAuthorize(PAY)
    public AdvanceService.AdvanceResult refuseAdvance(@PathVariable UUID id, @RequestBody NoteRequest req) {
        return advances.refuse(id, req.note());
    }

    @PostMapping("/advances/{id}/cancel")
    @PreAuthorize(PAY)
    public AdvanceService.AdvanceView cancelAdvance(@PathVariable UUID id, @RequestBody ReasonRequest req) {
        return advances.cancel(id, req.reason());
    }

    @GetMapping("/advances/{id}/whatsapp")
    @PreAuthorize(PAY)
    public HrNotifier.Delivery advanceWhatsapp(@PathVariable UUID id) {
        return advances.whatsapp(id);
    }

    @GetMapping("/savings")
    @PreAuthorize(PAY_READ)
    public AdvanceService.Savings savings() {
        return advances.savings();
    }

    @PostMapping("/savings/give")
    @PreAuthorize(PAY)
    public AdvanceService.AdvanceResult giveSavings(@Valid @RequestBody AdvanceService.GiveRequest req) {
        return advances.give(req);
    }

    @PostMapping("/savings/{id}/cancel")
    @PreAuthorize(PAY)
    public void cancelSavings(@PathVariable UUID id, @RequestBody ReasonRequest req) {
        advances.cancelSavings(id, req.reason());
    }

    // ------------------------------------------------------------------ paie

    @GetMapping("/runs")
    @PreAuthorize(PAY_READ)
    public List<PayrollService.RunView> runs() {
        return payroll.list();
    }

    @Operation(summary = "Préparer la paie d'un mois (bulletins calculés d'après les fiches)")
    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(PAY)
    public PayrollService.RunView createRun(@Valid @RequestBody PayrollService.RunCreate req) {
        return payroll.create(req);
    }

    @GetMapping("/runs/{id}")
    @PreAuthorize(PAY_READ)
    public PayrollService.RunDetail run(@PathVariable UUID id) {
        return payroll.get(id);
    }

    @DeleteMapping("/runs/{id}")
    @PreAuthorize(PAY)
    public void deleteRun(@PathVariable UUID id) {
        payroll.delete(id);
    }

    @PostMapping("/runs/{id}/recompute")
    @PreAuthorize(PAY)
    public void recompute(@PathVariable UUID id) {
        payroll.recomputeRun(id);
    }

    @Operation(summary = "Valider la paie : charge en Finances, bulletins disponibles, chaque salarié prévenu")
    @PostMapping("/runs/{id}/validate")
    @PreAuthorize(PAY)
    public PayrollService.Notified validate(@PathVariable UUID id) {
        return payroll.validate(id);
    }

    @PostMapping("/runs/{id}/reopen")
    @PreAuthorize(PAY)
    public void reopen(@PathVariable UUID id, @RequestBody ReasonRequest req) {
        payroll.reopen(id, req.reason());
    }

    @Operation(summary = "Payer les salaires (tous ou une sélection) ; chaque salarié payé est prévenu")
    @PostMapping("/runs/{id}/pay")
    @PreAuthorize(PAY)
    public PayrollService.Notified pay(@PathVariable UUID id, @RequestBody PayrollService.PayRequest req) {
        return payroll.pay(id, req);
    }

    @PostMapping("/runs/{id}/organisms")
    @PreAuthorize(PAY)
    public PayrollService.PaymentView payOrganism(@PathVariable UUID id, @Valid @RequestBody PayrollService.OrganismPayRequest req) {
        return payroll.payOrganism(id, req);
    }

    @PostMapping("/payments/{id}/cancel")
    @PreAuthorize(PAY)
    public void cancelPayment(@PathVariable UUID id, @RequestBody ReasonRequest req) {
        payroll.cancelPayment(id, req.reason());
    }

    @Operation(summary = "Déclarations du mois : cotisations, VRS, BRS")
    @GetMapping("/runs/{id}/declarations")
    @PreAuthorize(PAY_READ)
    public PayrollService.Declarations declarations(@PathVariable UUID id) {
        return payroll.declarations(id);
    }

    @Operation(summary = "Éléments variables d'un bulletin (heures sup., primes, absences, retenues)")
    @PutMapping("/slips/{id}")
    @PreAuthorize(PAY)
    public PayrollService.SlipView updateSlip(@PathVariable UUID id, @RequestBody Map<String, Object> vars) {
        return payroll.updateSlip(id, vars);
    }

    @GetMapping("/slips/{id}")
    @PreAuthorize(PAY_READ)
    public PayrollService.SlipDocument slip(@PathVariable UUID id) {
        return payroll.document(id, null);
    }

    @Operation(summary = "Lien WhatsApp « bulletin disponible » (rien n'est renvoyé par mail)")
    @GetMapping("/slips/{id}/whatsapp")
    @PreAuthorize(PAY)
    public HrNotifier.Delivery slipWhatsapp(@PathVariable UUID id) {
        return payroll.whatsapp(id);
    }

    @GetMapping("/params")
    @PreAuthorize(PAY_READ)
    public Map<String, Object> params() {
        return params.current().map();
    }

    @GetMapping("/params/default")
    @PreAuthorize(PAY_READ)
    public Map<String, Object> defaultParams() {
        return PayrollParams.defaults();
    }

    @PutMapping("/params")
    @PreAuthorize(PAY)
    public Map<String, Object> saveParams(@RequestBody Map<String, Object> p) {
        return params.save(p);
    }

    @Operation(summary = "Simulateur de bulletin (rien n'est enregistré)")
    @PostMapping("/simulate")
    @PreAuthorize(PAY_READ)
    public Map<String, Object> simulate(@RequestBody SimulateRequest r) {
        PayrollEngine.PayEmployee e = new PayrollEngine.PayEmployee(nz(r.baseSalary()), nz(r.sursalaire()), nz(r.transportAllowance()),
                nz(r.housingAllowance()), r.otherAllowances() == null ? List.of() : r.otherAllowances(), 0,
                r.maritalStatus() == null ? "Célibataire" : r.maritalStatus(), r.children() == null ? 0 : r.children(),
                Boolean.TRUE.equals(r.spouseWorks()), r.parts() == null ? 0 : r.parts().doubleValue(), Boolean.TRUE.equals(r.isCadre()),
                !Boolean.FALSE.equals(r.ipmMember()), r.hireDate(), r.contractType() == null ? "CDI" : r.contractType());
        return payroll.simulate(e, r.vars() == null ? Map.of() : r.vars(), r.period());
    }

    private static long nz(Long v) {
        return v == null ? 0 : v;
    }
}
