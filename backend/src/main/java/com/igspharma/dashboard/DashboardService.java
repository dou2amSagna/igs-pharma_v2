package com.igspharma.dashboard;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.importexport.Tabular;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.domain.CreditNote;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tableau de bord et statistiques : CRJ par équipe avec comparaisons (veille, semaine, année précédente),
 * alertes consolidées, séries pour les graphiques, palmarès des articles, fréquentation horaire,
 * classement des caisses, valeur du stock, articles dormants, relances des créances clients.
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    @Schema(description = "Indicateurs d'une période")
    /**
     * @param itemsSold  quantités vendues (boîtes et unités de détail), comme le « nombre d'articles » du CRJ v1
     * @param variety    articles distincts vendus
     * @param prescriptions ventes sur ordonnance
     * @param paymentFees frais retenus par les opérateurs (Wave, Orange Money…)
     * @param revenue    ventes nettes : ventes encaissées moins les avoirs (remboursements) faits sur la période ;
     *                   les ventes annulées n'y sont jamais
     * @param sales      factures encaissées, hors annulées et hors factures entièrement remboursées
     * @param grossRevenue ventes encaissées avant déduction des avoirs
     * @param refunds    avoirs (retours d'articles) faits sur la période, et leur montant {@code refundAmount}
     * @param voidedAmount montant des ventes annulées sur la période ({@code voided} en donne le nombre)
     */
    public record Kpis(long revenue, long sales, long averageBasket, long grossMargin, long discounts, long payerAmount,
                       long creditGranted, long expenses, long purchases, long voided, long itemsSold, long variety,
                       long prescriptions, long paymentFees, long grossRevenue, long refunds, long refundAmount,
                       long voidedAmount) {
    }

    /**
     * Marge perdue par un avoir : le montant remboursé, moins le coût des articles remis en stock (lignes de l'avoir,
     * ou part du coût de la vente pour les avoirs repris sans lignes). Rien pour une vente hors officine (VISA).
     */
    private static final String REFUND_MARGIN = """
            case when s.kind <> 'SALE' then 0 else cn.total - case when not cn.restocked then 0
                 when jsonb_array_length(cn.lines) > 0 then coalesce((select sum(l.unit_cost * (x ->> 'quantity')::int)
                      from jsonb_array_elements(cn.lines) x join sale_lines l on l.id = (x ->> 'saleLineId')::uuid), 0)
                 when s.total > 0 then cn.total * s.cost_total / s.total else 0 end end""";

    public record Comparison(String label, Kpis kpis, BigDecimal revenueChangePct) {
    }

    public record Alerts(long expiredBatches, long expiringIn30Days, long expiringIn90Days, long belowMinimum,
                         long outOfStock, long readingsOutOfRangeToday, long cashGapsLast7Days, long openSessions,
                         long overdueSupplierInvoices, long unsentPayerInvoices, long pendingDeliveries) {
    }

    @Schema(description = "Compte rendu journalier (CRJ) avec comparaisons et alertes")
    /**
     * @param paymentMethods net encaissé par mode (encaissé moins remboursé)
     * @param payments       détail par mode : encaissé, remboursé, net
     */
    public record Overview(LocalDate date, Kpis today, List<Comparison> comparisons, SaleDtos.DailySummary teams,
                           Map<String, Long> paymentMethods, Alerts alerts, List<PaymentLine> payments) {
    }

    /**
     * Encaissements d'un mode sur une période : ventes encaissées (hors annulées) et remboursements des avoirs faits
     * sur la période, répartis par mode. CREDIT = ventes à crédit (les avoirs gardés sur le compte du client y sont
     * déduits) ; THIRD_PARTY = part du tiers payant. La somme des nets égale les ventes nettes.
     *
     * @param sales  ventes ayant un paiement dans ce mode
     * @param refunds avoirs ayant une part remboursée dans ce mode
     */
    @Schema(description = "Encaissé, remboursé et net d'un mode de paiement sur une période")
    public record PaymentLine(String method, long received, long refunded, long net, long sales, long refunds, long fees) {
    }

    public record SeriesPoint(String period, long revenue, long sales, long grossMargin, long averageBasket) {
    }

    public record TopProduct(UUID productId, String name, BigDecimal quantityBoxes, long revenue, long margin, long sales) {
    }

    public record HourPoint(int hour, long sales, long revenue) {
    }

    public record CashierStat(UUID cashierId, String cashierName, long sales, long revenue, long averageBasket,
                              long discounts, long voided, long voidedAmount) {
    }

    public record StockValue(long products, long productsInStock, long valueAtCost, long valueAtSalePrice,
                             long expiredValueAtCost, List<DormantProduct> dormant) {
    }

    public record DormantProduct(UUID productId, String name, int boxes, long valueAtCost, LocalDate lastSale) {
    }

    @Schema(description = "Créance client à relancer, avec un lien WhatsApp prêt à l'emploi")
    public record Receivable(UUID customerId, String name, String phone, long balance, LocalDate oldestCharge,
                             long daysOutstanding, String whatsappLink) {
    }

    public record ExportFile(byte[] content, String filename, String contentType) {
    }

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final SaleService sales;

    // ================================================================ CRJ

    @Transactional(readOnly = true)
    public Overview overview(LocalDate date) {
        Kpis today = kpis(date, date);
        List<Comparison> comparisons = List.of(
                compare("Veille", today, date.minusDays(1)),
                compare("Même jour la semaine dernière", today, date.minusWeeks(1)),
                compare("Même jour l'an dernier", today, date.minusYears(1)));
        List<PaymentLine> payments = payments(date, date);
        Map<String, Long> methods = new LinkedHashMap<>();
        payments.forEach(p -> methods.put(p.method(), p.net()));
        return new Overview(date, today, comparisons, sales.daily(date), methods, alerts(date), payments);
    }

    private Comparison compare(String label, Kpis current, LocalDate other) {
        Kpis k = kpis(other, other);
        BigDecimal pct = k.revenue() == 0 ? null : BigDecimal.valueOf((current.revenue() - k.revenue()) * 100)
                .divide(BigDecimal.valueOf(k.revenue()), 1, RoundingMode.HALF_UP);
        return new Comparison(label, k, pct);
    }

    @Transactional(readOnly = true)
    /** Encaissements par mode sur une période (voir {@link PaymentLine}), du plus gros net au plus petit. */
    public List<PaymentLine> payments(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de fin précède la date de début");
        }
        ZoneId zone = zone();
        Timestamp a = start(from, zone);
        Timestamp b = start(to.plusDays(1), zone);
        Map<String, long[]> by = new LinkedHashMap<>(); // received, refunded, sales, refunds, fees
        jdbc.query("""
                select p.method, sum(p.amount), count(distinct s.id), coalesce(sum(p.fee_amount), 0)
                from sale_payments p join sales s on s.id = p.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                group by 1
                """, rs -> {
            long[] v = by.computeIfAbsent(rs.getString(1), k -> new long[5]);
            v[0] += rs.getLong(2);
            v[2] += rs.getLong(3);
            v[4] += rs.getLong(4);
        }, a, b);
        // avoirs : chaque part va à son mode ; un avoir gardé sur le compte du client diminue le crédit client
        jdbc.query("""
                select case when x ->> 'method' = 'CUSTOMER_CREDIT' then 'CREDIT' else x ->> 'method' end,
                       sum((x ->> 'amount')::bigint), count(distinct cn.id)
                from credit_notes cn cross join lateral jsonb_array_elements(%s) x
                where cn.created_at >= ? and cn.created_at < ?
                group by 1
                """.formatted(CreditNote.SPLIT_SQL), rs -> {
            long[] v = by.computeIfAbsent(rs.getString(1), k -> new long[5]);
            v[1] += rs.getLong(2);
            v[3] += rs.getLong(3);
        }, a, b);
        return by.entrySet().stream()
                .map(e -> new PaymentLine(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[0] - e.getValue()[1],
                        e.getValue()[2], e.getValue()[3], e.getValue()[4]))
                .sorted(Comparator.comparingLong(PaymentLine::net).reversed())
                .toList();
    }

    /** Ligne vendue à un autre prix que le prix catalogue (prix modifié à la caisse). */
    public record PriceOverrideLine(UUID saleId, String saleNumber, Instant soldAt, String status, String cashierName,
                                    String customerName, UUID productId, String label, String mode, int quantity,
                                    long listPrice, long unitPrice, long difference, String note) {
    }

    /** Prix modifiés à la caisse sur la période (ventes encaissées ou annulées), les plus récents d'abord. */
    public List<PriceOverrideLine> priceOverrides(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de fin précède la date de début");
        }
        ZoneId zone = zone();
        return jdbc.query("""
                select s.id, s.number, s.completed_at, s.status, s.cashier_name, s.customer_name, l.product_id, l.label,
                       l.mode, l.quantity, l.list_price, l.unit_price, l.price_note
                from sale_lines l join sales s on s.id = l.sale_id
                where l.list_price is not null and s.kind = 'SALE' and s.status in ('COMPLETED', 'VOIDED')
                  and s.completed_at >= ? and s.completed_at < ?
                order by s.completed_at desc, l.line_no
                limit 1000
                """, (rs, i) -> {
            long list = rs.getLong(11);
            long price = rs.getLong(12);
            int qty = rs.getInt(10);
            Timestamp at = rs.getTimestamp(3);
            return new PriceOverrideLine(rs.getObject(1, UUID.class), rs.getString(2), at == null ? null : at.toInstant(),
                    rs.getString(4), rs.getString(5), rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8),
                    rs.getString(9), qty, list, price, (price - list) * qty, rs.getString(13));
        }, start(from, zone), start(to.plusDays(1), zone));
    }

    public Kpis kpis(LocalDate from, LocalDate to) {
        ZoneId zone = zone();
        Timestamp a = start(from, zone);
        Timestamp b = start(to.plusDays(1), zone);
        Map<String, Object> s = jdbc.queryForMap("""
                select coalesce(sum(total), 0) as revenue,
                       count(*) filter (where not exists (select 1 from sale_lines l where l.sale_id = sales.id)
                                        or exists (select 1 from sale_lines l where l.sale_id = sales.id
                                                   and l.returned_qty < l.quantity)) as n,
                       coalesce(sum(case when kind = 'SALE' then total - cost_total else 0 end), 0) as margin,
                       coalesce(sum(discount_total), 0) as discounts, coalesce(sum(payer_amount), 0) as payer
                from sales where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?
                """, a, b);
        long credit = jdbc.queryForObject("""
                select coalesce(sum(p.amount), 0) from sale_payments p join sales s on s.id = p.sale_id
                where s.status = 'COMPLETED' and p.method = 'CREDIT' and s.completed_at >= ? and s.completed_at < ?
                """, Long.class, a, b);
        // annulations datées du jour de l'annulation ; avoirs du jour où ils sont faits (même règle que la comptabilité)
        Map<String, Object> v = jdbc.queryForMap("""
                select count(*) as n, coalesce(sum(total), 0) as amount from sales
                where status = 'VOIDED' and kind in ('SALE', 'VISA')
                  and coalesce(voided_at, completed_at) >= ? and coalesce(voided_at, completed_at) < ?
                """, a, b);
        Map<String, Object> r = jdbc.queryForMap("""
                select count(*) as n, coalesce(sum(cn.total), 0) as amount, coalesce(sum(%s), 0) as margin
                from credit_notes cn join sales s on s.id = cn.sale_id
                where cn.created_at >= ? and cn.created_at < ?
                """.formatted(REFUND_MARGIN), a, b);
        long expenses = jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from expenses where status = 'RECORDED' and expense_date between ? and ?
                """, Long.class, Date.valueOf(from), Date.valueOf(to));
        long purchases = jdbc.queryForObject("""
                select coalesce(sum(total_ttc), 0) from deliveries where status = 'VALIDATED' and delivered_on between ? and ?
                """, Long.class, Date.valueOf(from), Date.valueOf(to));
        Map<String, Object> lines = jdbc.queryForMap("""
                select coalesce(sum(l.quantity - l.returned_qty), 0) as items, count(distinct l.product_id) as variety
                from sale_lines l join sales s on s.id = l.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                """, a, b);
        long prescriptions = jdbc.queryForObject("""
                select count(*) from sales where status = 'COMPLETED' and kind in ('SALE', 'VISA')
                  and (rx_required or prescription_number is not null) and completed_at >= ? and completed_at < ?
                """, Long.class, a, b);
        long fees = jdbc.queryForObject("""
                select coalesce(sum(p.fee_amount), 0) from sale_payments p join sales s on s.id = p.sale_id
                where s.status = 'COMPLETED' and s.completed_at >= ? and s.completed_at < ?
                """, Long.class, a, b);
        long gross = ((Number) s.get("revenue")).longValue();
        long refundAmount = ((Number) r.get("amount")).longValue();
        long revenue = gross - refundAmount;
        long n = ((Number) s.get("n")).longValue();
        return new Kpis(revenue, n, n == 0 ? 0 : Math.max(0, revenue) / n,
                ((Number) s.get("margin")).longValue() - ((Number) r.get("margin")).longValue(),
                ((Number) s.get("discounts")).longValue(), ((Number) s.get("payer")).longValue(), credit, expenses,
                purchases, ((Number) v.get("n")).longValue(), ((Number) lines.get("items")).longValue(),
                ((Number) lines.get("variety")).longValue(), prescriptions, fees, gross, ((Number) r.get("n")).longValue(),
                refundAmount, ((Number) v.get("amount")).longValue());
    }

    @Transactional(readOnly = true)
    public Alerts alerts(LocalDate date) {
        ZoneId zone = zone();
        Date d = Date.valueOf(date);
        return new Alerts(
                count("select count(*) from batches where expiry_date < ? and (sealed_boxes > 0 or loose_units > 0)", d),
                count("select count(*) from batches where expiry_date >= ? and expiry_date < ? and (sealed_boxes > 0 or loose_units > 0)",
                        d, Date.valueOf(date.plusDays(30))),
                count("select count(*) from batches where expiry_date >= ? and expiry_date < ? and (sealed_boxes > 0 or loose_units > 0)",
                        d, Date.valueOf(date.plusDays(90))),
                count("""
                        select count(*) from products p where p.status = 'ACTIVE' and p.track_stock and p.reorder_min > 0
                          and coalesce((select sum(b.sealed_boxes) from batches b where b.product_id = p.id
                                        and (b.expiry_date is null or b.expiry_date >= ?)), 0) <= p.reorder_min
                        """, d),
                count("""
                        select count(*) from products p where p.status = 'ACTIVE' and p.track_stock
                          and not exists (select 1 from batches b where b.product_id = p.id
                                          and (b.sealed_boxes > 0 or b.loose_units > 0)
                                          and (b.expiry_date is null or b.expiry_date >= ?))
                        """, d),
                count("select count(*) from readings where out_of_range and recorded_at >= ? and recorded_at < ?",
                        start(date, zone), start(date.plusDays(1), zone)),
                count("select count(*) from cash_sessions where cash_difference <> 0 and closed_at >= ?",
                        start(date.minusDays(6), zone)),
                count("select count(*) from cash_sessions where status = 'OPEN'"),
                count("select count(*) from supplier_invoices where status in ('UNPAID', 'PARTIAL') and due_date < ?", d),
                count("select count(*) from payer_invoices where status = 'DRAFT'"),
                count("select count(*) from deliveries where status = 'DRAFT'"));
    }

    private long count(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0 : v;
    }

    // ============================================================ graphiques

    public enum Granularity { DAY, WEEK, MONTH }

    @Transactional(readOnly = true)
    public List<SeriesPoint> series(LocalDate from, LocalDate to, Granularity g) {
        checkPeriod(from, to, 3660);
        ZoneId zone = zone();
        String unit = switch (g) {
            case DAY -> "day";
            case WEEK -> "week";
            case MONTH -> "month";
        };
        String fmt = g == Granularity.MONTH ? "YYYY-MM" : "YYYY-MM-DD";
        List<SeriesPoint> out = new ArrayList<>();
        // ventes nettes : les avoirs sont déduits de la période où ils sont faits
        jdbc.query("""
                select p, sum(rev), sum(n), sum(margin) from (
                  select to_char(date_trunc(?, completed_at at time zone ?), ?) as p, total as rev, 1 as n,
                         case when kind = 'SALE' then total - cost_total else 0 end as margin
                  from sales where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?
                  union all
                  select to_char(date_trunc(?, cn.created_at at time zone ?), ?), -cn.total, 0, -(%s)
                  from credit_notes cn join sales s on s.id = cn.sale_id where cn.created_at >= ? and cn.created_at < ?
                ) t group by 1 order by 1
                """.formatted(REFUND_MARGIN), rs -> {
            long n = rs.getLong(3);
            out.add(new SeriesPoint(rs.getString(1), rs.getLong(2), n, rs.getLong(4), n == 0 ? 0 : Math.max(0, rs.getLong(2)) / n));
        }, unit, zone.getId(), fmt, start(from, zone), start(to.plusDays(1), zone),
                unit, zone.getId(), fmt, start(from, zone), start(to.plusDays(1), zone));
        return out;
    }

    public enum TopBy { REVENUE, QUANTITY, MARGIN }

    @Transactional(readOnly = true)
    public List<TopProduct> topProducts(LocalDate from, LocalDate to, TopBy by, int limit) {
        checkPeriod(from, to, 3660);
        ZoneId zone = zone();
        String order = switch (by) {
            case REVENUE -> "revenue";
            case QUANTITY -> "qty";
            case MARGIN -> "margin";
        };
        List<TopProduct> out = new ArrayList<>();
        jdbc.query("""
                select l.product_id, p.name,
                       sum(case when l.mode = 'UNIT' then (l.quantity - l.returned_qty)::numeric / greatest(p.units_per_box, 1)
                                else l.quantity - l.returned_qty end) as qty,
                       sum(l.line_total * (l.quantity - l.returned_qty) / greatest(l.quantity, 1)) as revenue,
                       sum((l.line_total - l.unit_cost * l.quantity) * (l.quantity - l.returned_qty) / greatest(l.quantity, 1)) as margin,
                       count(distinct l.sale_id) as n
                from sale_lines l join sales s on s.id = l.sale_id join products p on p.id = l.product_id
                where s.status = 'COMPLETED' and s.kind = 'SALE' and s.completed_at >= ? and s.completed_at < ?
                group by l.product_id, p.name
                order by\s""" + order + " desc limit ?", rs -> {
            out.add(new TopProduct(rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3).setScale(2, RoundingMode.HALF_UP),
                    rs.getLong(4), rs.getLong(5), rs.getLong(6)));
        }, start(from, zone), start(to.plusDays(1), zone), Math.max(1, Math.min(limit, 200)));
        return out;
    }

    /** Fréquentation : nombre de ventes et CA par heure de la journée. */
    @Transactional(readOnly = true)
    public List<HourPoint> hourly(LocalDate from, LocalDate to) {
        checkPeriod(from, to, 366);
        ZoneId zone = zone();
        long[][] by = new long[24][2];
        jdbc.query("""
                select h, sum(n), sum(rev) from (
                  select extract(hour from completed_at at time zone ?)::int as h, 1 as n, total as rev
                  from sales where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?
                  union all
                  select extract(hour from created_at at time zone ?)::int, 0, -total
                  from credit_notes where created_at >= ? and created_at < ?
                ) t group by 1
                """, rs -> {
            by[rs.getInt(1)][0] = rs.getLong(2);
            by[rs.getInt(1)][1] = rs.getLong(3);
        }, zone.getId(), start(from, zone), start(to.plusDays(1), zone), zone.getId(), start(from, zone), start(to.plusDays(1), zone));
        List<HourPoint> out = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            out.add(new HourPoint(h, by[h][0], by[h][1]));
        }
        return out;
    }

    /** Classement des caisses : CA, panier moyen, remises, annulations par caissier. */
    @Transactional(readOnly = true)
    public List<CashierStat> cashiers(LocalDate from, LocalDate to) {
        checkPeriod(from, to, 3660);
        ZoneId zone = zone();
        List<CashierStat> out = new ArrayList<>();
        jdbc.query("""
                select cashier_id, max(cashier_name),
                       count(*) filter (where status = 'COMPLETED'),
                       coalesce(sum(total) filter (where status = 'COMPLETED'), 0),
                       coalesce(sum(discount_total) filter (where status = 'COMPLETED'), 0),
                       count(*) filter (where status = 'VOIDED'),
                       coalesce(sum(total) filter (where status = 'VOIDED'), 0)
                from sales where status in ('COMPLETED', 'VOIDED') and kind in ('SALE', 'VISA')
                  and completed_at >= ? and completed_at < ? and cashier_id is not null
                group by cashier_id order by 4 desc
                """, rs -> {
            long n = rs.getLong(3);
            out.add(new CashierStat(rs.getObject(1, UUID.class), rs.getString(2), n, rs.getLong(4), n == 0 ? 0 : rs.getLong(4) / n,
                    rs.getLong(5), rs.getLong(6), rs.getLong(7)));
        }, start(from, zone), start(to.plusDays(1), zone));
        return out;
    }

    /** Valeur du stock (coût et prix de vente), valeur périmée et articles dormants (sans vente depuis N jours). */
    @Transactional(readOnly = true)
    public StockValue stockValue(int dormantDays) {
        LocalDate today = LocalDate.now(zone());
        Map<String, Object> v = jdbc.queryForMap("""
                select count(distinct p.id) as products,
                       count(distinct p.id) filter (where b.sealed_boxes > 0 or b.loose_units > 0) as in_stock,
                       coalesce(sum(b.sealed_boxes * b.purchase_price_box
                                    + b.loose_units * b.purchase_price_box / greatest(p.units_per_box, 1))
                                filter (where b.expiry_date is null or b.expiry_date >= ?), 0) as cost,
                       coalesce(sum(b.sealed_boxes * p.sale_price_box
                                    + b.loose_units * coalesce(p.retail_price, p.sale_price_box / greatest(p.units_per_box, 1)))
                                filter (where b.expiry_date is null or b.expiry_date >= ?), 0) as sale,
                       coalesce(sum(b.sealed_boxes * b.purchase_price_box
                                    + b.loose_units * b.purchase_price_box / greatest(p.units_per_box, 1))
                                filter (where b.expiry_date < ?), 0) as expired
                from products p left join batches b on b.product_id = p.id
                where p.status = 'ACTIVE'
                """, Date.valueOf(today), Date.valueOf(today), Date.valueOf(today));
        List<DormantProduct> dormant = new ArrayList<>();
        jdbc.query("""
                select p.id, p.name, sum(b.sealed_boxes), sum(b.sealed_boxes * b.purchase_price_box),
                       (select max(s.completed_at)::date from sale_lines l join sales s on s.id = l.sale_id
                        where l.product_id = p.id and s.status = 'COMPLETED') as last_sale
                from products p join batches b on b.product_id = p.id
                where p.status = 'ACTIVE' and b.sealed_boxes > 0
                group by p.id, p.name
                having coalesce((select max(s.completed_at) from sale_lines l join sales s on s.id = l.sale_id
                                 where l.product_id = p.id and s.status = 'COMPLETED'), 'epoch'::timestamptz) < ?
                   and min(b.received_at) < ?
                order by 4 desc limit 100
                """, rs -> {
            Date last = rs.getDate(5);
            dormant.add(new DormantProduct(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getLong(4),
                    last == null ? null : last.toLocalDate()));
        }, Timestamp.from(java.time.Instant.now().minus(dormantDays, ChronoUnit.DAYS)),
                Timestamp.from(java.time.Instant.now().minus(dormantDays, ChronoUnit.DAYS)));
        return new StockValue(((Number) v.get("products")).longValue(), ((Number) v.get("in_stock")).longValue(),
                ((Number) v.get("cost")).longValue(), ((Number) v.get("sale")).longValue(),
                ((Number) v.get("expired")).longValue(), dormant);
    }

    /** Clients débiteurs (bons / moratoires) avec ancienneté et lien de relance WhatsApp. */
    @Transactional(readOnly = true)
    public List<Receivable> receivables(int minDays) {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        LocalDate today = LocalDate.now(ZoneId.of(t.getTimezone()));
        List<Receivable> out = new ArrayList<>();
        jdbc.query("""
                select c.id, c.name, coalesce(c.whatsapp, c.phone),
                       sum(case when m.type in ('CHARGE', 'ADJUSTMENT') then m.amount else -m.amount end) as balance,
                       min(m.created_at) filter (where m.type = 'CHARGE')::date
                from customers c join account_movements m on m.account_type = 'CUSTOMER' and m.account_id = c.id
                group by c.id, c.name, c.whatsapp, c.phone
                having sum(case when m.type in ('CHARGE', 'ADJUSTMENT') then m.amount else -m.amount end) > 0
                order by 4 desc
                """, rs -> {
            Date oldest = rs.getDate(5);
            long days = oldest == null ? 0 : ChronoUnit.DAYS.between(oldest.toLocalDate(), today);
            if (days < minDays) {
                return;
            }
            String phone = rs.getString(3);
            long balance = rs.getLong(4);
            out.add(new Receivable(rs.getObject(1, UUID.class), rs.getString(2), phone, balance,
                    oldest == null ? null : oldest.toLocalDate(), days, whatsapp(phone, rs.getString(2), balance, t)));
        });
        return out;
    }

    public static String whatsapp(String phone, String name, long balance, Tenant t) {
        if (phone == null) {
            return null;
        }
        String digits = phone.replaceAll("\\D", "");
        if (digits.length() == 9) {
            digits = "221" + digits; // numéro sénégalais sans indicatif
        }
        String text = "Bonjour " + name + ", la " + t.getName() + " vous rappelle un solde de "
                + String.format(java.util.Locale.FRANCE, "%,d", balance).replace(' ', ' ').replace(' ', ' ')
                + " F à régler. Merci.";
        return "https://wa.me/" + digits + "?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    // ============================================================== exports

    @Transactional(readOnly = true)
    public ExportFile export(String report, LocalDate from, LocalDate to, String format) {
        List<String> headers;
        List<List<Object>> rows = new ArrayList<>();
        switch (report) {
            case "top-products" -> {
                headers = List.of("Article", "Quantité (boîtes)", "CA", "Marge", "Ventes");
                topProducts(from, to, TopBy.REVENUE, 200).forEach(p -> rows.add(List.of(p.name(), p.quantityBoxes(), p.revenue(),
                        p.margin(), p.sales())));
            }
            case "cashiers" -> {
                headers = List.of("Caissier", "Ventes", "CA", "Panier moyen", "Remises", "Annulations", "Montant annulé");
                cashiers(from, to).forEach(c -> rows.add(List.of(c.cashierName(), c.sales(), c.revenue(), c.averageBasket(),
                        c.discounts(), c.voided(), c.voidedAmount())));
            }
            case "sales" -> {
                headers = List.of("Période", "CA", "Ventes", "Marge", "Panier moyen");
                series(from, to, Granularity.DAY).forEach(p -> rows.add(List.of(p.period(), p.revenue(), p.sales(),
                        p.grossMargin(), p.averageBasket())));
            }
            default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Rapport inconnu : " + report);
        }
        boolean xlsx = "XLSX".equalsIgnoreCase(format);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (xlsx) {
                Tabular.writeXlsx(out, report, headers, rows);
            } else {
                Tabular.writeCsv(out, headers, rows);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return new ExportFile(out.toByteArray(), report + "-" + from + "-" + to + (xlsx ? ".xlsx" : ".csv"),
                xlsx ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "text/csv;charset=UTF-8");
    }

    // ============================================================ utilitaires

    private static void checkPeriod(LocalDate from, LocalDate to, int maxDays) {
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > maxDays) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période invalide (maximum " + maxDays + " jours)");
        }
    }

    // ================================================ activité de la page de vente (« Détails »)

    /** Session de caisse de la journée : chiffre net (ventes encaissées moins avoirs faits dans la session). */
    public record ActivitySession(UUID id, String number, String team, String cashierName, String status, Instant openedAt,
                                  Instant closedAt, long sales, long revenue, boolean mine) {
    }

    @Schema(description = "Indicateurs d'une caisse, d'une équipe ou de la journée")
    public record ActivityKpis(long revenue, long grossRevenue, long sales, long averageBasket, long grossMargin,
                               long discounts, long payerAmount, long voided, long voidedAmount, long refunds,
                               long refundAmount, long itemsSold) {
    }

    /**
     * @param scope    DAY (journée, minuit à minuit), TEAM (ventes de la journée faites par cette équipe : Matin + Soir +
     *                 Garde + sans équipe = journée) ou SESSION (une caisse, toutes ses ventes)
     * @param fullView le titulaire voit toutes les caisses ; un vendeur ne voit que la caisse en cours et les siennes
     * @param teams    chiffre net de chaque équipe dans la journée (ventes moins avoirs du jour), pour les onglets
     */
    @Schema(description = "Activité de la page de vente : journée, équipe (matin, soir, garde) ou caisse")
    public record Activity(LocalDate date, String scope, String team, UUID sessionId, String sessionNumber, boolean fullView,
                           ActivityKpis kpis, ActivityKpis yesterday, List<PaymentLine> payments,
                           List<ActivitySession> sessions, Map<String, Long> teams, List<SaleDtos.SaleResponse> recent) {
    }

    /**
     * Chiffres de la page de vente. Le titulaire (droit cash:validate, ou un profil sans caisse comme le comptable) voit la
     * journée, chaque équipe et chaque caisse ; un vendeur voit la caisse en cours de la pharmacie, sinon la dernière qu'il a ouverte dans la journée.
     */
    @Transactional(readOnly = true)
    public Activity activity(LocalDate day, String team, UUID sessionId, UUID userId, boolean fullView) {
        ZoneId zone = zone();
        LocalDate date = day == null ? LocalDate.now(zone) : day;
        Timestamp a = start(date, zone);
        Timestamp b = start(date.plusDays(1), zone);
        boolean today = date.equals(LocalDate.now(zone));
        List<ActivitySession> all = jdbc.query("""
                select cs.id, cs.number, cs.team, cs.cashier_id, cs.cashier_name, cs.status, cs.opened_at, cs.closed_at,
                       (select count(*) from sales s where s.session_id = cs.id and s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA')),
                       coalesce((select sum(s.total) from sales s where s.session_id = cs.id and s.status = 'COMPLETED'
                                 and s.kind in ('SALE', 'VISA')), 0)
                       - coalesce((select sum(cn.total) from credit_notes cn where cn.session_id = cs.id), 0)
                from cash_sessions cs
                where (cs.opened_at >= ? and cs.opened_at < ?) or (? and cs.status = 'OPEN')
                   or exists (select 1 from sales x where x.session_id = cs.id and x.completed_at >= ? and x.completed_at < ?)
                order by cs.opened_at
                """, (rs, i) -> {
            UUID cashier = rs.getObject(4, UUID.class);
            Timestamp closed = rs.getTimestamp(8);
            return new ActivitySession(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(5),
                    rs.getString(6), rs.getTimestamp(7).toInstant(), closed == null ? null : closed.toInstant(), rs.getLong(9),
                    rs.getLong(10), userId.equals(cashier));
        }, a, b, today, a, b);
        List<ActivitySession> visible = fullView ? all : all.stream().filter(s -> s.mine() || "OPEN".equals(s.status())).toList();
        String t = team == null || team.isBlank() ? null : team.trim().toUpperCase();
        ActivitySession chosen = sessionId == null ? null : visible.stream().filter(s -> s.id().equals(sessionId)).findFirst()
                .orElseGet(() -> sessionOf(sessionId, userId, fullView));
        if (!fullView && chosen == null) {
            // vendeur : la caisse en cours (la sienne d'abord, sinon celle de la pharmacie), sinon sa dernière caisse du jour
            chosen = visible.stream().filter(s -> "OPEN".equals(s.status()))
                    .reduce((x, z) -> x.mine() ? x : z)
                    .orElse(visible.isEmpty() ? null : visible.get(visible.size() - 1));
        }
        Map<String, Long> teams = new LinkedHashMap<>();
        if (fullView) {
            // ventes du jour par équipe (équipe de la caisse au moment de la vente), avoirs du jour par équipe de leur caisse
            jdbc.query("""
                    select coalesce(team, 'SANS_EQUIPE'), sum(total) from sales
                    where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?
                    group by 1
                    """, rs -> {
                teams.merge(rs.getString(1), rs.getLong(2), Long::sum);
            }, a, b);
            jdbc.query("""
                    select coalesce(x.team, 'SANS_EQUIPE'), sum(cn.total) from credit_notes cn
                    left join cash_sessions x on x.id = cn.session_id
                    where cn.created_at >= ? and cn.created_at < ?
                    group by 1
                    """, rs -> {
                teams.merge(rs.getString(1), -rs.getLong(2), Long::sum);
            }, a, b);
        }
        List<UUID> recentIds;
        ActivityKpis k;
        ActivityKpis y = null;
        List<PaymentLine> pays;
        String scope;
        if (chosen != null) {
            scope = "SESSION";
            Filter fl = Filter.session(chosen.id());
            k = scopeKpis(fl);
            pays = scopePayments(fl);
            recentIds = recentIds(fl);
            t = chosen.team();
        } else if (!fullView) {
            scope = "SESSION";
            k = new ActivityKpis(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
            pays = List.of();
            recentIds = List.of();
        } else if (t != null) {
            scope = "TEAM";
            Filter fl = Filter.team(t, a, b);
            k = scopeKpis(fl);
            pays = scopePayments(fl);
            recentIds = recentIds(fl);
        } else {
            scope = "DAY";
            k = of(kpis(date, date));
            y = of(kpis(date.minusDays(1), date.minusDays(1)));
            pays = payments(date, date);
            recentIds = jdbc.queryForList("""
                    select id from sales where status in ('COMPLETED', 'VOIDED') and kind in ('SALE', 'VISA')
                      and completed_at >= ? and completed_at < ? order by completed_at desc limit 10
                    """, UUID.class, a, b);
        }
        return new Activity(date, scope, t, chosen == null ? null : chosen.id(), chosen == null ? null : chosen.number(),
                fullView, k, y, pays, visible, teams, sales.responses(recentIds));
    }

    /** Session hors de la journée demandée (garde de la veille, caisse plus ancienne) : la sienne, ou toutes pour le titulaire. */
    private ActivitySession sessionOf(UUID id, UUID userId, boolean fullView) {
        List<ActivitySession> one = jdbc.query("""
                select cs.id, cs.number, cs.team, cs.cashier_id, cs.cashier_name, cs.status, cs.opened_at, cs.closed_at
                from cash_sessions cs where cs.id = ?
                """, (rs, i) -> {
            Timestamp closed = rs.getTimestamp(8);
            return new ActivitySession(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(5),
                    rs.getString(6), rs.getTimestamp(7).toInstant(), closed == null ? null : closed.toInstant(), 0, 0,
                    userId.equals(rs.getObject(4, UUID.class)));
        }, id);
        if (one.isEmpty()) {
            throw ApiException.notFound("Session de caisse");
        }
        if (!fullView && !one.get(0).mine() && !"OPEN".equals(one.get(0).status())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Chiffres réservés à la caisse en cours et à vos caisses");
        }
        return one.get(0);
    }

    private static ActivityKpis of(Kpis k) {
        return new ActivityKpis(k.revenue(), k.grossRevenue(), k.sales(), k.averageBasket(), k.grossMargin(), k.discounts(),
                k.payerAmount(), k.voided(), k.voidedAmount(), k.refunds(), k.refundAmount(), k.itemsSold());
    }

    /**
     * Périmètre du détail : conditions SQL sur la vente (alias {@code s}) encaissée, la vente annulée et l'avoir (alias
     * {@code cn}), avec leurs paramètres.
     */
    private record Filter(String sale, Object[] saleArgs, String voided, Object[] voidedArgs, String note, Object[] noteArgs) {

        /** Une caisse : toutes ses ventes, annulations et avoirs, quel que soit le jour. */
        static Filter session(UUID id) {
            Object[] one = {id};
            return new Filter("s.session_id = ?", one, "s.session_id = ?", one, "cn.session_id = ?", one);
        }

        /** Une équipe dans la journée [a, b) : ventes faites par l'équipe, avoirs faits dans une de ses caisses. */
        static Filter team(String team, Timestamp a, Timestamp b) {
            boolean none = "SANS_EQUIPE".equals(team);
            String t = none ? "s.team is null" : "s.team = ?";
            String n = none ? "(cn.session_id is null or exists (select 1 from cash_sessions x where x.id = cn.session_id and x.team is null))"
                    : "exists (select 1 from cash_sessions x where x.id = cn.session_id and x.team = ?)";
            Object[] day = {a, b};
            Object[] withTeam = {team, a, b};
            return new Filter(t + " and s.completed_at >= ? and s.completed_at < ?", none ? day : withTeam,
                    t + " and coalesce(s.voided_at, s.completed_at) >= ? and coalesce(s.voided_at, s.completed_at) < ?",
                    none ? day : withTeam,
                    "cn.created_at >= ? and cn.created_at < ? and " + n, none ? day : new Object[]{a, b, team});
        }
    }

    /** Indicateurs du périmètre (mêmes règles que {@link #kpis} : chiffre net des avoirs, annulations à part). */
    private ActivityKpis scopeKpis(Filter f) {
        Map<String, Object> s = jdbc.queryForMap("""
                select coalesce(sum(s.total), 0) as revenue,
                       count(*) filter (where not exists (select 1 from sale_lines l where l.sale_id = s.id)
                                        or exists (select 1 from sale_lines l where l.sale_id = s.id
                                                   and l.returned_qty < l.quantity)) as n,
                       coalesce(sum(case when s.kind = 'SALE' then s.total - s.cost_total else 0 end), 0) as margin,
                       coalesce(sum(s.discount_total), 0) as discounts, coalesce(sum(s.payer_amount), 0) as payer
                from sales s where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and %s
                """.formatted(f.sale()), f.saleArgs());
        Map<String, Object> v = jdbc.queryForMap("""
                select count(*) as n, coalesce(sum(s.total), 0) as amount from sales s
                where s.status = 'VOIDED' and s.kind in ('SALE', 'VISA') and %s
                """.formatted(f.voided()), f.voidedArgs());
        Map<String, Object> r = jdbc.queryForMap("""
                select count(*) as n, coalesce(sum(cn.total), 0) as amount, coalesce(sum(%s), 0) as margin
                from credit_notes cn join sales s on s.id = cn.sale_id where %s
                """.formatted(REFUND_MARGIN, f.note()), f.noteArgs());
        Long items = jdbc.queryForObject("""
                select coalesce(sum(l.quantity - l.returned_qty), 0) from sale_lines l join sales s on s.id = l.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and %s
                """.formatted(f.sale()), Long.class, f.saleArgs());
        long gross = ((Number) s.get("revenue")).longValue();
        long refundAmount = ((Number) r.get("amount")).longValue();
        long revenue = gross - refundAmount;
        long n = ((Number) s.get("n")).longValue();
        return new ActivityKpis(revenue, gross, n, n == 0 ? 0 : Math.max(0, revenue) / n,
                ((Number) s.get("margin")).longValue() - ((Number) r.get("margin")).longValue(),
                ((Number) s.get("discounts")).longValue(), ((Number) s.get("payer")).longValue(),
                ((Number) v.get("n")).longValue(), ((Number) v.get("amount")).longValue(), ((Number) r.get("n")).longValue(),
                refundAmount, items == null ? 0 : items);
    }

    /** Encaissé, remboursé et net par mode pour le périmètre (même règle que {@link #payments}). */
    private List<PaymentLine> scopePayments(Filter f) {
        Map<String, long[]> by = new LinkedHashMap<>();
        jdbc.query("""
                select p.method, sum(p.amount), count(distinct s.id), coalesce(sum(p.fee_amount), 0)
                from sale_payments p join sales s on s.id = p.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and %s
                group by 1
                """.formatted(f.sale()), rs -> {
            long[] x = by.computeIfAbsent(rs.getString(1), key -> new long[5]);
            x[0] += rs.getLong(2);
            x[2] += rs.getLong(3);
            x[4] += rs.getLong(4);
        }, f.saleArgs());
        jdbc.query("""
                select case when x ->> 'method' = 'CUSTOMER_CREDIT' then 'CREDIT' else x ->> 'method' end,
                       sum((x ->> 'amount')::bigint), count(distinct cn.id)
                from credit_notes cn cross join lateral jsonb_array_elements(%s) x
                where %s
                group by 1
                """.formatted(CreditNote.SPLIT_SQL, f.note()), rs -> {
            long[] x = by.computeIfAbsent(rs.getString(1), key -> new long[5]);
            x[1] += rs.getLong(2);
            x[3] += rs.getLong(3);
        }, f.noteArgs());
        return by.entrySet().stream()
                .map(e -> new PaymentLine(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[0] - e.getValue()[1],
                        e.getValue()[2], e.getValue()[3], e.getValue()[4]))
                .sorted(Comparator.comparingLong(PaymentLine::net).reversed())
                .toList();
    }

    private List<UUID> recentIds(Filter f) {
        return jdbc.queryForList("""
                select s.id from sales s where s.status in ('COMPLETED', 'VOIDED') and s.kind in ('SALE', 'VISA') and %s
                order by coalesce(s.completed_at, s.created_at) desc limit 10
                """.formatted(f.sale()), UUID.class, f.saleArgs());
    }

    private static Timestamp start(LocalDate d, ZoneId zone) {
        return Timestamp.from(d.atStartOfDay(zone).toInstant());
    }

    private ZoneId zone() {
        return ZoneId.of(tenants.findById(TenantContext.requireTenantId()).orElseThrow().getTimezone());
    }
}
