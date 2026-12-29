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
import java.util.Map;

import static com.igspharma.documents.ReportParts.*;

/**
 * PDF du rapport de stock (modèle {@code stock-report}), au format des rapports choisi dans Administration › Format
 * des documents. Le rapport est calculé par le module stock ; ici, il n'est que mis en page. La section des
 * péremptions est celle du rapport d'inventaire ({@link ReportParts#expiry}).
 */
@Component
@RequiredArgsConstructor
public class StockReportRenderer {

    private final PdfService pdf;
    private final DocumentHeader header;
    private final TenantRepository tenants;

    public byte[] render(Map<String, Object> report) {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        Fmt f = new Fmt(ZoneId.of(t.getTimezone()));
        DocumentHeader.Header h = header.current(DocumentDesign.Kind.REPORT);
        String cur = h.currency();
        Map<String, Object> period = map(report.get("period"));
        Map<String, Object> st = map(report.get("stock"));
        Map<String, Object> exp = map(report.get("expiry"));
        Map<String, Object> mv = map(report.get("movements"));
        Map<String, Object> sales = map(report.get("sales"));
        Map<String, Object> pe = map(report.get("periodExpiry"));
        Map<String, Object> lost = map(pe.get("lost"));
        Map<String, Object> dormant = map(report.get("dormant"));
        LocalDate from = LocalDate.parse(text(period.get("from")));
        LocalDate to = LocalDate.parse(text(period.get("to")));
        LocalDate ref = LocalDate.parse(text(report.get("referenceDate")));

        Map<String, Object> m = new HashMap<>();
        m.put("h", h);
        m.put("f", f);
        m.put("now", Instant.now());
        m.put("title", "Rapport de stock");
        m.put("periodLine", from.equals(to) ? "Journée du " + f.date(from) : "Période du " + f.date(from) + " au " + f.date(to));
        m.put("stateLine", "État du stock au " + f.date(ref) + " (jour de l'édition)");
        m.put("editor", TenantContext.actorName());

        // ---- état du stock
        long pub = lng(st.get("publicValue"));
        long ht = lng(st.get("publicHt"));
        long loose = lng(st.get("looseUnits"));
        Object rate = st.get("marginRate");
        Object coef = st.get("coefficient");
        Object soonPct = exp.get("within6Pct");
        m.put("kpis", List.of(
                kpi("Articles en stock", f.money(lng(st.get("products"))), plural(lng(st.get("lots")), "lot", "lots")),
                kpi("Boîtes en stock", f.money(lng(st.get("boxes"))), loose > 0 ? "et " + plural(loose, "unité au détail", "unités au détail") : "boîtes entières"),
                kpi("Prix public total (" + cur + ")", f.money(pub), ht != pub ? "HT " + f.money(ht) : "prix de vente (PPU)"),
                kpi("Prix de cession total (" + cur + ")", f.money(lng(st.get("costValue"))), "prix d'achat (PCU)")));
        m.put("kpis2", List.of(
                kpi("Marge estimée (" + cur + ")", f.money(lng(st.get("margin"))), rate == null ? "si tout le stock est vendu" : pct(rate) + " du prix public HT"),
                kpi("Coefficient", coef == null ? "-" : dec(coef, 2), "prix public / prix de cession"),
                kpi("Péremption sous 6 mois", soonPct == null ? "-" : pct(soonPct), plural(lng(exp.get("within6Lots")), "lot", "lots") + " · " + f.money(lng(exp.get("within6Cost"))) + " " + cur),
                kpi("Ruptures", f.money(lng(st.get("outOfStock"))), plural(lng(st.get("lowStock")), "article en stock bas", "articles en stock bas"))));
        m.put("marginNegative", lng(st.get("margin")) < 0);
        List<List<Object>> values = new ArrayList<>();
        values.add(row("Valeur au prix public (PPU, TTC)", f.money(pub) + " " + cur, false));
        if (ht != pub) {
            values.add(row("Valeur au prix public hors TVA", f.money(ht) + " " + cur, false));
        }
        values.add(row("Valeur au prix de cession (PCU)", f.money(lng(st.get("costValue"))) + " " + cur, false));
        values.add(row("Marge estimée si tout le stock est vendu" + (rate == null ? "" : " (" + pct(rate) + ")"), f.money(lng(st.get("margin"))) + " " + cur, true));
        m.put("values", values);
        List<List<Object>> levels = new ArrayList<>();
        levels.add(row("Articles suivis en stock (actifs)", f.money(lng(st.get("tracked"))), false));
        levels.add(row("En rupture (déjà reçus, stock à zéro)", f.money(lng(st.get("outOfStock"))), false));
        levels.add(row("Stock bas (au minimum ou en dessous)", f.money(lng(st.get("lowStock"))), false));
        levels.add(row("Surstock (au-dessus du maximum)", f.money(lng(st.get("overStock"))), false));
        levels.add(row("Jamais reçus (fiches sans lot)", f.money(lng(st.get("neverReceived"))), false));
        if (lng(st.get("blockedLots")) > 0) {
            levels.add(row("Lots bloqués (rappel, défaut)", plural(lng(st.get("blockedLots")), "lot", "lots") + " · " + f.money(lng(st.get("blockedCost"))) + " " + cur, false));
        }
        m.put("levels", levels);

        // ---- péremptions (même section que le rapport d'inventaire) et calendrier des 12 prochains mois
        ReportParts.expiry(m, exp, lng(st.get("costValue")) > 0, f, cur, h.color(), ReportParts.Words.IN_STOCK);
        List<Map<String, Object>> cal = list(report.get("calendar"));
        long calMax = cal.stream().mapToLong(c -> lng(c.get("cost"))).max().orElse(0);
        List<Map<String, Object>> months = new ArrayList<>();
        for (Map<String, Object> c : cal) {
            long v = lng(c.get("cost"));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("label", text(c.get("label")));
            r.put("lots", f.money(lng(c.get("lots"))));
            r.put("qty", qty(c.get("quantity")));
            r.put("value", f.money(v));
            r.put("width", calMax > 0 ? Math.max(v > 0 ? 1 : 0, Math.round(100.0 * v / calMax)) : 0);
            months.add(r);
        }
        m.put("months", months);
        List<List<Object>> shelves = new ArrayList<>();
        for (Map<String, Object> s : list(report.get("shelves"))) {
            shelves.add(List.of(text(s.get("name")), f.money(lng(s.get("products"))), f.money(lng(s.get("lots"))), qty(s.get("quantity")),
                    f.money(lng(s.get("cost"))), s.get("share") == null ? "-" : pct(s.get("share")),
                    f.money(lng(s.get("within6Cost"))), s.get("within6Pct") == null ? "-" : pct(s.get("within6Pct"))));
        }
        m.put("shelves", shelves);

        // ---- période
        List<List<Object>> moves = new ArrayList<>();
        for (Map<String, Object> r : list(mv.get("rows"))) {
            if (lng(r.get("lines")) == 0) {
                continue;
            }
            String g = text(r.get("group"));
            moves.add(List.of(text(r.get("label")), switch (g) {
                case "IN" -> "Entrée";
                case "OUT" -> "Sortie";
                case "LOSS" -> "Perte";
                default -> "Correction";
            }, f.money(lng(r.get("lines"))), qty(r.get("quantity")), f.money(lng(r.get("cost")))));
        }
        m.put("moves", moves);
        long net = lng(mv.get("netCost"));
        m.put("moveTotals", List.of(
                row("Entrées (au prix de cession)", f.money(lng(mv.get("inCost"))) + " " + cur, false),
                row("Sorties (ventes, retours, envois)", f.money(lng(mv.get("outCost"))) + " " + cur, false),
                row("Pertes (péremption, casse, autres sorties)", f.money(lng(mv.get("lossCost"))) + " " + cur, false),
                row("Corrections et inventaires (solde)", signed(lng(mv.get("adjustCost")), f) + " " + cur, false),
                row("Variation du stock sur la période", signed(net, f) + " " + cur, true)));
        long revenue = lng(sales.get("revenue"));
        Object salesRate = sales.get("marginRate");
        Object coverage = sales.get("coverageDays");
        m.put("salesKpis", List.of(
                kpi("Chiffre d'affaires (" + cur + ")", f.money(revenue), plural(lng(sales.get("tickets")), "vente", "ventes")),
                kpi("Coût des ventes (" + cur + ")", f.money(lng(sales.get("cost"))), "au prix de cession"),
                kpi("Marge brute (" + cur + ")", f.money(lng(sales.get("margin"))), salesRate == null ? "-" : pct(salesRate) + " du CA"),
                kpi("Couverture du stock", coverage == null ? "-" : f.money(lng(coverage)) + " j", "au rythme des ventes de la période")));
        List<String> periodStats = new ArrayList<>();
        periodStats.add(plural(lng(sales.get("products")), "article vendu", "articles vendus") + ", " + qty(sales.get("boxes")) + (num(sales.get("boxes")) > 1 ? " boîtes" : " boîte") + " ; coût des ventes "
                + f.money(lng(sales.get("costPerDay"))) + " " + cur + " par jour en moyenne.");
        if (lng(pe.get("inPeriodLots")) > 0) {
            periodStats.add(plural(lng(pe.get("inPeriodLots")), "lot encore en stock a", "lots encore en stock ont") + " une péremption dans la période ("
                    + qty(pe.get("inPeriodQuantity")) + " boîte(s), " + f.money(lng(pe.get("inPeriodCost"))) + " " + cur + " au prix de cession).");
        }
        if (lng(lost.get("lots")) > 0) {
            long costOfSales = lng(sales.get("cost"));
            periodStats.add("Pertes par péremption (retraits et périmés retournés au fournisseur) : " + qty(lost.get("quantity")) + " boîte(s), "
                    + f.money(lng(lost.get("cost"))) + " " + cur + " au prix de cession"
                    + (costOfSales > 0 ? ", soit " + pct(100.0 * lng(lost.get("cost")) / costOfSales) + " du coût des ventes." : "."));
        } else {
            periodStats.add("Aucune perte par péremption enregistrée sur la période.");
        }
        if (lng(dormant.get("products")) > 0) {
            periodStats.add(plural(lng(dormant.get("products")), "article en stock n'a pas été vendu", "articles en stock n'ont pas été vendus") + " sur la période : "
                    + f.money(lng(dormant.get("cost"))) + " " + cur + " au prix de cession"
                    + (dormant.get("share") == null ? "" : " (" + pct(dormant.get("share")) + " du stock)") + ".");
        }
        m.put("periodStats", periodStats);
        List<List<Object>> lostRows = new ArrayList<>();
        for (Map<String, Object> r : list(lost.get("top"))) {
            lostRows.add(List.of(text(r.get("name")), text(r.get("lot")).isEmpty() ? "-" : text(r.get("lot")),
                    r.get("expiry") == null ? "-" : f.date(LocalDate.parse(text(r.get("expiry")))), qty(r.get("quantity")),
                    f.money(lng(r.get("cost"))), Boolean.TRUE.equals(r.get("returned")) ? "Retour fournisseur" : "Retrait"));
        }
        m.put("lost", lostRows);
        List<List<Object>> dormantRows = new ArrayList<>();
        for (Map<String, Object> r : list(dormant.get("top"))) {
            dormantRows.add(List.of(text(r.get("name")), f.money(lng(r.get("lots"))), qty(r.get("quantity")), f.money(lng(r.get("cost")))));
        }
        m.put("dormant", dormantRows);
        List<List<Object>> top = new ArrayList<>();
        for (Map<String, Object> r : list(report.get("topSold"))) {
            top.add(List.of(text(r.get("name")), qty(r.get("boxes")), f.money(lng(r.get("revenue"))), qty(r.get("stock")),
                    r.get("coverageDays") == null ? "-" : f.money(lng(r.get("coverageDays"))) + " j"));
        }
        m.put("topSold", top);

        List<String> notes = new ArrayList<>();
        notes.add("L'état du stock, ses valeurs et ses péremptions sont ceux du jour de l'édition ; les mouvements, les ventes et les pertes portent sur la période.");
        if (lng(st.get("missingCost")) > 0) {
            notes.add(plural(lng(st.get("missingCost")), "article en stock n'a pas de prix de cession", "articles en stock n'ont pas de prix de cession")
                    + " : la valeur au prix de cession est sous-estimée et la marge surestimée.");
        }
        if (lng(st.get("missingSale")) > 0) {
            notes.add(plural(lng(st.get("missingSale")), "article en stock n'a pas de prix public", "articles en stock n'ont pas de prix public")
                    + " : la valeur au prix public et la marge sont sous-estimées.");
        }
        notes.add("Prix public : prix de vente de chaque article ; prix de cession : prix d'achat du lot (sinon de l'article). "
                + "Marge estimée : prix public hors TVA moins prix de cession. Mouvements valorisés au prix de cession actuel du lot. "
                + "Chiffre d'affaires hors avoirs. Couverture : jours de vente que le stock actuel permet au rythme de la période.");
        m.put("notes", notes);
        return pdf.render("stock-report", m);
    }

    private static String signed(long v, Fmt f) {
        return (v > 0 ? "+" : v < 0 ? "-" : "") + f.money(Math.abs(v));
    }
}
