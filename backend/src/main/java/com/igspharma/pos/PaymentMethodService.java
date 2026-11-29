package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Moyens de paiement de la pharmacie : actifs ou non, et frais retenus par l'opérateur (Wave, Orange
 * Money…), à la charge de la pharmacie comme en IGS v1 (1 % par défaut). Les frais sont calculés sur
 * chaque paiement, déduits du montant attendu au rapprochement et comptés en charges.
 */
@Service
@RequiredArgsConstructor
public class PaymentMethodService {

    /** Moyens réglables (le tiers payant est calculé, pas choisi). */
    static final List<PaymentMethod> CONFIGURABLE = List.of(PaymentMethod.CASH, PaymentMethod.WAVE,
            PaymentMethod.ORANGE_MONEY, PaymentMethod.FREE_MONEY, PaymentMethod.CARD, PaymentMethod.CHEQUE,
            PaymentMethod.TRANSFER, PaymentMethod.CREDIT);

    /** Frais par défaut (relevés dans IGS v1 : 1 % sur Wave et Orange Money). */
    static final Map<PaymentMethod, BigDecimal> DEFAULT_FEES = Map.of(PaymentMethod.WAVE, new BigDecimal("1.00"),
            PaymentMethod.ORANGE_MONEY, new BigDecimal("1.00"));

    public record MethodSetting(PaymentMethod method, boolean active, BigDecimal feePct) {
    }

    public record UpdateRequest(@NotNull Boolean active,
                                @NotNull @DecimalMin("0") @DecimalMax("20") BigDecimal feePct) {
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    /** Réglages de la pharmacie (créés avec les valeurs par défaut au premier appel). */
    @Transactional
    public List<MethodSetting> list() {
        Map<PaymentMethod, MethodSetting> current = load();
        if (current.size() < CONFIGURABLE.size()) {
            for (PaymentMethod m : CONFIGURABLE) {
                if (!current.containsKey(m)) {
                    jdbc.update("""
                            insert into payment_method_settings (id, tenant_id, method, active, fee_pct, updated_by)
                            values (?, ?, ?, true, ?, 'défaut') on conflict (tenant_id, method) do nothing
                            """, UUID.randomUUID(), TenantContext.requireTenantId(), m.name(),
                            DEFAULT_FEES.getOrDefault(m, BigDecimal.ZERO));
                }
            }
            current = load();
        }
        return new ArrayList<>(current.values());
    }

    @Transactional
    public MethodSetting update(PaymentMethod method, UpdateRequest req) {
        if (!CONFIGURABLE.contains(method)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Moyen de paiement non réglable : " + method);
        }
        if (method == PaymentMethod.CASH && !req.active()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Les espèces ne peuvent pas être désactivées");
        }
        list();
        jdbc.update("update payment_method_settings set active = ?, fee_pct = ?, updated_at = now(), updated_by = ? "
                + "where method = ?", req.active(), req.feePct(), TenantContext.actorName(), method.name());
        audit.record("PAYMENT_METHOD_UPDATED", "Tenant", TenantContext.requireTenantId(), Map.of("method", method.name(),
                "active", req.active(), "feePct", req.feePct()));
        return load().get(method);
    }

    /** Réglages en vigueur pour une vente (défauts si la pharmacie n'a rien réglé). */
    public Map<PaymentMethod, MethodSetting> current() {
        Map<PaymentMethod, MethodSetting> out = load();
        for (PaymentMethod m : CONFIGURABLE) {
            out.putIfAbsent(m, new MethodSetting(m, true, DEFAULT_FEES.getOrDefault(m, BigDecimal.ZERO)));
        }
        return out;
    }

    /** Frais retenus sur un paiement (arrondis au franc). */
    public static long fee(MethodSetting s, long amount) {
        if (s == null || s.feePct().signum() == 0 || amount <= 0) {
            return 0;
        }
        return BigDecimal.valueOf(amount).multiply(s.feePct()).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP)
                .longValue();
    }

    private Map<PaymentMethod, MethodSetting> load() {
        Map<PaymentMethod, MethodSetting> out = new EnumMap<>(PaymentMethod.class);
        jdbc.query("select method, active, fee_pct from payment_method_settings order by method", rs -> {
            PaymentMethod m = PaymentMethod.valueOf(rs.getString(1));
            out.put(m, new MethodSetting(m, rs.getBoolean(2), rs.getBigDecimal(3)));
        });
        return out;
    }
}
