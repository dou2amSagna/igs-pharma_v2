package com.igspharma.report;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.importexport.Tabular;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.report.ReportDtos.Column;
import com.igspharma.report.ReportDtos.ReportInfo;
import com.igspharma.report.ReportDtos.ReportResult;
import com.igspharma.report.ReportDtos.Summary;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Rapports calculés en base (agrégats SQL, filtrés par la RLS sur la pharmacie courante) : ventes par vendeur,
 * TVA, rotation (ABC), compte de résultat mensuel, anomalies de coût, historique des prix, état du stock
 * valorisé, lots, mouvements, inventaires, caisses, dettes fournisseurs, comptes clients...
 * Chaque rapport déclare les droits qui permettent de le lire.
 */
@Service
@RequiredArgsConstructor
public class ReportService {

    static final String SALES = "Ventes";
    static final String MARGINS = "Marges";
    static final String STOCK = "Stock";
    static final String FINANCE = "Finance";
    static final String CONTROL = "Contrôle";

    private static final Set<String> SALES_READERS = Set.of("PERM_finance:read", "PERM_cash:validate");
    private static final Set<String> STOCK_READERS = Set.of("PERM_stock:read", "PERM_finance:read");
    private static final Set<String> FINANCE_READERS = Set.of("PERM_finance:read");
    private static final Set<String> CONTROL_READERS = Set.of("PERM_cash:validate", "PERM_audit:read");

    /** Unités par boîte effectives (1 si la vente au détail n'est pas activée), comme Product#effectiveUnitsPerBox. */
    private static final String UPB = "(case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end)";
    /** Coût d'une boîte du lot (prix du lot, sinon prix de la fiche). */
    private static final String BOX_COST = "(case when b.purchase_price_box > 0 then b.purchase_price_box else p.purchase_price_box end)";
    private static final String SOLD = "s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?";

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final Pattern DISCOUNT_REASON = Pattern.compile("(?i)motif de (?:la )?remise\\s*:\\s*([^\\n]+)");

    private record Period(LocalDate from, LocalDate to, Timestamp a, Timestamp b, String tz, ZoneId zone) {
        long days() {
            return ChronoUnit.DAYS.between(from, to) + 1;
        }
    }

    private record Def(ReportInfo info, Set<String> readers, Function<Period, ReportResult> run) {
    }

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final AuditService audit;
    private final Map<String, Def> defs = new LinkedHashMap<>();

    {
        def("sales_by_seller", "Ventes par vendeur", SALES, "Ventes, chiffre d'affaires, marge, remises et annulations de chaque vendeur.", SALES_READERS, this::salesBySeller);
        def("tax_summary", "Récapitulatif de la TVA", SALES, "Base hors taxe, TVA et TTC par taux, calculés sur les lignes vendues.", SALES_READERS, this::taxSummary);
        def("discount_reasons", "Remises et motifs", SALES, "Chaque vente remisée, avec le montant, le motif et la personne qui l'a accordée.", SALES_READERS, this::discountReasons);
        def("rotation", "Rotation des ventes (ABC)", SALES, "Quantités, CA et marge par article, classe A/B/C (80 % / 15 % / 5 % du CA), couverture du stock.", SALES_READERS, this::rotation);
        def("stockouts", "Ruptures sur articles vendus", SALES, "Articles vendus sur la période dont le stock est aujourd'hui épuisé.", STOCK_READERS, this::stockouts);
        def("monthly_pnl", "Compte de résultat simplifié par mois", MARGINS, "CA, avoirs, TVA, remises, coût des ventes, marge brute, ristournes et dépenses, mois par mois.", FINANCE_READERS, this::monthlyPnl);
        def("cost_anomalies", "Anomalies : coût supérieur au prix", MARGINS, "Lignes vendues dont le coût d'achat dépasse le prix de vente (erreur de prix ou de conversion boîte / unité).", SALES_READERS, this::costAnomalies);
        def("margins_supplier", "Marges par fournisseur", MARGINS, "CA, coût et marge selon le fournisseur du lot vendu.", FINANCE_READERS, this::marginsSupplier);
        def("price_history", "Historique des changements de prix", MARGINS, "Ancien et nouveau prix d'achat, de vente et de détail, avec la date et l'auteur.", STOCK_READERS, this::priceHistory);
        def("stock_by_category", "État du stock valorisé par catégorie", STOCK, "Lots, boîtes, unités, valeur au prix d'achat et au prix public, par catégorie.", STOCK_READERS, this::stockByCategory);
        def("stock_lots", "État du stock lot par lot", STOCK, "Chaque lot en stock : péremption, boîtes, vrac, coût, valeur, état (périmé, bloqué, à surveiller).", STOCK_READERS, this::stockLots);
        def("blocked_lots", "Lots bloqués", STOCK, "Lots retirés de la vente (rappel, défaut) avec le motif.", STOCK_READERS, this::blockedLots);
        def("stock_movements", "Mouvements de stock", STOCK, "Chaque entrée et sortie de la période, avec le motif et la personne.", STOCK_READERS, this::stockMovements);
        def("inventory_results", "Inventaires et écarts", STOCK, "Inventaires de la période : lignes comptées, écarts en unités et en valeur.", STOCK_READERS, this::inventoryResults);
        def("never_received", "Articles jamais reçus ni vendus", STOCK, "Fiches actives sans lot, sans réception et sans vente : candidates au nettoyage du catalogue.", STOCK_READERS, this::neverReceived);
        def("cash_sessions", "Sessions de caisse et écarts", FINANCE, "Fond, attendu, compté et écart de chaque session, avec le motif et la validation.", CONTROL_READERS, this::cashSessions);
        def("supplier_invoices", "Factures fournisseurs et échéances", FINANCE, "Factures de la période et factures encore dues : payé, reste, retard.", FINANCE_READERS, this::supplierInvoices);
        def("supplier_orders", "Commandes fournisseurs par statut", FINANCE, "Nombre et montant des commandes par fournisseur et par statut.", FINANCE_READERS, this::supplierOrders);
        def("customer_accounts", "Comptes clients (dettes et avoirs)", FINANCE, "Solde de chaque client : ce qu'il doit, ou l'avoir qu'il garde.", Set.of("PERM_finance:read", "PERM_credit:manage"), this::customerAccounts);
        def("expenses_by_category", "Dépenses par catégorie", FINANCE, "Nombre, montant et TVA des dépenses par catégorie.", FINANCE_READERS, this::expensesByCategory);
        def("same_person", "Préparées et encaissées par la même personne", CONTROL, "Ventes passées par un comptoir et encaissées par la personne qui les a préparées.", CONTROL_READERS, this::samePerson);
    }

    private void def(String key, String title, String section, String description, Set<String> readers,
                     Function<Period, ReportResult> run) {
        defs.put(key, new Def(new ReportInfo(key, title, section, description, true), readers, run));
    }

    // ------------------------------------------------------------------ catalogue et exécution

    /** Rapports que l'utilisateur courant peut lire. */
    public List<ReportInfo> catalog() {
        return defs.values().stream().filter(this::allowed).map(Def::info).toList();
    }

    @Transactional(readOnly = true)
    public ReportResult run(String key, LocalDate from, LocalDate to) {
        Def d = defs.get(key);
        if (d == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Rapport inconnu : " + key);
        }
        if (!allowed(d)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        LocalDate f = from == null ? LocalDate.now(zone()) : from;
        LocalDate t = to == null ? f : to;
        if (t.isBefore(f)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de fin précède la date de début");
        }
        if (ChronoUnit.DAYS.between(f, t) > 3660) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période limitée à 10 ans");
        }
        ZoneId z = zone();
        return d.run().apply(new Period(f, t, Timestamp.from(f.atStartOfDay(z).toInstant()),
                Timestamp.from(t.plusDays(1).atStartOfDay(z).toInstant()), z.getId(), z));
    }

    /** Export CSV (séparateur « ; », UTF-8 avec BOM) ou Excel, colonnes en français. */
    @Transactional
    public void export(String key, LocalDate from, LocalDate to, Tabular.Format format, OutputStream out) throws IOException {
        ReportResult r = run(key, from, to);
        ZoneId z = zone();
        List<String> headers = r.columns().stream().map(Column::label).toList();
        List<List<Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : r.rows()) {
            List<Object> line = new ArrayList<>();
            for (Column c : r.columns()) {
                line.add(cell(row.get(c.key()), c.type(), z));
            }
            rows.add(line);
        }
        if (format == Tabular.Format.XLSX) {
            Tabular.writeXlsx(out, sheetName(r.title()), headers, rows);
        } else {
            Tabular.writeCsv(out, headers, rows);
        }
        audit.record("REPORT_EXPORTED", "Report", null, Map.of("report", key, "format", format.name(),
                "from", String.valueOf(r.from()), "to", String.valueOf(r.to()), "rows", rows.size()));
    }

    static Object cell(Object v, String type, ZoneId z) {
        if (v == null) {
            return "";
        }
        if (v instanceof Instant i) {
            return "date".equals(type) ? D.format(i.atZone(z)) : DT.format(i.atZone(z));
        }
        if (v instanceof LocalDate d) {
            return D.format(d);
        }
        if (v instanceof Boolean b) {
            return b ? "oui" : "non";
        }
        return v;
    }

    private static String sheetName(String title) {
        String s = title.replaceAll("[\\\\/?*\\[\\]:]", " ");
        return s.length() > 31 ? s.substring(0, 31) : s;
    }

    private boolean allowed(Def d) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return false;
        }
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch(d.readers()::contains);
    }

    String filename(String key, LocalDate from, LocalDate to) {
        Def d = defs.get(key);
        String base = d == null ? key : d.info().title();
        String slug = java.text.Normalizer.normalize(base, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replaceAll("[^A-Za-z0-9]+", "-").replaceAll("(^-|-$)", "").toLowerCase();
        return slug + "_" + (from == null ? "" : from) + (to == null || to.equals(from) ? "" : "_" + to);
    }

    // ------------------------------------------------------------------ ventes

    private ReportResult salesBySeller(Period p) {
        List<Map<String, Object>> rows = query("""
                select coalesce(nullif(s.cashier_name, ''), 'Non renseigné') as seller,
                       count(*) filter (where s.status = 'COMPLETED') as sales,
                       coalesce(sum(s.total) filter (where s.status = 'COMPLETED'), 0) as revenue,
                       coalesce(sum(s.total - s.cost_total) filter (where s.status = 'COMPLETED' and s.kind = 'SALE'), 0) as margin,
                       coalesce(sum(s.discount_total) filter (where s.status = 'COMPLETED'), 0) as discounts,
                       count(*) filter (where s.status = 'VOIDED') as voided,
                       coalesce(sum(s.total) filter (where s.status = 'VOIDED'), 0) as voided_amount
                from sales s
                where s.kind in ('SALE', 'VISA') and s.status in ('COMPLETED', 'VOIDED')
                  and s.completed_at >= ? and s.completed_at < ?
                group by 1 order by revenue desc
                """, p.a(), p.b());
        for (Map<String, Object> r : rows) {
            long n = num(r.get("sales"));
            r.put("average_basket", n == 0 ? 0 : num(r.get("revenue")) / n);
            r.put("margin_pct", pct(num(r.get("margin")), num(r.get("revenue"))));
        }
        return result("sales_by_seller", p, List.of(Column.text("seller", "Vendeur"), Column.number("sales", "Ventes"),
                        Column.money("revenue", "Chiffre d'affaires"), Column.money("average_basket", "Panier moyen"),
                        Column.money("margin", "Marge brute"), Column.pct("margin_pct", "Marge %"),
                        Column.money("discounts", "Remises"), Column.number("voided", "Annulations"),
                        Column.money("voided_amount", "Montant annulé")), rows,
                List.of(money("Chiffre d'affaires", sum(rows, "revenue")), number("Ventes", sum(rows, "sales")),
                        money("Remises", sum(rows, "discounts"))));
    }

    private ReportResult taxSummary(Period p) {
        List<Map<String, Object>> rows = query("""
                select coalesce(l.vat_rate, 0) as rate, count(distinct s.id) as sales, count(*) as lines,
                       coalesce(sum(l.line_total), 0) as ttc
                from sale_lines l join sales s on s.id = l.sale_id
                where %s
                group by 1 order by 1
                """.formatted(SOLD), p.a(), p.b());
        for (Map<String, Object> r : rows) {
            BigDecimal rate = dec(r.get("rate"));
            long ttc = num(r.get("ttc"));
            long ht = BigDecimal.valueOf(ttc).multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(100).add(rate), 0, RoundingMode.HALF_UP).longValue();
            r.put("ht", ht);
            r.put("vat", ttc - ht);
        }
        return result("tax_summary", p, List.of(Column.pct("rate", "Taux de TVA"), Column.number("sales", "Ventes"),
                        Column.number("lines", "Lignes"), Column.money("ht", "Base hors taxe"), Column.money("vat", "TVA"),
                        Column.money("ttc", "Total TTC")), rows,
                List.of(money("Base hors taxe", sum(rows, "ht")), money("TVA collectée", sum(rows, "vat")),
                        money("Total TTC", sum(rows, "ttc"))));
    }

    private ReportResult discountReasons(Period p) {
        List<Map<String, Object>> rows = query("""
                select s.number, s.completed_at as date, s.cashier_name as cashier, s.customer_name as customer,
                       s.subtotal, s.discount_total as discount, s.total, s.discount_approved_by as approved_by, s.notes
                from sales s
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.discount_total > 0
                  and s.completed_at >= ? and s.completed_at < ?
                order by s.completed_at
                """, p.a(), p.b());
        for (Map<String, Object> r : rows) {
            Object notes = r.remove("notes");
            Matcher m = DISCOUNT_REASON.matcher(notes == null ? "" : notes.toString());
            r.put("reason", m.find() ? m.group(1).trim() : "");
            r.put("discount_pct", pct(num(r.get("discount")), num(r.get("subtotal"))));
        }
        Map<String, Long> byReason = new TreeMap<>();
        rows.forEach(r -> byReason.merge(r.get("reason").toString().isBlank() ? "Sans motif" : r.get("reason").toString(),
                num(r.get("discount")), Long::sum));
        List<Summary> summary = new ArrayList<>(List.of(money("Remises accordées", sum(rows, "discount")),
                number("Ventes remisées", rows.size())));
        byReason.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(4)
                .forEach(e -> summary.add(money(e.getKey(), e.getValue())));
        return result("discount_reasons", p, List.of(Column.text("number", "Vente"), Column.datetime("date", "Date"),
                Column.text("cashier", "Caissier"), Column.text("customer", "Client"), Column.money("subtotal", "Avant remise"),
                Column.money("discount", "Remise"), Column.pct("discount_pct", "Remise %"), Column.money("total", "Payé"),
                Column.text("reason", "Motif"), Column.text("approved_by", "Accordée par")), rows, summary);
    }

    private ReportResult rotation(Period p) {
        List<Map<String, Object>> rows = query("""
                with sold as (
                    select l.product_id,
                           sum(case when l.mode = 'UNIT' then l.quantity::numeric / %1$s else l.quantity end) as boxes,
                           sum(l.line_total) as revenue, sum(l.line_total - l.unit_cost * l.quantity) as margin,
                           count(distinct s.id) as sales, max(s.completed_at) as last_sale
                    from sale_lines l join sales s on s.id = l.sale_id join products p on p.id = l.product_id
                    where %2$s
                    group by l.product_id)
                select p.name as product, p.dosage, coalesce(c.name, '') as category, round(sold.boxes, 2) as boxes,
                       sold.revenue, sold.margin, sold.sales, sold.last_sale,
                       round(coalesce(st.boxes, 0) + coalesce(st.units, 0)::numeric / %1$s, 2) as stock
                from sold join products p on p.id = sold.product_id
                     left join categories c on c.id = p.category_id
                     left join (select product_id, sum(sealed_boxes) as boxes, sum(loose_units) as units
                                from batches where not blocked and (expiry_date is null or expiry_date >= current_date)
                                group by product_id) st on st.product_id = p.id
                order by sold.revenue desc
                """.formatted(UPB, SOLD), p.a(), p.b());
        long total = sum(rows, "revenue");
        long cumulated = 0;
        for (Map<String, Object> r : rows) {
            long rev = num(r.get("revenue"));
            cumulated += rev;
            BigDecimal share = total == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(cumulated * 100).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
            r.put("share", pct(rev, total));
            r.put("cumulated", share);
            r.put("abc", share.compareTo(BigDecimal.valueOf(80)) <= 0 || cumulated == rev ? "A"
                    : share.compareTo(BigDecimal.valueOf(95)) <= 0 ? "B" : "C");
            BigDecimal perDay = dec(r.get("boxes")).divide(BigDecimal.valueOf(p.days()), 4, RoundingMode.HALF_UP);
            r.put("per_month", perDay.multiply(BigDecimal.valueOf(30)).setScale(1, RoundingMode.HALF_UP));
            r.put("coverage_days", perDay.signum() == 0 ? null : dec(r.get("stock")).divide(perDay, 0, RoundingMode.HALF_UP));
            r.put("margin_pct", pct(num(r.get("margin")), rev));
        }
        Map<String, Long> classes = rows.stream().collect(Collectors.groupingBy(r -> r.get("abc").toString(), TreeMap::new, Collectors.counting()));
        return result("rotation", p, List.of(Column.text("abc", "Classe"), Column.text("product", "Article"),
                        Column.text("dosage", "Dosage"), Column.text("category", "Catégorie"), Column.number("boxes", "Boîtes vendues"),
                        Column.number("per_month", "Par mois"), Column.money("revenue", "CA"), Column.pct("share", "Part du CA"),
                        Column.pct("cumulated", "Cumul"), Column.money("margin", "Marge"), Column.pct("margin_pct", "Marge %"),
                        Column.number("sales", "Ventes"), Column.number("stock", "Stock (boîtes)"),
                        Column.number("coverage_days", "Couverture (jours)"), Column.datetime("last_sale", "Dernière vente")), rows,
                List.of(number("Articles vendus", rows.size()), number("Classe A", classes.getOrDefault("A", 0L)),
                        number("Classe B", classes.getOrDefault("B", 0L)), number("Classe C", classes.getOrDefault("C", 0L)),
                        money("Chiffre d'affaires", total)));
    }

    private ReportResult stockouts(Period p) {
        List<Map<String, Object>> rows = query("""
                with sold as (
                    select l.product_id, sum(case when l.mode = 'UNIT' then l.quantity::numeric / %1$s else l.quantity end) as boxes,
                           max(s.completed_at) as last_sale
                    from sale_lines l join sales s on s.id = l.sale_id join products p on p.id = l.product_id
                    where %2$s group by l.product_id)
                select p.name as product, p.dosage, round(sold.boxes, 2) as boxes, sold.last_sale, p.reorder_min as minimum,
                       (select sp.name from delivery_lines dl join deliveries d on d.id = dl.delivery_id
                               join suppliers sp on sp.id = d.supplier_id
                        where dl.product_id = p.id and d.status = 'VALIDATED' order by d.delivered_on desc limit 1) as last_supplier
                from sold join products p on p.id = sold.product_id
                where p.status = 'ACTIVE' and p.track_stock
                  and not exists (select 1 from batches b where b.product_id = p.id and not b.blocked
                                  and (b.sealed_boxes > 0 or b.loose_units > 0)
                                  and (b.expiry_date is null or b.expiry_date >= current_date))
                order by sold.boxes desc
                """.formatted(UPB, SOLD), p.a(), p.b());
        return result("stockouts", p, List.of(Column.text("product", "Article"), Column.text("dosage", "Dosage"),
                        Column.number("boxes", "Boîtes vendues"), Column.datetime("last_sale", "Dernière vente"),
                        Column.number("minimum", "Seuil minimum"), Column.text("last_supplier", "Dernier fournisseur")), rows,
                List.of(number("Articles en rupture", rows.size())));
    }

    // ------------------------------------------------------------------ marges

    private ReportResult monthlyPnl(Period p) {
        Map<String, Map<String, Object>> months = new TreeMap<>();
        Function<String, Map<String, Object>> month = m -> months.computeIfAbsent(m, k -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("month", k);
            for (String c : List.of("sales", "revenue", "credit_notes", "vat", "discounts", "cost", "other_income", "expenses")) {
                r.put(c, 0L);
            }
            return r;
        });
        jdbc.query("""
                select to_char(s.completed_at at time zone ?, 'YYYY-MM'), count(*), coalesce(sum(s.total), 0),
                       coalesce(sum(s.discount_total), 0), coalesce(sum(s.cost_total), 0)
                from sales s where %s group by 1
                """.formatted(SOLD), rs -> {
            Map<String, Object> r = month.apply(rs.getString(1));
            r.put("sales", rs.getLong(2));
            r.put("revenue", rs.getLong(3));
            r.put("discounts", rs.getLong(4));
            r.put("cost", rs.getLong(5));
        }, p.tz(), p.a(), p.b());
        jdbc.query("""
                select to_char(s.completed_at at time zone ?, 'YYYY-MM'),
                       coalesce(sum(l.line_total - round(l.line_total * 100.0 / (100 + coalesce(l.vat_rate, 0)))), 0)
                from sale_lines l join sales s on s.id = l.sale_id where %s group by 1
                """.formatted(SOLD), rs -> {
            month.apply(rs.getString(1)).put("vat", rs.getLong(2));
        }, p.tz(), p.a(), p.b());
        jdbc.query("""
                select to_char(created_at at time zone ?, 'YYYY-MM'), coalesce(sum(total), 0) from credit_notes
                where created_at >= ? and created_at < ? group by 1
                """, rs -> {
            month.apply(rs.getString(1)).put("credit_notes", rs.getLong(2));
        }, p.tz(), p.a(), p.b());
        jdbc.query("""
                select to_char(expense_date, 'YYYY-MM'), coalesce(sum(amount), 0) from expenses
                where status = 'RECORDED' and expense_date between ? and ? group by 1
                """, rs -> {
            month.apply(rs.getString(1)).put("expenses", rs.getLong(2));
        }, Date.valueOf(p.from()), Date.valueOf(p.to()));
        jdbc.query("""
                select to_char(coalesce(business_date, operation_date), 'YYYY-MM'), coalesce(sum(amount), 0) from bank_transactions
                where type = 'DEPOSIT' and deposit_kind in ('RISTOURNE', 'AUTRE')
                  and coalesce(business_date, operation_date) between ? and ? group by 1
                """, rs -> {
            month.apply(rs.getString(1)).put("other_income", rs.getLong(2));
        }, Date.valueOf(p.from()), Date.valueOf(p.to()));
        List<Map<String, Object>> rows = new ArrayList<>(months.values());
        for (Map<String, Object> r : rows) {
            long net = num(r.get("revenue")) - num(r.get("credit_notes"));
            long margin = net - num(r.get("vat")) - num(r.get("cost"));
            r.put("net_revenue", net);
            r.put("gross_margin", margin);
            r.put("result", margin + num(r.get("other_income")) - num(r.get("expenses")));
        }
        return result("monthly_pnl", p, List.of(Column.text("month", "Mois"), Column.number("sales", "Ventes"),
                        Column.money("revenue", "CA TTC"), Column.money("credit_notes", "Avoirs"), Column.money("net_revenue", "CA net"),
                        Column.money("vat", "dont TVA"), Column.money("discounts", "Remises"), Column.money("cost", "Coût des ventes"),
                        Column.money("gross_margin", "Marge brute HT"), Column.money("other_income", "Autres recettes"),
                        Column.money("expenses", "Dépenses"), Column.money("result", "Résultat indicatif")), rows,
                List.of(money("CA net", sum(rows, "net_revenue")), money("Marge brute HT", sum(rows, "gross_margin")),
                        money("Dépenses", sum(rows, "expenses")), money("Résultat indicatif", sum(rows, "result"))));
    }

    private ReportResult costAnomalies(Period p) {
        List<Map<String, Object>> rows = query("""
                select s.number, s.completed_at as date, l.label as product,
                       case when l.mode = 'UNIT' then 'Détail' else 'Boîte' end as mode, l.quantity, l.line_total as total,
                       l.unit_cost * l.quantity as cost, l.unit_cost * l.quantity - l.line_total as gap, s.cashier_name as cashier
                from sale_lines l join sales s on s.id = l.sale_id
                where %s and l.unit_cost * l.quantity > l.line_total
                order by gap desc
                """.formatted(SOLD), p.a(), p.b());
        for (Map<String, Object> r : rows) {
            long total = num(r.get("total"));
            long cost = num(r.get("cost"));
            r.put("diagnosis", total > 0 && cost >= 3 * total ? "Coût anormal : vérifier le prix d'achat ou la conversion boîte / unité"
                    : total == 0 ? "Article offert" : "Vendu à perte");
        }
        return result("cost_anomalies", p, List.of(Column.text("number", "Vente"), Column.datetime("date", "Date"),
                        Column.text("product", "Article"), Column.text("mode", "Vendu en"), Column.number("quantity", "Qté"),
                        Column.money("total", "Total vendu"), Column.money("cost", "Coût d'achat"), Column.money("gap", "Écart"),
                        Column.text("diagnosis", "Diagnostic"), Column.text("cashier", "Caissier")), rows,
                List.of(number("Lignes", rows.size()), money("Écart total", sum(rows, "gap"))));
    }

    private ReportResult marginsSupplier(Period p) {
        List<Map<String, Object>> rows = query("""
                select coalesce(nullif(b.supplier_name, ''), 'Fournisseur non renseigné') as supplier,
                       count(distinct s.id) as sales, count(*) as lines, coalesce(sum(l.line_total), 0) as revenue,
                       coalesce(sum(l.unit_cost * l.quantity), 0) as cost
                from sale_lines l join sales s on s.id = l.sale_id
                     left join batches b on b.id = nullif(l.allocations -> 0 ->> 'batchId', '')::uuid
                where %s
                group by 1 order by revenue desc
                """.formatted(SOLD), p.a(), p.b());
        for (Map<String, Object> r : rows) {
            long m = num(r.get("revenue")) - num(r.get("cost"));
            r.put("margin", m);
            r.put("margin_pct", pct(m, num(r.get("revenue"))));
        }
        return result("margins_supplier", p, List.of(Column.text("supplier", "Fournisseur"), Column.number("sales", "Ventes"),
                        Column.number("lines", "Lignes"), Column.money("revenue", "CA"), Column.money("cost", "Coût"),
                        Column.money("margin", "Marge"), Column.pct("margin_pct", "Marge %")), rows,
                List.of(money("CA", sum(rows, "revenue")), money("Marge", sum(rows, "margin"))));
    }

    private ReportResult priceHistory(Period p) {
        List<Map<String, Object>> rows = query("""
                select x.* from (
                    select h.changed_at as date, p.name as product, p.dosage, h.changed_by as changed_by,
                           lag(h.purchase_price_box) over w as old_purchase, h.purchase_price_box as new_purchase,
                           lag(h.sale_price_box) over w as old_sale, h.sale_price_box as new_sale,
                           lag(h.retail_price) over w as old_retail, h.retail_price as new_retail,
                           row_number() over w as rn
                    from price_history h join products p on p.id = h.product_id
                    window w as (partition by h.product_id order by h.changed_at, h.id)) x
                where x.rn > 1 and x.date >= ? and x.date < ?
                  and (x.old_purchase is distinct from x.new_purchase or x.old_sale is distinct from x.new_sale
                       or x.old_retail is distinct from x.new_retail)
                order by x.date desc
                """, p.a(), p.b());
        for (Map<String, Object> r : rows) {
            r.remove("rn");
            r.put("sale_change", r.get("old_sale") == null ? null : pct(num(r.get("new_sale")) - num(r.get("old_sale")), num(r.get("old_sale"))));
        }
        return result("price_history", p, List.of(Column.datetime("date", "Date"), Column.text("product", "Article"),
                        Column.text("dosage", "Dosage"), Column.money("old_purchase", "Ancien prix d'achat"),
                        Column.money("new_purchase", "Nouveau prix d'achat"), Column.money("old_sale", "Ancien prix public"),
                        Column.money("new_sale", "Nouveau prix public"), Column.pct("sale_change", "Variation"),
                        Column.money("old_retail", "Ancien prix détail"), Column.money("new_retail", "Nouveau prix détail"),
                        Column.text("changed_by", "Par")), rows,
                List.of(number("Changements", rows.size())));
    }

    // ------------------------------------------------------------------ stock

    private ReportResult stockByCategory(Period p) {
        List<Map<String, Object>> rows = query("""
                select coalesce(c.name, 'Sans catégorie') as category, count(distinct p.id) as products, count(b.id) as lots,
                       coalesce(sum(b.sealed_boxes), 0) as boxes, coalesce(sum(b.loose_units), 0) as units,
                       coalesce(sum(b.sealed_boxes * %1$s + round(b.loose_units::numeric * %1$s / %2$s)), 0) as value_cost,
                       coalesce(sum(b.sealed_boxes * p.sale_price_box
                                    + case when p.retail_enabled and p.retail_price is not null then b.loose_units * p.retail_price
                                           else round(b.loose_units::numeric * p.sale_price_box / %2$s) end), 0) as value_sale
                from batches b join products p on p.id = b.product_id left join categories c on c.id = p.category_id
                where b.sealed_boxes > 0 or b.loose_units > 0
                group by 1 order by value_cost desc
                """.formatted(BOX_COST, UPB));
        long total = sum(rows, "value_cost");
        rows.forEach(r -> r.put("share", pct(num(r.get("value_cost")), total)));
        return result("stock_by_category", p, List.of(Column.text("category", "Catégorie"), Column.number("products", "Articles"),
                        Column.number("lots", "Lots"), Column.number("boxes", "Boîtes"), Column.number("units", "Unités (vrac)"),
                        Column.money("value_cost", "Valeur au prix d'achat"), Column.pct("share", "Part"),
                        Column.money("value_sale", "Valeur au prix public")), rows,
                List.of(money("Valeur au prix d'achat", total), money("Valeur au prix public", sum(rows, "value_sale")),
                        number("Lots", sum(rows, "lots")), number("Boîtes", sum(rows, "boxes"))));
    }

    private ReportResult stockLots(Period p) {
        List<Map<String, Object>> rows = lots("b.sealed_boxes > 0 or b.loose_units > 0");
        long expired = rows.stream().filter(r -> "Périmé".equals(r.get("state"))).count();
        long soon = rows.stream().filter(r -> r.get("state").toString().startsWith("Périme")).count();
        return result("stock_lots", p, lotColumns(), rows, List.of(number("Lots", rows.size()),
                money("Valeur au prix d'achat", sum(rows, "value_cost")), number("Lots périmés", expired),
                number("Lots qui périment sous 90 jours", soon),
                number("Lots bloqués", rows.stream().filter(r -> "Bloqué".equals(r.get("state"))).count())));
    }

    private ReportResult blockedLots(Period p) {
        List<Map<String, Object>> rows = lots("b.blocked");
        return result("blocked_lots", p, lotColumns(), rows, List.of(number("Lots bloqués", rows.size()),
                money("Valeur au prix d'achat", sum(rows, "value_cost"))));
    }

    private List<Map<String, Object>> lots(String where) {
        List<Map<String, Object>> rows = query("""
                select p.name as product, p.dosage, p.internal_code as code, coalesce(c.name, '') as category,
                       coalesce(sh.code, '') as shelf, b.lot_number as lot, b.expiry_date as expiry, b.sealed_boxes as boxes,
                       b.loose_units as units, %1$s as unit_cost,
                       b.sealed_boxes * %1$s + round(b.loose_units::numeric * %1$s / %2$s) as value_cost,
                       p.sale_price_box as public_price, b.received_at as received, coalesce(b.supplier_name, '') as supplier,
                       b.blocked, b.blocked_reason
                from batches b join products p on p.id = b.product_id
                     left join categories c on c.id = p.category_id left join shelves sh on sh.id = p.shelf_id
                where %3$s
                order by p.name, b.expiry_date nulls last
                """.formatted(BOX_COST, UPB, where));
        LocalDate today = LocalDate.now(zone());
        for (Map<String, Object> r : rows) {
            LocalDate exp = (LocalDate) r.get("expiry");
            boolean blocked = Boolean.TRUE.equals(r.remove("blocked"));
            String reason = (String) r.remove("blocked_reason");
            r.put("state", blocked ? "Bloqué" : exp == null ? "Sans péremption" : exp.isBefore(today) ? "Périmé"
                    : exp.isBefore(today.plusDays(90)) ? "Périme dans " + ChronoUnit.DAYS.between(today, exp) + " j" : "OK");
            r.put("note", blocked ? reason : "");
        }
        return rows;
    }

    private static List<Column> lotColumns() {
        return List.of(Column.text("product", "Article"), Column.text("dosage", "Dosage"), Column.text("code", "Code"),
                Column.text("category", "Catégorie"), Column.text("shelf", "Rayon"), Column.text("lot", "Lot"),
                Column.date("expiry", "Péremption"), Column.number("boxes", "Boîtes"), Column.number("units", "Vrac (unités)"),
                Column.money("unit_cost", "Coût boîte"), Column.money("value_cost", "Valeur (achat)"),
                Column.money("public_price", "Prix public"), Column.datetime("received", "Reçu le"),
                Column.text("supplier", "Fournisseur"), Column.text("state", "État"), Column.text("note", "Motif du blocage"));
    }

    private ReportResult stockMovements(Period p) {
        List<Map<String, Object>> rows = query("""
                select m.created_at as date, p.name as product, p.dosage, coalesce(b.lot_number, '') as lot,
                       m.movement_type as type, coalesce(m.reason, '') as reason, m.boxes_delta as boxes, m.units_delta as units,
                       coalesce(m.reference_type, '') || case when m.reference_id is null then '' else ' ' || m.reference_id end as reference,
                       coalesce(m.comment, '') as comment, coalesce(m.user_name, '') as by_user
                from stock_movements m join products p on p.id = m.product_id left join batches b on b.id = m.batch_id
                where m.created_at >= ? and m.created_at < ?
                order by m.created_at desc, m.id desc limit 50000
                """, p.a(), p.b());
        Map<String, String> labels = Map.of("OPENING", "Stock d'ouverture", "RECEIPT", "Réception", "ADJUSTMENT", "Ajustement",
                "DECONDITION", "Déconditionnement", "INVENTORY", "Inventaire", "SALE", "Vente", "RETURN", "Retour client",
                "SUPPLIER_RETURN", "Retour fournisseur");
        rows.forEach(r -> r.put("type", labels.getOrDefault(String.valueOf(r.get("type")), String.valueOf(r.get("type")))));
        return result("stock_movements", p, List.of(Column.datetime("date", "Date"), Column.text("product", "Article"),
                        Column.text("dosage", "Dosage"), Column.text("lot", "Lot"), Column.text("type", "Mouvement"),
                        Column.text("reason", "Motif"), Column.number("boxes", "Boîtes"), Column.number("units", "Unités"),
                        Column.text("reference", "Référence"), Column.text("comment", "Note"), Column.text("by_user", "Par")), rows,
                List.of(number("Mouvements", rows.size()),
                        number("Entrées (boîtes)", rows.stream().mapToLong(r -> Math.max(0, num(r.get("boxes")))).sum()),
                        number("Sorties (boîtes)", rows.stream().mapToLong(r -> Math.max(0, -num(r.get("boxes")))).sum())));
    }

    private ReportResult inventoryResults(Period p) {
        List<Map<String, Object>> rows = query("""
                select c.name, c.scope, c.status, c.started_at as started, c.closed_at as closed, coalesce(c.closed_by, '') as closed_by,
                       (select count(*) from inventory_counts k where k.campaign_id = c.id) as counts,
                       count(r.id) as lines, coalesce(sum(r.diff_units), 0) as diff_units,
                       coalesce(sum(r.value_diff) filter (where r.value_diff > 0), 0) as surplus,
                       coalesce(sum(r.value_diff) filter (where r.value_diff < 0), 0) as shortage,
                       coalesce(sum(r.value_diff), 0) as net
                from inventory_campaigns c left join inventory_results r on r.campaign_id = c.id
                where coalesce(c.closed_at, c.started_at, c.created_at) >= ? and coalesce(c.closed_at, c.started_at, c.created_at) < ?
                group by c.id order by coalesce(c.closed_at, c.started_at, c.created_at) desc
                """, p.a(), p.b());
        Map<String, String> st = Map.of("PLANNED", "Prévu", "IN_PROGRESS", "En cours", "CLOSED", "Validé", "CANCELLED", "Annulé");
        Map<String, String> sc = Map.of("FULL", "Complet", "PARTIAL", "Partiel");
        rows.forEach(r -> {
            r.put("status", st.getOrDefault(String.valueOf(r.get("status")), String.valueOf(r.get("status"))));
            r.put("scope", sc.getOrDefault(String.valueOf(r.get("scope")), String.valueOf(r.get("scope"))));
        });
        return result("inventory_results", p, List.of(Column.text("name", "Inventaire"), Column.text("scope", "Périmètre"),
                        Column.text("status", "Statut"), Column.datetime("started", "Démarré le"), Column.datetime("closed", "Validé le"),
                        Column.text("closed_by", "Validé par"), Column.number("counts", "Comptages"), Column.number("lines", "Lignes"),
                        Column.number("diff_units", "Écart (unités)"), Column.money("surplus", "Excédents"),
                        Column.money("shortage", "Manquants"), Column.money("net", "Écart net")), rows,
                List.of(number("Inventaires", rows.size()), money("Écart net", sum(rows, "net"))));
    }

    private ReportResult neverReceived(Period p) {
        List<Map<String, Object>> rows = query("""
                select p.internal_code as code, p.name as product, p.dosage, p.form, coalesce(c.name, '') as category,
                       p.sale_price_box as public_price, p.created_at as created
                from products p left join categories c on c.id = p.category_id
                where p.status = 'ACTIVE' and p.merged_into_id is null
                  and not exists (select 1 from batches b where b.product_id = p.id)
                  and not exists (select 1 from sale_lines l where l.product_id = p.id)
                  and not exists (select 1 from delivery_lines d where d.product_id = p.id)
                  and not exists (select 1 from purchase_order_lines o where o.product_id = p.id)
                order by p.name
                """);
        return result("never_received", p, List.of(Column.text("code", "Code"), Column.text("product", "Article"),
                        Column.text("dosage", "Dosage"), Column.text("form", "Forme"), Column.text("category", "Catégorie"),
                        Column.money("public_price", "Prix public"), Column.datetime("created", "Créée le")), rows,
                List.of(number("Fiches jamais utilisées", rows.size())));
    }

    // ------------------------------------------------------------------ finance

    private ReportResult cashSessions(Period p) {
        List<Map<String, Object>> rows = query("""
                select cs.number, cs.cashier_name as cashier, coalesce(cs.team, '') as team, cs.opened_at as opened,
                       cs.closed_at as closed, cs.opening_float, cs.expected_cash, cs.counted_cash, cs.cash_difference as difference,
                       coalesce(cs.difference_reason, '') as reason, cs.status, coalesce(cs.validated_by, '') as validated_by
                from cash_sessions cs where cs.opened_at >= ? and cs.opened_at < ?
                order by cs.opened_at desc
                """, p.a(), p.b());
        Map<String, String> st = Map.of("OPEN", "Ouverte", "CLOSED", "Clôturée", "VALIDATED", "Validée");
        rows.forEach(r -> r.put("status", st.getOrDefault(String.valueOf(r.get("status")), String.valueOf(r.get("status")))));
        long gaps = rows.stream().filter(r -> num(r.get("difference")) != 0).count();
        return result("cash_sessions", p, List.of(Column.text("number", "Session"), Column.text("cashier", "Caissier"),
                        Column.text("team", "Équipe"), Column.datetime("opened", "Ouverte le"), Column.datetime("closed", "Clôturée le"),
                        Column.money("opening_float", "Fond"), Column.money("expected_cash", "Espèces attendues"),
                        Column.money("counted_cash", "Espèces comptées"), Column.money("difference", "Écart"),
                        Column.text("reason", "Motif de l'écart"), Column.text("status", "Statut"),
                        Column.text("validated_by", "Revue par")), rows,
                List.of(number("Sessions", rows.size()), number("Avec écart", gaps), money("Écart total", sum(rows, "difference"))));
    }

    private ReportResult supplierInvoices(Period p) {
        List<Map<String, Object>> rows = query("""
                select s.name as supplier, coalesce(i.supplier_invoice_number, '') as reference, i.number, i.invoice_date as issued,
                       i.due_date as due, i.total_ttc as total, i.paid_amount as paid, i.total_ttc - i.paid_amount as remaining,
                       i.status,
                       case when i.status in ('UNPAID', 'PARTIAL') and i.due_date < current_date then current_date - i.due_date else 0 end as days_late
                from supplier_invoices i join suppliers s on s.id = i.supplier_id
                where i.status <> 'CANCELLED' and (i.invoice_date between ? and ? or i.status in ('UNPAID', 'PARTIAL'))
                order by i.due_date nulls last, s.name
                """, Date.valueOf(p.from()), Date.valueOf(p.to()));
        Map<String, String> st = Map.of("UNPAID", "À payer", "PARTIAL", "Payée en partie", "PAID", "Payée");
        rows.forEach(r -> r.put("status", st.getOrDefault(String.valueOf(r.get("status")), String.valueOf(r.get("status")))));
        long late = rows.stream().filter(r -> num(r.get("days_late")) > 0).mapToLong(r -> num(r.get("remaining"))).sum();
        return result("supplier_invoices", p, List.of(Column.text("supplier", "Fournisseur"), Column.text("reference", "Référence"),
                        Column.text("number", "N° interne"), Column.date("issued", "Émise le"), Column.date("due", "Échéance"),
                        Column.money("total", "Montant TTC"), Column.money("paid", "Payé"), Column.money("remaining", "Reste à payer"),
                        Column.text("status", "Statut"), Column.number("days_late", "Jours de retard")), rows,
                List.of(money("Reste à payer", sum(rows, "remaining")), money("dont échu", late), number("Factures", rows.size())));
    }

    private ReportResult supplierOrders(Period p) {
        List<Map<String, Object>> rows = query("""
                select s.name as supplier, o.status, count(*) as orders, coalesce(sum(o.total_ttc), 0) as total
                from purchase_orders o join suppliers s on s.id = o.supplier_id
                where o.created_at >= ? and o.created_at < ?
                group by 1, 2 order by 1, 2
                """, p.a(), p.b());
        Map<String, String> st = Map.of("DRAFT", "Brouillon", "SENT", "Envoyée", "PARTIAL", "Reçue en partie", "RECEIVED", "Reçue",
                "CANCELLED", "Annulée");
        rows.forEach(r -> r.put("status", st.getOrDefault(String.valueOf(r.get("status")), String.valueOf(r.get("status")))));
        return result("supplier_orders", p, List.of(Column.text("supplier", "Fournisseur"), Column.text("status", "Statut"),
                        Column.number("orders", "Commandes"), Column.money("total", "Montant TTC")), rows,
                List.of(number("Commandes", sum(rows, "orders")), money("Montant", sum(rows, "total"))));
    }

    private ReportResult customerAccounts(Period p) {
        List<Map<String, Object>> rows = query("""
                select c.name as customer, coalesce(c.phone, '') as phone, c.credit_limit,
                       coalesce(sum(case when m.type in ('CHARGE', 'ADJUSTMENT') then m.amount else -m.amount end), 0) as balance,
                       max(m.created_at) as last_move, count(m.id) as moves
                from customers c join account_movements m on m.account_type = 'CUSTOMER' and m.account_id = c.id
                group by c.id, c.name, c.phone, c.credit_limit
                order by balance desc
                """);
        rows.forEach(r -> {
            long b = num(r.remove("balance"));
            r.put("owes", Math.max(0, b));
            r.put("credit", Math.max(0, -b));
            r.put("over_limit", num(r.get("credit_limit")) > 0 && b > num(r.get("credit_limit")) ? "Plafond dépassé" : "");
        });
        return result("customer_accounts", p, List.of(Column.text("customer", "Client"), Column.text("phone", "Téléphone"),
                        Column.money("owes", "Doit"), Column.money("credit", "Avoir gardé"), Column.money("credit_limit", "Plafond"),
                        Column.text("over_limit", "Alerte"), Column.number("moves", "Mouvements"),
                        Column.datetime("last_move", "Dernier mouvement")), rows,
                List.of(money("Total dû par les clients", sum(rows, "owes")), money("Avoirs gardés", sum(rows, "credit"))));
    }

    private ReportResult expensesByCategory(Period p) {
        List<Map<String, Object>> rows = query("""
                select coalesce(ec.label, 'Sans catégorie') as category, count(*) as count, coalesce(sum(e.amount), 0) as amount,
                       coalesce(sum(e.vat_amount), 0) as vat
                from expenses e left join expense_categories ec on ec.id = e.category_id
                where e.status = 'RECORDED' and e.expense_date between ? and ?
                group by 1 order by amount desc
                """, Date.valueOf(p.from()), Date.valueOf(p.to()));
        long total = sum(rows, "amount");
        rows.forEach(r -> r.put("share", pct(num(r.get("amount")), total)));
        return result("expenses_by_category", p, List.of(Column.text("category", "Catégorie"), Column.number("count", "Écritures"),
                        Column.money("amount", "Montant"), Column.money("vat", "dont TVA"), Column.pct("share", "Part")), rows,
                List.of(money("Dépenses", total)));
    }

    // ------------------------------------------------------------------ contrôle

    private ReportResult samePerson(Period p) {
        List<Map<String, Object>> rows = query("""
                select s.number, s.completed_at as date, s.cashier_name as person, t.number as ticket, s.total,
                       coalesce(s.discount_total, 0) as discount
                from sales s join dispensing_tickets t on t.sale_id = s.id
                where %s and t.created_by = s.cashier_name
                order by s.completed_at desc
                """.formatted(SOLD), p.a(), p.b());
        return result("same_person", p, List.of(Column.text("number", "Vente"), Column.datetime("date", "Date"),
                        Column.text("person", "Préparée et encaissée par"), Column.text("ticket", "Ticket"),
                        Column.money("total", "Total"), Column.money("discount", "Remise")), rows,
                List.of(number("Ventes", rows.size()), money("Montant", sum(rows, "total"))));
    }

    // ------------------------------------------------------------------ outils

    private List<Map<String, Object>> query(String sql, Object... args) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, args);
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            r.forEach((k, v) -> m.put(k, normalize(v)));
            out.add(m);
        }
        return out;
    }

    private static Object normalize(Object v) {
        if (v instanceof Timestamp t) {
            return t.toInstant();
        }
        if (v instanceof Date d) {
            return d.toLocalDate();
        }
        if (v instanceof java.time.OffsetDateTime o) {
            return o.toInstant();
        }
        if (v instanceof BigDecimal b && b.scale() <= 0) {
            return b.longValue();
        }
        return v;
    }

    private ReportResult result(String key, Period p, List<Column> columns, List<Map<String, Object>> rows, List<Summary> summary) {
        ReportInfo info = defs.get(key).info();
        return new ReportResult(key, info.title(), info.section(), p.from(), p.to(), columns, rows, summary);
    }

    static long num(Object v) {
        if (v == null) {
            return 0;
        }
        if (v instanceof Number n) {
            return n instanceof BigDecimal b ? b.setScale(0, RoundingMode.HALF_UP).longValue() : n.longValue();
        }
        return 0;
    }

    private static BigDecimal dec(Object v) {
        if (v instanceof BigDecimal b) {
            return b;
        }
        if (v instanceof Number n) {
            return BigDecimal.valueOf(n.doubleValue());
        }
        return BigDecimal.ZERO;
    }

    static BigDecimal pct(long part, long total) {
        return total == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }

    private static long sum(List<Map<String, Object>> rows, String key) {
        return rows.stream().mapToLong(r -> num(r.get(key))).sum();
    }

    private static Summary money(String label, long v) {
        return new Summary(label, v, "money");
    }

    private static Summary number(String label, long v) {
        return new Summary(label, v, "number");
    }

    private ZoneId zone() {
        String tz = tenants.findById(TenantContext.requireTenantId()).map(t -> t.getTimezone()).orElse(null);
        return ZoneId.of(tz == null ? "Africa/Dakar" : tz);
    }
}
