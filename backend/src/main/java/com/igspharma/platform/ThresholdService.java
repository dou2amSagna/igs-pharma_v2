package com.igspharma.platform;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * Seuils de la pharmacie (IGS v1 : table « parametrage ») : alertes de péremption et suggestions de
 * commande. Utilisés quand l'appel ne précise pas de valeur.
 */
@Service
@RequiredArgsConstructor
public class ThresholdService {

    public record Thresholds(
            @NotNull @Min(7) @Max(730) Integer expiryWarningDays,
            @NotNull @Min(7) @Max(730) Integer expiryRiskDays,
            @NotNull @Min(1) @Max(120) Integer orderCoverDays,
            @NotNull @Min(7) @Max(365) Integer orderHistoryDays,
            @Min(1) @Max(36) Integer dormantMonths,
            @Min(1) @Max(24) Integer returnExpiryMonths) {
        public Thresholds(Integer expiryWarningDays, Integer expiryRiskDays, Integer orderCoverDays, Integer orderHistoryDays) {
            this(expiryWarningDays, expiryRiskDays, orderCoverDays, orderHistoryDays, null, null);
        }
    }

    private final TenantRepository tenants;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public Thresholds get() {
        Tenant t = tenant();
        return new Thresholds(t.getExpiryWarningDays(), t.getExpiryRiskDays(), t.getOrderCoverDays(), t.getOrderHistoryDays(),
                t.getDormantMonths(), t.getReturnExpiryMonths());
    }

    @Transactional
    public Thresholds update(Thresholds req) {
        Tenant t = tenant();
        t.setExpiryWarningDays(req.expiryWarningDays());
        t.setExpiryRiskDays(req.expiryRiskDays());
        t.setOrderCoverDays(req.orderCoverDays());
        t.setOrderHistoryDays(req.orderHistoryDays());
        // non envoyés (anciens écrans) : valeurs gardées
        if (req.dormantMonths() != null) {
            t.setDormantMonths(req.dormantMonths());
        }
        if (req.returnExpiryMonths() != null) {
            t.setReturnExpiryMonths(req.returnExpiryMonths());
        }
        tenants.save(t);
        audit.record("THRESHOLDS_UPDATED", "Tenant", t.getId(), Map.of("expiryWarningDays", req.expiryWarningDays(),
                "expiryRiskDays", req.expiryRiskDays(), "orderCoverDays", req.orderCoverDays(),
                "orderHistoryDays", req.orderHistoryDays(), "dormantMonths", t.getDormantMonths(),
                "returnExpiryMonths", t.getReturnExpiryMonths()));
        return get();
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId())
                .orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
    }
}
