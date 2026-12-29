package com.igspharma.stock;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.documents.DocumentMailService;
import com.igspharma.documents.StockReportRenderer;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.stock.ExpiryProfile.Acc;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Rapport de stock (Gestion des stocks › Statistiques, et son PDF) :
 * <ul>
 *   <li>état du stock au jour du rapport : valeur au prix public et au prix de cession, marge estimée, ruptures,
 *       stock bas et surstock, lots bloqués ; péremptions calculées comme dans le rapport d'inventaire
 *       ({@link ExpiryProfile}), calendrier des 12 prochains mois, répartition par rayon ;</li>
 *   <li>sur la période choisie : entrées, sorties et pertes valorisées au prix de cession (mouvements de stock),
 *       ventes (CA, coût, marge, couverture du stock), retraits pour péremption, lots arrivés à péremption,
 *       stock sans vente et articles les plus vendus.</li>
 * </ul>
 * L'état du stock n'est pas reconstitué à une date passée : il est celui du jour du rapport.
 */
@Service
@RequiredArgsConstructor
public class StockReportService {

    public record EmailRequest(@NotBlank @Email @Size(max = 160) String to, @Size(max = 2000) String message) {
    }

    public record Pdf(byte[] content, String fileName) {
    }

    /** Lots à écouler (périmés ou péremption sous 6 mois) gardés dans le rapport. */
    private static final int SOON_TOP = 25;
    private static final int TOP = 10;
    /** Unités par boîte effectives (1 si la vente au détail n'est pas activée), comme Product#effectiveUnitsPerBox. */
    private static final String UPB = "(case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end)";
    /** Coût d'une boîte du lot (prix du lot, sinon prix de la fiche). */
    private static final String BOX_COST = "(case when b.purchase_price_box > 0 then b.purchase_price_box else p.purchase_price_box end)";
    private static final String SOLD = "s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?";

    /** Rubriques des mouvements de la période : clé, libellé, groupe (IN entrées, OUT sorties, LOSS pertes, ADJ corrections). */
    private static final String[][] MOVES = {
            {"RECEIPT", "Réceptions (bons de livraison)", "IN"},
            {"MANUAL_IN", "Entrées manuelles", "IN"},
            {"OPENING", "Stocks d'ouverture (reprise, import)", "IN"},
            {"CUSTOMER_RETURN", "Retours clients (avoirs)", "IN"},
            {"TRANSFER_IN", "Retours des dépôts", "IN"},
            {"SALE", "Ventes (annulations déduites)", "OUT"},
            {"SUPPLIER_RETURN", "Retours fournisseurs", "OUT"},
            {"EXPIRED_RETURN", "Périmés retournés au fournisseur", "OUT"},
            {"TRANSFER_OUT", "Envois aux dépôts", "OUT"},
            {"EXPIRED", "Retraits pour péremption", "LOSS"},
            {"DAMAGED", "Casse", "LOSS"},
            {"OTHER_OUT", "Autres sorties (usage interne, dons...)", "LOSS"},
            {"INVENTORY_PLUS", "Inventaires : excédents", "ADJ"},
            {"INVENTORY_MINUS", "Inventaires : manquants", "ADJ"},
            {"CORRECTION_PLUS", "Corrections (+)", "ADJ"},
            {"CORRECTION_MINUS", "Corrections (-)", "ADJ"}};

    private record Period(LocalDate from, LocalDate to, Timestamp a, Timestamp b) {
        long days() {
            return ChronoUnit.DAYS.between(from, to) + 1;
        }
    }

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final StockReportRenderer renderer;
    private final DocumentMailService mail;

    @Transactional(readOnly = true)
    public Map<String, Object> report(LocalDate from, LocalDate to) {
        ZoneId zone = zone();
        LocalDate today = LocalDate.now(zone);
        LocalDate f = from == null ? today.withDayOfMonth(1) : from;
        LocalDate t = to == null ? today : to;
        if (t.isBefore(f)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de fin précède la date de début");
        }
        if (ChronoUnit.DAYS.between(f, t) > 3660) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période limitée à 10 ans");
        }
        Period p = new Period(f, t, Timestamp.from(f.atStartOfDay(zone).toInstant()),
                Timestamp.from(t.plusDays(1).atStartOfDay(zone).toInstant()));

        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> period = new LinkedHashMap<>();
        period.put("from", f.toString());
        period.put("to", t.toString());
        period.put("days", p.days());
        out.put("period", period);
        out.put("referenceDate", today.toString());
        out.put("generatedAt", Instant.now().toString());

        // ---- état du stock et péremptions (aujourd'hui)
        List<Map<String, Object>> lots = jdbc.queryForList("""
                select p.id as product_id, p.name, b.lot_number, b.expiry_date, b.sealed_boxes, b.loose_units, b.blocked,
                       %1$s as upb, %2$s as box_cost, p.sale_price_box, coalesce(p.vat_rate, 0) as vat,
                       coalesce(nullif(sh.name, ''), sh.code) as shelf
                from batches b join products p on p.id = b.product_id left join shelves sh on sh.id = p.shelf_id
                where (b.sealed_boxes > 0 or b.loose_units > 0) and p.track_stock and p.merged_into_id is null
                """.formatted(UPB, BOX_COST));
        ExpiryProfile profile = new ExpiryProfile(today, SOON_TOP);
        Map<String, Acc> calendar = new LinkedHashMap<>();
        YearMonth first = YearMonth.from(today);
        for (int i = 0; i < 12; i++) {
            calendar.put(first.plusMonths(i).toString(), new Acc());
        }
        Map<String, Shelf> shelves = new HashMap<>();
        Map<UUID, Long> costByProduct = new HashMap<>();
        Map<UUID, Double> boxesByProduct = new HashMap<>();
        Map<UUID, Integer> lotsByProduct = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        Acc blocked = new Acc();
        Acc inPeriod = new Acc();
        Set<UUID> noCost = new HashSet<>();
        Set<UUID> noSale = new HashSet<>();
        long publicHt = 0;
        long boxes = 0;
        long loose = 0;
        for (Map<String, Object> r : lots) {
            UUID pid = (UUID) r.get("product_id");
            int upb = Math.max(1, num(r.get("upb")).intValue());
            int u = num(r.get("sealed_boxes")).intValue() * upb + num(r.get("loose_units")).intValue();
            long boxCost = num(r.get("box_cost")).longValue();
            long sale = num(r.get("sale_price_box")).longValue();
            double qty = (double) u / upb;
            long cost = Math.round((double) boxCost * u / upb);
            long pub = Math.round((double) sale * u / upb);
            double vat = num(r.get("vat")).doubleValue();
            publicHt += vat > 0 ? Math.round(pub / (1 + vat / 100)) : pub;
            boxes += u / upb;
            loose += u % upb;
            if (boxCost <= 0) {
                noCost.add(pid);
            }
            if (sale <= 0) {
                noSale.add(pid);
            }
            String name = (String) r.get("name");
            LocalDate exp = r.get("expiry_date") == null ? null : ((java.sql.Date) r.get("expiry_date")).toLocalDate();
            profile.add(name, (String) r.get("lot_number"), exp, qty, cost, pub);
            if (Boolean.TRUE.equals(r.get("blocked"))) {
                blocked.add(qty, cost, pub);
            }
            if (exp != null) {
                // calendrier : lots pas encore périmés (les périmés sont dans leur tranche)
                Acc month = exp.isBefore(today) ? null : calendar.get(YearMonth.from(exp).toString());
                if (month != null) {
                    month.add(qty, cost, pub);
                }
                if (!exp.isBefore(f) && !exp.isAfter(t)) {
                    inPeriod.add(qty, cost, pub);
                }
            }
            String shelf = r.get("shelf") == null ? "Sans rayon" : (String) r.get("shelf");
            Shelf s = shelves.computeIfAbsent(shelf, Shelf::new);
            s.products.add(pid);
            s.all.add(qty, cost, pub);
            String bucket = ExpiryProfile.bucket(exp, today);
            if (bucket.equals("EXPIRED") || bucket.equals("M3") || bucket.equals("M6")) {
                s.soon.add(qty, cost, pub);
            }
            if (bucket.equals("EXPIRED")) {
                s.expired.add(qty, cost, pub);
            }
            costByProduct.merge(pid, cost, Long::sum);
            boxesByProduct.merge(pid, qty, Double::sum);
            lotsByProduct.merge(pid, 1, Integer::sum);
            names.putIfAbsent(pid, name);
        }
        Acc total = profile.total();
        Map<String, Object> stock = new LinkedHashMap<>();
        stock.put("products", costByProduct.size());
        stock.put("lots", total.lots);
        stock.put("quantity", round(total.qty, 2));
        stock.put("boxes", boxes);
        stock.put("looseUnits", loose);
        stock.put("publicValue", total.pub);
        stock.put("publicHt", publicHt);
        stock.put("costValue", total.cost);
        long margin = publicHt - total.cost;
        stock.put("margin", margin);
        stock.put("marginRate", publicHt > 0 ? round(100.0 * margin / publicHt, 1) : null);
        stock.put("coefficient", total.cost > 0 ? round((double) total.pub / total.cost, 2) : null);
        stock.put("missingCost", noCost.size());
        stock.put("missingSale", noSale.size());
        stock.put("blockedLots", blocked.lots);
        stock.put("blockedCost", blocked.cost);
        stock.putAll(levels());
        out.put("stock", stock);
        out.put("expiry", profile.toMap());

        List<Map<String, Object>> months = new ArrayList<>();
        calendar.forEach((k, a) -> {
            YearMonth ym = YearMonth.parse(k);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("month", k);
            m.put("label", ym.getMonth().getDisplayName(TextStyle.SHORT, Locale.FRANCE) + " " + ym.getYear());
            m.put("lots", a.lots);
            m.put("quantity", round(a.qty, 2));
            m.put("cost", a.cost);
            m.put("public", a.pub);
            months.add(m);
        });
        out.put("calendar", months);

        List<Map<String, Object>> byShelf = new ArrayList<>();
        shelves.values().stream().sorted(Comparator.comparingLong((Shelf s) -> -s.all.cost).thenComparing(s -> s.name)).forEach(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s.name);
            m.put("products", s.products.size());
            m.put("lots", s.all.lots);
            m.put("quantity", round(s.all.qty, 2));
            m.put("cost", s.all.cost);
            m.put("public", s.all.pub);
            m.put("share", total.cost > 0 ? round(100.0 * s.all.cost / total.cost, 1) : null);
            m.put("within6Cost", s.soon.cost);
            m.put("within6Pct", s.all.cost > 0 ? round(100.0 * s.soon.cost / s.all.cost, 1) : null);
            m.put("expiredCost", s.expired.cost);
            byShelf.add(m);
        });
        out.put("shelves", byShelf);

        // ---- période : mouvements, ventes, pertes
        out.put("movements", movements(p));
        Map<String, Object> sales = sales(p, total.cost);
        out.put("sales", sales);
        Map<String, Object> exp = new LinkedHashMap<>();
        exp.put("inPeriodLots", inPeriod.lots);
        exp.put("inPeriodQuantity", round(inPeriod.qty, 2));
        exp.put("inPeriodCost", inPeriod.cost);
        exp.put("lost", expiryLosses(p));
        out.put("periodExpiry", exp);
        out.put("dormant", dormant(p, costByProduct, boxesByProduct, lotsByProduct, names));
        out.put("topSold", topSold(p, boxesByProduct));
        return out;
    }

    @Transactional(readOnly = true)
    public Pdf pdf(LocalDate from, LocalDate to) {
        Map<String, Object> r = report(from, to);
        @SuppressWarnings("unchecked")
        Map<String, Object> period = (Map<String, Object>) r.get("period");
        return new Pdf(renderer.render(r), "Rapport_stock_" + period.get("from") + "_" + period.get("to") + ".pdf");
    }

    /** Envoi du PDF par e-mail (au comptable, par exemple), avec l'en-tête et l'adresse de réponse de la pharmacie. */
    @Transactional
    public DocumentMailService.MailResult email(LocalDate from, LocalDate to, EmailRequest req) {
        Pdf pdf = pdf(from, to);
        return mail.sendDocument(new DocumentMailService.DocumentMailRequest(req.to(), pdf.fileName(),
                Base64.getEncoder().encodeToString(pdf.content()), null, req.message(), "Rapport de stock", "StockReport", null));
    }

    // ------------------------------------------------------------ calculs

    /** Ruptures, stock bas et surstock des articles actifs suivis en stock (mêmes règles que l'écran). */
    private Map<String, Object> levels() {
        Map<String, Object> r = jdbc.queryForMap("""
                with st as (
                    select p.id, p.reorder_min, p.reorder_max, count(b.id) as lots_ever,
                           coalesce(sum((b.sealed_boxes * %1$s + b.loose_units)::numeric / %1$s), 0) as stock
                    from products p left join batches b on b.product_id = p.id
                    where p.track_stock and p.status = 'ACTIVE' and p.merged_into_id is null
                    group by p.id)
                select count(*) as tracked,
                       count(*) filter (where stock <= 0 and lots_ever > 0) as out_of_stock,
                       count(*) filter (where stock <= 0 and lots_ever = 0) as never_received,
                       count(*) filter (where stock > 0 and stock <= coalesce(reorder_min, 0)) as low_stock,
                       count(*) filter (where coalesce(reorder_max, 0) > 0 and stock > reorder_max) as over_stock
                from st
                """.formatted(UPB));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tracked", num(r.get("tracked")).longValue());
        m.put("outOfStock", num(r.get("out_of_stock")).longValue());
        m.put("neverReceived", num(r.get("never_received")).longValue());
        m.put("lowStock", num(r.get("low_stock")).longValue());
        m.put("overStock", num(r.get("over_stock")).longValue());
        return m;
    }

    /** Mouvements de la période, par rubrique, en boîtes et au prix de cession (déconditionnements et régularisations exclus). */
    private Map<String, Object> movements(Period p) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select m.movement_type as type, coalesce(m.reason, '') as reason, coalesce(m.reference_type, '') as ref,
                       sign(m.boxes_delta * %1$s + m.units_delta) as dir, count(*) as lines,
                       sum((m.boxes_delta * %1$s + m.units_delta)::numeric / %1$s) as boxes,
                       sum(round((m.boxes_delta * %1$s + m.units_delta)::numeric * %2$s / %1$s)) as cost
                from stock_movements m join products p on p.id = m.product_id left join batches b on b.id = m.batch_id
                where m.created_at >= ? and m.created_at < ? and m.movement_type not in ('DECONDITION', 'REGULARIZATION')
                group by 1, 2, 3, 4
                """.formatted(UPB, BOX_COST), p.a(), p.b());
        Map<String, double[]> acc = new LinkedHashMap<>();
        for (String[] k : MOVES) {
            acc.put(k[0], new double[3]);
        }
        for (Map<String, Object> r : rows) {
            String key = rubric((String) r.get("type"), (String) r.get("reason"), (String) r.get("ref"), num(r.get("dir")).intValue());
            if (key == null) {
                continue;
            }
            double[] a = acc.get(key);
            a[0] += num(r.get("lines")).doubleValue();
            a[1] += num(r.get("boxes")).doubleValue();
            a[2] += num(r.get("cost")).doubleValue();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        long in = 0;
        long outCost = 0;
        long loss = 0;
        long adj = 0;
        for (String[] k : MOVES) {
            double[] a = acc.get(k[0]);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", k[0]);
            m.put("label", k[1]);
            m.put("group", k[2]);
            m.put("lines", Math.round(a[0]));
            // sorties et pertes en positif (quantités et valeurs qui quittent le stock)
            boolean leaves = k[2].equals("OUT") || k[2].equals("LOSS") || k[0].endsWith("_MINUS");
            m.put("quantity", round(leaves ? -a[1] : a[1], 2));
            long cost = Math.round(leaves ? -a[2] : a[2]);
            m.put("cost", cost);
            out.add(m);
            switch (k[2]) {
                case "IN" -> in += cost;
                case "OUT" -> outCost += cost;
                case "LOSS" -> loss += cost;
                default -> adj += k[0].endsWith("_MINUS") ? -cost : cost;
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rows", out);
        m.put("inCost", in);
        m.put("outCost", outCost);
        m.put("lossCost", loss);
        m.put("adjustCost", adj);
        m.put("netCost", in - outCost - loss + adj);
        return m;
    }

    private static String rubric(String type, String reason, String ref, int dir) {
        return switch (type) {
            case "RECEIPT" -> "MANUAL".equals(ref) ? "MANUAL_IN" : "RECEIPT";
            case "OPENING" -> "OPENING";
            case "RETURN" -> "VOID".equals(reason) || "SALE_CORRECTION".equals(reason) || "SALE_VOID".equals(ref) ? "SALE" : "CUSTOMER_RETURN";
            case "TRANSFER_IN" -> "TRANSFER_IN";
            case "SALE" -> "SALE";
            case "SUPPLIER_RETURN" -> "EXPIRED".equals(reason) ? "EXPIRED_RETURN" : "SUPPLIER_RETURN";
            case "TRANSFER_OUT" -> "TRANSFER_OUT";
            case "INVENTORY" -> dir >= 0 ? "INVENTORY_PLUS" : "INVENTORY_MINUS";
            case "ADJUSTMENT" -> dir < 0 && "EXPIRED".equals(reason) ? "EXPIRED"
                    : dir < 0 && "DAMAGED".equals(reason) ? "DAMAGED"
                    : dir < 0 && "OTHER".equals(reason) ? "OTHER_OUT"
                    : dir >= 0 ? "CORRECTION_PLUS" : "CORRECTION_MINUS";
            default -> null;
        };
    }

    /** Ventes de la période (hors avoirs) : CA, coût, marge, boîtes ; couverture du stock actuel au rythme de la période. */
    private Map<String, Object> sales(Period p, long stockCost) {
        Map<String, Object> r = jdbc.queryForMap("""
                select count(distinct s.id) as tickets, coalesce(sum(l.line_total), 0) as revenue,
                       coalesce(sum(l.unit_cost * l.quantity), 0) as cost,
                       coalesce(sum(case when l.mode = 'UNIT' then l.quantity::numeric / %1$s else l.quantity end), 0) as boxes,
                       count(distinct l.product_id) as products
                from sale_lines l join sales s on s.id = l.sale_id join products p on p.id = l.product_id
                where %2$s
                """.formatted(UPB, SOLD), p.a(), p.b());
        long revenue = num(r.get("revenue")).longValue();
        long cost = num(r.get("cost")).longValue();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tickets", num(r.get("tickets")).longValue());
        m.put("products", num(r.get("products")).longValue());
        m.put("boxes", round(num(r.get("boxes")).doubleValue(), 2));
        m.put("revenue", revenue);
        m.put("cost", cost);
        m.put("margin", revenue - cost);
        m.put("marginRate", revenue > 0 ? round(100.0 * (revenue - cost) / revenue, 1) : null);
        double costPerDay = (double) cost / p.days();
        m.put("costPerDay", Math.round(costPerDay));
        // jours de vente couverts par le stock actuel (au prix de cession), au rythme des ventes de la période
        m.put("coverageDays", costPerDay > 0 ? Math.round(stockCost / costPerDay) : null);
        return m;
    }

    /** Pertes par péremption de la période (retraits et périmés retournés au fournisseur), les plus coûteuses d'abord. */
    private Map<String, Object> expiryLosses(Period p) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select p.name, coalesce(b.lot_number, '') as lot, b.expiry_date as expiry,
                       sum(-(m.boxes_delta * %1$s + m.units_delta)::numeric / %1$s) as boxes,
                       sum(-round((m.boxes_delta * %1$s + m.units_delta)::numeric * %2$s / %1$s)) as cost,
                       bool_or(m.movement_type = 'SUPPLIER_RETURN') as returned
                from stock_movements m join products p on p.id = m.product_id left join batches b on b.id = m.batch_id
                where m.created_at >= ? and m.created_at < ? and m.reason = 'EXPIRED'
                  and m.movement_type in ('ADJUSTMENT', 'SUPPLIER_RETURN') and (m.boxes_delta * %1$s + m.units_delta) < 0
                group by p.id, p.name, b.lot_number, b.expiry_date
                order by cost desc, p.name
                """.formatted(UPB, BOX_COST), p.a(), p.b());
        long cost = 0;
        double qty = 0;
        List<Map<String, Object>> top = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            long c = num(r.get("cost")).longValue();
            double q = num(r.get("boxes")).doubleValue();
            cost += c;
            qty += q;
            if (top.size() < TOP) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", r.get("name"));
                m.put("lot", r.get("lot"));
                m.put("expiry", r.get("expiry") == null ? null : r.get("expiry").toString());
                m.put("quantity", round(q, 2));
                m.put("cost", c);
                m.put("returned", Boolean.TRUE.equals(r.get("returned")));
                top.add(m);
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lots", rows.size());
        m.put("quantity", round(qty, 2));
        m.put("cost", cost);
        m.put("top", top);
        return m;
    }

    /** Articles en stock sans aucune vente sur la période (stock dormant), les plus coûteux d'abord. */
    private Map<String, Object> dormant(Period p, Map<UUID, Long> cost, Map<UUID, Double> qty, Map<UUID, Integer> lots,
                                        Map<UUID, String> names) {
        Set<UUID> sold = new HashSet<>(jdbc.queryForList("""
                select distinct l.product_id from sale_lines l join sales s on s.id = l.sale_id where %s
                """.formatted(SOLD), UUID.class, p.a(), p.b()));
        List<UUID> idle = cost.keySet().stream().filter(id -> !sold.contains(id))
                .sorted(Comparator.comparingLong((UUID id) -> -cost.get(id)).thenComparing(names::get)).toList();
        long c = idle.stream().mapToLong(cost::get).sum();
        long all = cost.values().stream().mapToLong(Long::longValue).sum();
        List<Map<String, Object>> top = new ArrayList<>();
        for (UUID id : idle.stream().limit(TOP).toList()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", names.get(id));
            m.put("lots", lots.get(id));
            m.put("quantity", round(qty.get(id), 2));
            m.put("cost", cost.get(id));
            top.add(m);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("products", idle.size());
        m.put("cost", c);
        m.put("share", all > 0 ? round(100.0 * c / all, 1) : null);
        m.put("top", top);
        return m;
    }

    /** Articles les plus vendus de la période (CA), avec leur stock et sa couverture au rythme de la période. */
    private List<Map<String, Object>> topSold(Period p, Map<UUID, Double> stockBoxes) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select l.product_id, p.name, sum(l.line_total) as revenue,
                       sum(case when l.mode = 'UNIT' then l.quantity::numeric / %1$s else l.quantity end) as boxes
                from sale_lines l join sales s on s.id = l.sale_id join products p on p.id = l.product_id
                where %2$s
                group by l.product_id, p.name order by revenue desc, p.name limit %3$d
                """.formatted(UPB, SOLD, TOP), p.a(), p.b());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            double sold = num(r.get("boxes")).doubleValue();
            double st = stockBoxes.getOrDefault((UUID) r.get("product_id"), 0.0);
            double perDay = sold / p.days();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", r.get("name"));
            m.put("boxes", round(sold, 2));
            m.put("revenue", num(r.get("revenue")).longValue());
            m.put("stock", round(st, 2));
            m.put("coverageDays", perDay > 0 ? Math.round(st / perDay) : null);
            out.add(m);
        }
        return out;
    }

    private static final class Shelf {
        final String name;
        final Set<UUID> products = new HashSet<>();
        final Acc all = new Acc();
        final Acc soon = new Acc();
        final Acc expired = new Acc();

        Shelf(String name) {
            this.name = name;
        }
    }

    private ZoneId zone() {
        return ZoneId.of(tenants.findById(TenantContext.requireTenantId()).orElseThrow().getTimezone());
    }

    private static Number num(Object o) {
        return o instanceof Number n ? n : 0;
    }

    private static double round(double v, int digits) {
        return BigDecimal.valueOf(v).setScale(digits, RoundingMode.HALF_UP).doubleValue();
    }
}
