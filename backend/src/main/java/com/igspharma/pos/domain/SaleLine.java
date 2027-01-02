package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Ligne de vente (boîte ou détail CH) avec les lots prélevés. */
@Getter
@Setter
@Entity
@Table(name = "sale_lines")
public class SaleLine extends TenantScoped {
    /**
     * Prélèvement sur un lot (FEFO). {@code outOfStock} : quantité vendue au-delà du stock, portée par le lot
     * « à régulariser » de l'article.
     */
    public record Allocation(UUID batchId, String lotNumber, LocalDate expiryDate, int boxes, int units,
                             int boxesOpened, boolean outOfStock) {
    }

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID saleId;
    @Column(nullable = false)
    private int lineNo;
    private UUID productId;
    @Column(nullable = false)
    private String label;
    @Column(nullable = false)
    private String mode;
    @Column(nullable = false)
    private int quantity;
    @Column(nullable = false)
    private long unitPrice;
    /** Prix catalogue au moment de la vente quand le prix a été modifié à la caisse (null = prix catalogue). */
    private Long listPrice;
    /** Motif de la modification du prix. */
    private String priceNote;
    /** Promotion appliquée (prix promo) ; pas de clé étrangère : une promotion supprimée garde ses ventes. */
    private UUID promotionId;
    /** Prix normal de l'article quand la ligne est vendue au prix promo. */
    private Long promoBasePrice;
    @Column(nullable = false)
    private long discountAmount;
    @Column(nullable = false)
    private long lineTotal;
    @Column(nullable = false)
    private BigDecimal vatRate = BigDecimal.ZERO;
    @Column(nullable = false)
    private long unitCost;
    @Column(nullable = false)
    private boolean rxRequired;
    @Column(nullable = false)
    private int returnedQty;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Allocation> allocations = new ArrayList<>();
    /**
     * Stock du logiciel juste avant et juste après la sortie de cette ligne, en unités au détail (en boîtes sans vente au
     * détail) ; null : vente antérieure au suivi, hors visa ou article sans suivi de stock.
     */
    private Integer stockBefore;
    private Integer stockAfter;
    /** Unités par boîte au moment de la vente, pour lire {@link #stockBefore} et {@link #stockAfter}. */
    private Integer stockUpb;

    /** Stock avant la sortie (lu sous verrou) ; le stock après se déduit de la quantité de la ligne. */
    public void stockSeen(int before, int unitsPerBox) {
        stockBefore = before;
        stockUpb = unitsPerBox;
        refreshStockAfter();
    }

    /** Quantité corrigée : le stock avant la vente ne change pas, le stock après suit la nouvelle quantité. */
    public void refreshStockAfter() {
        if (stockBefore != null && stockUpb != null) {
            stockAfter = stockBefore - quantity * ("UNIT".equals(mode) ? 1 : stockUpb);
        }
    }
}
