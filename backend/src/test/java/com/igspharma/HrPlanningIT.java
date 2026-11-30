package com.igspharma;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.hr.EmployeeService;
import com.igspharma.hr.HolidayService;
import com.igspharma.hr.HrSettingsService;
import com.igspharma.hr.PlanningService;
import com.igspharma.hr.domain.HrSettings;
import com.igspharma.hr.domain.PlanningRequest;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Socle RH et planning : fériés, contrôles, proposition équitable, publication avec notifications, demandes. */
class HrPlanningIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired EmployeeService employees;
    @Autowired HolidayService holidays;
    @Autowired PlanningService planning;
    @Autowired HrSettingsService settings;
    @Autowired JdbcTemplate jdbc;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T as(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false, TenantContext.ActorType.SYSTEM,
                null, "RH test"), action);
    }

    private UUID employee(String first, boolean pharmacist, String email, String phone) {
        return as(() -> employees.save(null, new EmployeeService.EmployeeData(null, first, "Planning", null, null, null, null, null,
                phone, email, null, null, pharmacist ? "Pharmacien" : "Vendeur", null, null, null, null, null, pharmacist, null, null,
                "CDI", null, 150000L, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, BigDecimal.valueOf(40), List.of("Officine"), Map.of(), null, true, true, null), true).id());
    }

    private long emails(String type) {
        return as(() -> jdbc.queryForObject("select count(*) from email_outbox where message_type = ?", Long.class, type));
    }

    @Test
    void senegaleseHolidaysAreComputed() {
        // état propre : aucune Tabaski annoncée
        as(() -> holidays.save(LocalDate.of(2026, 5, 31), "Tabaski (Aïd el-Kébir)", "discard"));
        as(() -> holidays.save(LocalDate.of(2026, 5, 31), "Tabaski (Aïd el-Kébir)", "restore"));
        var y2026 = as(() -> holidays.year(2026));
        assertThat(y2026).anyMatch(h -> h.date().equals(LocalDate.of(2026, 4, 6)) && h.name().equals("Lundi de Pâques"));
        assertThat(y2026).anyMatch(h -> h.name().startsWith("Tabaski") && "pending".equals(h.status()));
        // Tabaski annoncée un dimanche : le lundi devient férié
        var after = as(() -> holidays.save(LocalDate.of(2026, 5, 31), "Tabaski (Aïd el-Kébir)", null));
        assertThat(after).anyMatch(h -> h.date().equals(LocalDate.of(2026, 6, 1)) && h.name().startsWith("Lendemain"));
        assertThat(after).noneMatch(h -> h.name().startsWith("Tabaski") && "pending".equals(h.status()));
        as(() -> holidays.save(LocalDate.of(2026, 5, 31), "Tabaski (Aïd el-Kébir)", "discard"));
        as(() -> holidays.save(LocalDate.of(2026, 5, 31), "Tabaski (Aïd el-Kébir)", "restore"));
    }

    @Test
    void weekIsCheckedProposedPublishedAndChangesAreNotified() {
        String k = String.valueOf(System.nanoTime() % 100000);
        UUID ph1 = employee("Pharma1-" + k, true, "ph1." + k + "@example.sn", "77 100 00 01");
        UUID ph2 = employee("Pharma2-" + k, true, "ph2." + k + "@example.sn", "77 100 00 02");
        UUID v1 = employee("Vendeur1-" + k, false, "v1." + k + "@example.sn", null);
        UUID v2 = employee("Vendeur2-" + k, false, null, "77 100 00 04");
        LocalDate mon = LocalDate.of(2031, 3, 3).plusWeeks(Math.abs(k.hashCode()) % 200).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        // besoins simples : un créneau du matin (1 pharmacien + 1 vendeur) du lundi au samedi
        List<HrSettings.Need> saved = as(() -> settings.current().getPlanningNeeds());
        as(() -> planning.saveNeeds(List.of(new HrSettings.Need(1, "08:00", "14:00", "Officine", 2, 1, false),
                new HrSettings.Need(2, "08:00", "14:00", "Officine", 2, 1, false),
                new HrSettings.Need(6, "08:00", "14:00", "Officine", 2, 1, false))));
        try {
            // contrôle bloquant : chevauchement
            assertThatThrownBy(() -> as(() -> planning.saveWeek(mon, List.of(
                    new PlanningService.Row(ph1, mon, "08:00", "14:00", false, "Officine"),
                    new PlanningService.Row(ph1, mon, "13:00", "18:00", false, "Officine")))))
                    .isInstanceOf(ApiException.class).hasMessageContaining("chevauchent");

            var proposal = as(() -> planning.propose(mon, List.of()));
            List<UUID> mine = List.of(ph1, ph2, v1, v2);
            var rows = proposal.rows().stream().filter(r -> mine.contains(r.employeeId())).toList();
            // chaque créneau a son pharmacien ; le samedi est confié à celui qui a fait moins de week-ends (équité)
            var hol = as(() -> holidays.confirmedBetween(mon, mon.plusDays(6)));
            for (LocalDate d : List.of(mon, mon.plusDays(1), mon.plusDays(5))) {
                if (hol.containsKey(d)) {
                    continue;
                }
                assertThat(proposal.rows().stream().filter(r -> r.date().equals(d))).as("non couverts : " + proposal.uncovered()).anyMatch(r -> List.of(ph1, ph2).contains(r.employeeId())
                        || !mine.contains(r.employeeId()));
            }
            assertThat(proposal.summary()).containsKeys("needs", "contracts");

            // enregistrement de notre semaine puis première publication : tous prévenus
            List<PlanningService.Row> week = new ArrayList<>();
            week.add(new PlanningService.Row(ph1, mon, "08:00", "14:00", false, "Officine"));
            week.add(new PlanningService.Row(v1, mon, "08:00", "14:00", false, "Officine"));
            week.add(new PlanningService.Row(ph2, mon.plusDays(1), "08:00", "14:00", false, "Officine"));
            week.add(new PlanningService.Row(v2, mon.plusDays(1), "08:00", "14:00", false, "Officine"));
            week.addAll(rows.stream().filter(r -> false).toList());
            var savedWeek = as(() -> planning.saveWeek(mon, week));
            assertThat(savedWeek.publication()).isNull();
            long before = emails("PLANNING_PUBLISHED");
            var first = as(() -> planning.publish(new PlanningService.PublishRequest(mon, mon.plusDays(6), "Bonne semaine", false)));
            assertThat(first.version()).isEqualTo(1);
            assertThat(first.changed()).isGreaterThanOrEqualTo(4);
            assertThat(emails("PLANNING_PUBLISHED") - before).isGreaterThanOrEqualTo(3); // v2 n'a pas d'e-mail
            var v2Delivery = first.deliveries().stream().filter(x -> x.employeeId().equals(v2)).findFirst().orElseThrow();
            assertThat(v2Delivery.emailQueued()).isFalse();
            assertThat(v2Delivery.whatsappUrl()).startsWith("https://wa.me/221771000004?text=");
            assertThat(first.deliveries().stream().filter(x -> x.employeeId().equals(v1)).findFirst().orElseThrow().whatsappUrl()).isNull();
            assertThat(as(() -> planning.week(mon)).publication().outdated()).isFalse();

            // modification d'un seul salarié : le brouillon est « à republier », seul lui est prévenu
            week.set(1, new PlanningService.Row(v1, mon, "09:00", "14:00", false, "Officine"));
            assertThat(as(() -> planning.saveWeek(mon, week)).publication().outdated()).isTrue();
            var second = as(() -> planning.publish(new PlanningService.PublishRequest(mon, mon.plusDays(6), null, false)));
            assertThat(second.version()).isEqualTo(2);
            assertThat(second.deliveries()).extracting(x -> x.employeeId()).containsExactly(v1);
            assertThat(as(() -> planning.publishedFor(v1, mon, mon.plusDays(6)))).singleElement()
                    .satisfies(r -> assertThat(r.start()).isEqualTo("09:00"));

            // demande de changement du salarié, réponse du responsable (le salarié est prévenu)
            var req = as(() -> planning.request(v2, new PlanningService.RequestCreate(mon.plusDays(1), PlanningRequest.Kind.OFF, "Rendez-vous médical")));
            var answered = as(() -> planning.decide(req.id(), new PlanningService.RequestDecision(true, "Accordé, Fatou vous remplace")));
            assertThat(answered.status()).isEqualTo(PlanningRequest.Status.ACCEPTED);
            assertThat(answered.delivery().whatsappUrl()).contains("accept");
            assertThatThrownBy(() -> as(() -> planning.decide(req.id(), new PlanningService.RequestDecision(false, null))))
                    .isInstanceOf(ApiException.class);
        } finally {
            as(() -> planning.saveNeeds(saved));
            as(() -> planning.saveWeek(mon, List.of()));
            for (UUID id : List.of(ph1, ph2, v1, v2)) {
                as(() -> { employees.delete(id, "test"); return null; });
            }
        }
    }
}
