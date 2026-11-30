package com.igspharma.hr;

import com.igspharma.hr.domain.Employee;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Moteur de paie du Sénégal : un bulletin à partir de la fiche et des éléments variables du mois. Calcul sans accès à la
 * base (testable seul) ; tous les taux, plafonds et barèmes viennent des {@link PayrollParams}.
 * <p>Ordre : salaire de base (prorata, absences non payées), sursalaire, ancienneté, heures supplémentaires, primes et
 * indemnités ; cotisations IPRES (général, cadres), CSS, IPM ; IR (abattement, barème annuel, réduction pour charges de
 * famille), TRIMF, CFCE ; retenues (avances, crédit du personnel, épargne, autres). Stage : sans cotisations ni impôts ;
 * contrat de prestation : somme brute moins la BRS.</p>
 */
public final class PayrollEngine {

    public static final String PRESTATION = "Contrat de prestation";
    public static final String STAGE = "Stage";

    private PayrollEngine() {
    }

    /** Données de la fiche utiles au calcul. */
    public record PayEmployee(long baseSalary, long sursalaire, long transportAllowance, long housingAllowance,
                              List<Employee.Allowance> otherAllowances, long minCategorySalary, String maritalStatus,
                              int children, boolean spouseWorks, double parts, boolean cadre, boolean ipmMember,
                              LocalDate hireDate, String contractType) {

        public static PayEmployee of(Employee e) {
            return new PayEmployee(e.getBaseSalary(), e.getSursalaire(), e.getTransportAllowance(), e.getHousingAllowance(),
                    e.getOtherAllowances() == null ? List.of() : e.getOtherAllowances(), e.getMinCategorySalary(),
                    e.getMaritalStatus(), e.getChildren(), e.isSpouseWorks(),
                    e.getParts() == null ? 0 : e.getParts().doubleValue(), e.isCadre(), e.isIpmMember(), e.getHireDate(),
                    e.getContractType() == null ? "CDI" : e.getContractType());
        }
    }

    static double n(Object v) {
        if (v == null) {
            return 0;
        }
        if (v instanceof Number num) {
            return Double.isFinite(num.doubleValue()) ? num.doubleValue() : 0;
        }
        try {
            return Double.parseDouble(String.valueOf(v).replace(',', '.').trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static long rd(double v) {
        return Math.round(v);
    }

    private static String pct(double v) {
        BigDecimal b = BigDecimal.valueOf(v).stripTrailingZeros();
        return b.scale() < 0 ? b.setScale(0).toPlainString() : b.toPlainString();
    }

    /** Parts fiscales : 1 seul ; marié 2 (1,5 si le conjoint a des revenus) ; + 0,5 par enfant ; 5 au plus. */
    public static double fiscalParts(PayEmployee e) {
        if (e.parts() >= 1) {
            return Math.min(5, e.parts());
        }
        double p = 1;
        String ms = e.maritalStatus() == null ? "" : e.maritalStatus();
        if (ms.startsWith("Marié")) {
            p = e.spouseWorks() ? 1.5 : 2;
        } else if ((ms.startsWith("Veuf") || ms.startsWith("Divorcé")) && e.children() > 0) {
            p = 1.5;
        }
        p += 0.5 * Math.max(0, e.children());
        return Math.min(5, p);
    }

    /** Impôt annuel par le barème progressif [[plafond|null, taux %], …]. */
    public static double barem(double income, List<List<Object>> brackets) {
        double tax = 0;
        double low = 0;
        for (List<Object> b : brackets) {
            double top = b.get(0) == null ? Double.POSITIVE_INFINITY : n(b.get(0));
            if (income > low) {
                tax += (Math.min(income, top) - low) * n(b.get(1)) / 100;
            }
            if (income <= top) {
                break;
            }
            low = top;
        }
        return tax;
    }

    /** Ancienneté (années révolues, mois d'entrée compté si entrée avant le 16) et taux de la prime. */
    public static double[] seniority(LocalDate hire, String period, Map<String, Object> s) {
        if (s == null || !Boolean.TRUE.equals(s.get("enabled")) && !"true".equals(String.valueOf(s.get("enabled"))) || hire == null) {
            return new double[]{0, 0};
        }
        YearMonth ym = YearMonth.parse(period);
        int months = (ym.getYear() - hire.getYear()) * 12 + (ym.getMonthValue() - hire.getMonthValue());
        if (hire.getDayOfMonth() > 15) {
            months--;
        }
        int years = Math.max(0, months / 12);
        if (years < n(s.get("startYears"))) {
            return new double[]{years, 0};
        }
        return new double[]{years, Math.min(n(s.get("maxRate")), n(s.get("startRate")) + (years - n(s.get("startYears"))) * n(s.get("stepRate")))};
    }

    /** Calcule un bulletin. {@code vars} : prorata, absenceDays, h15…h100, bonus, bonusTaxable, advance, savings, staffCredit, otherDeduction, guardBonuses… */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> compute(PayEmployee emp, Map<String, Object> vars, PayrollParams.P p, String period) {
        Map<String, Object> v = vars == null ? Map.of() : vars;
        List<Map<String, Object>> lines = new ArrayList<>();
        String contract = emp.contractType() == null ? "CDI" : emp.contractType();
        boolean intern = STAGE.equals(contract);
        boolean presta = PRESTATION.equals(contract);
        Object pr = v.get("prorata");
        double pro = pr == null || "".equals(pr) ? 1 : Math.max(0, Math.min(1, n(pr)));
        double absent = Math.max(0, n(v.get("absenceDays")));
        double div = p.num("absenceDivisor") == 0 ? 26 : p.num("absenceDivisor");
        double base0 = emp.baseSalary();
        double monthly = base0 * pro;
        double absAmt = Math.min(monthly, base0 / div * absent);
        double base = monthly - absAmt;
        String proLabel = pro < 1 ? " (" + Math.round(pro * 100) + " % du mois)" : "";
        double advance = n(v.get("advance"));
        double other = n(v.get("otherDeduction"));
        String otherLabel = v.get("otherDeductionLabel") == null || String.valueOf(v.get("otherDeductionLabel")).isBlank()
                ? "Autre retenue" : String.valueOf(v.get("otherDeductionLabel"));
        double savings = n(v.get("savings"));
        double staffCredit = n(v.get("staffCredit"));
        double leaveAcquired = p.leaveDaysPerMonth() * pro;

        if (presta) {
            add(lines, "100", "Prestation du mois" + proLabel, base0, "", base, 0, 0, "gain");
            double brs = base * p.num("brsRate") / 100;
            add(lines, "330", "BRS (retenue à la source)", base, pct(p.num("brsRate")) + " %", 0, brs, 0, "tax");
            if (advance != 0) {
                add(lines, "400", "Avance", 0, "", 0, advance, 0, "deduction");
            }
            if (other != 0) {
                add(lines, "410", otherLabel, 0, "", 0, other, 0, "deduction");
            }
            long ded = rd(advance + other);
            long g = rd(base);
            long b = rd(brs);
            return result(period, contract, 0, lines, g, 0, 0, b, ded, g - b, g - b - ded, 0, g, new ArrayList<>(),
                    detail(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, b, advance, other, 0, 0), 0);
        }
        add(lines, "100", "Salaire de base" + proLabel, base0, pro < 1 ? Math.round(pro * 100) + " %" : "", monthly, 0, 0, "gain");
        if (absAmt != 0) {
            add(lines, "105", "Absence non payée : " + pct(absent) + " j", base0 / div, "÷ " + pct(div), -absAmt, 0, 0, "gain");
        }
        double sur = emp.sursalaire() * pro;
        if (sur != 0) {
            add(lines, "110", "Sursalaire", emp.sursalaire(), "", sur, 0, 0, "gain");
        }
        double[] sen = intern ? new double[]{0, 0} : seniority(emp.hireDate(), period, p.obj("seniority"));
        double senBase = emp.minCategorySalary() > 0 ? emp.minCategorySalary() : base0;
        double senAmt = senBase * pro * sen[1] / 100;
        if (senAmt != 0) {
            add(lines, "120", "Prime d'ancienneté (" + (int) sen[0] + " ans)", senBase * pro, pct(sen[1]) + " %", senAmt, 0, 0, "gain");
        }
        double hpm = p.num("hoursPerMonth") == 0 ? 173.33 : p.num("hoursPerMonth");
        double hourly = base0 / hpm;
        double ot = 0;
        String[][] ots = {{"h15", "Heures sup. +15 %"}, {"h40", "Heures sup. +40 %"}, {"h60", "Heures sup. +60 % (nuit / repos)"},
                {"h100", "Heures sup. +100 % (nuit de repos / férié)"}};
        for (String[] o : ots) {
            double h = n(v.get(o[0]));
            if (h > 0) {
                double rate = hourly * (1 + p.num("overtime", o[0]) / 100);
                double amt = h * rate;
                ot += amt;
                add(lines, "130", o[1] + " : " + pct(h) + " h", hourly, rd(rate) + " /h", amt, 0, 0, "gain");
            }
        }
        double taxable = base + sur + senAmt + ot;
        double gross = taxable;
        if (emp.housingAllowance() != 0) {
            double h = emp.housingAllowance() * pro;
            add(lines, "140", "Indemnité de logement", 0, "", h, 0, 0, "gain");
            taxable += h;
            gross += h;
        }
        for (Employee.Allowance o : emp.otherAllowances()) {
            if (o == null || o.amount() == 0) {
                continue;
            }
            double a = o.amount() * pro;
            add(lines, "150", o.label() == null || o.label().isBlank() ? "Prime" : o.label(), 0, o.taxable() ? "" : "non imposable", a, 0, 0, "gain");
            gross += a;
            if (o.taxable()) {
                taxable += a;
            }
        }
        if (v.get("guardBonuses") instanceof List<?> gb) {
            for (Object x : gb) {
                if (x instanceof Map<?, ?> m && n(m.get("amount")) != 0) {
                    boolean tx = "YES".equals(String.valueOf(m.get("taxable")));
                    double a = n(m.get("amount"));
                    add(lines, "155", m.get("label") == null ? "Prime de garde" : String.valueOf(m.get("label")), 0, tx ? "" : "non imposable", a, 0, 0, "gain");
                    gross += a;
                    if (tx) {
                        taxable += a;
                    }
                }
            }
        }
        double bonus = n(v.get("bonus"));
        if (bonus != 0) {
            boolean tx = !"NO".equals(String.valueOf(v.get("bonusTaxable")));
            Object bl = v.get("bonusLabel");
            add(lines, "160", bl == null || String.valueOf(bl).isBlank() ? "Prime exceptionnelle" : String.valueOf(bl), 0, tx ? "" : "non imposable", bonus, 0, 0, "gain");
            gross += bonus;
            if (tx) {
                taxable += bonus;
            }
        }
        double transport = emp.transportAllowance() * pro;
        if (transport != 0) {
            double exempt = Math.min(transport, p.num("transportExempt"));
            add(lines, "170", "Indemnité de transport", 0, exempt < transport ? rd(exempt) + " non imposable" : "non imposable", transport, 0, 0, "gain");
            gross += transport;
            taxable += transport - exempt;
        }
        long taxableR = rd(taxable);
        long grossR = rd(gross);

        if (intern) {
            deductions(lines, advance, staffCredit, savings, other, otherLabel);
            long ded = rd(advance + staffCredit + savings + other);
            return result(period, contract, 0, lines, grossR, 0, 0, 0, ded, grossR, grossR - ded, 0, grossR, new ArrayList<>(),
                    detail(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, advance, other, savings, staffCredit), leaveAcquired);
        }
        // cotisations sociales
        double ipBase = Math.min(taxableR, p.num("ipresCap"));
        double ipE = ipBase * p.num("ipresRate", "employee") / 100;
        double ipR = ipBase * p.num("ipresRate", "employer") / 100;
        add(lines, "200", "IPRES régime général", ipBase, pct(p.num("ipresRate", "employee")) + " % / " + pct(p.num("ipresRate", "employer")) + " %", 0, ipE, ipR, "social");
        double icE = 0;
        double icR = 0;
        if (emp.cadre()) {
            double b = Math.min(taxableR, p.num("ipresCadreCap"));
            icE = b * p.num("ipresCadreRate", "employee") / 100;
            icR = b * p.num("ipresCadreRate", "employer") / 100;
            add(lines, "210", "IPRES régime cadre", b, pct(p.num("ipresCadreRate", "employee")) + " % / " + pct(p.num("ipresCadreRate", "employer")) + " %", 0, icE, icR, "social");
        }
        double cssBase = Math.min(taxableR, p.num("cssCap"));
        double cssF = cssBase * p.num("cssFamilyRate") / 100;
        double cssA = cssBase * p.num("cssAtRate") / 100;
        add(lines, "220", "CSS prestations familiales", cssBase, "- / " + pct(p.num("cssFamilyRate")) + " %", 0, 0, cssF, "social");
        add(lines, "230", "CSS accidents du travail", cssBase, "- / " + pct(p.num("cssAtRate")) + " %", 0, 0, cssA, "social");
        double ipmE = 0;
        double ipmR = 0;
        if (emp.ipmMember()) {
            double b = Math.min(taxableR, p.num("ipmCap"));
            ipmE = b * p.num("ipmRate", "employee") / 100;
            ipmR = b * p.num("ipmRate", "employer") / 100;
            add(lines, "240", "IPM (maladie)", b, pct(p.num("ipmRate", "employee")) + " % / " + pct(p.num("ipmRate", "employer")) + " %", 0, ipmE, ipmR, "social");
        }
        // impôts
        double parts = fiscalParts(emp);
        double annual = taxableR * 12.0 - (p.flag("deductIpresFromIr") ? (ipE + icE) * 12 : 0);
        double abat = Math.min(annual * p.num("abatementRate") / 100, p.num("abatementCap"));
        double rni = Math.max(0, annual - abat);
        double irGross = barem(rni, p.rows("irBrackets"));
        Object frRaw = p.obj("familyReduction").get(pct(parts));
        List<Object> fr = frRaw instanceof List<?> l ? (List<Object>) l : List.of(0, 0, 0);
        double red = n(fr.get(0)) != 0 ? Math.min(irGross, Math.max(n(fr.get(1)), Math.min(n(fr.get(2)), irGross * n(fr.get(0)) / 100))) : 0;
        double ir = Math.max(0, irGross - red) / 12;
        add(lines, "300", "Impôt sur le revenu (" + pct(parts) + " part" + (parts > 1 ? "s" : "") + ")", rni / 12,
                red != 0 ? "réduction famille " + rd(red / 12) : "", 0, ir, 0, "tax");
        double trimfY = 0;
        for (List<Object> t : p.rows("trimf")) {
            if (t.get(0) == null || taxableR * 12.0 <= n(t.get(0))) {
                trimfY = n(t.get(1));
                break;
            }
        }
        double trimf = trimfY / 12;
        add(lines, "310", "TRIMF", taxableR, "", 0, trimf, 0, "tax");
        double cfce = taxableR * p.num("cfceRate") / 100;
        add(lines, "320", "CFCE (contribution employeur)", taxableR, "- / " + pct(p.num("cfceRate")) + " %", 0, 0, cfce, "tax");
        deductions(lines, advance, staffCredit, savings, other, otherLabel);

        long employeeSocial = sum(lines, "retenue", "social");
        long taxes = sum(lines, "retenue", "tax");
        long deductions = sum(lines, "retenue", "deduction");
        long employerCharges = sum(lines, "employer", null);
        long net = grossR - employeeSocial - taxes;
        List<String> warnings = new ArrayList<>();
        double cmin = n(p.obj("contractMinimum").get(contract));
        if (cmin > 0 && base0 < cmin) {
            warnings.add("Salaire sous le minimum de la pharmacie pour un " + contract + " (" + rd(cmin) + ").");
        }
        if (base0 > 0 && base0 < p.num("smig")) {
            warnings.add("Salaire de base inférieur au SMIG paramétré (" + rd(p.num("smig")) + ").");
        }
        if (net - deductions < 0) {
            warnings.add("Les retenues dépassent le salaire net.");
        }
        return result(period, contract, parts, lines, grossR, taxableR, employeeSocial, taxes, deductions, net, net - deductions,
                employerCharges, grossR + employerCharges, warnings,
                detail(ipE, ipR, icE, icR, cssF, cssA, ipmE, ipmR, ir, trimf, cfce, 0, advance, other, savings, staffCredit), leaveAcquired);
    }

    private static void deductions(List<Map<String, Object>> lines, double advance, double staffCredit, double savings,
                                   double other, String otherLabel) {
        if (advance != 0) {
            add(lines, "400", "Avance / acompte sur salaire", 0, "", 0, advance, 0, "deduction");
        }
        if (staffCredit != 0) {
            add(lines, "405", "Retenue crédit personnel (achats à la pharmacie)", 0, "", 0, staffCredit, 0, "deduction");
        }
        if (savings != 0) {
            add(lines, "420", "Épargne du mois", 0, "", 0, savings, 0, "deduction");
        }
        if (other != 0) {
            add(lines, "410", otherLabel, 0, "", 0, other, 0, "deduction");
        }
    }

    private static void add(List<Map<String, Object>> lines, String code, String label, double base, String rate, double gain,
                            double retenue, double employer, String kind) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("code", code);
        l.put("label", label);
        l.put("base", rd(base));
        l.put("rate", rate);
        l.put("gain", rd(gain));
        l.put("retenue", rd(retenue));
        l.put("employer", rd(employer));
        l.put("kind", kind);
        lines.add(l);
    }

    private static long sum(List<Map<String, Object>> lines, String key, String kind) {
        double s = 0;
        for (Map<String, Object> l : lines) {
            if (kind == null || kind.equals(l.get("kind"))) {
                s += n(l.get(key));
            }
        }
        return rd(s);
    }

    private static Map<String, Object> detail(double ipE, double ipR, double icE, double icR, double cssF, double cssA,
                                              double ipmE, double ipmR, double ir, double trimf, double cfce, double brs,
                                              double advance, double other, double savings, double staffCredit) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("ipresE", rd(ipE));
        d.put("ipresR", rd(ipR));
        d.put("cadreE", rd(icE));
        d.put("cadreR", rd(icR));
        d.put("cssF", rd(cssF));
        d.put("cssA", rd(cssA));
        d.put("ipmE", rd(ipmE));
        d.put("ipmR", rd(ipmR));
        d.put("ir", rd(ir));
        d.put("trimf", rd(trimf));
        d.put("cfce", rd(cfce));
        d.put("brs", rd(brs));
        d.put("advance", rd(advance));
        d.put("other", rd(other));
        d.put("savings", rd(savings));
        d.put("staffCredit", rd(staffCredit));
        return d;
    }

    private static Map<String, Object> result(String period, String contract, double parts, List<Map<String, Object>> lines,
                                              long gross, long taxable, long employeeSocial, long taxes, long deductions,
                                              long net, long netToPay, long employerCharges, long employerCost,
                                              List<String> warnings, Map<String, Object> detail, double leaveAcquired) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("period", period);
        r.put("contract", contract);
        r.put("parts", parts);
        r.put("lines", lines);
        r.put("gross", gross);
        r.put("taxable", taxable);
        r.put("employeeSocial", employeeSocial);
        r.put("taxes", taxes);
        r.put("deductions", deductions);
        r.put("net", net);
        r.put("netToPay", netToPay);
        r.put("employerCharges", employerCharges);
        r.put("employerCost", employerCost);
        r.put("warnings", warnings);
        r.put("detail", detail);
        r.put("leaveAcquired", leaveAcquired);
        return r;
    }

    /** Montant en lettres (bulletin) : 162 800 → « cent soixante-deux mille huit cents ». */
    public static String words(long x) {
        long v = Math.abs(x);
        if (v == 0) {
            return "zéro";
        }
        List<String> parts = new ArrayList<>();
        long mds = v / 1_000_000_000L;
        v %= 1_000_000_000L;
        long mil = v / 1_000_000L;
        v %= 1_000_000L;
        long th = v / 1000;
        v %= 1000;
        if (mds > 0) {
            parts.add(lt1000((int) mds) + (mds > 1 ? " milliards" : " milliard"));
        }
        if (mil > 0) {
            parts.add(lt1000((int) mil) + (mil > 1 ? " millions" : " million"));
        }
        if (th > 0) {
            parts.add(th == 1 ? "mille" : lt1000((int) th).replaceAll("cents$", "cent") + " mille");
        }
        if (v > 0) {
            parts.add(lt1000((int) v));
        }
        return String.join(" ", parts);
    }

    private static final String[] U = {"zéro", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix",
            "onze", "douze", "treize", "quatorze", "quinze", "seize"};
    private static final String[] T = {"", "dix", "vingt", "trente", "quarante", "cinquante", "soixante"};

    private static String lt100(int k) {
        if (k <= 16) {
            return U[k];
        }
        if (k < 20) {
            return "dix-" + U[k - 10];
        }
        if (k < 70) {
            int t = k / 10;
            int u = k % 10;
            return T[t] + (u == 1 ? " et un" : u > 0 ? "-" + U[u] : "");
        }
        if (k < 80) {
            return "soixante" + (k == 71 ? " et onze" : "-" + lt100(k - 60));
        }
        if (k == 80) {
            return "quatre-vingts";
        }
        return "quatre-vingt-" + lt100(k - 80);
    }

    private static String lt1000(int k) {
        int c = k / 100;
        int r = k % 100;
        String head = c == 0 ? "" : c == 1 ? "cent" : U[c] + (r == 0 ? " cents" : " cent");
        String tail = r > 0 ? lt100(r) : "";
        return (head + " " + tail).trim();
    }
}
