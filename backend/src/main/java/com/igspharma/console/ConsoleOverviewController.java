package com.igspharma.console;

import com.igspharma.common.tenant.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Vue d'ensemble des pharmacies pour la console : comptes, propriétaires (titulaires), articles, stock, ventes et dernière
 * activité. Lecture transverse (hors isolation par pharmacie), réservée à l'équipe IGS ; aucun montant de vente n'est
 * exposé, seulement des compteurs et des dates.
 */
@Tag(name = "Console - Pharmacies", description = "Indicateurs d'usage par pharmacie")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/tenants-overview")
@RequiredArgsConstructor
public class ConsoleOverviewController {

    public record Owner(String name, String username, String email, String phone) {
    }

    public record TenantUsage(UUID tenantId, long users, long activeUsers, long products, long productsInStock, long units,
                              long sales30, Instant lastSale, Instant lastLogin, Instant lastActivity, List<Owner> owners) {
    }

    private final JdbcTemplate jdbc;
    private final com.igspharma.config.AppProperties props;

    public record AppUrl(String url) {
    }

    @Operation(summary = "Adresse publique de l'application des pharmacies (liens de connexion transmis aux comptes)")
    @GetMapping("/app-url")
    public AppUrl appUrl() {
        return new AppUrl(props.publicUrl());
    }

    @Operation(summary = "Indicateurs d'usage de toutes les pharmacies (ou d'une seule)")
    @GetMapping
    public List<TenantUsage> overview(@RequestParam(required = false) UUID tenantId) {
        return TenantContext.asPlatform(() -> load(tenantId));
    }

    private List<TenantUsage> load(UUID only) {
        String where = only == null ? "" : " where t.id = ?";
        Object[] args = only == null ? new Object[0] : new Object[]{only};
        Map<UUID, List<Owner>> owners = new LinkedHashMap<>();
        jdbc.query("""
                select distinct u.tenant_id, u.first_name, u.last_name, u.username, u.email, coalesce(u.whatsapp, u.phone)
                from users u join user_roles ur on ur.user_id = u.id join roles r on r.id = ur.role_id
                where r.code = 'TITULAIRE'""" + (only == null ? "" : " and u.tenant_id = ?") + " order by u.last_name", rs -> {
            owners.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(new Owner(
                    (rs.getString(2) + " " + rs.getString(3)).trim(), rs.getString(4), rs.getString(5), rs.getString(6)));
        }, args);
        return jdbc.query("""
                select t.id,
                  (select count(*) from users u where u.tenant_id = t.id),
                  (select count(*) from users u where u.tenant_id = t.id and u.status = 'ACTIVE'),
                  (select count(*) from products p where p.tenant_id = t.id and p.status = 'ACTIVE'),
                  (select count(distinct b.product_id) from batches b where b.tenant_id = t.id and (b.sealed_boxes > 0 or b.loose_units > 0)),
                  (select coalesce(sum(b.sealed_boxes * p.units_per_box + b.loose_units), 0) from batches b join products p on p.id = b.product_id
                     where b.tenant_id = t.id),
                  (select count(*) from sales s where s.tenant_id = t.id and s.status = 'COMPLETED'
                     and coalesce(s.completed_at, s.created_at) > now() - interval '30 days'),
                  (select max(coalesce(s.completed_at, s.created_at)) from sales s where s.tenant_id = t.id and s.status = 'COMPLETED'),
                  (select max(u.last_login_at) from users u where u.tenant_id = t.id),
                  (select max(a.created_at) from audit_log a where a.tenant_id = t.id and a.actor_type = 'USER')
                from tenants t""" + where, (rs, i) -> {
            UUID id = rs.getObject(1, UUID.class);
            return new TenantUsage(id, rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7),
                    ts(rs.getTimestamp(8)), ts(rs.getTimestamp(9)), ts(rs.getTimestamp(10)), owners.getOrDefault(id, List.of()));
        }, args);
    }

    private static Instant ts(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
