package com.igspharma.catalog;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Classement par rayon : tableau des produits par rayon (glisser-déposer, sélection multiple), rangement en masse,
 * suppression d'un rayon (ses produits repassent « sans rayon »).
 */
@Service
@RequiredArgsConstructor
public class ShelfBoardService {

    /** Produit du tableau : rayon actuel, catégorie, stock vendable en boîtes. */
    public record BoardProduct(UUID id, String name, UUID categoryId, String category, UUID shelfId, double stock,
                               boolean rx, String form) {
    }

    /** shelfId null : retirer les produits de leur rayon. */
    public record AssignRequest(UUID shelfId, @NotEmpty @Size(max = 5000) List<UUID> productIds) {
    }

    public record AssignResult(int moved) {
    }

    public record DeleteResult(boolean deleted, boolean deactivated, int released) {
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<BoardProduct> products() {
        return jdbc.query("""
                select p.id, p.name, p.category_id, c.name, p.shelf_id, %s as stock, %s as rx,
                       p.form
                from products p left join categories c on c.id = p.category_id
                where p.status = 'ACTIVE'
                order by p.name
                """.formatted(PromotionService.STOCK, PromotionService.RX), (rs, i) -> new BoardProduct(
                rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getObject(5, UUID.class), rs.getDouble(6), rs.getBoolean(7), rs.getString(8)));
    }

    @Transactional
    public AssignResult assign(AssignRequest req) {
        if (req.shelfId() != null) {
            List<Boolean> active = jdbc.queryForList("select active from shelves where id = ?", Boolean.class, req.shelfId());
            if (active.isEmpty()) {
                throw ApiException.notFound("Rayon");
            }
            if (!Boolean.TRUE.equals(active.get(0))) {
                throw new ApiException(ErrorCode.CONFLICT, "Ce rayon est désactivé.");
            }
        }
        int n = jdbc.update("update products set shelf_id = ?, updated_at = now() where id = any(?) and shelf_id is distinct from ?",
                req.shelfId(), req.productIds().toArray(new UUID[0]), req.shelfId());
        audit.record("SHELF_ASSIGNED", "Shelf", req.shelfId(), Map.of("products", n));
        return new AssignResult(n);
    }

    /**
     * Supprime le rayon ; ses produits repassent « sans rayon ». Un rayon cité dans un inventaire est seulement
     * désactivé (l'historique des comptages le garde).
     */
    @Transactional
    public DeleteResult delete(UUID id) {
        List<String> code = jdbc.queryForList("select code from shelves where id = ?", String.class, id);
        if (code.isEmpty()) {
            throw ApiException.notFound("Rayon");
        }
        int released = jdbc.update("update products set shelf_id = null, updated_at = now() where shelf_id = ?", id);
        Integer used = jdbc.queryForObject("select count(*) from inventory_counts where shelf_id = ?", Integer.class, id);
        boolean deleted = used == null || used == 0;
        if (deleted) {
            jdbc.update("delete from shelves where id = ?", id);
        } else {
            jdbc.update("update shelves set active = false, updated_at = now() where id = ?", id);
        }
        audit.record(deleted ? "SHELF_DELETED" : "SHELF_DEACTIVATED", "Shelf", id, Map.of("code", code.get(0), "released", released));
        return new DeleteResult(deleted, !deleted, released);
    }
}
