package com.igspharma.dashboard;

import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Toutes les 5 minutes : rapport de fin de journée des pharmacies dont l'heure est passée (réglée par pharmacie,
 * 22:00 par défaut). Chaque pharmacie dans son contexte et sa transaction : l'échec de l'une ne bloque pas les autres.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyReportJob {

    private final JdbcTemplate jdbc;
    private final DailyReportService reports;
    private final PlatformTransactionManager txManager;

    @Scheduled(cron = "${igs.reports.daily-cron:0 */5 * * * *}", zone = "Africa/Dakar")
    public void run() {
        Instant now = Instant.now();
        List<Map<String, Object>> tenants = TenantContext.call(TenantContext.system(null, null),
                () -> jdbc.queryForList("select id, code from tenants where status in ('ACTIVE', 'TRIAL')"));
        for (Map<String, Object> t : tenants) {
            UUID id = (UUID) t.get("id");
            try {
                TenantContext.run(TenantContext.system(id, (String) t.get("code")),
                        () -> new TransactionTemplate(txManager).executeWithoutResult(s -> reports.sendIfDue(id, now)));
            } catch (Exception e) {
                log.warn("Rapport de fin de journée non envoyé pour {} : {}", t.get("code"), e.getMessage());
            }
        }
    }
}
