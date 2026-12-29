package com.igspharma.documents;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pièces communes des rapports PDF (inventaire, stock) : mise en forme des nombres et section « Dates de péremption »
 * (barres par tranche, phrases de synthèse, lots à écouler), pour que les deux documents se lisent de la même façon.
 */
final class ReportParts {

    private static final Map<String, String> BAR = Map.of("EXPIRED", "#b91c1c", "M3", "#ea580c", "M6", "#d97706", "NONE", "#9ca3af");

    /** Mots de la section péremptions : « du stock compté » (inventaire) ou « du stock » (rapport de stock). */
    record Words(String stock, String expiredOne, String expiredMany, String boxesBasis) {
        static final Words COUNTED = new Words("du stock compté", "lot compté est déjà périmé", "lots comptés sont déjà périmés",
                "Part des boîtes comptées");
        static final Words IN_STOCK = new Words("du stock", "lot en stock est déjà périmé", "lots en stock sont déjà périmés",
                "Part des boîtes en stock");
    }

    private ReportParts() {
    }

    /**
     * Remplit le modèle de la section péremptions : {@code bars}, {@code barBasis}, {@code expiryStats}, {@code soon},
     * {@code soonMore}.
     *
     * @param byValue barres proportionnelles à la valeur au prix de cession (sinon aux boîtes)
     */
    static void expiry(Map<String, Object> m, Map<String, Object> exp, boolean byValue, Fmt f, String cur, String color, Words w) {
        List<Map<String, Object>> buckets = list(exp.get("buckets"));
        double max = buckets.stream().mapToDouble(b -> num(b.get(byValue ? "pctValue" : "pctQty"))).max().orElse(0);
        List<Map<String, Object>> bars = new ArrayList<>();
        for (Map<String, Object> b : buckets) {
            double p = num(b.get(byValue ? "pctValue" : "pctQty"));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("label", text(b.get("label")));
            r.put("lots", f.money(lng(b.get("lots"))));
            r.put("qty", qty(b.get("quantity")));
            r.put("value", f.money(lng(b.get("cost"))));
            r.put("pct", pct(p));
            r.put("width", max > 0 ? Math.max(p > 0 ? 1 : 0, Math.round(p / max * 100)) : 0);
            r.put("color", BAR.getOrDefault(text(b.get("key")), color));
            bars.add(r);
        }
        m.put("bars", bars);
        m.put("barBasis", byValue ? "Part de la valeur au prix de cession" : w.boxesBasis());
        Object soonPct = exp.get("within6Pct");
        List<String> stats = new ArrayList<>();
        if (soonPct != null) {
            stats.add(pct(soonPct) + " " + w.stock() + " (" + f.money(lng(exp.get("within6Cost"))) + " " + cur + " au prix de cession, "
                    + f.money(lng(exp.get("within6Public"))) + " " + cur + " au prix public) est périmé ou se périme dans les 6 mois.");
        }
        if (lng(exp.get("expiredLots")) > 0) {
            stats.add(plural(lng(exp.get("expiredLots")), w.expiredOne(), w.expiredMany()) + " : "
                    + f.money(lng(exp.get("expiredCost"))) + " " + cur + " au prix de cession, à retirer de la vente.");
        }
        if (exp.get("nextExpiry") != null) {
            stats.add("Prochaine péremption : " + f.date(LocalDate.parse(text(exp.get("nextExpiry")))) + ".");
        }
        if (exp.get("averageMonths") != null) {
            stats.add("Durée de vie restante moyenne (pondérée par la valeur) : " + dec(exp.get("averageMonths"), 1) + " mois.");
        }
        if (lng(exp.get("undatedLots")) > 0) {
            stats.add(plural(lng(exp.get("undatedLots")), "lot n'a pas de date de péremption", "lots n'ont pas de date de péremption") + ".");
        }
        m.put("expiryStats", stats);
        List<List<Object>> soon = new ArrayList<>();
        for (Map<String, Object> s : list(exp.get("soon"))) {
            soon.add(List.of(text(s.get("name")), s.get("lot") == null ? "-" : text(s.get("lot")), f.date(LocalDate.parse(text(s.get("expiry")))),
                    qty(s.get("quantity")), f.money(lng(s.get("cost")))));
        }
        m.put("soon", soon);
        long soonCount = lng(exp.get("soonCount"));
        m.put("soonMore", soonCount > soon.size() ? "… et " + (soonCount - soon.size()) + " autre(s) lot(s) à écouler dans les 6 mois." : null);
    }

    static Map<String, Object> kpi(String label, String value, String sub) {
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("label", label);
        k.put("value", value);
        k.put("sub", sub);
        return k;
    }

    static List<Object> row(String label, String value, boolean bold) {
        return List.of(label, value, bold);
    }

    static String plural(long n, String one, String many) {
        return String.format(Locale.FRANCE, "%,d", n).replace(' ', ' ').replace(' ', ' ') + " " + (n > 1 ? many : one);
    }

    /** Boîtes : entier sans décimale, sinon une décimale (12,5). */
    static String qty(Object o) {
        double v = num(o);
        if (Math.abs(v - Math.rint(v)) < 0.05) {
            return String.format(Locale.FRANCE, "%,d", Math.round(v)).replace(' ', ' ').replace(' ', ' ');
        }
        return dec(v, 1);
    }

    static String dec(Object o, int digits) {
        return String.format(Locale.FRANCE, "%,." + digits + "f", num(o)).replace(' ', ' ').replace(' ', ' ');
    }

    static String pct(Object o) {
        return dec(o, 1) + " %";
    }

    static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    static long lng(Object o) {
        return o instanceof Number n ? Math.round(n.doubleValue()) : 0;
    }

    static String text(Object o) {
        return o == null ? "" : o.toString();
    }

    static Instant instant(Object o) {
        return o == null ? null : Instant.parse(o.toString());
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> mm ? (Map<String, Object>) mm : Map.of();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object o) {
        if (!(o instanceof List<?> l)) {
            return List.of();
        }
        return l.stream().filter(x -> x instanceof Map<?, ?>).map(x -> (Map<String, Object>) x).toList();
    }

    static List<String> strings(Object o) {
        return o instanceof List<?> l ? l.stream().filter(x -> x != null).map(Object::toString).toList() : List.of();
    }
}
