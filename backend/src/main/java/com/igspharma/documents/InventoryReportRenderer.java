package com.igspharma.documents;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PDF du rapport d'inventaire (modèle {@code inventory-report}), au format des rapports choisi dans
 * Administration › Format des documents : logo, couleurs, coordonnées, NINEA et RCCM, signature et cachet.
 * Le rapport (chiffres, comparaison) est calculé par le module inventaire ; ici, il n'est que mis en page.
 */
@Component
@RequiredArgsConstructor
public class InventoryReportRenderer {

    private static final Map<String, String> BAR = Map.of("EXPIRED", "#b91c1c", "M3", "#ea580c", "M6", "#d97706", "NONE", "#9ca3af");

    private final PdfService pdf;
    private final DocumentHeader header;
    private final TenantRepository tenants;

    public byte[] render(Map<String, Object> report) {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        Fmt f = new Fmt(ZoneId.of(t.getTimezone()));
        DocumentHeader.Header h = header.current(DocumentDesign.Kind.REPORT);
        Map<String, Object> c = map(report.get("campaign"));
        Map<String, Object> fig = map(report.get("figures"));
        Map<String, Object> cmp = map(report.get("comparison"));
        Map<String, Object> exp = map(fig.get("expiry"));
        Map<String, Object> legacy = map(report.get("legacy"));
        String cur = h.currency();

        Map<String, Object> m = new HashMap<>();
        m.put("h", h);
        m.put("f", f);
        m.put("now", Instant.now());
        m.put("title", "Rapport d'inventaire");
        m.put("number", text(c.get("number")));
        m.put("name", text(c.get("name")));
        m.put("kindLabel", text(c.get("kindLabel")));
        m.put("scopeLabel", text(c.get("scopeLabel")));
        Instant started = instant(c.get("startedAt"));
        Instant closed = instant(c.get("closedAt"));
        m.put("startedLine", started == null ? null : "Comptage commencé le " + f.dateTime(started));
        String by = text(c.get("closedBy"));
        m.put("closedLine", "Validé le " + f.dateTime(closed) + (by.isEmpty() ? "" : " par " + by));
        Instant completed = instant(c.get("completedAt"));
        String completedBy = text(c.get("completedBy"));
        m.put("completedLine", completed == null ? null
                : "Complété (reprise) le " + f.dateTime(completed) + (completedBy.isEmpty() ? "" : " par " + completedBy));
        m.put("closedBy", by);

        // chiffres clés
        long looseUnits = lng(fig.get("looseUnits"));
        long pub = lng(fig.get("publicValue"));
        long ht = lng(fig.get("publicHt"));
        m.put("kpis", List.of(
                kpi("Comptages", f.money(lng(fig.get("entries"))), plural(lng(fig.get("counters")), "compteur", "compteurs")),
                kpi("Variétés de produits", f.money(lng(fig.get("varieties"))), plural(lng(fig.get("lots")), "lot compté", "lots comptés")),
                kpi("Boîtes comptées", f.money(lng(fig.get("boxes"))), looseUnits > 0 ? "et " + plural(looseUnits, "unité au détail", "unités au détail") : "boîtes entières"),
                kpi("Prix public total (" + cur + ")", f.money(pub), ht != pub ? "HT " + f.money(ht) : "prix de vente (PPU)")));
        Object rate = fig.get("marginRate");
        Object coef = fig.get("coefficient");
        Object soonPct = exp.get("within6Pct");
        m.put("kpis2", List.of(
                kpi("Prix de cession total (" + cur + ")", f.money(lng(fig.get("costValue"))), "prix d'achat (PCU)"),
                kpi("Marge estimée (" + cur + ")", f.money(lng(fig.get("margin"))), rate == null ? "si tout le stock compté est vendu" : pct(rate) + " du prix public HT"),
                kpi("Coefficient", coef == null ? "-" : dec(coef, 2), "prix public / prix de cession"),
                kpi("Péremption sous 6 mois", soonPct == null ? "-" : pct(soonPct), plural(lng(exp.get("within6Lots")), "lot", "lots") + " · " + f.money(lng(exp.get("within6Cost"))) + " " + cur)));
        m.put("marginNegative", lng(fig.get("margin")) < 0);

        // valorisation
        List<List<Object>> values = new ArrayList<>();
        values.add(row("Valeur au prix public (PPU, TTC)", f.money(pub), false));
        if (ht != pub) {
            values.add(row("Valeur au prix public hors TVA", f.money(ht), false));
        }
        values.add(row("Valeur au prix de cession (PCU)", f.money(lng(fig.get("costValue"))), false));
        values.add(row("Marge estimée si tout le stock compté est vendu" + (rate == null ? "" : " (" + pct(rate) + ")"), f.money(lng(fig.get("margin"))), true));
        m.put("values", values);
        Map<String, Object> gaps = map(fig.get("gaps"));
        // inventaire repris d'un ancien logiciel : pas de stock noté avant le comptage, donc pas d'écarts
        m.put("gaps", Boolean.FALSE.equals(gaps.get("available")) ? List.of() : List.of(
                row("Lots corrigés (écart entre le stock et le comptage)", f.money(lng(gaps.get("linesWithGap"))) + " / " + f.money(lng(gaps.get("lines"))), false),
                row("Manquants (au prix de cession)", f.money(lng(gaps.get("missingValue"))), false),
                row("Excédents (au prix de cession)", f.money(lng(gaps.get("surplusValue"))), false),
                row("Écart net de l'inventaire", f.money(lng(gaps.get("totalValueDiff"))), true)));

        // péremptions : barres proportionnelles à la valeur (ou aux boîtes, sans prix de cession)
        boolean byValue = lng(fig.get("costValue")) > 0;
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
            r.put("color", BAR.getOrDefault(text(b.get("key")), h.color()));
            bars.add(r);
        }
        m.put("bars", bars);
        m.put("barBasis", byValue ? "Part de la valeur au prix de cession" : "Part des boîtes comptées");
        List<String> stats = new ArrayList<>();
        if (soonPct != null) {
            stats.add(pct(soonPct) + " du stock compté (" + f.money(lng(exp.get("within6Cost"))) + " " + cur + " au prix de cession, "
                    + f.money(lng(exp.get("within6Public"))) + " " + cur + " au prix public) est périmé ou se périme dans les 6 mois.");
        }
        if (lng(exp.get("expiredLots")) > 0) {
            stats.add(plural(lng(exp.get("expiredLots")), "lot compté est déjà périmé", "lots comptés sont déjà périmés") + " : "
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

        // comparaison (inventaire global)
        String source = text(cmp.get("source"));
        m.put("cmpSource", source);
        m.put("cmpTitle", switch (source) {
            case "INVENTORY" -> "Comparaison avec le dernier inventaire global";
            case "LEGACY" -> "Comparaison avec l'ancien logiciel";
            default -> "Comparaison";
        });
        m.put("cmpLabel", switch (source) {
            case "INVENTORY" -> text(cmp.get("name")) + (cmp.get("closedOn") == null ? "" : ", validé le " + f.date(LocalDate.parse(text(cmp.get("closedOn")))));
            case "LEGACY" -> text(cmp.get("name"));
            default -> "";
        });
        m.put("cmpEmpty", switch (source) {
            case "PARTIAL" -> null;
            case "NONE" -> "Premier inventaire global de la pharmacie : pas d'inventaire global précédent, et les chiffres de l'ancien logiciel n'ont pas été notés.";
            default -> null;
        });
        List<Map<String, Object>> cmpRows = new ArrayList<>();
        for (Map<String, Object> r : list(cmp.get("rows"))) {
            boolean money = Boolean.TRUE.equals(r.get("money"));
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("label", text(r.get("label")));
            x.put("current", r.get("current") == null ? "-" : money ? f.money(lng(r.get("current"))) : qty(r.get("current")));
            x.put("previous", r.get("previous") == null ? "non noté" : money ? f.money(lng(r.get("previous"))) : qty(r.get("previous")));
            Object d = r.get("delta");
            x.put("delta", d == null ? "-" : (num(d) > 0 ? "+" : num(d) < 0 ? "-" : "") + (money ? f.money(Math.abs(lng(d))) : qty(Math.abs(num(d))))
                    + (r.get("deltaPct") == null ? "" : " (" + (num(r.get("deltaPct")) > 0 ? "+" : "") + pct(r.get("deltaPct")) + ")"));
            x.put("cls", d == null || num(d) == 0 ? "" : num(d) > 0 ? "up" : "down");
            cmpRows.add(x);
        }
        m.put("cmpRows", cmpRows);

        // remarques
        List<String> notes = new ArrayList<>();
        boolean fromCounts = "COUNTS".equals(fig.get("basis"));
        if (lng(fig.get("lots")) == 0) {
            notes.add("Aucun lot compté avec une quantité dans cet inventaire.");
        }
        if (fromCounts) {
            notes.add("Inventaire repris de l'ancien logiciel : chiffres calculés sur les comptages repris, aux prix actuels des articles. "
                    + "Le stock d'avant le comptage n'a pas été repris : pas d'écarts ni de comparaison.");
        } else if ("NOW".equals(fig.get("pricesAt"))) {
            notes.add("Inventaire validé avant la mise en place de ce rapport : les valeurs sont calculées aux prix actuels des articles.");
        }
        if ("INVENTORY".equals(source) && "NOW".equals(cmp.get("pricesAt"))) {
            notes.add("Les valeurs de l'inventaire précédent sont calculées aux prix actuels des articles (inventaire validé avant ce rapport).");
        }
        if (lng(fig.get("missingCost")) > 0) {
            notes.add(plural(lng(fig.get("missingCost")), "article compté n'a pas de prix de cession", "articles comptés n'ont pas de prix de cession")
                    + " : la valeur au prix de cession est sous-estimée et la marge surestimée.");
        }
        if (lng(fig.get("missingSale")) > 0) {
            notes.add(plural(lng(fig.get("missingSale")), "article compté n'a pas de prix public", "articles comptés n'ont pas de prix public")
                    + " : la valeur au prix public et la marge sont sous-estimées.");
        }
        Map<String, Object> un = map(fig.get("uncounted"));
        if (lng(un.get("lots")) > 0) {
            notes.add("Non comptés (stock inchangé, hors de ce rapport) : " + plural(lng(un.get("products")), "article", "articles") + ", "
                    + qty(un.get("quantity")) + " boîte(s), " + f.money(lng(un.get("costValue"))) + " " + cur + " au prix de cession, "
                    + f.money(lng(un.get("publicValue"))) + " " + cur + " au prix public.");
        }
        if (!legacy.isEmpty()) {
            Instant at = instant(legacy.get("enteredAt"));
            notes.add("Chiffres de l'ancien logiciel" + (legacy.get("software") == null ? "" : " (" + text(legacy.get("software")) + ")")
                    + " notés par " + text(legacy.get("enteredBy")) + (at == null ? "" : " le " + f.dateTime(at))
                    + (legacy.get("note") == null ? "." : " : " + text(legacy.get("note"))));
        }
        notes.add("Prix public : prix de vente de chaque article ; prix de cession : prix d'achat du lot (sinon de l'article). "
                + "Marge estimée : prix public hors TVA moins prix de cession, si tout le stock compté est vendu.");
        m.put("notes", notes);
        List<String> counters = strings(fig.get("counterNames"));
        m.put("counters", counters.isEmpty() ? null : String.join(", ", counters));
        return pdf.render("inventory-report", m);
    }

    private static Map<String, Object> kpi(String label, String value, String sub) {
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("label", label);
        k.put("value", value);
        k.put("sub", sub);
        return k;
    }

    private static List<Object> row(String label, String value, boolean bold) {
        return List.of(label, value, bold);
    }

    private static String plural(long n, String one, String many) {
        return String.format(Locale.FRANCE, "%,d", n).replace(' ', ' ').replace(' ', ' ') + " " + (n > 1 ? many : one);
    }

    /** Boîtes : entier sans décimale, sinon une décimale (12,5). */
    private static String qty(Object o) {
        double v = num(o);
        if (Math.abs(v - Math.rint(v)) < 0.05) {
            return String.format(Locale.FRANCE, "%,d", Math.round(v)).replace(' ', ' ').replace(' ', ' ');
        }
        return dec(v, 1);
    }

    private static String dec(Object o, int digits) {
        return String.format(Locale.FRANCE, "%,." + digits + "f", num(o)).replace(' ', ' ').replace(' ', ' ');
    }

    private static String pct(Object o) {
        return dec(o, 1) + " %";
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private static long lng(Object o) {
        return o instanceof Number n ? Math.round(n.doubleValue()) : 0;
    }

    private static String text(Object o) {
        return o == null ? "" : o.toString();
    }

    private static Instant instant(Object o) {
        return o == null ? null : Instant.parse(o.toString());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> mm ? (Map<String, Object>) mm : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object o) {
        if (!(o instanceof List<?> l)) {
            return List.of();
        }
        return l.stream().filter(x -> x instanceof Map<?, ?>).map(x -> (Map<String, Object>) x).toList();
    }

    private static List<String> strings(Object o) {
        return o instanceof List<?> l ? l.stream().filter(x -> x != null).map(Object::toString).toList() : List.of();
    }
}
