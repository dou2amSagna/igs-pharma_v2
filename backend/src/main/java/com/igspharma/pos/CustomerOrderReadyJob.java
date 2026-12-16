package com.igspharma.pos;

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

/**
 * Toutes les 10 minutes : commandes et avoirs clients en attente relus dans chaque pharmacie. Dès que le produit est
 * arrivé (BL enregistré, transfert, inventaire), l'avoir passe « à prévenir » et le client est prévenu sur WhatsApp
 * si l'envoi automatique est actif, sans attendre que quelqu'un ouvre la page.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CustomerOrderReadyJob {

    private final JdbcTemplate jdbc;
    private final CustomerOrderService orders;
    private final PlatformTransactionManager txManager;

    @Scheduled(cron = "${igs.orders.ready-cron:0 */10 * * * *}", zone = "Africa/Dakar")
    public void refresh() {
        List<Map<String, Object>> tenants = TenantContext.call(TenantContext.system(null, null), () -> jdbc.queryForList("""
                select distinct t.id, t.code from tenants t
                join customer_orders o on o.tenant_id = t.id and o.status in ('PENDING', 'AVAILABLE')
                where t.status in ('ACTIVE', 'TRIAL')
                """));
        for (Map<String, Object> t : tenants) {
            UUID id = (UUID) t.get("id");
            try {
                TenantContext.run(TenantContext.system(id, (String) t.get("code")),
                        () -> new TransactionTemplate(txManager).executeWithoutResult(s -> orders.refreshOpen()));
            } catch (Exception e) {
                log.warn("Commandes clients non relues pour {} : {}", t.get("code"), e.getMessage());
            }
        }
    }
}
