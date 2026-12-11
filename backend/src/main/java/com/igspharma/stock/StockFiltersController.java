package com.igspharma.stock;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Données des filtres de « Produits &amp; stock » qui ne sont pas dans la fiche produit : articles dormants (en stock,
 * sans vente depuis N jours) et fournisseur habituel (celui du dernier BL validé).
 */
@RestController
@RequestMapping("/api/v1/stock/filters")
@RequiredArgsConstructor
@Tag(name = "Stock")
@SecurityRequirement(name = "bearer")
public class StockFiltersController {

    private final JdbcTemplate jdbc;

    @Operation(summary = "Articles dormants (en stock, sans vente depuis N jours) et fournisseur du dernier BL de chaque article")
    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_catalog:read')")
    @Transactional(readOnly = true)
    public Map<String, Object> filters(@RequestParam(defaultValue = "90") int dormantDays) {
        Timestamp since = Timestamp.from(Instant.now().minus(Math.max(1, Math.min(dormantDays, 3650)), ChronoUnit.DAYS));
        List<UUID> dormant = jdbc.queryForList("""
                select p.id from products p
                where p.status = 'ACTIVE'
                  and exists (select 1 from batches b where b.product_id = p.id and (b.sealed_boxes > 0 or b.loose_units > 0))
                  and not exists (select 1 from sale_lines l join sales s on s.id = l.sale_id
                                  where l.product_id = p.id and s.status = 'COMPLETED' and s.completed_at >= ?)
                  and coalesce((select min(b.received_at) from batches b where b.product_id = p.id), now()) < ?
                """, UUID.class, since, since);
        Map<String, String> supplier = new LinkedHashMap<>();
        jdbc.query("""
                select distinct on (l.product_id) l.product_id, s.name
                from delivery_lines l join deliveries d on d.id = l.delivery_id join suppliers s on s.id = d.supplier_id
                where d.status = 'VALIDATED' and l.product_id is not null and not l.ignored
                order by l.product_id, d.delivered_on desc, d.validated_at desc nulls last
                """, rs -> {
            supplier.put(rs.getString(1), rs.getString(2));
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dormantDays", dormantDays);
        out.put("dormant", dormant);
        out.put("lastSupplier", supplier);
        return out;
    }
}
