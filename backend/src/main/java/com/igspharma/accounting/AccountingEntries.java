package com.igspharma.accounting;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Écritures automatiques (SYSCOHADA) calculées depuis les opérations du logiciel, sans double saisie :
 * ventes (encaissements par moyen, part des tiers payants, chiffre d'affaires HT et TVA), avoirs, achats (bons de
 * livraison validés), retours fournisseurs, reprises de soldes, règlements fournisseurs, règlements des clients et des
 * tiers payants, rejets, dépenses, opérations de banque, écarts de caisse et paie. Chaque opération donne une pièce
 * équilibrée ; un écart d'arrondi éventuel passe au compte d'attente.
 */
@Component
@RequiredArgsConstructor
public class AccountingEntries {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    /** Ligne d'écriture. {@code source} : auto, paie ou manuel ; {@code entryId} : écriture manuelle. */
    public record Line(LocalDate date, String journal, String piece, String account, String tiers, String label, long debit,
                       long credit, String source, UUID entryId) {
    }

    private final JdbcTemplate jdbc;

    /** Écritures automatiques de la période ; {@code perSale} : une pièce par vente (sinon une par jour et par moyen). */
    public List<Line> auto(LocalDate f, LocalDate t, Map<String, String> p, boolean perSale) {
        Out out = new Out();
        Timestamp tf = Timestamp.from(f.atStartOfDay(DAKAR).toInstant());
        Timestamp tt = Timestamp.from(t.plusDays(1).atStartOfDay(DAKAR).toInstant());
        Map<UUID, String> banks = bankCodes(p);
        sales(out, tf, tt, p, perSale);
        creditNotes(out, tf, tt, p);
        purchases(out, f, t, tf, tt, p, banks);
        accounts(out, tf, tt, p, banks);
        expenses(out, f, t, p, banks);
        bank(out, f, t, p, banks);
        cashGaps(out, tf, tt, p);
        payroll(out, f, t, p, banks);
        return out.lines;
    }

    // ------------------------------------------------------------------ ventes

    private void sales(Out out, Timestamp tf, Timestamp tt, Map<String, String> p, boolean perSale) {
        String key = perSale ? "s.number" : "to_char((s.completed_at at time zone 'Africa/Dakar')::date, 'YYYYMMDD')";
        // encaissements par moyen de paiement (frais des opérateurs à part)
        Map<String, Piece> pieces = new LinkedHashMap<>();
        jdbc.query("""
                select %s as k, (s.completed_at at time zone 'Africa/Dakar')::date as d, sp.method, sum(sp.amount), sum(sp.fee_amount),
                       max(coalesce(tp.name, s.customer_name, ''))
                from sale_payments sp join sales s on s.id = sp.sale_id left join third_party_payers tp on tp.id = s.payer_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                group by 1, 2, 3 order by 2, 1""".formatted(key), rs -> {
            String k = rs.getString(1);
            LocalDate day = rs2date(rs, 2);
            Piece pc = pieces.computeIfAbsent(k, x -> new Piece(day, (perSale ? "" : "VJ") + k));
            String method = rs.getString(3);
            long amount = rs.getLong(4);
            long fee = rs.getLong(5);
            String acc = method(p, method);
            String lab = (perSale ? "Vente " + k : "Ventes du jour") + " : " + methodLabel(method);
            pc.add(acc, "THIRD_PARTY".equals(method) || "CREDIT".equals(method) ? nz(rs.getString(6)) : "", lab, amount - fee, 0);
            if (fee > 0) {
                pc.add(p.get("bankFees"), "", lab + " (frais de l'opérateur)", fee, 0);
            }
        }, tf, tt);
        // chiffre d'affaires HT et TVA collectée (prix TTC : TVA = montant × taux / (100 + taux))
        jdbc.query("""
                select %s as k, (s.completed_at at time zone 'Africa/Dakar')::date as d, sum(s.total),
                       coalesce(sum((select round(sum(l.line_total * l.vat_rate / (100 + l.vat_rate))) from sale_lines l where l.sale_id = s.id)), 0)
                from sales s where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                group by 1, 2 order by 2, 1""".formatted(key), rs -> {
            String k = rs.getString(1);
            LocalDate day = rs2date(rs, 2);
            Piece pc = pieces.computeIfAbsent(k, x -> new Piece(day, (perSale ? "" : "VJ") + k));
            long total = rs.getLong(3);
            long vat = rs.getLong(4);
            String lab = perSale ? "Vente " + k : "Ventes du jour";
            pc.add(p.get("sales"), "", lab + " : hors taxe", 0, total - vat);
            pc.add(p.get("vatCollected"), "", lab + " : TVA", 0, vat);
        }, tf, tt);
        pieces.values().forEach(pc -> pc.flush(out, "VT", p));
    }

    private void creditNotes(Out out, Timestamp tf, Timestamp tt, Map<String, String> p) {
        // un avoir remboursé par plusieurs modes (espèces + Wave…) : une ligne de remboursement par mode
        jdbc.query("""
                select cn.number, (cn.created_at at time zone 'Africa/Dakar')::date, cn.total, %s::text, s.number
                from credit_notes cn join sales s on s.id = cn.sale_id where cn.created_at >= ? and cn.created_at < ?"""
                .formatted(com.igspharma.pos.domain.CreditNote.SPLIT_SQL), rs -> {
            Piece pc = new Piece(rs2date(rs, 2), rs.getString(1));
            pc.add(p.get("sales"), "", "Avoir " + rs.getString(1) + " sur " + rs.getString(5), rs.getLong(3), 0);
            for (Map<String, Object> part : refundParts(rs.getString(4))) {
                String m = String.valueOf(part.get("method"));
                long amount = ((Number) part.get("amount")).longValue();
                String acc = "CUSTOMER_CREDIT".equals(m) ? p.get("customers") : method(p, m);
                pc.add(acc, "", "Remboursement " + rs.getString(1) + ("MIXED".equals(m) ? "" : " (" + methodLabel(m) + ")"), 0, amount);
            }
            pc.flush(out, "VT", p);
        }, tf, tt);
    }

    // ------------------------------------------------------------------ achats et fournisseurs

    private void purchases(Out out, LocalDate f, LocalDate t, Timestamp tf, Timestamp tt, Map<String, String> p, Map<UUID, String> banks) {
        jdbc.query("""
                select d.number, d.delivered_on, d.total_ht, d.total_vat, d.total_ttc, su.name, coalesce(d.supplier_reference, d.number)
                from deliveries d join suppliers su on su.id = d.supplier_id
                where d.status = 'VALIDATED' and d.delivered_on between ? and ?""", rs -> {
            Piece pc = new Piece(rs.getDate(2).toLocalDate(), rs.getString(7));
            String sup = rs.getString(6);
            pc.add(p.get("purchases"), sup, "Livraison " + sup + " " + rs.getString(7) + " : achat HT", rs.getLong(3), 0);
            pc.add(p.get("vatDeductible"), sup, "Livraison " + rs.getString(7) + " : TVA récupérable", rs.getLong(4), 0);
            pc.add(p.get("suppliers"), sup, "Livraison " + rs.getString(7) + " : fournisseur", 0, rs.getLong(5));
            pc.flush(out, "AC", p);
        }, Date.valueOf(f), Date.valueOf(t));
        jdbc.query("""
                select r.number, (r.credited_at at time zone 'Africa/Dakar')::date, coalesce(r.credited_amount, r.total), su.name
                from supplier_returns r join suppliers su on su.id = r.supplier_id
                where r.status = 'CREDITED' and r.credited_at >= ? and r.credited_at < ?""", rs -> {
            Piece pc = new Piece(rs2date(rs, 2), rs.getString(1));
            pc.add(p.get("suppliers"), rs.getString(4), "Avoir fournisseur " + rs.getString(1), rs.getLong(3), 0);
            pc.add(p.get("purchases"), rs.getString(4), "Retour fournisseur " + rs.getString(1), 0, rs.getLong(3));
            pc.flush(out, "AC", p);
        }, tf, tt);
        // soldes fournisseurs repris à l'ouverture : à-nouveaux contre le compte d'attente
        jdbc.query("""
                select i.number, i.invoice_date, i.total_ttc, su.name from supplier_invoices i join suppliers su on su.id = i.supplier_id
                where i.opening_balance and i.status <> 'CANCELLED' and i.invoice_date between ? and ?""", rs -> {
            Piece pc = new Piece(rs.getDate(2).toLocalDate(), rs.getString(1));
            pc.add(p.get("suspense"), rs.getString(4), "Solde fournisseur repris " + rs.getString(4), rs.getLong(3), 0);
            pc.add(p.get("suppliers"), rs.getString(4), "Solde fournisseur repris " + rs.getString(4), 0, rs.getLong(3));
            pc.flush(out, "AN", p);
        }, Date.valueOf(f), Date.valueOf(t));
        jdbc.query("""
                select sp.id, sp.payment_date, sp.amount, sp.method, sp.bank_account_id, sp.reference, su.name
                from supplier_payments sp join suppliers su on su.id = sp.supplier_id where sp.payment_date between ? and ?""", rs -> {
            UUID bank = rs.getObject(5, UUID.class);
            String acc = bank != null ? banks.getOrDefault(bank, p.get("Banque")) : method(p, rs.getString(4));
            String ref = rs.getString(6) == null ? "RF" + rs.getString(1).substring(0, 8) : rs.getString(6);
            Piece pc = new Piece(rs.getDate(2).toLocalDate(), ref);
            String lab = "Règlement " + rs.getString(7);
            pc.add(p.get("suppliers"), rs.getString(7), lab, rs.getLong(3), 0);
            pc.add(acc, rs.getString(7), lab, 0, rs.getLong(3));
            pc.flush(out, journalOf(acc, p), p);
        }, Date.valueOf(f), Date.valueOf(t));
    }

    // ------------------------------------------------------------------ clients, tiers payants

    private void accounts(Out out, Timestamp tf, Timestamp tt, Map<String, String> p, Map<UUID, String> banks) {
        // banque des règlements de bordereaux (le reste : selon le moyen)
        Map<String, UUID> payerBank = new HashMap<>();
        jdbc.query("select bank_account_id, ref_id, amount from bank_transactions where ref_type = 'PAYER_INVOICE'",
                rs -> {
                    payerBank.put(rs.getObject(2, UUID.class) + "|" + rs.getLong(3), rs.getObject(1, UUID.class));
                });
        jdbc.query("""
                select m.id, (m.created_at at time zone 'Africa/Dakar')::date, m.account_type, m.type, m.amount, m.method, m.reference,
                       coalesce(c.name, tp.name, ''), m.comment
                from account_movements m left join customers c on c.id = m.account_id left join third_party_payers tp on tp.id = m.account_id
                where m.created_at >= ? and m.created_at < ?""", rs -> {
            String type = rs.getString(4);
            String method = nz(rs.getString(6));
            boolean payer = "PAYER".equals(rs.getString(3));
            String third = payer ? p.get("insurers") : p.get("customers");
            long amount = Math.abs(rs.getLong(5));
            String name = rs.getString(8);
            String piece = rs.getString(7) == null || rs.getString(7).isBlank() ? "MV" + rs.getString(1).substring(0, 8) : rs.getString(7);
            Piece pc = new Piece(rs2date(rs, 2), piece);
            String lab = nz(rs.getString(9)).isEmpty() ? (payer ? "Tiers payant " : "Client ") + name : rs.getString(9);
            String journal = "OD";
            if ("PAYMENT".equals(type)) {
                String acc = method(p, method);
                if (payer) {
                    UUID bank = payerBank.entrySet().stream().filter(e -> e.getKey().endsWith("|" + amount)).map(Map.Entry::getValue).findFirst().orElse(null);
                    if (bank != null && !"CASH".equals(method)) {
                        acc = banks.getOrDefault(bank, p.get("Banque"));
                    }
                }
                pc.add(acc, name, lab, amount, 0);
                pc.add(third, name, lab, 0, amount);
                journal = journalOf(acc, p);
            } else if ("REJECT".equals(method) && payer && "CREDIT".equals(type)) {
                pc.add(p.get("customers"), name, "Rejet du tiers payant, à la charge du client : " + lab, amount, 0);
                pc.add(third, name, "Rejet " + name, 0, amount);
            } else if ("OPENING".equals(method)) {
                boolean charge = "CHARGE".equals(type);
                pc.add(third, name, "Solde repris " + name, charge ? amount : 0, charge ? 0 : amount);
                pc.add(p.get("suspense"), name, "Solde repris " + name, charge ? 0 : amount, charge ? amount : 0);
                journal = "AN";
            } else if ("ADJUSTMENT".equals(type)) {
                long signed = rs.getLong(5);
                pc.add(third, name, "Ajustement " + lab, signed > 0 ? amount : 0, signed > 0 ? 0 : amount);
                pc.add(p.get("suspense"), name, "Ajustement " + lab, signed > 0 ? 0 : amount, signed > 0 ? amount : 0);
            } else {
                return; // ventes à crédit, annulations, avoirs : déjà dans les ventes et les avoirs
            }
            pc.flush(out, journal, p);
        }, tf, tt);
    }

    // ------------------------------------------------------------------ dépenses, banque, caisse

    private void expenses(Out out, LocalDate f, LocalDate t, Map<String, String> p, Map<UUID, String> banks) {
        jdbc.query("""
                select e.number, e.expense_date, e.amount, e.vat_amount, e.paid_from, e.payment_method, e.bank_account_id, e.label,
                       e.beneficiary, c.code, c.kind
                from expenses e join expense_categories c on c.id = e.category_id
                where e.status = 'RECORDED' and e.expense_date between ? and ? and coalesce(e.reference, '') not like 'PAIE %'""", rs -> {
            String acc = switch (rs.getString(5)) {
                case "CASH_REGISTER", "CASH_FLOAT" -> p.get("Caisse");
                case "BANK" -> banks.getOrDefault(rs.getObject(7, UUID.class), p.get("Banque"));
                default -> p.get("suspense");
            };
            String lab = rs.getString(8);
            long vat = rs.getLong(4);
            Piece pc = new Piece(rs.getDate(2).toLocalDate(), rs.getString(1));
            String tiers = nz(rs.getString(9));
            pc.add(expenseAccount(p, rs.getString(10), rs.getString(11)), tiers, lab + (vat > 0 ? " : HT" : ""), rs.getLong(3) - vat, 0);
            pc.add(p.get("vatDeductible"), tiers, lab + " : TVA", vat, 0);
            pc.add(acc, tiers, lab, 0, rs.getLong(3));
            pc.flush(out, rs.getString(5).startsWith("CASH_") ? "CA" : journalOf(acc, p), p);
        }, Date.valueOf(f), Date.valueOf(t));
    }

    /** Opérations de banque sans autre origine : versements, retraits, frais, virements entre comptes. */
    private void bank(Out out, LocalDate f, LocalDate t, Map<String, String> p, Map<UUID, String> banks) {
        jdbc.query("""
                select id, bank_account_id, operation_date, type, deposit_kind, amount, label, receipt_number, ref_type
                from bank_transactions where operation_date between ? and ?
                  and (ref_type is null or ref_type = 'BANK_ACCOUNT') and type in ('DEPOSIT', 'WITHDRAWAL', 'FEE', 'TRANSFER_IN', 'TRANSFER_OUT')""", rs -> {
            String acc = banks.getOrDefault(rs.getObject(2, UUID.class), p.get("Banque"));
            long amount = rs.getLong(6);
            String type = rs.getString(4);
            String other = switch (type) {
                case "FEE" -> p.get("bankFees");
                case "TRANSFER_IN", "TRANSFER_OUT" -> p.get("transfers");
                case "DEPOSIT" -> "RECETTE".equals(rs.getString(5)) ? p.get("Caisse") : p.get("suspense");
                default -> p.get("suspense");
            };
            if (other.equals(acc)) {
                return;
            }
            String piece = rs.getString(8) == null || rs.getString(8).isBlank() ? "BQ" + rs.getString(1).substring(0, 8) : rs.getString(8);
            Piece pc = new Piece(rs.getDate(3).toLocalDate(), piece);
            String lab = rs.getString(7);
            if (amount > 0) {
                pc.add(acc, "", lab, amount, 0);
                pc.add(other, "", lab, 0, amount);
            } else {
                pc.add(other, "", lab, -amount, 0);
                pc.add(acc, "", lab, 0, -amount);
            }
            pc.flush(out, journalOf(acc, p), p);
        }, Date.valueOf(f), Date.valueOf(t));
    }

    private void cashGaps(Out out, Timestamp tf, Timestamp tt, Map<String, String> p) {
        jdbc.query("""
                select number, (closed_at at time zone 'Africa/Dakar')::date, cash_difference, cashier_name from cash_sessions
                where closed_at >= ? and closed_at < ? and coalesce(cash_difference, 0) <> 0""", rs -> {
            long gap = rs.getLong(3);
            Piece pc = new Piece(rs2date(rs, 2), rs.getString(1));
            if (gap < 0) {
                pc.add(p.get("cashShortage"), "", "Écart de caisse (manquant) " + rs.getString(4), -gap, 0);
                pc.add(p.get("Caisse"), "", "Écart de caisse " + rs.getString(1), 0, -gap);
            } else {
                pc.add(p.get("Caisse"), "", "Écart de caisse (excédent) " + rs.getString(4), gap, 0);
                pc.add(p.get("otherIncome"), "", "Écart de caisse " + rs.getString(1), 0, gap);
            }
            pc.flush(out, "CA", p);
        }, tf, tt);
    }

    // ------------------------------------------------------------------ paie

    @SuppressWarnings("unchecked")
    private void payroll(Out out, LocalDate f, LocalDate t, Map<String, String> p, Map<UUID, String> banks) {
        jdbc.query("""
                select s.number, s.period, s.employee_name, s.result::text from payslips s join pay_runs r on r.id = s.run_id
                where r.status in ('VALIDATED', 'PAID')""", rs -> {
            LocalDate end = YearMonth.parse(rs.getString(2)).atEndOfMonth();
            if (end.isBefore(f) || end.isAfter(t)) {
                return;
            }
            Map<String, Object> x = Json.map(rs.getString(4));
            Map<String, Object> d = x.get("detail") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            boolean presta = "Contrat de prestation".equals(x.get("contract"));
            String lab = "Paie " + rs.getString(2) + " " + rs.getString(3);
            Piece pc = new Piece(end, rs.getString(1));
            pc.add(presta ? p.get("externalStaff") : p.get("wages"), rs.getString(3), lab + (presta ? " : prestation" : " : brut"), n(x.get("gross")), 0);
            pc.add(p.get("socialCharges"), "", lab + " : charges patronales", n(d.get("ipresR")) + n(d.get("cadreR")) + n(d.get("cssF")) + n(d.get("cssA")) + n(d.get("ipmR")), 0);
            pc.add(p.get("payrollTax"), "", lab + " : CFCE", n(d.get("cfce")), 0);
            pc.add(p.get("staffAdvances"), rs.getString(3), lab + " : avances retenues", 0, n(d.get("advance")));
            pc.add(p.get("staffSavings"), rs.getString(3), lab + " : épargne", 0, n(d.get("savings")));
            pc.add(p.get("customers"), rs.getString(3), lab + " : crédit du personnel", 0, n(d.get("staffCredit")));
            pc.add(p.get("otherIncome"), "", lab + " : autres retenues", 0, n(d.get("other")));
            pc.add(p.get("salary"), rs.getString(3), lab + " : net dû", 0, n(x.get("netToPay")));
            pc.add(p.get("ipres"), "", lab + " : IPRES", 0, n(d.get("ipresE")) + n(d.get("ipresR")) + n(d.get("cadreE")) + n(d.get("cadreR")));
            pc.add(p.get("css"), "", lab + " : CSS", 0, n(d.get("cssF")) + n(d.get("cssA")));
            pc.add(p.get("ipm"), "", lab + " : IPM", 0, n(d.get("ipmE")) + n(d.get("ipmR")));
            pc.add(p.get("stateWithholding"), "", lab + " : IR, TRIMF, CFCE, BRS", 0, n(d.get("ir")) + n(d.get("trimf")) + n(d.get("cfce")) + n(d.get("brs")));
            pc.flush(out, "OD", p, "paie");
        });
        Map<String, String> org = Map.of("IPRES", p.get("ipres"), "CSS", p.get("css"), "IPM", p.get("ipm"), "DGID", p.get("stateWithholding"));
        jdbc.query("""
                select pp.id, pp.pay_date, pp.kind, pp.organism, pp.amount, pp.source, pp.bank_account_id, r.period, s.employee_name
                from pay_payments pp join pay_runs r on r.id = pp.run_id left join payslips s on s.id = pp.slip_id
                where not pp.cancelled and pp.pay_date between ? and ?""", rs -> {
            String acc = source(p, banks, rs.getString(6), rs.getObject(7, UUID.class));
            boolean salary = "SALARY".equals(rs.getString(3));
            String lab = salary ? "Salaire payé " + rs.getString(8) + " " + nz(rs.getString(9)) : rs.getString(4) + " payé " + rs.getString(8);
            Piece pc = new Piece(rs.getDate(2).toLocalDate(), "PP" + rs.getString(1).substring(0, 8));
            pc.add(salary ? p.get("salary") : org.get(rs.getString(4)), nz(rs.getString(9)), lab, rs.getLong(5), 0);
            pc.add(acc, "", lab, 0, rs.getLong(5));
            pc.flush(out, journalOf(acc, p), p, "paie");
        }, Date.valueOf(f), Date.valueOf(t));
        jdbc.query("""
                select a.number, a.paid_date, a.amount, a.source, a.bank_account_id, e.first_name || ' ' || e.last_name
                from hr_advances a join employees e on e.id = a.employee_id
                where a.status = 'PAID' and a.paid_date between ? and ?""", rs -> {
            String acc = source(p, banks, rs.getString(4), rs.getObject(5, UUID.class));
            Piece pc = new Piece(rs.getDate(2).toLocalDate(), rs.getString(1));
            pc.add(p.get("staffAdvances"), rs.getString(6), "Avance sur salaire " + rs.getString(6), rs.getLong(3), 0);
            pc.add(acc, "", "Avance sur salaire " + rs.getString(6), 0, rs.getLong(3));
            pc.flush(out, journalOf(acc, p), p, "paie");
        }, Date.valueOf(f), Date.valueOf(t));
        jdbc.query("""
                select v.id, v.move_date, v.amount, v.source, v.bank_account_id, e.first_name || ' ' || e.last_name
                from hr_savings v join employees e on e.id = v.employee_id
                where v.kind = 'WITHDRAW' and not v.cancelled and v.move_date between ? and ?""", rs -> {
            String acc = source(p, banks, rs.getString(4), rs.getObject(5, UUID.class));
            Piece pc = new Piece(rs.getDate(2).toLocalDate(), "EP" + rs.getString(1).substring(0, 8));
            pc.add(p.get("staffSavings"), rs.getString(6), "Épargne remise " + rs.getString(6), rs.getLong(3), 0);
            pc.add(acc, "", "Épargne remise " + rs.getString(6), 0, rs.getLong(3));
            pc.flush(out, journalOf(acc, p), p, "paie");
        }, Date.valueOf(f), Date.valueOf(t));
    }

    // ------------------------------------------------------------------ outils

    /** Compte de chaque compte de trésorerie, d'après sa nature (banque, Wave, Orange Money, coffre). */
    private Map<UUID, String> bankCodes(Map<String, String> p) {
        Map<UUID, String> m = new HashMap<>();
        jdbc.query("select id, bank_name from bank_accounts", rs -> {
            String kind = nz(rs.getString(2)).toLowerCase();
            m.put(rs.getObject(1, UUID.class), kind.contains("wave") ? p.get("Wave") : kind.contains("orange") ? p.get("Orange Money")
                    : kind.contains("coffre") ? p.get("Coffre") : p.get("Banque"));
        });
        return m;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    /** Détail jsonb d'un remboursement : [{"method": "WAVE", "amount": 425}, …]. */
    static List<Map<String, Object>> refundParts(String json) {
        try {
            return JSON.readValue(json, new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() { });
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Détail de remboursement illisible", e);
        }
    }

    static String method(Map<String, String> p, String method) {
        return switch (nz(method)) {
            case "CASH" -> p.get("Caisse");
            case "WAVE", "FREE_MONEY" -> p.get("Wave");
            case "ORANGE_MONEY" -> p.get("Orange Money");
            case "CREDIT" -> p.get("customers");
            case "THIRD_PARTY" -> p.get("insurers");
            case "", "OTHER" -> p.get("suspense");
            default -> p.get("Banque");
        };
    }

    private static String methodLabel(String m) {
        return switch (nz(m)) {
            case "CASH" -> "espèces";
            case "WAVE" -> "Wave";
            case "ORANGE_MONEY" -> "Orange Money";
            case "FREE_MONEY" -> "Free Money";
            case "CARD" -> "carte bancaire";
            case "CHEQUE" -> "chèque";
            case "TRANSFER" -> "virement";
            case "CREDIT" -> "crédit client";
            case "THIRD_PARTY" -> "part des tiers payants";
            default -> m;
        };
    }

    private static String source(Map<String, String> p, Map<UUID, String> banks, String source, UUID bank) {
        return switch (nz(source)) {
            case "CASH_REGISTER" -> p.get("Caisse");
            case "BANK" -> banks.getOrDefault(bank, p.get("Banque"));
            default -> p.get("suspense");
        };
    }

    static String expenseAccount(Map<String, String> p, String code, String kind) {
        String byCode = switch (nz(code).toUpperCase()) {
            case "LOYER" -> p.get("expLoyer");
            case "WOYOFAL", "EAU" -> p.get("expEnergie");
            case "TELEPHONE" -> p.get("expTelecom");
            case "TRANSPORT" -> p.get("expTransport");
            case "FOURNITURES" -> p.get("expFournitures");
            case "ENTRETIEN" -> p.get("expEntretien");
            case "SALAIRES" -> p.get("wages");
            case "SECURITE_SOCIALE" -> p.get("socialCharges");
            case "IMPOTS" -> p.get("expImpots");
            case "FRAIS_BANCAIRES" -> p.get("bankFees");
            case "ASSURANCE" -> p.get("expAssurance");
            case "ORDRE" -> p.get("expCotisations");
            default -> null;
        };
        if (byCode != null) {
            return byCode;
        }
        return switch (nz(kind)) {
            case "ENERGY" -> p.get("expEnergie");
            case "SALARY" -> p.get("wages");
            case "TAX" -> p.get("expImpots");
            case "BANK" -> p.get("bankFees");
            default -> p.get("expAutres");
        };
    }

    /** Journal de trésorerie d'après le compte : caisse (57), sinon banque et mobile money. */
    static String journalOf(String account, Map<String, String> p) {
        return account != null && account.startsWith("57") ? "CA" : account != null && account.startsWith("5") ? "BQ" : "OD";
    }

    private static LocalDate rs2date(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return rs.getObject(i, LocalDate.class);
    }

    private static long n(Object v) {
        return v instanceof Number num ? Math.round(num.doubleValue()) : 0;
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }

    private static final class Out {
        final List<Line> lines = new ArrayList<>();
    }

    /** Pièce en cours : lignes ajoutées puis écrites, avec équilibrage d'un éventuel écart d'arrondi. */
    private static final class Piece {
        final LocalDate date;
        final String number;
        final List<Line> lines = new ArrayList<>();

        Piece(LocalDate date, String number) {
            this.date = date;
            this.number = number;
        }

        void add(String account, String tiers, String label, long debit, long credit) {
            if (debit < 0) {
                credit -= debit;
                debit = 0;
            }
            if (credit < 0) {
                debit -= credit;
                credit = 0;
            }
            if (debit == 0 && credit == 0) {
                return;
            }
            lines.add(new Line(date, null, number, account, tiers, label, debit, credit, "auto", null));
        }

        void flush(Out out, String journal, Map<String, String> p) {
            flush(out, journal, p, "auto");
        }

        void flush(Out out, String journal, Map<String, String> p, String source) {
            long gap = lines.stream().mapToLong(l -> l.debit() - l.credit()).sum();
            if (gap != 0) {
                add(p.get("suspense"), "", "Écart à justifier " + number, gap < 0 ? -gap : 0, gap > 0 ? gap : 0);
            }
            lines.forEach(l -> out.lines.add(new Line(l.date(), journal, l.piece(), l.account(), l.tiers(), l.label(), l.debit(),
                    l.credit(), source, null)));
        }
    }
}
