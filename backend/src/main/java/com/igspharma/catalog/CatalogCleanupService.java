package com.igspharma.catalog;

import com.igspharma.audit.AuditService;
import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * Nettoyage d'un catalogue repris d'un autre logiciel (souvent plusieurs milliers de fiches) : désactive en
 * une fois les fiches jamais utilisées (aucun lot, aucune réception, aucune commande, aucune vente). Elles
 * restent consultables et se réactivent une par une ; rien n'est supprimé.
 */
@Service
@RequiredArgsConstructor
public class CatalogCleanupService {

    public record CleanupResult(boolean dryRun, int candidates, int deactivated) {
    }

    static final String UNUSED = """
            from products p
            where p.status = 'ACTIVE' and p.merged_into_id is null
              and not exists (select 1 from batches b where b.product_id = p.id)
              and not exists (select 1 from sale_lines l where l.product_id = p.id)
              and not exists (select 1 from delivery_lines d where d.product_id = p.id)
              and not exists (select 1 from purchase_order_lines o where o.product_id = p.id)
              and not exists (select 1 from inventory_counts k where k.product_id = p.id)
            """;

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    @Transactional
    public CleanupResult deactivateUnused(boolean dryRun) {
        Integer n = jdbc.queryForObject("select count(*) " + UNUSED, Integer.class);
        int candidates = n == null ? 0 : n;
        if (dryRun || candidates == 0) {
            return new CleanupResult(true, candidates, 0);
        }
        int done = jdbc.update("update products set status = 'INACTIVE', updated_at = now(), updated_by = ?, version = version + 1 "
                + "where id in (select p.id " + UNUSED + ")", TenantContext.actorName());
        audit.record("CATALOG_UNUSED_DEACTIVATED", "Product", null, Map.of("count", done));
        return new CleanupResult(false, candidates, done);
    }
}
