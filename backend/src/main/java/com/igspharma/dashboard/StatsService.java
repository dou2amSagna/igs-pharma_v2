package com.igspharma.dashboard;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Tableau des statistiques : une période comparée à la période précédente de même durée, évolution du CA,
 * carte de fréquentation (jour de la semaine × heure), répartition par moyen de paiement, par catégorie,
 * par type de client, taille des paniers, palmarès (CA, marge, quantité) et vendeurs.
 */
@Service
@RequiredArgsConstructor
public class StatsService {

    public record Delta(String key, long current, long previous, BigDecimal changePct) {
    }

    public record Slice(String label, long value, long count) {
    }

    /** @param cells 7 lignes (lundi → dimanche) × 24 heures : nombre de ventes */
    public record Heatmap(long[][] cells, long[][] revenue, long max) {
    }

    public record Stats(LocalDate from, LocalDate to, LocalDate previousFrom, LocalDate previousTo, String granularity,
                        DashboardService.Kpis current, DashboardService.Kpis previous, List<Delta> deltas,
                        List<DashboardService.SeriesPoint> series, List<DashboardService.SeriesPoint> previousSeries,
                        Heatmap heatmap, List<Slice> paymentMethods, List<Slice> categories, List<Slice> customerTypes,
                        List<Slice> baskets, List<DashboardService.TopProduct> topRevenue,
                        List<DashboardService.TopProduct> topMargin, List<DashboardService.TopProduct> topQuantity,
                        List<DashboardService.CashierStat> sellers, long creditNotes, long creditNotesCount,
                        long activeDays) {
    }

    private final DashboardService dashboard;
    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;

    @Transactional(readOnly = true)
    public Stats stats(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de fin précède la date de début");
        }
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (days > 3660) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période limitée à 10 ans");
        }
        LocalDate pTo = from.minusDays(1);
        LocalDate pFrom = pTo.minusDays(days - 1);
        DashboardService.Granularity g = days <= 62 ? DashboardService.Granularity.DAY
                : days <= 200 ? DashboardService.Granularity.WEEK : DashboardService.Granularity.MONTH;
        DashboardService.Kpis cur = dashboard.kpis(from, to);
        DashboardService.Kpis prev = dashboard.kpis(pFrom, pTo);
        List<Delta> deltas = List.of(
                delta("revenue", cur.revenue(), prev.revenue()), delta("sales", cur.sales(), prev.sales()),
                delta("averageBasket", cur.averageBasket(), prev.averageBasket()),
                delta("grossMargin", cur.grossMargin(), prev.grossMargin()), delta("discounts", cur.discounts(), prev.discounts()),
                delta("itemsSold", cur.itemsSold(), prev.itemsSold()), delta("variety", cur.variety(), prev.variety()),
                delta("prescriptions", cur.prescriptions(), prev.prescriptions()),
                delta("payerAmount", cur.payerAmount(), prev.payerAmount()), delta("expenses", cur.expenses(), prev.expenses()));

        ZoneId zone = zone();
        Timestamp a = Timestamp.from(from.atStartOfDay(zone).toInstant());
        Timestamp b = Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant());
        String sold = "s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?";

        long[][] cells = new long[7][24];
        long[][] revenue = new long[7][24];
        long[] max = {0};
        jdbc.query("""
                select extract(isodow from s.completed_at at time zone ?)::int, extract(hour from s.completed_at at time zone ?)::int,
                       count(*), coalesce(sum(s.total), 0)
                from sales s where %s group by 1, 2
                """.formatted(sold), rs -> {
            int d = rs.getInt(1) - 1;
            int h = rs.getInt(2);
            cells[d][h] = rs.getLong(3);
            revenue[d][h] = rs.getLong(4);
            max[0] = Math.max(max[0], cells[d][h]);
        }, zone.getId(), zone.getId(), a, b);

        // net par mode : encaissé moins remboursé (avoirs répartis par mode), comme le tableau de bord et la caisse
        List<Slice> payments = dashboard.payments(from, to).stream().filter(p -> p.net() != 0)
                .map(p -> new Slice(p.method(), p.net(), p.sales())).toList();
        List<Slice> categories = slices("""
                select coalesce(c.name, 'Sans catégorie'), coalesce(sum(l.line_total), 0), count(distinct s.id)
                from sale_lines l join sales s on s.id = l.sale_id left join products p on p.id = l.product_id
                     left join categories c on c.id = p.category_id
                where %s group by 1 order by 2 desc
                """.formatted(sold), a, b);
        List<Slice> customers = slices("""
                select case when s.payer_id is not null then 'Tiers payant'
                            when s.customer_id is not null then 'Client enregistré' else 'Client de passage' end,
                       coalesce(sum(s.total), 0), count(*)
                from sales s where %s group by 1 order by 2 desc
                """.formatted(sold), a, b);
        List<Slice> baskets = slices("""
                select case when s.total < 2000 then '< 2 000' when s.total < 5000 then '2 000 – 5 000'
                            when s.total < 10000 then '5 000 – 10 000' when s.total < 25000 then '10 000 – 25 000'
                            when s.total < 50000 then '25 000 – 50 000' else '≥ 50 000' end as bucket,
                       coalesce(sum(s.total), 0), count(*), min(s.total)
                from sales s where %s group by 1 order by 4
                """.formatted(sold), a, b);
        Long[] notes = {0L, 0L};
        jdbc.query("select coalesce(sum(total), 0), count(*) from credit_notes where created_at >= ? and created_at < ?",
                rs -> {
                    notes[0] = rs.getLong(1);
                    notes[1] = rs.getLong(2);
                }, a, b);
        Long active = jdbc.queryForObject("""
                select count(distinct (s.completed_at at time zone ?)::date) from sales s where %s
                """.formatted(sold), Long.class, zone.getId(), a, b);

        return new Stats(from, to, pFrom, pTo, g.name(), cur, prev, deltas, dashboard.series(from, to, g),
                dashboard.series(pFrom, pTo, g), new Heatmap(cells, revenue, max[0]), payments, categories, customers, baskets,
                dashboard.topProducts(from, to, DashboardService.TopBy.REVENUE, 10),
                dashboard.topProducts(from, to, DashboardService.TopBy.MARGIN, 10),
                dashboard.topProducts(from, to, DashboardService.TopBy.QUANTITY, 10),
                dashboard.cashiers(from, to), notes[0], notes[1], active == null ? 0 : active);
    }

    private List<Slice> slices(String sql, Object... args) {
        List<Slice> out = new ArrayList<>();
        jdbc.query(sql, rs -> {
            out.add(new Slice(rs.getString(1), rs.getLong(2), rs.getLong(3)));
        }, args);
        return out;
    }

    private static Delta delta(String key, long cur, long prev) {
        BigDecimal pct = prev == 0 ? null : BigDecimal.valueOf((cur - prev) * 100)
                .divide(BigDecimal.valueOf(Math.abs(prev)), 1, RoundingMode.HALF_UP);
        return new Delta(key, cur, prev, pct);
    }

    private ZoneId zone() {
        String tz = tenants.findById(TenantContext.requireTenantId()).map(t -> t.getTimezone()).orElse(null);
        return ZoneId.of(tz == null ? "Africa/Dakar" : tz);
    }
}
