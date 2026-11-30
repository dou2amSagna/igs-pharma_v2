package com.igspharma.hr;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Moteur de paie du Sénégal : bulletin vérifié à la main avec les paramètres par défaut. */
class PayrollEngineTest {

    private static final PayrollParams.P P = new PayrollParams.P(PayrollParams.merge(null));

    private static PayrollEngine.PayEmployee emp(long base, long transport, String contract, String marital, int children,
                                                 LocalDate hire) {
        return new PayrollEngine.PayEmployee(base, 0, transport, 0, List.of(), 0, marital, children, false, 0, false, true,
                hire, contract);
    }

    @Test
    void singleEmployeeAt100000() {
        Map<String, Object> r = PayrollEngine.compute(emp(100_000, 0, "CDI", "Célibataire", 0, LocalDate.of(2026, 1, 5)),
                Map.of(), P, "2026-11");
        // IPRES 5,6 % / 8,4 % ; CSS 7 % + 1 % sur 63 000 ; IPM 3 % / 3 %
        // IR : 1 200 000 − 30 % = 840 000 → (840 000 − 630 000) × 20 % = 42 000 / an = 3 500 / mois ; TRIMF 4 800 / an = 400
        assertThat(r.get("gross")).isEqualTo(100_000L);
        assertThat(r.get("taxable")).isEqualTo(100_000L);
        assertThat(r.get("employeeSocial")).isEqualTo(8_600L);
        assertThat(r.get("taxes")).isEqualTo(3_900L);
        assertThat(r.get("net")).isEqualTo(87_500L);
        assertThat(r.get("employerCharges")).isEqualTo(19_440L);
        assertThat(r.get("employerCost")).isEqualTo(119_440L);
        @SuppressWarnings("unchecked")
        Map<String, Object> d = (Map<String, Object>) r.get("detail");
        assertThat(d.get("ir")).isEqualTo(3_500L);
        assertThat(d.get("trimf")).isEqualTo(400L);
        assertThat(d.get("cfce")).isEqualTo(3_000L);
    }

    @Test
    void familyPartsReduceIncomeTaxAndTransportIsPartlyExempt() {
        var single = PayrollEngine.compute(emp(400_000, 30_000, "CDI", "Célibataire", 0, null), Map.of(), P, "2026-11");
        var family = PayrollEngine.compute(emp(400_000, 30_000, "CDI", "Marié(e)", 2, null), Map.of(), P, "2026-11");
        assertThat(PayrollEngine.fiscalParts(emp(0, 0, "CDI", "Marié(e)", 2, null))).isEqualTo(3.0);
        assertThat(((Map<?, ?>) family.get("detail")).get("ir")).isNotNull();
        assertThat((Long) ((Map<?, ?>) family.get("detail")).get("ir")).isLessThan((Long) ((Map<?, ?>) single.get("detail")).get("ir"));
        // 30 000 de transport dont 26 000 non imposables
        assertThat(single.get("taxable")).isEqualTo(404_000L);
        assertThat(single.get("gross")).isEqualTo(430_000L);
    }

    @Test
    void seniorityAbsenceAdvanceAndProrata() {
        var r = PayrollEngine.compute(emp(130_000, 0, "CDI", "Célibataire", 0, LocalDate.of(2020, 3, 1)),
                Map.of("absenceDays", 2, "advance", 20_000, "prorata", 1), P, "2026-11");
        // 6 ans d'ancienneté : 2 % + 4 × 1 % = 6 % ; 2 jours non payés = 130 000 / 26 × 2 = 10 000
        assertThat(r.get("gross")).isEqualTo(130_000L - 10_000L + 7_800L);
        assertThat(r.get("deductions")).isEqualTo(20_000L);
        assertThat((Long) r.get("netToPay")).isEqualTo((Long) r.get("net") - 20_000L);
        var half = PayrollEngine.compute(emp(130_000, 0, "CDI", "Célibataire", 0, null), Map.of("prorata", 0.5), P, "2026-11");
        assertThat(half.get("gross")).isEqualTo(65_000L);
    }

    @Test
    void internAndContractorHaveNoContributions() {
        var intern = PayrollEngine.compute(emp(80_000, 0, "Stage", "Célibataire", 0, null), Map.of(), P, "2026-11");
        assertThat(intern.get("employeeSocial")).isEqualTo(0L);
        assertThat(intern.get("netToPay")).isEqualTo(80_000L);
        var presta = PayrollEngine.compute(emp(200_000, 0, "Contrat de prestation", null, 0, null), Map.of(), P, "2026-11");
        assertThat(((Map<?, ?>) presta.get("detail")).get("brs")).isEqualTo(10_000L);
        assertThat(presta.get("netToPay")).isEqualTo(190_000L);
    }

    @Test
    void amountsInFrenchWords() {
        assertThat(PayrollEngine.words(162_800)).isEqualTo("cent soixante-deux mille huit cents");
        assertThat(PayrollEngine.words(1_071_080)).isEqualTo("un million soixante et onze mille quatre-vingts");
        assertThat(PayrollEngine.words(200_000)).isEqualTo("deux cent mille");
    }
}
