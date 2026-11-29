package com.igspharma.finance;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.domain.BankAccount;
import com.igspharma.finance.domain.BankAccountRepository;
import com.igspharma.importexport.Tabular;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.CustomerKind;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Import des états financiers d'ouverture (CSV / Excel) : créances clients (bons, moratoires), créances des
 * tiers payants, dettes fournisseurs, soldes bancaires et historique mensuel des ventes (graphiques).
 * Colonnes : type ; code ; nom ; montant ; date ; nombre. Contrôle à blanc possible (transaction annulée).
 */
@Service
@RequiredArgsConstructor
public class OpeningBalanceService {

    public static final List<String> TYPES = List.of("CUSTOMER", "PAYER", "SUPPLIER", "BANK", "SALES_MONTH");

    private final JdbcTemplate jdbc;
    private final AccountService accounts;
    private final SupplierRepository suppliers;
    private final BankAccountRepository bankAccounts;
    private final PayablesService payables;
    private final PlatformTransactionManager txManager;
    private final AuditService audit;

    public FinanceDtos.ImportReport importFile(byte[] content, String filename, boolean dryRun) {
        List<Map<String, String>> rows = Tabular.read(content, filename);
        List<String> errors = new ArrayList<>();
        Map<String, Integer> byType = new LinkedHashMap<>();
        int[] applied = {0};
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            int line = 1;
            for (Map<String, String> row : rows) {
                line++;
                try {
                    String type = apply(row);
                    byType.merge(type, 1, Integer::sum);
                    applied[0]++;
                } catch (ApiException | IllegalArgumentException e) {
                    errors.add("Ligne " + line + " : " + e.getMessage());
                }
            }
            if (dryRun || !errors.isEmpty()) {
                status.setRollbackOnly(); // tout ou rien
            }
        });
        if (!dryRun && errors.isEmpty()) {
            audit.record("OPENING_BALANCES_IMPORTED", "Tenant", TenantContext.requireTenantId(), Map.of("rows", rows.size(),
                    "byType", byType));
        }
        return new FinanceDtos.ImportReport(dryRun || !errors.isEmpty(), rows.size(), errors.isEmpty() ? applied[0] : 0,
                errors, byType);
    }

    private String apply(Map<String, String> row) {
        String type = value(row, "type").map(String::toUpperCase)
                .orElseThrow(() -> new IllegalArgumentException("type manquant (" + String.join(", ", TYPES) + ")"));
        String code = value(row, "code").orElse(null);
        String name = value(row, "nom").or(() -> value(row, "name")).orElse(null);
        long amount = value(row, "montant").or(() -> value(row, "amount")).map(OpeningBalanceService::money)
                .orElseThrow(() -> new IllegalArgumentException("montant manquant"));
        LocalDate date = value(row, "date").map(LocalDate::parse).orElse(LocalDate.now());
        switch (type) {
            case "CUSTOMER" -> {
                UUID id = find("select id from customers where lower(code) = lower(?) or lower(name) = lower(?) limit 1", code, name)
                        .orElseGet(() -> {
                            if (name == null) {
                                throw new IllegalArgumentException("nom du client manquant");
                            }
                            return accounts.saveCustomer(null, new AccountService.CustomerRequest(name, code, null, null, null,
                                    null, CustomerKind.INDIVIDUAL, Math.max(amount, 0), true, "Repris à l'ouverture"), true).id();
                        });
                accounts.movement(AccountType.CUSTOMER, id, amount >= 0 ? AccountMovementType.CHARGE : AccountMovementType.CREDIT,
                        Math.abs(amount), "OPENING", null, null, null, "Solde d'ouverture au " + date);
            }
            case "PAYER" -> {
                UUID id = find("select id from third_party_payers where lower(short_name) = lower(?) or lower(name) = lower(?) limit 1",
                        code, name).orElseThrow(() -> new IllegalArgumentException("tiers payant inconnu : " + (code != null ? code : name)));
                accounts.movement(AccountType.PAYER, id, amount >= 0 ? AccountMovementType.CHARGE : AccountMovementType.CREDIT,
                        Math.abs(amount), "OPENING", null, null, null, "Solde d'ouverture au " + date);
            }
            case "SUPPLIER" -> {
                Supplier s = (code == null ? Optional.<Supplier>empty() : suppliers.findByCodeIgnoreCase(code))
                        .orElseThrow(() -> new IllegalArgumentException("fournisseur inconnu : " + code));
                if (amount <= 0) {
                    throw new IllegalArgumentException("dette fournisseur : montant positif attendu");
                }
                payables.openingBalance(s, amount, date);
            }
            case "BANK" -> {
                String accountName = name != null ? name : code;
                if (accountName == null) {
                    throw new IllegalArgumentException("nom du compte bancaire manquant");
                }
                BankAccount a = bankAccounts.findAllByOrderByName().stream()
                        .filter(b -> b.getName().equalsIgnoreCase(accountName)).findFirst().orElseGet(() -> {
                            BankAccount n = new BankAccount();
                            n.setName(accountName);
                            n.setBankName(code != null ? code : accountName);
                            return n;
                        });
                a.setOpeningBalance(amount);
                a.setOpeningDate(date);
                bankAccounts.save(a);
            }
            case "SALES_MONTH" -> {
                if (code == null) {
                    throw new IllegalArgumentException("mois manquant dans la colonne code (AAAA-MM)");
                }
                YearMonth month = YearMonth.parse(code);
                int count = value(row, "nombre").or(() -> value(row, "count")).map(v -> (int) money(v)).orElse(0);
                jdbc.update("""
                        insert into sales_history_months (tenant_id, month, revenue, sales_count) values (?, ?, ?, ?)
                        on conflict (tenant_id, month) do update set revenue = excluded.revenue, sales_count = excluded.sales_count
                        """, TenantContext.requireTenantId(), Date.valueOf(month.atDay(1)), amount, count);
            }
            default -> throw new IllegalArgumentException("type inconnu : " + type);
        }
        return type;
    }

    private Optional<UUID> find(String sql, String code, String name) {
        return jdbc.queryForList(sql, UUID.class, code == null ? "" : code, name == null ? "" : name).stream().findFirst();
    }

    private static Optional<String> value(Map<String, String> row, String key) {
        String v = row.get(Tabular.normalize(key));
        return v == null || v.isBlank() ? Optional.empty() : Optional.of(v.trim());
    }

    static long money(String raw) {
        String s = raw.replace(' ', ' ').replace(" ", "").replace(',', '.');
        try {
            return new BigDecimal(s).setScale(0, RoundingMode.HALF_UP).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "montant illisible : " + raw);
        }
    }
}
