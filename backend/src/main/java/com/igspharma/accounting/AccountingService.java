package com.igspharma.accounting;

import com.igspharma.accounting.domain.AccountingSettings;
import com.igspharma.accounting.domain.AccountingSettingsRepository;
import com.igspharma.accounting.domain.ChartAccount;
import com.igspharma.accounting.domain.ChartAccountRepository;
import com.igspharma.accounting.domain.JournalEntry;
import com.igspharma.accounting.domain.JournalEntryRepository;
import com.igspharma.accounting.domain.JournalLine;
import com.igspharma.accounting.domain.JournalLineRepository;
import com.igspharma.accounting.domain.OfficialDocument;
import com.igspharma.accounting.domain.OfficialDocumentRepository;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.DocumentNumberService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Comptabilité SYSCOHADA révisé : plan comptable, journal (écritures automatiques des opérations, paie, écritures
 * manuelles), grand livre, balance, compte de résultat et bilan simplifiés, verrouillage de période, déclaration
 * mensuelle de TVA, documents officiels. Les écritures automatiques ne se saisissent pas : elles suivent les opérations.
 */
@Service
@RequiredArgsConstructor
public class AccountingService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    public static final Map<String, String> JOURNALS = linked("VT", "Ventes", "AC", "Achats", "CA", "Caisse",
            "BQ", "Banque et mobile money", "TR", "Trésorerie", "OD", "Opérations diverses", "AN", "À-nouveaux");

    /** Plan SYSCOHADA de base d'une officine. */
    static final String[][] CHART = {
            {"1010", "Capital social"}, {"1060", "Réserves"}, {"1200", "Report à nouveau"}, {"1300", "Résultat net de l'exercice"},
            {"1620", "Emprunts auprès des établissements de crédit"}, {"2410", "Matériel et outillage"},
            {"2440", "Matériel et mobilier de bureau"}, {"2450", "Matériel de transport"}, {"2840", "Amortissements du matériel"},
            {"3110", "Stock de marchandises (médicaments)"}, {"4011", "Fournisseurs"}, {"4081", "Fournisseurs, factures non parvenues"},
            {"4111", "Clients"}, {"4112", "Clients, organismes de tiers payant (IPM, assurances)"},
            {"4191", "Clients, avances et acomptes reçus"}, {"4211", "Personnel, avances et acomptes"},
            {"4221", "Personnel, rémunérations dues"}, {"4270", "Personnel, dépôts (épargne retenue)"},
            {"4311", "Sécurité sociale (CSS)"}, {"4321", "Caisses de retraite (IPRES)"}, {"4331", "Autres organismes sociaux (IPM)"},
            {"4431", "État, TVA facturée"}, {"4452", "État, TVA récupérable sur achats"},
            {"4471", "État, impôts retenus et taxes sur salaires (IR, TRIMF, CFCE, BRS)"}, {"4621", "Associés, comptes courants"},
            {"4711", "Compte d'attente"}, {"5211", "Banque"}, {"5521", "Monnaie électronique Wave"},
            {"5522", "Monnaie électronique Orange Money"}, {"5711", "Caisse"}, {"5850", "Virements de fonds"},
            {"6011", "Achats de marchandises"}, {"6031", "Variation des stocks de marchandises"},
            {"6051", "Fournitures non stockables (eau, électricité)"}, {"6055", "Fournitures de bureau"}, {"6131", "Transports"},
            {"6222", "Locations de bâtiments (loyer)"}, {"6241", "Entretien et réparations"}, {"6250", "Primes d'assurance"},
            {"6281", "Frais de télécommunications"}, {"6311", "Frais bancaires et de mobile money"}, {"6371", "Rémunérations de personnel extérieur (prestations)"},
            {"6380", "Autres charges externes"}, {"6413", "Taxes sur appointements et salaires (CFCE)"}, {"6418", "Autres impôts et taxes"},
            {"6581", "Cotisations (Ordre des pharmaciens)"}, {"6588", "Autres charges diverses (manquants de caisse)"},
            {"6611", "Appointements, salaires et commissions"}, {"6641", "Charges sociales sur rémunérations"},
            {"6811", "Dotations aux amortissements"}, {"7011", "Ventes de marchandises"}, {"7061", "Services vendus"},
            {"7581", "Produits divers"}, {"7588", "Autres produits divers (retenues, excédents de caisse)"},
            {"7711", "Intérêts et produits financiers"}};

    /** Comptes utilisés par les écritures automatiques (modifiables, à faire valider par le comptable). */
    public static Map<String, String> defaultPlan() {
        return linked("sales", "7011", "vatCollected", "4431", "vatDeductible", "4452", "purchases", "6011", "suppliers", "4011",
                "customers", "4111", "insurers", "4112", "advances", "4191", "salary", "4221", "suspense", "4711",
                "Caisse", "5711", "Coffre", "5711", "Banque", "5211", "Wave", "5521", "Orange Money", "5522", "transfers", "5850",
                "bankFees", "6311", "cashShortage", "6588", "otherIncome", "7588", "losses", "6031",
                "wages", "6611", "socialCharges", "6641", "payrollTax", "6413", "staffAdvances", "4211", "ipres", "4321", "css", "4311",
                "ipm", "4331", "stateWithholding", "4471", "staffSavings", "4270", "externalStaff", "6371",
                "expLoyer", "6222", "expEnergie", "6051", "expTelecom", "6281", "expTransport", "6131", "expFournitures", "6055",
                "expEntretien", "6241", "expImpots", "6418", "expAssurance", "6250", "expCotisations", "6581", "expAutres", "6380");
    }

    public record ChartRow(String code, String label, String accountClass, boolean active, boolean usedByAuto) {
    }

    public record Chart(List<ChartRow> rows, Map<String, String> plan) {
    }

    public record EntryLine(@NotBlank String account, @Size(max = 300) String label, long debit, long credit) {
    }

    public record EntryRequest(@NotNull LocalDate date, @NotBlank String journal, @Size(max = 60) String piece,
                               List<EntryLine> lines) {
    }

    public record Row(LocalDate date, String journal, String piece, String account, String accountLabel, String tiers,
                      String label, long debit, long credit, String source, UUID entryId, Long balance) {
    }

    public record Totals(long debit, long credit, boolean balanced) {
    }

    public record Journal(LocalDate from, LocalDate to, List<Row> rows, Totals totals, Map<String, String> journals,
                          LocalDate lockDate, Map<String, String> plan, List<Map<String, Object>> byJournal) {
    }

    public record Ledger(LocalDate from, LocalDate to, String account, String label, long opening, long closing, List<Row> rows) {
    }

    public record BalanceRow(String account, String accountClass, String label, long openingDebit, long openingCredit,
                             long movementDebit, long movementCredit, long closingDebit, long closingCredit) {
    }

    public record Balance(LocalDate from, LocalDate to, List<BalanceRow> rows, Map<String, Long> totals) {
    }

    public record Amount(String account, String label, long amount) {
    }

    public record Post(String label, long amount) {
    }

    public record Statements(LocalDate from, LocalDate to, List<Amount> charges, List<Amount> produits, long totalCharges,
                             long totalProduits, long result, List<Post> actif, List<Post> passif, long totalActif,
                             long totalPassif, boolean balanced) {
    }

    public record DocRequest(UUID id, @NotBlank @Size(max = 150) String name, @Size(max = 100) String kind, LocalDate validUntil,
                             @Size(max = 500) String fileUrl, @Size(max = 500) String notes) {
    }

    public record DocView(UUID id, String name, String kind, LocalDate validUntil, String state, String fileUrl, String notes) {
    }

    public record VatLine(int line, String label, long value, Long vat) {
    }

    public record VatDeclaration(String month, List<VatLine> lines, String note) {
    }

    private final AccountingEntries auto;
    private final ChartAccountRepository chart;
    private final AccountingSettingsRepository settingsRepo;
    private final JournalEntryRepository entries;
    private final JournalLineRepository lines;
    private final OfficialDocumentRepository docs;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ plan comptable et réglages

    @Transactional
    public void ensureChart() {
        Set<String> have = chart.findAllByOrderByCodeAsc().stream().map(ChartAccount::getCode).collect(Collectors.toSet());
        for (String[] a : CHART) {
            if (!have.contains(a[0])) {
                ChartAccount c = new ChartAccount();
                c.setId(UUID.randomUUID());
                c.setCode(a[0]);
                c.setLabel(a[1]);
                chart.save(c);
            }
        }
    }

    @Transactional
    public AccountingSettings settings() {
        return settingsRepo.findFirstBy().orElseGet(() -> {
            AccountingSettings s = new AccountingSettings();
            s.setId(UUID.randomUUID());
            return settingsRepo.save(s);
        });
    }

    public Map<String, String> plan() {
        Map<String, String> p = defaultPlan();
        settingsRepo.findFirstBy().ifPresent(s -> s.getPlan().forEach((k, v) -> {
            if (v != null && v.matches("[1-9]\\d{2,9}")) {
                p.put(k, v);
            }
        }));
        return p;
    }

    @Transactional
    public Map<String, String> savePlan(Map<String, String> plan) {
        Map<String, String> def = defaultPlan();
        Map<String, String> clean = new LinkedHashMap<>();
        plan.forEach((k, v) -> {
            if (def.containsKey(k) && v != null && !v.isBlank()) {
                if (!v.trim().matches("[1-9]\\d{2,9}")) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Compte invalide pour « " + k + " » : " + v);
                }
                clean.put(k, v.trim());
            }
        });
        AccountingSettings s = settings();
        s.setPlan(clean);
        s.setUpdatedAt(Instant.now());
        settingsRepo.save(s);
        audit.record("ACCOUNTING_PLAN_UPDATED", "AccountingSettings", s.getId(), Map.of("accounts", clean.size()));
        return plan();
    }

    @Transactional
    public Chart chart() {
        ensureChart();
        Set<String> used = new HashSet<>(plan().values());
        return new Chart(chart.findAllByOrderByCodeAsc().stream()
                .map(a -> new ChartRow(a.getCode(), a.getLabel(), a.getCode().substring(0, 1), a.isActive(), used.contains(a.getCode())))
                .toList(), plan());
    }

    @Transactional
    public void saveAccount(String code, String label, boolean active) {
        String c = code == null ? "" : code.trim();
        if (!c.matches("[1-9]\\d{2,9}")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Numéro de compte invalide (3 à 10 chiffres, classe 1 à 9)");
        }
        if (label == null || label.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Libellé obligatoire");
        }
        ChartAccount a = chart.findByCode(c).orElseGet(() -> {
            ChartAccount n = new ChartAccount();
            n.setId(UUID.randomUUID());
            n.setCode(c);
            return n;
        });
        a.setLabel(label.trim());
        a.setActive(active);
        chart.save(a);
        audit.record("CHART_ACCOUNT_SAVED", "ChartAccount", a.getId(), Map.of("code", c, "label", label.trim()));
    }

    public LocalDate lockDate() {
        return settingsRepo.findFirstBy().map(AccountingSettings::getLockDate).orElse(null);
    }

    @Transactional
    public LocalDate lock(LocalDate date) {
        AccountingSettings s = settings();
        s.setLockDate(date);
        s.setUpdatedAt(Instant.now());
        settingsRepo.save(s);
        audit.record("ACCOUNTING_LOCKED", "AccountingSettings", s.getId(), Map.of("date", String.valueOf(date)));
        return date;
    }

    // ------------------------------------------------------------------ écritures

    /** Toutes les lignes de la période : automatiques, paie et manuelles, par date. */
    @Transactional(readOnly = true)
    public List<AccountingEntries.Line> lines(LocalDate f, LocalDate t, boolean perSale) {
        Map<String, String> p = plan();
        List<AccountingEntries.Line> out = new ArrayList<>(auto.auto(f, t, p, perSale));
        List<JournalEntry> es = entries.findByCancelledFalseAndEntryDateBetweenOrderByEntryDateAscNumberAsc(f, t);
        Map<UUID, JournalEntry> byId = es.stream().collect(Collectors.toMap(JournalEntry::getId, e -> e));
        if (!byId.isEmpty()) {
            for (JournalLine l : lines.findByEntryIdInOrderByLineNoAsc(byId.keySet())) {
                JournalEntry e = byId.get(l.getEntryId());
                out.add(new AccountingEntries.Line(e.getEntryDate(), e.getJournal(), e.getPiece() == null ? e.getNumber() : e.getPiece(),
                        l.getAccount(), "", l.getLabel(), l.getDebit(), l.getCredit(), "manuel", e.getId()));
            }
        }
        out.sort(Comparator.comparing(AccountingEntries.Line::date));
        return out;
    }

    @Transactional(readOnly = true)
    public Journal journal(LocalDate from, LocalDate to, String journal, String account, String q, boolean perSale) {
        LocalDate[] r = range(from, to);
        Map<String, String> labels = labels();
        List<AccountingEntries.Line> all = lines(r[0], r[1], perSale);
        String s = q == null ? "" : q.trim().toLowerCase();
        List<Row> rows = all.stream()
                .filter(l -> journal == null || journal.isBlank() || journal.equals(l.journal()))
                .filter(l -> account == null || account.isBlank() || l.account().startsWith(account.trim()))
                .filter(l -> s.isEmpty() || (l.label() + " " + l.piece()).toLowerCase().contains(s))
                .map(l -> row(l, labels, null)).toList();
        long d = rows.stream().mapToLong(Row::debit).sum();
        long c = rows.stream().mapToLong(Row::credit).sum();
        Map<String, Map<String, Object>> by = new TreeMap<>();
        for (Row x : rows) {
            Map<String, Object> j = by.computeIfAbsent(x.journal(), k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("journal", k);
                m.put("pieces", new HashSet<String>());
                m.put("debit", 0L);
                m.put("credit", 0L);
                return m;
            });
            @SuppressWarnings("unchecked")
            Set<String> pieces = (Set<String>) j.get("pieces");
            pieces.add(x.piece());
            j.put("debit", (Long) j.get("debit") + x.debit());
            j.put("credit", (Long) j.get("credit") + x.credit());
        }
        List<Map<String, Object>> byJournal = by.values().stream().map(j -> {
            Map<String, Object> m = new LinkedHashMap<>(j);
            m.put("entries", ((Set<?>) m.remove("pieces")).size());
            m.put("balanced", ((Long) m.get("debit")).equals(m.get("credit")));
            return m;
        }).toList();
        return new Journal(r[0], r[1], rows, new Totals(d, c, d == c), JOURNALS, lockDate(), plan(), byJournal);
    }

    @Transactional(readOnly = true)
    public Ledger ledger(LocalDate from, LocalDate to, String account) {
        if (account == null || account.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez un compte");
        }
        LocalDate[] r = range(from, to);
        String c = account.trim();
        Map<String, String> labels = labels();
        Predicate<AccountingEntries.Line> match = l -> l.account().startsWith(c);
        long open = opening(r[0]).stream().filter(match).mapToLong(l -> l.debit() - l.credit()).sum();
        long bal = open;
        List<Row> rows = new ArrayList<>();
        for (AccountingEntries.Line l : lines(r[0], r[1], false)) {
            if (match.test(l)) {
                bal += l.debit() - l.credit();
                rows.add(row(l, labels, bal));
            }
        }
        return new Ledger(r[0], r[1], c, labels.getOrDefault(c, ""), open, bal, rows);
    }

    @Transactional(readOnly = true)
    public Balance balance(LocalDate from, LocalDate to) {
        LocalDate[] r = range(from, to);
        Map<String, String> labels = labels();
        Map<String, long[]> acc = new TreeMap<>();
        opening(r[0]).forEach(l -> {
            long[] a = acc.computeIfAbsent(l.account(), k -> new long[4]);
            a[0] += l.debit();
            a[1] += l.credit();
        });
        lines(r[0], r[1], false).forEach(l -> {
            long[] a = acc.computeIfAbsent(l.account(), k -> new long[4]);
            a[2] += l.debit();
            a[3] += l.credit();
        });
        List<BalanceRow> rows = new ArrayList<>();
        acc.forEach((code, a) -> {
            long open = a[0] - a[1];
            long close = open + a[2] - a[3];
            rows.add(new BalanceRow(code, code.substring(0, 1), labels.getOrDefault(code, "(compte hors plan)"), Math.max(0, open),
                    Math.max(0, -open), a[2], a[3], Math.max(0, close), Math.max(0, -close)));
        });
        Map<String, Long> tot = new LinkedHashMap<>();
        tot.put("movementDebit", rows.stream().mapToLong(BalanceRow::movementDebit).sum());
        tot.put("movementCredit", rows.stream().mapToLong(BalanceRow::movementCredit).sum());
        tot.put("closingDebit", rows.stream().mapToLong(BalanceRow::closingDebit).sum());
        tot.put("closingCredit", rows.stream().mapToLong(BalanceRow::closingCredit).sum());
        return new Balance(r[0], r[1], rows, tot);
    }

    /** Compte de résultat (période) et bilan simplifié (à la date de fin, 5 ans d'historique). */
    @Transactional(readOnly = true)
    public Statements statements(LocalDate from, LocalDate to) {
        LocalDate[] r = range(from, to);
        Map<String, String> labels = labels();
        Map<String, Long> per = sumBy(lines(r[0], r[1], false));
        List<Amount> charges = new ArrayList<>();
        List<Amount> produits = new ArrayList<>();
        per.forEach((c, v) -> {
            if (c.startsWith("6") || c.startsWith("8") && "13579".indexOf(c.charAt(1)) >= 0) {
                charges.add(new Amount(c, labels.getOrDefault(c, ""), v));
            }
            if (c.startsWith("7") || c.startsWith("8") && "2468".indexOf(c.charAt(1)) >= 0) {
                produits.add(new Amount(c, labels.getOrDefault(c, ""), -v));
            }
        });
        long totC = charges.stream().mapToLong(Amount::amount).sum();
        long totP = produits.stream().mapToLong(Amount::amount).sum();
        Map<String, Long> cum = sumBy(lines(r[1].minusYears(5), r[1], false));
        List<Post> actif = new ArrayList<>();
        List<Post> passif = new ArrayList<>();
        mass(cum, actif, true, "Immobilisations nettes", c -> c.startsWith("2"));
        mass(cum, actif, true, "Stocks", c -> c.startsWith("3"));
        mass(cum, actif, true, "Clients et organismes", c -> c.startsWith("41"));
        mass(cum, actif, true, "Autres créances", c -> c.startsWith("4") && !c.startsWith("40") && !c.startsWith("41") && cum.get(c) > 0);
        mass(cum, actif, true, "Trésorerie (banque, caisse, mobile money)", c -> c.startsWith("5"));
        mass(cum, passif, false, "Capitaux propres", c -> c.startsWith("1") && !c.startsWith("16"));
        mass(cum, passif, false, "Emprunts", c -> c.startsWith("16"));
        mass(cum, passif, false, "Fournisseurs", c -> c.startsWith("40"));
        mass(cum, passif, false, "Dettes sociales et fiscales", c -> c.startsWith("4") && !c.startsWith("40") && !c.startsWith("41") && cum.get(c) < 0);
        long cumResult = -cum.entrySet().stream().filter(e -> "678".indexOf(e.getKey().charAt(0)) >= 0).mapToLong(Map.Entry::getValue).sum();
        passif.add(new Post("Résultat (cumul non affecté)", cumResult));
        long ta = actif.stream().mapToLong(Post::amount).sum();
        long tp = passif.stream().mapToLong(Post::amount).sum();
        return new Statements(r[0], r[1], charges, produits, totC, totP, totP - totC, actif, passif, ta, tp, ta == tp);
    }

    private static void mass(Map<String, Long> cum, List<Post> out, boolean actif, String label, Predicate<String> test) {
        long v = cum.entrySet().stream().filter(e -> test.test(e.getKey())).mapToLong(Map.Entry::getValue).sum();
        if (v != 0) {
            out.add(new Post(label, actif ? v : -v));
        }
    }

    /** Écriture manuelle (opérations diverses, à-nouveaux, inventaire, amortissements…) : équilibrée, hors période verrouillée. */
    @Transactional
    public UUID saveEntry(EntryRequest req) {
        LocalDate lock = lockDate();
        if (lock != null && !req.date().isAfter(lock)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période verrouillée jusqu'au " + lock + " : écriture impossible");
        }
        if (!JOURNALS.containsKey(req.journal())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Journal invalide");
        }
        ensureChart();
        Map<String, Boolean> active = chart.findAllByOrderByCodeAsc().stream().collect(Collectors.toMap(ChartAccount::getCode, ChartAccount::isActive));
        List<EntryLine> ls = (req.lines() == null ? List.<EntryLine>of() : req.lines()).stream()
                .filter(l -> l.account() != null && !l.account().isBlank() && (l.debit() != 0 || l.credit() != 0)).toList();
        if (ls.size() < 2) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Une écriture compte au moins deux lignes");
        }
        for (EntryLine l : ls) {
            if (l.debit() < 0 || l.credit() < 0 || l.debit() != 0 && l.credit() != 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Chaque ligne a soit un débit, soit un crédit, positif");
            }
            if (!Boolean.TRUE.equals(active.get(l.account().trim()))) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Compte " + l.account() + " absent du plan comptable (ou inactif)");
            }
        }
        long d = ls.stream().mapToLong(EntryLine::debit).sum();
        long c = ls.stream().mapToLong(EntryLine::credit).sum();
        if (d != c) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Écriture déséquilibrée : débit " + d + " ≠ crédit " + c);
        }
        JournalEntry e = new JournalEntry();
        e.setId(UUID.randomUUID());
        e.setNumber(numbers.next(DocumentNumberService.DocType.EC));
        e.setEntryDate(req.date());
        e.setJournal(req.journal());
        e.setPiece(req.piece() == null || req.piece().isBlank() ? null : req.piece().trim());
        e.setTotal(d);
        e.setCreatedBy(TenantContext.actorName());
        entries.save(e);
        int i = 0;
        for (EntryLine l : ls) {
            JournalLine jl = new JournalLine();
            jl.setId(UUID.randomUUID());
            jl.setEntryId(e.getId());
            jl.setLineNo(++i);
            jl.setAccount(l.account().trim());
            jl.setLabel(l.label() == null || l.label().isBlank() ? (e.getPiece() == null ? e.getNumber() : e.getPiece()) : l.label().trim());
            jl.setDebit(l.debit());
            jl.setCredit(l.credit());
            lines.save(jl);
        }
        audit.record("JOURNAL_ENTRY_RECORDED", "JournalEntry", e.getId(), Map.of("number", e.getNumber(), "journal", e.getJournal(),
                "date", e.getEntryDate().toString(), "total", d));
        return e.getId();
    }

    @Transactional
    public void cancelEntry(UUID id, String reason) {
        JournalEntry e = entries.findById(id).filter(x -> !x.isCancelled())
                .orElseThrow(() -> ApiException.notFound("Écriture (seules les écritures manuelles s'annulent ici)"));
        LocalDate lock = lockDate();
        if (lock != null && !e.getEntryDate().isAfter(lock)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période verrouillée jusqu'au " + lock);
        }
        e.setCancelled(true);
        e.setCancelReason(reason == null || reason.isBlank() ? null : reason.trim());
        entries.save(e);
        audit.record("JOURNAL_ENTRY_CANCELLED", "JournalEntry", e.getId(), Map.of("number", e.getNumber()));
    }

    // ------------------------------------------------------------------ TVA

    /** Déclaration mensuelle de TVA (lignes du formulaire DGID) ; crédit du mois précédent calculé depuis janvier si absent. */
    @Transactional(readOnly = true)
    public VatDeclaration vat(String month, Long previousCredit) {
        YearMonth m = month == null || month.isBlank() ? YearMonth.now(DAKAR).minusMonths(1) : YearMonth.parse(month);
        long[] cur = vatOf(m);
        long credit;
        if (previousCredit != null) {
            credit = previousCredit;
        } else {
            credit = 0;
            for (YearMonth x = YearMonth.of(m.getYear(), 1); x.isBefore(m); x = x.plusMonths(1)) {
                long[] v = vatOf(x);
                credit = Math.max(0, credit - (v[0] - v[1]));
            }
        }
        Timestamp tf = Timestamp.from(m.atDay(1).atStartOfDay(DAKAR).toInstant());
        Timestamp tt = Timestamp.from(m.plusMonths(1).atDay(1).atStartOfDay(DAKAR).toInstant());
        long total = q("""
                select coalesce(sum(total), 0) from sales where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?""", tf, tt)
                - q("select coalesce(sum(total), 0) from credit_notes where created_at >= ? and created_at < ?", tf, tt);
        long exempt = q("""
                select coalesce(sum(l.line_total), 0) from sale_lines l join sales s on s.id = l.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and l.vat_rate = 0 and s.completed_at >= ? and s.completed_at < ?""", tf, tt);
        // avoirs du mois retirés des ventes exonérées (médicaments), dans la limite du chiffre d'affaires net
        exempt = Math.max(0, Math.min(total, exempt - q("select coalesce(sum(total), 0) from credit_notes where created_at >= ? and created_at < ?", tf, tt)));
        List<VatLine> out = new ArrayList<>();
        out.add(new VatLine(10, "Chiffre d'affaires total du mois (TTC)", total, null));
        out.add(new VatLine(20, "Opérations exonérées (médicaments…)", exempt, null));
        int[] line = {30};
        jdbc.query("""
                select l.vat_rate, sum(l.line_total), round(sum(l.line_total * l.vat_rate / (100 + l.vat_rate)))
                from sale_lines l join sales s on s.id = l.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and l.vat_rate > 0 and s.completed_at >= ? and s.completed_at < ?
                group by 1 order by 1""", rs -> {
            long vat = rs.getLong(3);
            out.add(new VatLine(line[0], "Montant taxable au taux de " + rs.getBigDecimal(1).stripTrailingZeros().toPlainString() + " % (HT)",
                    rs.getLong(2) - vat, vat));
            line[0] += 10;
        }, tf, tt);
        long due = cur[0] - cur[1] - credit;
        out.add(new VatLine(70, "TVA collectée", cur[0], null));
        out.add(new VatLine(80, "TVA déductible (achats et dépenses saisis)", cur[1], null));
        out.add(new VatLine(100, "Crédit de TVA du mois précédent", credit, null));
        out.add(new VatLine(105, "Total des déductions", cur[1] + credit, null));
        out.add(new VatLine(110, "TVA à payer", Math.max(0, due), null));
        out.add(new VatLine(115, "Crédit de TVA à reporter", Math.max(0, -due), null));
        return new VatDeclaration(m.toString(), out, "Exportations, précompte, importations et remboursements restent à 0 : à compléter s'il y a lieu. "
                + "À déclarer et payer avant le 15 du mois suivant.");
    }

    /** [TVA collectée, TVA déductible] du mois. */
    private long[] vatOf(YearMonth m) {
        Timestamp tf = Timestamp.from(m.atDay(1).atStartOfDay(DAKAR).toInstant());
        Timestamp tt = Timestamp.from(m.plusMonths(1).atDay(1).atStartOfDay(DAKAR).toInstant());
        long collected = q("""
                select coalesce(round(sum(l.line_total * l.vat_rate / (100 + l.vat_rate))), 0) from sale_lines l join sales s on s.id = l.sale_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?""", tf, tt);
        java.sql.Date df = java.sql.Date.valueOf(m.atDay(1));
        java.sql.Date dt = java.sql.Date.valueOf(m.atEndOfMonth());
        long deductible = q("select coalesce(sum(total_vat), 0) from deliveries where status = 'VALIDATED' and delivered_on between ? and ?", df, dt)
                + q("select coalesce(sum(vat_amount), 0) from expenses where status = 'RECORDED' and expense_date between ? and ?", df, dt);
        return new long[]{collected, deductible};
    }

    // ------------------------------------------------------------------ documents officiels

    @Transactional(readOnly = true)
    public List<DocView> docs() {
        LocalDate today = LocalDate.now(DAKAR);
        return docs.findAllByOrderByValidUntilAscNameAsc().stream().map(d -> new DocView(d.getId(), d.getName(), d.getKind(), d.getValidUntil(),
                d.getValidUntil() == null ? "" : d.getValidUntil().isBefore(today) ? "Expiré" : !d.getValidUntil().isAfter(today.plusDays(30)) ? "À renouveler" : "Valide",
                d.getFileUrl(), d.getNotes())).toList();
    }

    @Transactional
    public UUID saveDoc(DocRequest r) {
        OfficialDocument d = r.id() == null ? null : docs.findById(r.id()).orElse(null);
        if (d == null) {
            d = new OfficialDocument();
            d.setId(UUID.randomUUID());
            d.setCreatedBy(TenantContext.actorName());
        }
        d.setName(r.name().trim());
        d.setKind(blank(r.kind()));
        d.setValidUntil(r.validUntil());
        d.setFileUrl(blank(r.fileUrl()) == null ? d.getFileUrl() : r.fileUrl().trim());
        d.setNotes(blank(r.notes()));
        d.setUpdatedAt(Instant.now());
        docs.save(d);
        audit.record("OFFICIAL_DOCUMENT_SAVED", "OfficialDocument", d.getId(), Map.of("name", d.getName()));
        return d.getId();
    }

    @Transactional
    public void deleteDoc(UUID id) {
        OfficialDocument d = docs.findById(id).orElseThrow(() -> ApiException.notFound("Document"));
        docs.delete(d);
        audit.record("OFFICIAL_DOCUMENT_DELETED", "OfficialDocument", id, Map.of("name", d.getName()));
    }

    /** Documents expirés ou à renouveler sous 30 jours (cloche). */
    @Transactional(readOnly = true)
    public List<DocView> docsToRenew() {
        return docs().stream().filter(d -> "Expiré".equals(d.state()) || "À renouveler".equals(d.state())).toList();
    }

    // ------------------------------------------------------------------ outils

    private List<AccountingEntries.Line> opening(LocalDate f) {
        return lines(f.minusYears(5), f.minusDays(1), false);
    }

    private Map<String, String> labels() {
        Map<String, String> m = new LinkedHashMap<>();
        for (String[] a : CHART) {
            m.put(a[0], a[1]);
        }
        chart.findAllByOrderByCodeAsc().forEach(a -> m.put(a.getCode(), a.getLabel()));
        return m;
    }

    private static Map<String, Long> sumBy(List<AccountingEntries.Line> ls) {
        Map<String, Long> m = new TreeMap<>();
        ls.forEach(l -> m.merge(l.account(), l.debit() - l.credit(), Long::sum));
        return m;
    }

    private static Row row(AccountingEntries.Line l, Map<String, String> labels, Long balance) {
        return new Row(l.date(), l.journal(), l.piece(), l.account(), labels.getOrDefault(l.account(), ""), l.tiers(), l.label(),
                l.debit(), l.credit(), l.source(), l.entryId(), balance);
    }

    private static LocalDate[] range(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? LocalDate.now(DAKAR) : to;
        LocalDate f = from == null ? t.withDayOfYear(1) : from;
        if (f.isAfter(t)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période invalide");
        }
        return new LocalDate[]{f, t};
    }

    private long q(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0 : v;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static Map<String, String> linked(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }
}
