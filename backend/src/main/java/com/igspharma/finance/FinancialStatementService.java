package com.igspharma.finance;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Résumé financier du mois ou de l'année (document « RÉSUMÉ FINANCIER » remis au titulaire) : CA global (HT, TVA,
 * exonéré, comptant, différé), marges, dispensations, CA par mode de règlement, règlements différés, décaissements,
 * encaissements hors dispensations, réceptions de commande, trésorerie et courbes du CA.
 */
@Service
@RequiredArgsConstructor
public class FinancialStatementService {

    /** Modes de règlement, dans l'ordre du document. */
    static final Map<String, String> MODES = modes();

    private static Map<String, String> modes() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("CASH", "Espèces");
        m.put("ORANGE_MONEY", "Orange Money");
        m.put("WAVE", "Wave");
        m.put("FREE_MONEY", "Free Money");
        m.put("CARD", "Carte bancaire");
        m.put("CHEQUE", "Chèque");
        m.put("TRANSFER", "Virement");
        m.put("CREDIT", "Crédit client");
        m.put("THIRD_PARTY", "Assurance / IPM");
        return m;
    }

    private final JdbcTemplate jdbc;
    private final FinanceReportService reports;

    /** Mois (2026-11) ou année entière (2026). */
    @Transactional(readOnly = true)
    public Map<String, Object> statement(YearMonth month, Year year) {
        if ((month == null) == (year == null)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez un mois ou une année");
        }
        ZoneId zone = reports.zone();
        LocalDate from = month != null ? month.atDay(1) : year.atDay(1);
        LocalDate to = month != null ? month.atEndOfMonth() : year.atMonth(12).atEndOfMonth();
        LocalDate prevFrom = month != null ? month.minusMonths(1).atDay(1) : year.minusYears(1).atDay(1);
        LocalDate prevTo = month != null ? month.minusMonths(1).atEndOfMonth() : year.minusYears(1).atMonth(12).atEndOfMonth();
        LocalDate lyFrom = from.minusYears(1);
        LocalDate lyTo = month != null ? month.minusYears(1).atEndOfMonth() : prevTo;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("period", month != null ? "MONTH" : "YEAR");
        out.put("label", month != null ? month.toString() : year.toString());
        out.put("from", from);
        out.put("to", to);

        // ---------------------------------------------------------------- CA global
        Timestamp a = ts(from, zone);
        Timestamp b = ts(to.plusDays(1), zone);
        Map<String, Object> s = jdbc.queryForMap("""
                select coalesce(sum(total), 0) as ttc, coalesce(sum(cost_total), 0) as cost, coalesce(sum(discount_total), 0) as discounts,
                       count(*) as n, coalesce(sum(payer_amount), 0) as payer,
                       count(*) filter (where payer_id is not null) as n_payer
                from sales where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?
                """, a, b);
        long ttc = n(s.get("ttc"));
        long count = n(s.get("n"));
        Map<String, Object> v = jdbc.queryForMap("""
                select coalesce(round(sum(l.line_total * l.vat_rate / (100 + l.vat_rate))), 0) as vat,
                       coalesce(sum(l.line_total) filter (where l.vat_rate = 0), 0) as exempt
                from sale_lines l join sales s on s.id = l.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                """, a, b);
        long vat = n(v.get("vat"));
        long exempt = n(v.get("exempt"));
        long ht = ttc - vat;
        long creditNotes = jdbc.queryForObject("select coalesce(sum(total), 0) from credit_notes where created_at >= ? and created_at < ?",
                Long.class, a, b);
        Map<String, Long> byMode = new LinkedHashMap<>();
        MODES.keySet().forEach(k -> byMode.put(k, 0L));
        jdbc.query("""
                select p.method, sum(p.amount) from sale_payments p join sales s on s.id = p.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                group by p.method
                """, rs -> {
            byMode.merge(rs.getString(1), rs.getLong(2), Long::sum);
        }, a, b);
        long deferred = byMode.get("CREDIT") + byMode.get("THIRD_PARTY");
        long cashSales = byMode.values().stream().mapToLong(Long::longValue).sum() - deferred;
        long nCredit = jdbc.queryForObject("""
                select count(distinct s.id) from sales s join sale_payments p on p.sale_id = s.id and p.method = 'CREDIT'
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                """, Long.class, a, b);
        long nPayer = n(s.get("n_payer"));
        long cost = n(s.get("cost"));
        long grossMargin = ht - cost;

        Map<String, Object> ca = new LinkedHashMap<>();
        ca.put("totalHt", ht);
        ca.put("exempt", exempt);
        ca.put("taxableHt", ht - exempt);
        ca.put("vat", vat);
        ca.put("totalTtc", ttc);
        ca.put("cash", cashSales);
        ca.put("deferred", deferred);
        ca.put("creditNotes", creditNotes);
        out.put("ca", ca);

        // ---------------------------------------------------------------- décaissements, encaissements, fournisseurs
        Map<String, Long> expByMode = new LinkedHashMap<>();
        Map<String, Long> expByCat = new LinkedHashMap<>();
        jdbc.query("""
                select e.payment_method, c.label, sum(e.amount) from expenses e join expense_categories c on c.id = e.category_id
                where e.status = 'RECORDED' and e.expense_date between ? and ? group by 1, 2
                """, rs -> {
            expByMode.merge(rs.getString(1), rs.getLong(3), Long::sum);
            expByCat.merge(rs.getString(2), rs.getLong(3), Long::sum);
        }, Date.valueOf(from), Date.valueOf(to));
        long expenses = expByMode.values().stream().mapToLong(Long::longValue).sum();
        List<Map<String, Object>> otherIn = new ArrayList<>();
        jdbc.query("""
                select m.reason, sum(m.amount) from cash_movements m
                where m.type = 'CASH_IN' and m.created_at >= ? and m.created_at < ? group by 1 order by 2 desc
                """, rs -> {
            otherIn.add(Map.of("label", rs.getString(1), "amount", rs.getLong(2)));
        }, a, b);
        long otherInTotal = otherIn.stream().mapToLong(x -> n(x.get("amount"))).sum();
        Map<String, Long> deferredPaid = new LinkedHashMap<>();
        long[] payers = {0};
        jdbc.query("""
                select account_type, coalesce(method, 'CASH'), sum(amount) from account_movements
                where type = 'PAYMENT' and created_at >= ? and created_at < ? group by 1, 2
                """, rs -> {
            if ("PAYER".equals(rs.getString(1))) {
                payers[0] += rs.getLong(3);
            } else {
                deferredPaid.merge(rs.getString(2), rs.getLong(3), Long::sum);
            }
        }, a, b);
        long deferredTotal = deferredPaid.values().stream().mapToLong(Long::longValue).sum() + payers[0];
        Map<String, Long> supplierPaid = new LinkedHashMap<>();
        jdbc.query("select method, sum(amount) from supplier_payments where payment_date between ? and ? group by 1",
                rs -> {
                    supplierPaid.put(rs.getString(1), rs.getLong(2));
                }, Date.valueOf(from), Date.valueOf(to));
        long supplierPaidTotal = supplierPaid.values().stream().mapToLong(Long::longValue).sum();

        Map<String, Object> margins = new LinkedHashMap<>();
        margins.put("purchaseValue", cost);
        margins.put("gross", grossMargin);
        margins.put("grossPct", pct(grossMargin, ht));
        margins.put("net", grossMargin - expenses);
        margins.put("netPct", pct(grossMargin - expenses, ht));
        out.put("margins", margins);

        Map<String, Object> disp = new LinkedHashMap<>();
        disp.put("count", count);
        disp.put("cash", Math.max(0, count - nPayer - nCredit));
        disp.put("insurance", nPayer);
        disp.put("credit", nCredit);
        disp.put("averageBasket", count == 0 ? 0 : Math.round((double) ttc / count));
        disp.put("discounts", n(s.get("discounts")));
        out.put("dispensations", disp);

        // évolution du CA TTC : période précédente et même période de l'année précédente
        long prev = revenue(prevFrom, prevTo, zone);
        long lastYear = revenue(lyFrom, lyTo, zone);
        Map<String, Object> evo = new LinkedHashMap<>();
        evo.put("previous", prev);
        evo.put("previousPct", prev == 0 ? null : pct(ttc - prev, prev));
        evo.put("lastYear", lastYear);
        evo.put("lastYearPct", lastYear == 0 ? null : pct(ttc - lastYear, lastYear));
        out.put("evolution", evo);

        out.put("byMode", labelled(byMode));
        Map<String, Object> dp = new LinkedHashMap<>();
        dp.put("byMode", labelled(deferredPaid));
        dp.put("payers", payers[0]);
        dp.put("total", deferredTotal);
        out.put("deferredPayments", dp);
        Map<String, Object> ex = new LinkedHashMap<>();
        ex.put("byMode", labelled(expByMode));
        ex.put("byCategory", expByCat.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue()))
                .map(e -> Map.<String, Object>of("label", e.getKey(), "amount", e.getValue())).toList());
        ex.put("total", expenses);
        out.put("expenses", ex);
        out.put("otherReceipts", Map.of("lines", otherIn, "total", otherInTotal));
        out.put("supplierPayments", Map.of("byMode", labelled(supplierPaid), "total", supplierPaidTotal));

        // ---------------------------------------------------------------- réceptions de commande
        Map<String, Object> r = jdbc.queryForMap("""
                select count(*) as n, coalesce(sum(total_ht), 0) as ht, coalesce(sum(total_vat), 0) as vat, coalesce(sum(total_ttc), 0) as ttc
                from deliveries where status = 'VALIDATED' and delivered_on between ? and ?
                """, Date.valueOf(from), Date.valueOf(to));
        long claims = jdbc.queryForObject("""
                select coalesce(sum(coalesce(credited_amount, total)), 0) from supplier_returns
                where status in ('SHIPPED', 'CREDITED') and created_at >= ? and created_at < ?
                """, Long.class, a, b);
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("count", n(r.get("n")));
        rec.put("ht", n(r.get("ht")));
        rec.put("vat", n(r.get("vat")));
        rec.put("ttc", n(r.get("ttc")));
        rec.put("claims", claims);
        rec.put("totalTtc", n(r.get("ttc")) - claims);
        rec.put("paidToSuppliers", supplierPaidTotal);
        out.put("receptions", rec);

        // trésorerie = CA comptant + règlements différés + autres encaissements - décaissements - fournisseurs payés
        out.put("treasury", cashSales + deferredTotal + otherInTotal - expenses - supplierPaidTotal);

        // ---------------------------------------------------------------- courbes
        out.put("curves", month != null ? dailyCurves(month, zone) : monthlyCurves(year, zone));
        return out;
    }

    private Map<String, Object> dailyCurves(YearMonth m, ZoneId zone) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("unit", "day");
        c.put("current", daily(m, zone));
        c.put("previous", daily(m.minusMonths(1), zone));
        c.put("lastYear", daily(m.minusYears(1), zone));
        c.put("labels", List.of(m.toString(), m.minusMonths(1).toString(), m.minusYears(1).toString()));
        return c;
    }

    private long[] daily(YearMonth m, ZoneId zone) {
        long[] v = new long[m.lengthOfMonth()];
        jdbc.query("""
                select extract(day from completed_at at time zone ?)::int, sum(total) from sales
                where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ? group by 1
                """, rs -> {
            int d = rs.getInt(1);
            if (d >= 1 && d <= v.length) {
                v[d - 1] = rs.getLong(2);
            }
        }, zone.getId(), ts(m.atDay(1), zone), ts(m.plusMonths(1).atDay(1), zone));
        return v;
    }

    private Map<String, Object> monthlyCurves(Year y, ZoneId zone) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("unit", "month");
        c.put("current", monthly(y, zone));
        c.put("previous", monthly(y.minusYears(1), zone));
        c.put("lastYear", monthly(y.minusYears(1), zone));
        c.put("labels", List.of(y.toString(), y.minusYears(1).toString(), y.minusYears(1).toString()));
        return c;
    }

    private long[] monthly(Year y, ZoneId zone) {
        long[] v = new long[12];
        jdbc.query("""
                select extract(month from completed_at at time zone ?)::int, sum(total) from sales
                where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ? group by 1
                """, rs -> {
            v[rs.getInt(1) - 1] = rs.getLong(2);
        }, zone.getId(), ts(y.atDay(1), zone), ts(y.plusYears(1).atDay(1), zone));
        // mois antérieurs à la reprise : historique importé
        jdbc.query("select extract(month from month)::int, revenue from sales_history_months where month >= ? and month < ?", rs -> {
            int i = rs.getInt(1) - 1;
            if (v[i] == 0) {
                v[i] = rs.getLong(2);
            }
        }, Date.valueOf(y.atDay(1)), Date.valueOf(y.plusYears(1).atDay(1)));
        return v;
    }

    private long revenue(LocalDate from, LocalDate to, ZoneId zone) {
        return jdbc.queryForObject("""
                select coalesce(sum(total), 0) from sales
                where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?
                """, Long.class, ts(from, zone), ts(to.plusDays(1), zone));
    }

    private static List<Map<String, Object>> labelled(Map<String, Long> m) {
        List<Map<String, Object>> out = new ArrayList<>();
        MODES.forEach((k, l) -> {
            if (m.containsKey(k)) {
                out.add(Map.of("mode", k, "label", l, "amount", m.get(k)));
            }
        });
        m.forEach((k, val) -> {
            if (!MODES.containsKey(k)) {
                out.add(Map.of("mode", k, "label", k, "amount", val));
            }
        });
        return out;
    }

    private static Timestamp ts(LocalDate d, ZoneId zone) {
        return Timestamp.from(d.atStartOfDay(zone).toInstant());
    }

    private static long n(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    private static double pct(long part, long whole) {
        return whole == 0 ? 0 : Math.round(part * 1000.0 / whole) / 10.0;
    }
}
