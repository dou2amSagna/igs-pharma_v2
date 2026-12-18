package com.igspharma.stock;

import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Alertes produits de chaque pharmacie : ruptures non commandées relues toutes les heures (une alerte par passage à
 * zéro), produits dormants chaque matin (une alerte par période sans vente).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductAlertJob {

    private final JdbcTemplate jdbc;
    private final ProductAlertService alerts;
    private final PlatformTransactionManager txManager;

    @Scheduled(cron = "${igs.products.zero-cron:0 5 * * * *}", zone = "Africa/Dakar")
    public void zeroNotOrdered() {
        each("ruptures non commandées", s -> alerts.alertZeroNotOrdered());
    }

    @Scheduled(cron = "${igs.products.dormant-cron:0 30 8 * * *}", zone = "Africa/Dakar")
    public void dormant() {
        each("produits dormants", s -> alerts.alertDormant());
    }

    private void each(String what, Consumer<Object> action) {
        List<Map<String, Object>> tenants = TenantContext.call(TenantContext.system(null, null), () -> jdbc.queryForList(
                "select id, code from tenants where status in ('ACTIVE', 'TRIAL')"));
        for (Map<String, Object> t : tenants) {
            try {
                TenantContext.run(TenantContext.system((UUID) t.get("id"), (String) t.get("code")),
                        () -> new TransactionTemplate(txManager).executeWithoutResult(action::accept));
            } catch (Exception e) {
                log.warn("Alertes {} non relues pour {} : {}", what, t.get("code"), e.getMessage());
            }
        }
    }
}
