package com.igspharma.finance;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.domain.FinanceEnums.ExpenseMethod;
import com.igspharma.finance.domain.FinanceEnums.PaidFrom;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.SellerContext;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Charges récurrentes (loyer, salaires, abonnements…) : chaque mois échu, la dépense est inscrite une seule
 * fois (table des échéances inscrites), au jour choisi, sur le compte bancaire choisi ou « payée hors caisse ».
 * Les échéances sont inscrites quand un responsable des finances ouvre la liste (12 mois de rattrapage au plus).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecurringChargeService {

    static final int MAX_BACKFILL_MONTHS = 12;

    public record ChargeRequest(@NotBlank @Size(max = 300) String label, @NotNull UUID categoryId,
                                @Size(max = 150) String beneficiary, @Positive long amount, @Min(0) Long vatAmount,
                                @Min(1) @Max(28) int dayOfMonth,
                                @NotBlank @Pattern(regexp = "\\d{4}-\\d{2}") String startMonth,
                                UUID bankAccountId, boolean active) {
    }

    public record ChargeResponse(UUID id, String label, UUID categoryId, String categoryLabel, String beneficiary,
                                 long amount, long vatAmount, int dayOfMonth, String startMonth, UUID bankAccountId,
                                 boolean active, String lastPeriod, int periods) {
    }

    private final JdbcTemplate jdbc;
    private final TreasuryService treasury;
    private final TenantRepository tenants;
    private final AuditService audit;
    private final PlatformTransactionManager txManager;
    private final jakarta.persistence.EntityManager em;

    /** Liste des charges ; les échéances échues sont d'abord inscrites (une charge mal réglée n'empêche pas la liste). */
    public List<ChargeResponse> list(SellerContext user) {
        if (user.has("finance:write")) {
            try {
                new TransactionTemplate(txManager).executeWithoutResult(s -> generateDue(user));
            } catch (RuntimeException e) {
                log.warn("Charges récurrentes : inscription des échéances impossible ({})", e.getMessage());
            }
        }
        return read();
    }

    @Transactional(readOnly = true)
    public List<ChargeResponse> read() {
        return jdbc.query("""
                select c.id, c.label, c.category_id, ec.label, c.beneficiary, c.amount, c.vat_amount, c.day_of_month,
                       to_char(c.start_month, 'YYYY-MM'), c.bank_account_id, c.active,
                       (select max(r.period) from recurring_charge_runs r where r.charge_id = c.id),
                       (select count(*) from recurring_charge_runs r where r.charge_id = c.id)
                from recurring_charges c left join expense_categories ec on ec.id = c.category_id
                order by c.active desc, c.label
                """, (rs, i) -> new ChargeResponse(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                rs.getString(4), rs.getString(5), rs.getLong(6), rs.getLong(7), rs.getInt(8), rs.getString(9),
                rs.getObject(10, UUID.class), rs.getBoolean(11), rs.getString(12), rs.getInt(13)));
    }

    @Transactional
    public ChargeResponse save(UUID id, ChargeRequest req, SellerContext user) {
        YearMonth start = YearMonth.parse(req.startMonth());
        Integer cat = jdbc.queryForObject("select count(*) from expense_categories where id = ? and active", Integer.class, req.categoryId());
        if (cat == null || cat == 0) {
            throw ApiException.notFound("Catégorie de dépense");
        }
        if (req.vatAmount() != null && req.vatAmount() > req.amount()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La TVA dépasse le montant");
        }
        UUID chargeId = id == null ? UUID.randomUUID() : id;
        if (id == null) {
            jdbc.update("""
                    insert into recurring_charges (id, tenant_id, label, category_id, beneficiary, amount, vat_amount, day_of_month,
                                                   start_month, bank_account_id, active, created_by)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, chargeId, TenantContext.requireTenantId(), req.label().trim(), req.categoryId(), blank(req.beneficiary()),
                    req.amount(), req.vatAmount() == null ? 0 : req.vatAmount(), req.dayOfMonth(), Date.valueOf(start.atDay(1)),
                    req.bankAccountId(), req.active(), user.name());
        } else {
            int n = jdbc.update("""
                    update recurring_charges set label = ?, category_id = ?, beneficiary = ?, amount = ?, vat_amount = ?,
                           day_of_month = ?, start_month = ?, bank_account_id = ?, active = ?, updated_at = now(), updated_by = ?
                    where id = ?
                    """, req.label().trim(), req.categoryId(), blank(req.beneficiary()), req.amount(),
                    req.vatAmount() == null ? 0 : req.vatAmount(), req.dayOfMonth(), Date.valueOf(start.atDay(1)),
                    req.bankAccountId(), req.active(), user.name(), id);
            if (n == 0) {
                throw ApiException.notFound("Charge récurrente");
            }
        }
        audit.record(id == null ? "RECURRING_CHARGE_CREATED" : "RECURRING_CHARGE_UPDATED", "RecurringCharge", chargeId,
                Map.of("label", req.label(), "amount", req.amount(), "active", req.active()));
        return read().stream().filter(c -> c.id().equals(chargeId)).findFirst().orElseThrow();
    }

    /** Inscrit les échéances échues et pas encore inscrites ; renvoie le nombre de dépenses créées. */
    @Transactional
    public int generateDue(SellerContext user) {
        LocalDate today = LocalDate.now(zone());
        YearMonth current = YearMonth.from(today);
        int created = 0;
        List<Map<String, Object>> charges = jdbc.queryForList("""
                select c.id, c.label, c.category_id, c.beneficiary, c.amount, c.vat_amount, c.day_of_month, c.start_month,
                       c.bank_account_id, (select max(r.period) from recurring_charge_runs r where r.charge_id = c.id) as last
                from recurring_charges c where c.active
                """);
        for (Map<String, Object> c : charges) {
            YearMonth start = YearMonth.from(((Date) c.get("start_month")).toLocalDate());
            String last = (String) c.get("last");
            YearMonth next = last == null ? start : YearMonth.parse(last).plusMonths(1);
            YearMonth floor = current.minusMonths(MAX_BACKFILL_MONTHS - 1L);
            if (next.isBefore(floor)) {
                next = floor;
            }
            int day = ((Number) c.get("day_of_month")).intValue();
            for (YearMonth p = next; !p.isAfter(current); p = p.plusMonths(1)) {
                LocalDate due = p.atDay(day);
                if (due.isAfter(today)) {
                    break;
                }
                UUID chargeId = (UUID) c.get("id");
                // réserve la période avant de créer la dépense : deux ouvertures simultanées n'inscrivent qu'une fois
                int reserved = jdbc.update("""
                        insert into recurring_charge_runs (id, tenant_id, charge_id, period) values (?, ?, ?, ?)
                        on conflict (charge_id, period) do nothing
                        """, UUID.randomUUID(), TenantContext.requireTenantId(), chargeId, p.toString());
                if (reserved == 0) {
                    continue;
                }
                UUID bank = (UUID) c.get("bank_account_id");
                var e = treasury.createExpense(new FinanceDtos.ExpenseRequest(due, (UUID) c.get("category_id"),
                        c.get("label") + " (" + p + ")", (String) c.get("beneficiary"), ((Number) c.get("amount")).longValue(),
                        ((Number) c.get("vat_amount")).longValue(), bank == null ? ExpenseMethod.CASH : ExpenseMethod.TRANSFER,
                        bank == null ? PaidFrom.OTHER : PaidFrom.BANK, bank, "Charge récurrente " + p, null, null), user);
                em.flush(); // la dépense (JPA) doit exister en base avant le lien posé en SQL
                jdbc.update("update recurring_charge_runs set expense_id = ? where charge_id = ? and period = ?", e.id(), chargeId, p.toString());
                created++;
            }
        }
        return created;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private ZoneId zone() {
        String tz = tenants.findById(TenantContext.requireTenantId()).map(t -> t.getTimezone()).orElse(null);
        return ZoneId.of(tz == null ? "Africa/Dakar" : tz);
    }
}
