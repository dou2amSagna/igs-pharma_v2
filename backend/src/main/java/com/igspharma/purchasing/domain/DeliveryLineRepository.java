package com.igspharma.purchasing.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface DeliveryLineRepository extends JpaRepository<DeliveryLine, UUID> {
    List<DeliveryLine> findByDeliveryIdOrderByLineNo(UUID deliveryId);

    void deleteByDeliveryId(UUID deliveryId);

    /** Lignes en attente de complétion par BL : delivery_id, nombre. */
    @Query("select l.deliveryId, count(l) from DeliveryLine l where l.awaitingCompletion = true and l.deliveryId in :ids "
            + "group by l.deliveryId")
    List<Object[]> countAwaiting(@Param("ids") Collection<UUID> ids);

    /** Dernier fournisseur ayant livré chaque article (BL validés) : product_id, supplier_id, unit_price. */
    @Query(value = """
            select distinct on (l.product_id) l.product_id, d.supplier_id, l.unit_price
            from delivery_lines l join deliveries d on d.id = l.delivery_id
            where d.status = 'VALIDATED' and l.product_id is not null and not l.ignored
            order by l.product_id, d.delivered_on desc, d.created_at desc
            """, nativeQuery = true)
    List<Object[]> lastSupplierByProduct();

    /** Prix d'achat par fournisseur pour un article : supplier_id, min, max, dernier BL, nombre de BL. */
    @Query(value = """
            select d.supplier_id, min(l.unit_price), max(l.unit_price), max(d.delivered_on), count(*)
            from delivery_lines l join deliveries d on d.id = l.delivery_id
            where d.status = 'VALIDATED' and l.product_id = :productId and not l.ignored
            group by d.supplier_id
            """, nativeQuery = true)
    List<Object[]> pricesByProduct(@Param("productId") UUID productId);

    /** Dernière ligne livrée d'un article (BL validés) : unit_price, lot_number, expiry_date, delivered_on, vat_rate. */
    @Query(value = """
            select l.unit_price, l.lot_number, l.expiry_date, d.delivered_on, l.vat_rate
            from delivery_lines l join deliveries d on d.id = l.delivery_id
            where d.status = 'VALIDATED' and l.product_id = :productId and not l.ignored and not l.not_delivered
            order by d.delivered_on desc, d.created_at desc, l.line_no desc
            limit 1
            """, nativeQuery = true)
    List<Object[]> lastLine(@Param("productId") UUID productId);
}
