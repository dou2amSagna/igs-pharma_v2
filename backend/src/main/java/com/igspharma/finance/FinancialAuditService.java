package com.igspharma.finance;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Audit financier du mois : contrôles automatiques (caisse, ventes, remises, annulations, dépenses, fournisseurs,
 * créances tiers payant, sorties d'espèces, stock, comptabilité). Chaque contrôle donne une gravité
 * (bad / warn / info / ok) et la liste des pièces concernées ; « Vérifié » enregistre qui a contrôlé et pourquoi.
 */
@Service
@RequiredArgsConstructor
public class FinancialAuditService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    /** Pénalité par contrôle non vérifié, pour la note sur 100. */
    private static final Map<String, Integer> WEIGHT = Map.of("bad", 12, "warn", 5, "info", 1, "ok", 0);
    /** Remise au-delà de laquelle une vente est signalée (en % du sous-total). */
    private static final double DISCOUNT_ALERT_PCT = 10.0;

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public record Item(String ref, String label, long amount, String go) {
    }

    public record Review(String by, Instant at, String note) {
    }

    public record Check(String category, String id, String label, String why, List<Item> items, int count, long amount,
                        String severity, Review review) {
    }

    public record Report(String month, int score, Map<String, Integer> bySeverity, List<Check> checks) {
    }

    public record ReviewRequest(@NotBlank @Pattern(regexp = "\\d{4}-\\d{2}") String month,
                                @NotBlank @Size(max = 30) String checkId, @Size(max = 500) String note, Boolean undo) {
    }

    private record Range(Timestamp from, Timestamp to, java.sql.Date dFrom, java.sql.Date dTo) {
    }

    private static Range range(YearMonth m) {
        return new Range(Timestamp.from(m.atDay(1).atStartOfDay(DAKAR).toInstant()),
                Timestamp.from(m.plusMonths(1).atDay(1).atStartOfDay(DAKAR).toInstant()),
                java.sql.Date.valueOf(m.atDay(1)), java.sql.Date.valueOf(m.plusMonths(1).atDay(1)));
    }

    private static String money(long v) {
        return String.format(java.util.Locale.FRANCE, "%,d", v).replaceAll("[  ]", " ") + " F";
    }

    private static long abs(Item i) {
        return Math.abs(i.amount());
    }

    @Transactional(readOnly = true)
    public Report report(YearMonth month) {
        YearMonth m = month == null ? YearMonth.now(DAKAR) : month;
        Range r = range(m);
        List<Check> out = new ArrayList<>();
        Map<String, Review> reviews = reviews(m);
        Builder b = new Builder(out, reviews);

        // ---------------------------------------------------------------- caisse
        b.add("Caisse", "ecart", "Écarts de caisse à la clôture", "Différence de plus de 500 F entre les espèces comptées et attendues.",
                jdbc.query("""
                        select number, cashier_name, team, expected_cash, counted_cash, cash_difference, difference_reason, status
                        from cash_sessions where opened_at >= ? and opened_at < ? and status in ('CLOSED', 'VALIDATED')
                          and abs(coalesce(cash_difference, 0)) > 500 order by opened_at
                        """, (rs, i) -> new Item(rs.getString("number"), nz(rs.getString("cashier_name")) + team(rs.getString("team"))
                        + " · attendu " + money(rs.getLong("expected_cash")) + ", compté " + money(rs.getLong("counted_cash"))
                        + (rs.getString("difference_reason") == null ? "" : " · " + rs.getString("difference_reason"))
                        + ("VALIDATED".equals(rs.getString("status")) ? " · vérifiée" : ""), rs.getLong("cash_difference"), "shifts"), r.from(), r.to()),
                (it, a) -> it.stream().anyMatch(x -> abs(x) > 5000) ? "bad" : "warn");
        b.add("Caisse", "nonverif", "Clôtures de caisse non vérifiées", "Le titulaire valide chaque clôture (Caisse & sessions).",
                jdbc.query("""
                        select number, cashier_name, team, cash_difference from cash_sessions
                        where opened_at >= ? and opened_at < ? and status = 'CLOSED' order by opened_at
                        """, (rs, i) -> new Item(rs.getString("number"), nz(rs.getString("cashier_name")) + team(rs.getString("team"))
                        + " · écart " + money(rs.getLong("cash_difference")), 0, "shifts"), r.from(), r.to()),
                (it, a) -> "warn");
        b.add("Caisse", "ouverte", "Caisses ouvertes depuis plus de 24 h", "Une session oubliée mélange les recettes de plusieurs journées.",
                jdbc.query("""
                        select number, cashier_name, opened_at from cash_sessions
                        where status = 'OPEN' and opened_at < now() - interval '24 hours' order by opened_at
                        """, (rs, i) -> new Item(rs.getString("number"), nz(rs.getString("cashier_name")) + " · ouverte le "
                        + day(rs.getTimestamp("opened_at")), 0, "shifts")),
                (it, a) -> "warn");
        b.add("Caisse", "sorties", "Sorties d'espèces de la caisse", "Retraits saisis à la main pendant les sessions (à justifier).",
                jdbc.query("""
                        select s.number, m.reason, m.user_name, m.amount from cash_movements m join cash_sessions s on s.id = m.session_id
                        where m.type = 'CASH_OUT' and m.created_at >= ? and m.created_at < ? order by m.created_at
                        """, (rs, i) -> new Item(rs.getString("number"), nz(rs.getString("reason")) + " · par " + nz(rs.getString("user_name")),
                        rs.getLong("amount"), "shifts"), r.from(), r.to()),
                (it, a) -> a > 100_000 ? "warn" : "info");

        // ---------------------------------------------------------------- ventes
        List<Item> voids = jdbc.query("""
                select number, coalesce(voided_by, cashier_name) as who, void_reason, total from sales
                where kind = 'SALE' and status = 'VOIDED' and coalesce(voided_at, created_at) >= ? and coalesce(voided_at, created_at) < ?
                order by voided_at
                """, (rs, i) -> new Item(rs.getString("number"), nz(rs.getString("who")) + " · " + (rs.getString("void_reason") == null
                ? "sans motif" : rs.getString("void_reason")), rs.getLong("total"), "bills"), r.from(), r.to());
        Map<String, Integer> byWho = new HashMap<>();
        voids.forEach(v -> byWho.merge(v.label().split(" · ")[0], 1, Integer::sum));
        b.add("Ventes", "annul", "Ventes annulées", "Chaque annulation a un motif ; trois annulations ou plus par la même personne méritent un contrôle.",
                voids, (it, a) -> byWho.values().stream().anyMatch(n -> n >= 3) ? "bad" : "info");
        b.add("Ventes", "remise", "Remises au-delà de " + (int) DISCOUNT_ALERT_PCT + " %", "Remise forte : vérifier qu'elle a été autorisée.",
                jdbc.query("""
                        select number, cashier_name, discount_total, subtotal, discount_approved_by from sales
                        where kind = 'SALE' and status = 'COMPLETED' and completed_at >= ? and completed_at < ?
                          and subtotal > 0 and discount_total * 100.0 / subtotal > ? order by completed_at
                        """, (rs, i) -> new Item(rs.getString("number"), nz(rs.getString("cashier_name")) + " · remise "
                        + money(rs.getLong("discount_total")) + " sur " + money(rs.getLong("subtotal"))
                        + (rs.getString("discount_approved_by") == null ? " · sans autorisation" : " · autorisée par " + rs.getString("discount_approved_by")),
                        rs.getLong("discount_total"), "bills"), r.from(), r.to(), DISCOUNT_ALERT_PCT),
                (it, a) -> it.stream().anyMatch(x -> x.label().endsWith("sans autorisation")) ? "bad" : "info");
        // vente au détail (plaquette, comprimé...) : comparée au prix de cession d'une unité (boîte / unités par boîte),
        // jamais à celui de la boîte (coût d'une boîte resté sur des lignes reprises ou vendues avant le réglage du détail)
        b.add("Ventes", "souspa", "Ventes en dessous du prix d'achat", "Prix de vente inférieur au coût d'achat : vente à perte "
                        + "(au détail, comparé au coût d'une unité).",
                jdbc.query("""
                        select number, cashier_name, label, mode, quantity, sold, cost from (
                            select s.number, s.cashier_name, s.completed_at, l.label, l.mode, l.quantity,
                                   l.line_total * 1.0 / nullif(l.quantity, 0) as sold,
                                   case when l.mode = 'UNIT' and p.id is not null and p.purchase_price_box > 0
                                        then least(l.unit_cost, round(p.purchase_price_box * 1.0 / greatest(p.units_per_box, 1)))
                                        else l.unit_cost end as cost
                            from sale_lines l join sales s on s.id = l.sale_id
                            left join products p on p.id = l.product_id
                            where s.kind = 'SALE' and s.status = 'COMPLETED' and s.completed_at >= ? and s.completed_at < ?
                              and l.unit_cost > 0 and l.quantity > coalesce(l.returned_qty, 0)) x
                        where cost > 0 and sold < cost
                        order by completed_at limit 500
                        """, (rs, i) -> {
                    boolean unit = "UNIT".equals(rs.getString("mode"));
                    long sold = Math.round(rs.getDouble("sold"));
                    long cost = rs.getLong("cost");
                    return new Item(rs.getString("number"), rs.getString("label") + " vendu " + money(sold) + (unit ? " l'unité" : "")
                            + " (coût " + money(cost) + (unit ? " l'unité" : "") + ") par " + nz(rs.getString("cashier_name")),
                            Math.round((cost - rs.getDouble("sold")) * rs.getLong("quantity")), "bills");
                }, r.from(), r.to()),
                (it, a) -> "bad");
        b.add("Ventes", "rembours", "Remboursements et avoirs", "Argent rendu ou avoir après une vente.",
                jdbc.query("""
                        select c.number, c.reason, c.created_by, c.total, s.number as sale from credit_notes c left join sales s on s.id = c.sale_id
                        where c.created_at >= ? and c.created_at < ? order by c.created_at
                        """, (rs, i) -> new Item(rs.getString("number"), (rs.getString("sale") == null ? "" : rs.getString("sale") + " · ")
                        + nz(rs.getString("reason")) + " · " + nz(rs.getString("created_by")), rs.getLong("total"), "bills"), r.from(), r.to()),
                (it, a) -> a > 20_000 ? "warn" : "info");

        // ---------------------------------------------------------------- dépenses
        b.add("Dépenses", "depdup", "Dépenses en double possibles", "Même date, même catégorie, même montant.",
                jdbc.query("""
                        select e.number, e.expense_date, c.label as cat, e.label, e.amount from expenses e join expense_categories c on c.id = e.category_id
                        where e.status = 'RECORDED' and e.expense_date >= ? and e.expense_date < ?
                          and exists (select 1 from expenses x where x.id <> e.id and x.status = 'RECORDED' and x.expense_date = e.expense_date
                                      and x.category_id = e.category_id and x.amount = e.amount)
                        order by e.expense_date, e.amount
                        """, (rs, i) -> new Item(rs.getString("number"), rs.getDate("expense_date").toLocalDate() + " · " + rs.getString("cat")
                        + " · " + rs.getString("label"), rs.getLong("amount"), "expenses"), r.dFrom(), r.dTo()),
                (it, a) -> "bad");
        b.add("Dépenses", "depbig", "Dépenses de 100 000 F et plus sans justificatif", "À justifier par une pièce jointe (facture, reçu).",
                jdbc.query("""
                        select e.number, c.label as cat, e.label, e.payment_method, e.amount from expenses e join expense_categories c on c.id = e.category_id
                        where e.status = 'RECORDED' and e.expense_date >= ? and e.expense_date < ? and e.amount >= 100000
                          and e.attachment_media_id is null order by e.amount desc
                        """, (rs, i) -> new Item(rs.getString("number"), rs.getString("cat") + " · " + rs.getString("label") + " · "
                        + nz(rs.getString("payment_method")), rs.getLong("amount"), "expenses"), r.dFrom(), r.dTo()),
                (it, a) -> "warn");

        // ---------------------------------------------------------------- fournisseurs
        List<Item> supDup = new ArrayList<>(jdbc.query("""
                select i.number, s.name, p.payment_date, p.amount from supplier_payments p
                join supplier_invoices i on i.id = p.invoice_id join suppliers s on s.id = p.supplier_id
                where p.payment_date >= ? and p.payment_date < ?
                  and exists (select 1 from supplier_payments q where q.id <> p.id and q.invoice_id = p.invoice_id
                              and q.payment_date = p.payment_date and q.amount = p.amount)
                order by p.payment_date
                """, (rs, i) -> new Item(rs.getString("number"), rs.getString("name") + " · paiement en double le "
                + rs.getDate("payment_date").toLocalDate(), rs.getLong("amount"), "finance"), r.dFrom(), r.dTo()));
        supDup.addAll(jdbc.query("""
                select i.number, s.name, i.paid_amount, i.total_ttc from supplier_invoices i join suppliers s on s.id = i.supplier_id
                where i.status <> 'CANCELLED' and i.paid_amount > i.total_ttc
                """, (rs, i) -> new Item(rs.getString("number"), rs.getString("name") + " · payé " + money(rs.getLong("paid_amount"))
                + " pour " + money(rs.getLong("total_ttc")), rs.getLong("paid_amount") - rs.getLong("total_ttc"), "finance")));
        b.add("Fournisseurs", "supdup", "Factures fournisseurs payées en double ou trop payées", "À réclamer au fournisseur (avoir) si confirmé.",
                supDup, (it, a) -> "bad");
        b.add("Fournisseurs", "suplate", "Factures fournisseurs échues", "Échéance dépassée : pénalités et blocage des livraisons possibles.",
                jdbc.query("""
                        select i.number, s.name, i.due_date, i.total_ttc - i.paid_amount as rest from supplier_invoices i join suppliers s on s.id = i.supplier_id
                        where i.status in ('UNPAID', 'PARTIAL') and i.due_date < ? order by i.due_date
                        """, (rs, i) -> new Item(rs.getString("number"), rs.getString("name") + " · échue le " + rs.getDate("due_date").toLocalDate(),
                        rs.getLong("rest"), "finance"), java.sql.Date.valueOf(LocalDate.now(DAKAR))),
                (it, a) -> a > 100_000 ? "bad" : "warn");

        // ---------------------------------------------------------------- créances
        Timestamp d30 = Timestamp.from(Instant.now().minus(java.time.Duration.ofDays(30)));
        List<Item> ipm = new ArrayList<>(jdbc.query("""
                select s.number, p.name, s.payer_amount from sales s join third_party_payers p on p.id = s.payer_id
                where s.kind = 'SALE' and s.status = 'COMPLETED' and s.payer_amount > 0 and s.completed_at < ?
                  and not exists (select 1 from payer_invoice_lines l join payer_invoices v on v.id = l.invoice_id
                                  where l.sale_id = s.id and v.status <> 'CANCELLED')
                order by s.completed_at limit 500
                """, (rs, i) -> new Item(rs.getString("number"), rs.getString("name") + " · pas encore sur un bordereau", rs.getLong("payer_amount"), "insurance"), d30));
        ipm.addAll(jdbc.query("""
                select v.number, p.name, v.total - v.rejected_amount - v.paid_amount as rest from payer_invoices v join third_party_payers p on p.id = v.payer_id
                where v.status in ('SENT', 'PARTIAL') and coalesce(v.sent_at, v.created_at) < ?
                """, (rs, i) -> new Item(rs.getString("number"), rs.getString("name") + " · bordereau envoyé, non réglé", rs.getLong("rest"), "insurance"), d30));
        b.add("Créances", "ipm", "Tiers payant : sommes en attente depuis plus de 30 jours", "Ventes non mises sur bordereau ou bordereaux non réglés.",
                ipm, (it, a) -> a > 500_000 ? "bad" : "warn");

        // ---------------------------------------------------------------- stock
        b.add("Stock", "ecartstock", "Écarts de stock non régularisés", "Écarts constatés au contrôle de stock (caisse) ni régularisés ni justifiés.",
                jdbc.query("""
                        select c.number, l.product_name, l.diff, l.gap_value from stock_control_lines l join stock_controls c on c.id = l.control_id
                        where l.resolution is null and l.diff <> 0 and c.created_at >= ? and c.created_at < ? order by c.created_at
                        """, (rs, i) -> new Item(rs.getString("number"), rs.getString("product_name") + " · écart " + rs.getBigDecimal("diff").stripTrailingZeros().toPlainString(),
                        rs.getLong("gap_value"), "inventory"), r.from(), r.to()),
                (it, a) -> a > 50_000 ? "bad" : "warn");

        // ---------------------------------------------------------------- comptabilité
        List<Map<String, Object>> tot = jdbc.queryForList("""
                select coalesce(sum(l.debit), 0) as d, coalesce(sum(l.credit), 0) as c from journal_lines l join journal_entries e on e.id = l.entry_id
                where not e.cancelled and e.entry_date >= ? and e.entry_date < ?
                """, r.dFrom(), r.dTo());
        long deb = ((Number) tot.get(0).get("d")).longValue(), cre = ((Number) tot.get(0).get("c")).longValue();
        b.add("Comptabilité", "journal", "Journal équilibré", "Total des débits égal au total des crédits sur le mois.",
                deb == cre ? List.of() : List.of(new Item("Journal", "Débit " + money(deb) + " / crédit " + money(cre), deb - cre, "accounting")),
                (it, a) -> "bad");

        int score = 100;
        Map<String, Integer> sev = new LinkedHashMap<>();
        for (String k : List.of("bad", "warn", "info", "ok", "done")) {
            sev.put(k, 0);
        }
        for (Check c : out) {
            if (c.review() != null && c.count() > 0) {
                sev.merge("done", 1, Integer::sum);
            } else {
                sev.merge(c.severity(), 1, Integer::sum);
                score -= WEIGHT.getOrDefault(c.severity(), 0);
            }
        }
        return new Report(m.toString(), Math.max(0, score), sev, out);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String team(String t) {
        return t == null || t.isBlank() ? "" : " · " + t;
    }

    private static String day(Timestamp t) {
        return t == null ? "" : t.toInstant().atZone(DAKAR).toLocalDate().toString();
    }

    private Map<String, Review> reviews(YearMonth m) {
        Map<String, Review> out = new HashMap<>();
        jdbc.query("select check_id, reviewed_by, reviewed_at, note from financial_audit_reviews where month = ?", rs -> {
            out.put(rs.getString("check_id"), new Review(rs.getString("reviewed_by"), rs.getTimestamp("reviewed_at").toInstant(), rs.getString("note")));
        }, m.toString());
        return out;
    }

    private record Builder(List<Check> out, Map<String, Review> reviews) {
        void add(String cat, String id, String label, String why, List<Item> items, BiFunction<List<Item>, Long, String> sev) {
            long amount = items.stream().mapToLong(FinancialAuditService::abs).sum();
            out.add(new Check(cat, id, label, why, items, items.size(), amount, items.isEmpty() ? "ok" : sev.apply(items, amount), reviews.get(id)));
        }
    }

    /** Marque un contrôle du mois comme vérifié (ou retire la vérification avec undo). */
    @Transactional
    public void review(ReviewRequest req) {
        YearMonth.parse(req.month());
        String who = TenantContext.actorName();
        if (Boolean.TRUE.equals(req.undo())) {
            jdbc.update("delete from financial_audit_reviews where month = ? and check_id = ?", req.month(), req.checkId());
        } else {
            if (who == null) {
                throw new ApiException(ErrorCode.UNAUTHORIZED);
            }
            jdbc.update("""
                    insert into financial_audit_reviews (tenant_id, month, check_id, note, reviewed_by) values (?, ?, ?, ?, ?)
                    on conflict (tenant_id, month, check_id) do update set note = excluded.note, reviewed_by = excluded.reviewed_by, reviewed_at = now()
                    """, TenantContext.requireTenantId(), req.month(), req.checkId(), req.note() == null || req.note().isBlank() ? null : req.note().trim(), who);
        }
        audit.record(Boolean.TRUE.equals(req.undo()) ? "FIN_AUDIT_REVIEW_REMOVED" : "FIN_AUDIT_REVIEWED", "FinancialAudit", null,
                Map.of("month", req.month(), "check", req.checkId()));
    }
}
