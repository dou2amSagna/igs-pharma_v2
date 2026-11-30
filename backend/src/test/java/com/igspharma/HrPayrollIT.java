package com.igspharma;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.hr.AdvanceService;
import com.igspharma.hr.ContractService;
import com.igspharma.hr.EmployeeService;
import com.igspharma.hr.HrAttendanceService;
import com.igspharma.hr.LeaveService;
import com.igspharma.hr.PayrollService;
import com.igspharma.hr.domain.Schedule;
import com.igspharma.hr.domain.ScheduleRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Congés, avances, épargne, présences, contrats et paie, avec les notifications au personnel. */
class HrPayrollIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired EmployeeService employees;
    @Autowired LeaveService leaves;
    @Autowired AdvanceService advances;
    @Autowired PayrollService payroll;
    @Autowired HrAttendanceService attendance;
    @Autowired ContractService contracts;
    @Autowired ScheduleRepository schedules;
    @Autowired JdbcTemplate jdbc;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T as(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false, TenantContext.ActorType.SYSTEM,
                null, "Paie test"), action);
    }

    private UUID employee(String first, long salary, LocalDate hire, long savings, String phone) {
        return as(() -> employees.save(null, new EmployeeService.EmployeeData(null, first, "Paie", null, null, null, null, null,
                phone, first.toLowerCase() + "@example.sn", null, null, "Vendeur", null, null, null, null, null, false, hire, null,
                "CDI", null, salary, null, 0L, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                savings, BigDecimal.valueOf(40), List.of("Officine"), Map.of(), null, true, true, null), true).id());
    }

    private long emails(String type) {
        return as(() -> jdbc.queryForObject("select count(*) from email_outbox where message_type = ?", Long.class, type));
    }

    @Test
    void leavesAreCountedApprovedAndNotified() {
        String k = String.valueOf(System.nanoTime() % 100000);
        UUID id = employee("Conge" + k, 150_000, LocalDate.now().minusMonths(12), 0, "77 200 00 01");
        // une semaine du lundi au dimanche : 6 jours ouvrables (sans férié)
        LocalDate mon = LocalDate.of(2027, 10, 11);
        mon = mon.minusDays(mon.getDayOfWeek().getValue() - 1);
        LocalDate monday = mon;
        as(() -> {
            Schedule s = new Schedule();
            s.setId(UUID.randomUUID());
            s.setEmployeeId(id);
            s.setDate(monday.plusDays(1));
            s.setStartTime(LocalTime.of(8, 0));
            s.setEndTime(LocalTime.of(14, 0));
            return schedules.save(s);
        });
        long before = emails("LEAVE_APPROVED");
        var r = as(() -> leaves.request(new LeaveService.LeaveRequest(id, "Congé payé", monday, monday.plusDays(6), "Repos", true, false), false));
        assertThat(r.needForce()).isFalse();
        assertThat(r.days()).isEqualByComparingTo("6");
        assertThat(r.removed()).isEqualTo(1);
        assertThat(r.delivery().emailQueued()).isTrue();
        assertThat(r.delivery().whatsappUrl()).startsWith("https://wa.me/221772000001?text=");
        assertThat(emails("LEAVE_APPROVED")).isEqualTo(before + 1);
        // chevauchement refusé ; au-delà du solde : confirmation demandée
        assertThatThrownBy(() -> as(() -> leaves.request(new LeaveService.LeaveRequest(id, "Maladie", monday.plusDays(2), monday.plusDays(3), null, true, false), false)))
                .isInstanceOf(ApiException.class);
        var big = as(() -> leaves.request(new LeaveService.LeaveRequest(id, "Congé payé", monday.plusWeeks(2), monday.plusWeeks(8), null, true, false), false));
        assertThat(big.needForce()).isTrue();
        // demande puis refus, notifiée
        var pending = as(() -> leaves.request(new LeaveService.LeaveRequest(id, "Congé sans solde", monday.plusWeeks(10), monday.plusWeeks(10).plusDays(1), null, false, false), false));
        assertThat(pending.leave().status()).isEqualTo("PENDING");
        long refused = emails("LEAVE_REFUSED");
        var dec = as(() -> leaves.decide(pending.leave().id(), new LeaveService.DecideRequest(false, "Période chargée", false)));
        assertThat(dec.leave().status()).isEqualTo("REFUSED");
        assertThat(emails("LEAVE_REFUSED")).isEqualTo(refused + 1);
        assertThat(as(() -> leaves.workingDays(monday, monday.plusDays(6)))).isEqualTo(6);
    }

    @Test
    void payrollFromAdvanceToPaymentAndDeclarations() {
        String k = String.valueOf(System.nanoTime() % 100000);
        UUID id = employee("Salaire" + k, 100_000, null, 5_000, "77 300 00 01");
        String period = (2050 + Math.abs(k.hashCode()) % 49) + "-" + String.format("%02d", 1 + Math.abs(k.hashCode()) % 12);
        LocalDate inMonth = LocalDate.parse(period + "-10");
        // avance versée hors caisse, retenue sur le bulletin
        long paidMails = emails("ADVANCE_PAID");
        var adv = as(() -> advances.request(new AdvanceService.AdvanceRequest(id, 20_000, "Urgence", true, "OTHER", inMonth), false));
        assertThat(adv.advance().status()).isEqualTo("PAID");
        assertThat(emails("ADVANCE_PAID")).isEqualTo(paidMails + 1);

        var run = as(() -> payroll.create(new PayrollService.RunCreate(period)));
        var detail = as(() -> payroll.get(run.id()));
        var slip = detail.slips().stream().filter(s -> s.employeeId().equals(id)).findFirst().orElseThrow();
        assertThat(slip.gross()).isEqualTo(100_000);
        assertThat(slip.net()).isEqualTo(87_500);
        assertThat(slip.netToPay()).isEqualTo(87_500 - 20_000 - 5_000);
        // élément variable : prime imposable
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("bonus", 10_000);
        vars.put("bonusLabel", "Prime de fin d'année");
        var updated = as(() -> payroll.updateSlip(slip.id(), vars));
        assertThat(updated.gross()).isEqualTo(110_000);

        long slipMails = emails("PAYSLIP_AVAILABLE");
        var validated = as(() -> payroll.validate(run.id()));
        assertThat(validated.deliveries()).anyMatch(d -> d.employeeId().equals(id) && d.emailQueued()
                && d.whatsappUrl().startsWith("https://wa.me/221773000001?text="));
        assertThat(emails("PAYSLIP_AVAILABLE")).isGreaterThan(slipMails);
        assertThat(as(() -> advances.savingsBalance(id))).isEqualTo(5_000);
        assertThatThrownBy(() -> as(() -> payroll.updateSlip(slip.id(), vars))).isInstanceOf(ApiException.class);
        assertThat(as(() -> payroll.slipsOf(id))).anyMatch(s -> s.period().equals(period));

        long salaryMails = emails("SALARY_PAID");
        var paid = as(() -> payroll.pay(run.id(), new PayrollService.PayRequest(List.of(slip.id()), "OTHER", inMonth.plusDays(20), "VIR-1")));
        assertThat(paid.count()).isEqualTo(1);
        assertThat(emails("SALARY_PAID")).isEqualTo(salaryMails + 1);
        assertThat(as(() -> payroll.get(run.id())).slips().stream().filter(s -> s.id().equals(slip.id())).findFirst().orElseThrow().paidStatus())
                .isEqualTo("Payé");

        var decl = as(() -> payroll.declarations(run.id()));
        assertThat(decl.totals().get("ir")).isGreaterThan(0L);
        assertThat(decl.vrs()).anyMatch(l -> l.line() == 120);
        // réouverture impossible tant qu'un paiement existe
        assertThatThrownBy(() -> as(() -> {
            payroll.reopen(run.id(), "Correction");
            return null;
        })).isInstanceOf(ApiException.class);
    }

    @Test
    void manualPunchesAndContractChecks() {
        String k = String.valueOf(System.nanoTime() % 100000);
        UUID id = employee("Pointage" + k, 120_000, LocalDate.of(2026, 1, 5), 0, null);
        LocalDate day = LocalDate.of(2026, 2, 10);
        as(() -> {
            attendance.add(new HrAttendanceService.ManualPunch(id, LocalDateTime.of(day, LocalTime.of(8, 5)), "in", "Badge oublié"));
            attendance.add(new HrAttendanceService.ManualPunch(id, LocalDateTime.of(day, LocalTime.of(14, 0)), "out", "Badge oublié"));
            return null;
        });
        var att = as(() -> attendance.attendance(day, day, id, false));
        assertThat(att.rows().get(0).minutes()).isEqualTo(355);
        // CDD sans motif et trop long : bloqué ; CDD correct enregistré et la fiche suit
        Map<String, Object> bad = new LinkedHashMap<>(Map.of("EmployeeID", id.toString(), "Type", "CDD", "StartDate", "2026-03-01",
                "EndDate", "2028-06-30", "Position", "Vendeur", "BaseSalary", 120000));
        var chk = as(() -> contracts.check(bad, null));
        assertThat(chk.errors()).anyMatch(e -> e.contains("deux ans")).anyMatch(e -> e.contains("motif"));
        Map<String, Object> ok = new LinkedHashMap<>(bad);
        ok.put("EndDate", "2026-08-31");
        ok.put("Motive", "Surcroît temporaire d'activité");
        var saved = as(() -> contracts.save(ok, true));
        assertThat(saved.contractId()).isNotNull();
        assertThat(as(() -> employees.load(id)).getContractType()).isEqualTo("CDD");
        assertThat(as(() -> contracts.of(id))).hasSize(1);
    }
}
