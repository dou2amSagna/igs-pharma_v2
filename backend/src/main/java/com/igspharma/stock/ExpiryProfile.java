package com.igspharma.stock;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Profil de péremption d'un ensemble de lots, à une date de référence : tranches (périmés, moins de 3 mois, 3 à 6,
 * 6 à 12, 12 à 24, plus de 24 mois, sans date), part de la valeur à écouler dans les 6 mois, prochaine péremption,
 * durée de vie restante moyenne pondérée par la valeur, lots à écouler en priorité.
 * <p>
 * Le même calcul sert au rapport d'inventaire (lots comptés) et au rapport de stock (lots en stock) : les deux
 * documents se lisent de la même façon.
 */
public final class ExpiryProfile {

    public static final String[][] BUCKETS = {
            {"EXPIRED", "Périmés"}, {"M3", "Moins de 3 mois"}, {"M6", "3 à 6 mois"}, {"M12", "6 à 12 mois"},
            {"M24", "12 à 24 mois"}, {"LATER", "Plus de 24 mois"}, {"NONE", "Sans date"}};

    /** Lots, boîtes, valeur au prix de cession et au prix public d'une tranche (ou de l'ensemble). */
    public static final class Acc {
        public int lots;
        public double qty;
        public long cost;
        public long pub;

        public void add(double q, long c, long p) {
            lots++;
            qty += q;
            cost += c;
            pub += p;
        }

        public Acc plus(Acc o) {
            lots += o.lots;
            qty += o.qty;
            cost += o.cost;
            pub += o.pub;
            return this;
        }
    }

    private final LocalDate ref;
    private final int soonTop;
    private final Map<String, Acc> buckets = new LinkedHashMap<>();
    private final Acc total = new Acc();
    private double monthsWeighted;
    private long datedCost;
    private double datedQty;
    private LocalDate next;
    private final List<Map<String, Object>> soon = new ArrayList<>();

    /**
     * @param ref     date de référence (validation de l'inventaire, jour du rapport)
     * @param soonTop nombre de lots à écouler gardés dans la liste (les autres sont seulement comptés)
     */
    public ExpiryProfile(LocalDate ref, int soonTop) {
        this.ref = ref;
        this.soonTop = soonTop;
        for (String[] b : BUCKETS) {
            buckets.put(b[0], new Acc());
        }
    }

    /**
     * Ajoute un lot.
     *
     * @param qty  boîtes (décimales pour la boîte entamée)
     * @param cost valeur au prix de cession
     * @param pub  valeur au prix public
     */
    public void add(String name, String lot, LocalDate exp, double qty, long cost, long pub) {
        total.add(qty, cost, pub);
        buckets.get(bucket(exp, ref)).add(qty, cost, pub);
        if (exp == null) {
            return;
        }
        double months = Math.max(0, ChronoUnit.DAYS.between(ref, exp) / 30.4375);
        monthsWeighted += months * (cost > 0 ? cost : qty);
        datedCost += cost;
        datedQty += qty;
        if (!exp.isBefore(ref) && (next == null || exp.isBefore(next))) {
            next = exp;
        }
        if (exp.isBefore(ref.plusMonths(6))) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("name", name);
            s.put("lot", lot);
            s.put("expiry", exp.toString());
            s.put("quantity", round(qty, 2));
            s.put("cost", cost);
            s.put("public", pub);
            soon.add(s);
        }
    }

    public Acc total() {
        return total;
    }

    public Acc bucket(String key) {
        return buckets.get(key);
    }

    /** Lots périmés ou qui se périment dans les 6 mois. */
    public Acc within6() {
        return new Acc().plus(buckets.get("EXPIRED")).plus(buckets.get("M3")).plus(buckets.get("M6"));
    }

    /** Chiffres du profil (clés lues par les rendus PDF et les écrans). */
    public Map<String, Object> toMap() {
        Map<String, Object> exp = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String[] b : BUCKETS) {
            Acc a = buckets.get(b[0]);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", b[0]);
            row.put("label", b[1]);
            row.put("lots", a.lots);
            row.put("quantity", round(a.qty, 2));
            row.put("cost", a.cost);
            row.put("public", a.pub);
            row.put("pctValue", total.cost > 0 ? round(100.0 * a.cost / total.cost, 1) : null);
            row.put("pctQty", total.qty > 0 ? round(100.0 * a.qty / total.qty, 1) : null);
            rows.add(row);
        }
        exp.put("buckets", rows);
        Acc expired = buckets.get("EXPIRED");
        Acc within6 = within6();
        exp.put("expiredLots", expired.lots);
        exp.put("expiredCost", expired.cost);
        exp.put("within6Lots", within6.lots);
        exp.put("within6Cost", within6.cost);
        exp.put("within6Public", within6.pub);
        // part de la valeur (sinon des boîtes) ; aucun lot avec une quantité : pas de part (null, pas 0)
        Double within6Pct = null;
        if (total.cost > 0) {
            within6Pct = round(100.0 * within6.cost / total.cost, 1);
        } else if (total.qty > 0) {
            within6Pct = round(100.0 * within6.qty / total.qty, 1);
        }
        exp.put("within6Pct", within6Pct);
        exp.put("undatedLots", buckets.get("NONE").lots);
        exp.put("nextExpiry", next == null ? null : next.toString());
        double weight = datedCost > 0 ? datedCost : datedQty;
        exp.put("averageMonths", weight > 0 ? round(monthsWeighted / weight, 1) : null);
        List<Map<String, Object>> sorted = new ArrayList<>(soon);
        sorted.sort(Comparator.comparing((Map<String, Object> s) -> (String) s.get("expiry"))
                .thenComparing(s -> -((Number) s.get("cost")).longValue()));
        exp.put("soonCount", sorted.size());
        exp.put("soon", sorted.stream().limit(soonTop).toList());
        return exp;
    }

    public static String bucket(LocalDate exp, LocalDate ref) {
        if (exp == null) {
            return "NONE";
        }
        if (exp.isBefore(ref)) {
            return "EXPIRED";
        }
        if (exp.isBefore(ref.plusMonths(3))) {
            return "M3";
        }
        if (exp.isBefore(ref.plusMonths(6))) {
            return "M6";
        }
        if (exp.isBefore(ref.plusMonths(12))) {
            return "M12";
        }
        return exp.isBefore(ref.plusMonths(24)) ? "M24" : "LATER";
    }

    static double round(double v, int digits) {
        return java.math.BigDecimal.valueOf(v).setScale(digits, java.math.RoundingMode.HALF_UP).doubleValue();
    }
}
