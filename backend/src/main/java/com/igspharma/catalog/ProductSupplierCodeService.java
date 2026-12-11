package com.igspharma.catalog;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Codes article de chaque grossiste (« CIP fournisseur ») : un code par fournisseur et par article, saisi dans la fiche
 * produit. À défaut, le code du référentiel (fiche liée) est utilisé ; celui de la pharmacie a toujours la priorité.
 */
@Service
@RequiredArgsConstructor
public class ProductSupplierCodeService {

    /** Ligne de la fiche produit : un fournisseur, le code de la pharmacie et celui du référentiel. */
    public record SupplierCodeRow(UUID supplierId, String supplier, String code, String referenceCode) {
    }

    public record SupplierCodeInput(@NotNull UUID supplierId, @Size(max = 60) String code) {
    }

    public record SupplierCodesRequest(@NotNull @Size(max = 200) List<@Valid SupplierCodeInput> codes) {
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    /**
     * Fournisseurs actifs de la pharmacie (et inactifs ayant un code pour l'article) avec leurs codes.
     *
     * @param productId       article de la pharmacie, absent pour une fiche en cours de création
     * @param globalProductId fiche du référentiel choisie pendant la création (codes du référentiel affichés)
     */
    @Transactional(readOnly = true)
    public List<SupplierCodeRow> list(UUID productId, UUID globalProductId) {
        UUID global = globalProductId;
        if (productId != null) {
            List<UUID> g = jdbc.query("select global_product_id from products where id = ?",
                    (rs, i) -> rs.getObject(1, UUID.class), productId);
            if (g.isEmpty()) {
                throw ApiException.notFound("Article");
            }
            if (g.get(0) != null) {
                global = g.get(0);
            }
        }
        return jdbc.query("""
                select s.id, s.name, c.code,
                       (select min(g.code) from global_product_codes g
                        where g.global_product_id = cast(? as uuid) and g.code_type = 'SUPPLIER'
                          and g.supplier_id = s.global_supplier_id) as ref
                from suppliers s
                left join product_supplier_codes c on c.supplier_id = s.id and c.product_id = cast(? as uuid)
                where s.active or c.code is not null
                order by lower(s.name)
                """, (rs, i) -> new SupplierCodeRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4)), global, productId);
    }

    /**
     * Enregistre les codes des fournisseurs indiqués (code vide : supprimé) ; les autres fournisseurs ne changent pas.
     * Un code déjà donné à un autre article chez le même fournisseur est refusé.
     */
    @Transactional
    public List<SupplierCodeRow> save(UUID productId, List<SupplierCodeInput> codes) {
        if (jdbc.queryForObject("select count(*) from products where id = ?", Integer.class, productId) == 0) {
            throw ApiException.notFound("Article");
        }
        Set<UUID> seen = new HashSet<>();
        String actor = TenantContext.actorName();
        int changes = 0;
        for (SupplierCodeInput in : codes) {
            if (!seen.add(in.supplierId())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Un seul code par fournisseur");
            }
            List<String> supplier = jdbc.queryForList("select name from suppliers where id = ?", String.class, in.supplierId());
            if (supplier.isEmpty()) {
                throw ApiException.notFound("Fournisseur");
            }
            String code = normalize(in.code());
            if (code == null) {
                changes += jdbc.update("delete from product_supplier_codes where product_id = ? and supplier_id = ?",
                        productId, in.supplierId());
                continue;
            }
            List<String> owner = jdbc.queryForList("""
                    select p.name from product_supplier_codes c join products p on p.id = c.product_id
                    where c.supplier_id = ? and c.code = ? and c.product_id <> ?
                    """, String.class, in.supplierId(), code, productId);
            if (!owner.isEmpty()) {
                throw new ApiException(ErrorCode.CONFLICT, "Le code " + code + " de " + supplier.get(0)
                        + " est déjà attribué à « " + owner.get(0) + " »",
                        Map.of("supplierId", in.supplierId(), "code", code, "product", owner.get(0)));
            }
            changes += jdbc.update("""
                    insert into product_supplier_codes (id, tenant_id, product_id, supplier_id, code, updated_at, updated_by)
                    values (?, ?, ?, ?, ?, now(), ?)
                    on conflict (product_id, supplier_id) do update set code = excluded.code, updated_at = now(),
                        updated_by = excluded.updated_by
                    where product_supplier_codes.code <> excluded.code
                    """, UUID.randomUUID(), TenantContext.requireTenantId(), productId, in.supplierId(), code,
                    actor == null ? null : actor.substring(0, Math.min(160, actor.length())));
        }
        if (changes > 0) {
            audit.record("PRODUCT_SUPPLIER_CODES_UPDATED", "Product", productId, Map.of("changes", changes));
        }
        return list(productId, null);
    }

    /** Codes de la pharmacie chez un fournisseur, par article. */
    @Transactional(readOnly = true)
    public Map<UUID, String> codesFor(Collection<UUID> productIds, UUID supplierId) {
        Map<UUID, String> out = new HashMap<>();
        if (supplierId == null || productIds.isEmpty()) {
            return out;
        }
        String ids = "{" + String.join(",", productIds.stream().map(UUID::toString).toList()) + "}";
        jdbc.query("select product_id, code from product_supplier_codes where supplier_id = ? and product_id = any(?::uuid[])",
                rs -> {
                    out.put(rs.getObject(1, UUID.class), rs.getString(2));
                }, supplierId, ids);
        return out;
    }

    /** Article auquel la pharmacie a donné ce code chez ce fournisseur. */
    @Transactional(readOnly = true)
    public Optional<UUID> productFor(UUID supplierId, String rawCode) {
        String code = normalize(rawCode);
        if (supplierId == null || code == null) {
            return Optional.empty();
        }
        return jdbc.query("select product_id from product_supplier_codes where supplier_id = ? and code = ?",
                (rs, i) -> rs.getObject(1, UUID.class), supplierId, code).stream().findFirst();
    }

    /** Code saisi : espaces retirés ; vide = aucun code. */
    static String normalize(String code) {
        if (code == null) {
            return null;
        }
        String c = code.replaceAll("\\s+", "");
        if (c.isEmpty()) {
            return null;
        }
        if (c.length() > 60) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Code fournisseur trop long (60 caractères au plus)");
        }
        return c;
    }
}
