package com.igspharma.hr;

import com.igspharma.hr.domain.HrSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Paramètres de paie du Sénégal : taux, plafonds et barèmes (valeurs 2025-2026 par défaut, à faire valider par
 * l'expert-comptable). Ce sont des réglages de la pharmacie : ils changent avec les lois de finances et l'IPM.
 */
@Service
@RequiredArgsConstructor
public class PayrollParams {

    private final HrSettingsService settings;

    /** Valeurs par défaut (copie neuve à chaque appel). */
    public static Map<String, Object> defaults() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("smig", 64223);
        p.put("hoursPerMonth", 173.33);
        p.put("ipresRate", rate(5.6, 8.4));
        p.put("ipresCap", 432000);
        p.put("ipresCadreRate", rate(2.4, 3.6));
        p.put("ipresCadreCap", 1296000);
        p.put("cssFamilyRate", 7);
        p.put("cssAtRate", 1);
        p.put("cssCap", 63000);
        p.put("ipmRate", rate(3, 3));
        p.put("ipmCap", 250000);
        p.put("cfceRate", 3);
        p.put("transportExempt", 26000);
        p.put("defaultTransport", 25000);
        p.put("absenceDivisor", 26);
        p.put("brsRate", 5);
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("enabled", false);
        g.put("sundayAgent", 10000);
        g.put("sundayIntern", 5000);
        g.put("night", 10000);
        g.put("nightPurchases", 7000);
        g.put("holiday", 10000);
        g.put("taxable", "NO");
        p.put("guardBonuses", g);
        p.put("contractMinimum", new LinkedHashMap<>());
        p.put("abatementRate", 30);
        p.put("abatementCap", 900000);
        p.put("deductIpresFromIr", false);
        p.put("irBrackets", brackets(new Object[][]{{630000, 0}, {1500000, 20}, {4000000, 30}, {8000000, 35},
                {13500000, 37}, {50000000, 40}, {null, 43}}));
        Map<String, Object> fr = new LinkedHashMap<>();
        fr.put("1", List.of(0, 0, 0));
        fr.put("1.5", List.of(10, 100000, 300000));
        fr.put("2", List.of(15, 200000, 650000));
        fr.put("2.5", List.of(20, 300000, 1100000));
        fr.put("3", List.of(25, 400000, 1650000));
        fr.put("3.5", List.of(30, 500000, 2030000));
        fr.put("4", List.of(35, 600000, 2490000));
        fr.put("4.5", List.of(40, 700000, 2755000));
        fr.put("5", List.of(45, 800000, 3180000));
        p.put("familyReduction", fr);
        p.put("trimf", brackets(new Object[][]{{600000, 900}, {1000000, 3600}, {2000000, 4800}, {7000000, 12000},
                {12000000, 18000}, {null, 36000}}));
        Map<String, Object> ot = new LinkedHashMap<>();
        ot.put("h15", 15);
        ot.put("h40", 40);
        ot.put("h60", 60);
        ot.put("h100", 100);
        p.put("overtime", ot);
        Map<String, Object> sen = new LinkedHashMap<>();
        sen.put("enabled", true);
        sen.put("startYears", 2);
        sen.put("startRate", 2);
        sen.put("stepRate", 1);
        sen.put("maxRate", 25);
        p.put("seniority", sen);
        p.put("leaveDaysPerMonth", 2);
        p.put("rounding", 1);
        return p;
    }

    private static Map<String, Object> rate(double employee, double employer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("employee", employee);
        m.put("employer", employer);
        return m;
    }

    private static List<Object> brackets(Object[][] rows) {
        List<Object> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new ArrayList<>(Arrays.asList(r)));
        }
        return out;
    }

    /** Fusion : les objets (taux, primes…) sont fusionnés clé par clé, le reste remplacé s'il est renseigné. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> merge(Map<String, Object> saved) {
        Map<String, Object> p = defaults();
        if (saved == null) {
            return p;
        }
        saved.forEach((k, v) -> {
            if (v instanceof Map<?, ?> m && p.get(k) instanceof Map<?, ?> base) {
                Map<String, Object> merged = new LinkedHashMap<>((Map<String, Object>) base);
                merged.putAll((Map<String, Object>) m);
                p.put(k, merged);
            } else if (v != null && !"".equals(v)) {
                p.put(k, v);
            }
        });
        return p;
    }

    /** Paramètres en vigueur de la pharmacie. */
    @Transactional(readOnly = true)
    public P current() {
        return new P(merge(settings.current().getPayrollParams()));
    }

    @Transactional
    public Map<String, Object> save(Map<String, Object> params) {
        HrSettings s = settings.current();
        Map<String, Object> clean = merge(params);
        s.setPayrollParams(clean);
        settings.save(s);
        return clean;
    }

    /** Lecture typée des paramètres. */
    public record P(Map<String, Object> map) {

        public double num(String key) {
            return PayrollEngine.n(map.get(key));
        }

        @SuppressWarnings("unchecked")
        public double num(String key, String sub) {
            Object o = map.get(key);
            return o instanceof Map<?, ?> m ? PayrollEngine.n(((Map<String, Object>) m).get(sub)) : 0;
        }

        @SuppressWarnings("unchecked")
        public Map<String, Object> obj(String key) {
            Object o = map.get(key);
            return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        }

        @SuppressWarnings("unchecked")
        public List<List<Object>> rows(String key) {
            Object o = map.get(key);
            return o instanceof List<?> l ? (List<List<Object>>) l : List.of();
        }

        public boolean flag(String key) {
            Object o = map.get(key);
            return Boolean.TRUE.equals(o) || "true".equals(String.valueOf(o)) || "YES".equals(String.valueOf(o));
        }

        public double leaveDaysPerMonth() {
            return num("leaveDaysPerMonth");
        }
    }
}
