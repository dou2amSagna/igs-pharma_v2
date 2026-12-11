package com.igspharma.finance;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.FinanceDtos.DailyReconciliation;
import com.igspharma.finance.FinanceDtos.FinancialSummary;
import com.igspharma.finance.FinanceDtos.MethodReconciliation;
import com.igspharma.finance.FinanceDtos.MonthPoint;
import com.igspharma.finance.FinanceDtos.SessionReconciliation;
import com.igspharma.finance.domain.BankAccountRepository;
import com.igspharma.importexport.Tabular;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Rapports financiers : recette corrigée (recette logiciel / espèces comptées / versements, par caissier
 * et par mode, avec les montants déclarés des relevés), résumé financier d'une période (CA, TVA, marge,
 * dépenses, achats, créances, dettes, trésorerie, série mensuelle) et journaux comptables (CSV / Excel).
 */
@Service
@RequiredArgsConstructor
public class FinanceReportService {

    static final String PAYMENT_FEES_LABEL = "Frais des paiements mobiles (Wave, Orange Money…)";

    public record ExportFile(byte[] content, String filename, String contentType) {
    }

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final BankAccountRepository bankAccounts;
    private final TreasuryService treasury;
    private final PayablesService payables;
    private final AuditService audit;

    // ======================================================= recette corrigée

    @Transactional(readOnly = true)
    public DailyReconciliation daily(LocalDate date) {
        ZoneId zone = zone();
        Timestamp from = Timestamp.from(date.atStartOfDay(zone).toInstant());
        Timestamp to = Timestamp.from(date.plusDays(1).atStartOfDay(zone).toInstant());
        List<SessionReconciliation> sessions = new ArrayList<>();
        jdbc.query("""
                select id, number, cashier_name, team, status, opening_float, expected_cash, counted_cash, cash_difference
                from cash_sessions where opened_at >= ? and opened_at < ? order by opened_at
                """, rs -> {
            UUID id = rs.getObject(1, UUID.class);
            sessions.add(new SessionReconciliation(id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                    rs.getLong(6), (Long) rs.getObject(7), (Long) rs.getObject(8), (Long) rs.getObject(9),
                    methodTotals("s.session_id = ?", id)));
        }, from, to);
        Map<String, Long> expected = methodTotals("s.completed_at >= ? and s.completed_at < ?", from, to);
        Map<String, Long> fees = methodFees("s.completed_at >= ? and s.completed_at < ?", from, to);
        long revenue = expected.values().stream().mapToLong(Long::longValue).sum();
        long counted = sessions.stream().mapToLong(s -> s.countedCash() == null ? 0 : s.countedCash()).sum();
        long floats = sessions.stream().filter(s -> s.countedCash() != null).mapToLong(SessionReconciliation::openingFloat).sum();
        Long deposited = jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from bank_transactions
                where deposit_kind = 'RECETTE' and business_date = ?
                """, Long.class, Date.valueOf(date));
        Long petty = jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from expenses
                where status = 'RECORDED' and paid_from in ('CASH_REGISTER', 'CASH_FLOAT') and expense_date = ?
                """, Long.class, Date.valueOf(date));
        Map<String, Object[]> declared = new LinkedHashMap<>();
        jdbc.query("select method, declared, note, reconciled_by from payment_reconciliations where business_date = ?",
                rs -> {
                    declared.put(rs.getString(1), new Object[]{rs.getLong(2), rs.getString(3), rs.getString(4)});
                }, Date.valueOf(date));
        List<MethodReconciliation> methods = new ArrayList<>();
        TreeMap<String, Long> all = new TreeMap<>(expected);
        declared.keySet().forEach(k -> all.putIfAbsent(k, 0L));
        all.forEach((method, exp) -> {
            Object[] d = declared.get(method);
            Long dec = d == null ? null : (Long) d[0];
            long fee = fees.getOrDefault(method, 0L);
            long net = exp - fee;
            methods.add(new MethodReconciliation(method, exp, fee, net, dec, dec == null ? null : dec - net,
                    d == null ? null : (String) d[1], d == null ? null : (String) d[2]));
        });
        // Les espèces à verser = espèces comptées moins les fonds de caisse conservés
        long toDeposit = Math.max(0, counted - floats);
        return new DailyReconciliation(date, sessions, revenue, counted, deposited, toDeposit - deposited, petty, methods);
    }

    private Map<String, Long> methodTotals(String where, Object... args) {
        Map<String, Long> out = new TreeMap<>();
        jdbc.query("""
                select p.method, sum(p.amount) from sale_payments p join sales s on s.id = p.sale_id
                where s.status = 'COMPLETED' and\s""" + where + " group by p.method", rs -> {
            out.put(rs.getString(1), rs.getLong(2));
        }, args);
        return out;
    }

    /** Frais retenus par l'opérateur, par mode de paiement. */
    private Map<String, Long> methodFees(String where, Object... args) {
        Map<String, Long> out = new TreeMap<>();
        jdbc.query("""
                select p.method, sum(p.fee_amount) from sale_payments p join sales s on s.id = p.sale_id
                where s.status = 'COMPLETED' and p.fee_amount > 0 and\s""" + where + " group by p.method", rs -> {
            out.put(rs.getString(1), rs.getLong(2));
        }, args);
        return out;
    }

    /** Montants déclarés (relevés Wave / Orange Money / banque / TPE) pour le rapprochement d'une journée. */
    @Transactional
    public DailyReconciliation declare(LocalDate date, FinanceDtos.DeclareRequest req) {
        DailyReconciliation current = daily(date);
        Map<String, Long> expected = new LinkedHashMap<>();
        current.methods().forEach(m -> expected.put(m.method(), m.expected()));
        for (FinanceDtos.DeclaredAmount a : req.amounts()) {
            String method = a.method().trim().toUpperCase();
            jdbc.update("""
                    insert into payment_reconciliations (id, tenant_id, business_date, method, expected, declared, note,
                                                         reconciled_by, reconciled_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, now())
                    on conflict (tenant_id, business_date, method) do update
                    set expected = excluded.expected, declared = excluded.declared, note = excluded.note,
                        reconciled_by = excluded.reconciled_by, reconciled_at = now()
                    """, UUID.randomUUID(), TenantContext.requireTenantId(), Date.valueOf(date), method,
                    expected.getOrDefault(method, 0L), a.declared(), a.note(), TenantContext.actorName());
        }
        audit.record("PAYMENTS_RECONCILED", "Tenant", TenantContext.requireTenantId(), Map.of("date", date.toString(),
                "methods", req.amounts().size()));
        return daily(date);
    }

    // ======================================================= résumé financier

    @Transactional(readOnly = true)
    public FinancialSummary summary(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période invalide");
        }
        ZoneId zone = zone();
        Timestamp tFrom = Timestamp.from(from.atStartOfDay(zone).toInstant());
        Timestamp tTo = Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant());
        Map<String, Object> sales = jdbc.queryForMap("""
                select coalesce(sum(total), 0) as revenue,
                       coalesce(sum(case when kind = 'SALE' then cost_total else 0 end), 0) as cost
                from sales where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?
                """, tFrom, tTo);
        long revenue = ((Number) sales.get("revenue")).longValue();
        long cost = ((Number) sales.get("cost")).longValue();
        long creditNotes = jdbc.queryForObject("select coalesce(sum(total), 0) from credit_notes where created_at >= ? and created_at < ?",
                Long.class, tFrom, tTo);
        // Prix TTC : TVA incluse = montant x taux / (100 + taux)
        long vatCollected = jdbc.queryForObject("""
                select coalesce(round(sum(l.line_total * l.vat_rate / (100 + l.vat_rate))), 0)
                from sale_lines l join sales s on s.id = l.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                """, Long.class, tFrom, tTo);
        Map<String, Long> byCategory = new LinkedHashMap<>();
        long[] expenseVat = {0};
        jdbc.query("""
                select c.label, sum(e.amount), sum(e.vat_amount) from expenses e join expense_categories c on c.id = e.category_id
                where e.status = 'RECORDED' and e.expense_date between ? and ? group by c.label order by 2 desc
                """, rs -> {
            byCategory.put(rs.getString(1), rs.getLong(2));
            expenseVat[0] += rs.getLong(3);
        }, Date.valueOf(from), Date.valueOf(to));
        // Frais Wave / Orange Money… retenus par les opérateurs : charges de la période
        long paymentFees = jdbc.queryForObject("""
                select coalesce(sum(p.fee_amount), 0) from sale_payments p join sales s on s.id = p.sale_id
                where s.status = 'COMPLETED' and s.completed_at >= ? and s.completed_at < ?
                """, Long.class, tFrom, tTo);
        if (paymentFees > 0) {
            byCategory.put(PAYMENT_FEES_LABEL, paymentFees);
        }
        long expenses = byCategory.values().stream().mapToLong(Long::longValue).sum();
        Map<String, Object> purchases = jdbc.queryForMap("""
                select coalesce(sum(total_ht), 0) as ht, coalesce(sum(total_vat), 0) as vat, coalesce(sum(total_ttc), 0) as ttc
                from deliveries where status = 'VALIDATED' and delivered_on between ? and ?
                """, Date.valueOf(from), Date.valueOf(to));
        long purchasesVat = ((Number) purchases.get("vat")).longValue();
        long netRevenue = revenue - creditNotes;
        long margin = netRevenue - cost;
        long customerReceivables = accountBalance("CUSTOMER");
        long payerReceivables = accountBalance("PAYER");
        List<FinanceDtos.SupplierDebt> debts = payables.debts();
        long bank = bankAccounts.findAll().stream().mapToLong(treasury::balance).sum();
        return new FinancialSummary(from, to, revenue, creditNotes, netRevenue, vatCollected, cost, margin,
                netRevenue == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(margin * 100).divide(BigDecimal.valueOf(netRevenue), 1,
                        RoundingMode.HALF_UP), expenses, byCategory, ((Number) purchases.get("ht")).longValue(), purchasesVat,
                ((Number) purchases.get("ttc")).longValue(), purchasesVat + expenseVat[0],
                vatCollected - purchasesVat - expenseVat[0], margin - expenses, customerReceivables, payerReceivables,
                debts.stream().mapToLong(FinanceDtos.SupplierDebt::invoicesDue).sum(),
                debts.stream().mapToLong(FinanceDtos.SupplierDebt::deliveriesNotInvoiced).sum(), bank, monthly(12),
                paymentFees);
    }

    private long accountBalance(String type) {
        return jdbc.queryForObject("""
                select coalesce(sum(case when type in ('CHARGE', 'ADJUSTMENT') then amount else -amount end), 0)
                from account_movements where account_type = ?
                """, Long.class, type);
    }

    /** CA, nombre de ventes et dépenses des N derniers mois (historique importé pour les mois antérieurs). */
    public List<MonthPoint> monthly(int months) {
        ZoneId zone = zone();
        YearMonth current = YearMonth.now(zone);
        YearMonth first = current.minusMonths(months - 1L);
        Map<String, long[]> by = new LinkedHashMap<>();
        Map<String, Boolean> imported = new LinkedHashMap<>();
        for (int i = 0; i < months; i++) {
            String key = first.plusMonths(i).toString();
            by.put(key, new long[3]);
            imported.put(key, false);
        }
        Instant start = first.atDay(1).atStartOfDay(zone).toInstant();
        jdbc.query("""
                select to_char(completed_at at time zone ?, 'YYYY-MM'), sum(total), count(*)
                from sales where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ?
                group by 1
                """, rs -> {
            long[] v = by.get(rs.getString(1));
            if (v != null) {
                v[0] += rs.getLong(2);
                v[1] += rs.getLong(3);
            }
        }, zone.getId(), Timestamp.from(start));
        jdbc.query("select to_char(month, 'YYYY-MM'), revenue, sales_count from sales_history_months where month >= ?", rs -> {
            String k = rs.getString(1);
            long[] v = by.get(k);
            if (v != null && v[0] == 0) {
                v[0] = rs.getLong(2);
                v[1] = rs.getLong(3);
                imported.put(k, true);
            }
        }, Date.valueOf(first.atDay(1)));
        jdbc.query("""
                select to_char(expense_date, 'YYYY-MM'), sum(amount) from expenses
                where status = 'RECORDED' and expense_date >= ? group by 1
                """, rs -> {
            long[] v = by.get(rs.getString(1));
            if (v != null) {
                v[2] += rs.getLong(2);
            }
        }, Date.valueOf(first.atDay(1)));
        List<MonthPoint> out = new ArrayList<>();
        by.forEach((k, v) -> out.add(new MonthPoint(k, v[0], v[1], v[2], imported.get(k))));
        return out;
    }

    // ================================================== journaux comptables

    public enum Journal { SALES, PURCHASES, EXPENSES }

    @Transactional // écrit l'audit de l'export
    public ExportFile journal(Journal journal, LocalDate from, LocalDate to, String format) {
        ZoneId zone = zone();
        Timestamp tFrom = Timestamp.from(from.atStartOfDay(zone).toInstant());
        Timestamp tTo = Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant());
        List<String> headers;
        List<List<Object>> rows = new ArrayList<>();
        switch (journal) {
            case SALES -> {
                headers = List.of("Date", "Numéro", "Type", "Client", "Total TTC", "TVA", "Part tiers payant",
                        "Part patient", "Remise", "Coût", "Règlements");
                jdbc.query("""
                        select s.completed_at at time zone ?, s.number, s.kind, s.customer_name, s.total,
                               coalesce((select round(sum(l.line_total * l.vat_rate / (100 + l.vat_rate))) from sale_lines l
                                         where l.sale_id = s.id), 0),
                               s.payer_amount, s.patient_amount, s.discount_total, s.cost_total,
                               (select string_agg(p.method || ' ' || p.amount, ', ') from sale_payments p where p.sale_id = s.id)
                        from sales s
                        where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                        order by s.completed_at
                        """, rs -> {
                    rows.add(List.of(rs.getTimestamp(1).toLocalDateTime().toLocalDate().toString(), rs.getString(2),
                            rs.getString(3), nz(rs.getString(4)), rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getLong(8),
                            rs.getLong(9), rs.getLong(10), nz(rs.getString(11))));
                }, zone.getId(), tFrom, tTo);
            }
            case PURCHASES -> {
                headers = List.of("Date", "Numéro", "BL fournisseur", "Fournisseur", "Total HT", "TVA", "Total TTC");
                jdbc.query("""
                        select d.delivered_on, d.number, d.supplier_reference, s.name, d.total_ht, d.total_vat, d.total_ttc
                        from deliveries d join suppliers s on s.id = d.supplier_id
                        where d.status = 'VALIDATED' and d.delivered_on between ? and ? order by d.delivered_on, d.number
                        """, rs -> {
                    rows.add(List.of(rs.getDate(1).toString(), rs.getString(2), nz(rs.getString(3)), rs.getString(4),
                            rs.getLong(5), rs.getLong(6), rs.getLong(7)));
                }, Date.valueOf(from), Date.valueOf(to));
            }
            default -> {
                headers = List.of("Date", "Numéro", "Catégorie", "Libellé", "Bénéficiaire", "Montant", "TVA", "Mode",
                        "Payée par");
                jdbc.query("""
                        select e.expense_date, e.number, c.label, e.label, e.beneficiary, e.amount, e.vat_amount,
                               e.payment_method, e.paid_from
                        from expenses e join expense_categories c on c.id = e.category_id
                        where e.status = 'RECORDED' and e.expense_date between ? and ? order by e.expense_date, e.number
                        """, rs -> {
                    rows.add(List.of(rs.getDate(1).toString(), rs.getString(2), rs.getString(3), rs.getString(4),
                            nz(rs.getString(5)), rs.getLong(6), rs.getLong(7), rs.getString(8), rs.getString(9)));
                }, Date.valueOf(from), Date.valueOf(to));
            }
        }
        boolean xlsx = "XLSX".equalsIgnoreCase(format);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (xlsx) {
                Tabular.writeXlsx(out, journal.name().toLowerCase(), headers, rows);
            } else {
                Tabular.writeCsv(out, headers, rows);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        audit.record("FINANCE_JOURNAL_EXPORTED", "Tenant", TenantContext.requireTenantId(), Map.of("journal", journal.name(),
                "from", from.toString(), "to", to.toString(), "rows", rows.size()));
        String name = "journal-" + journal.name().toLowerCase() + "-" + from + "-" + to + (xlsx ? ".xlsx" : ".csv");
        return new ExportFile(out.toByteArray(), name, xlsx
                ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "text/csv;charset=UTF-8");
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    ZoneId zone() {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        return ZoneId.of(t.getTimezone());
    }
}
