package com.igspharma.stock.domain;

import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    @Query("""
            select m from StockMovement m
            where (:productId is null or m.productId = :productId)
              and (:type is null or m.movementType = :type)
              and (cast(:from as timestamp) is null or m.createdAt >= :from)
              and (cast(:to as timestamp) is null or m.createdAt < :to)
            order by m.id desc
            """)
    Page<StockMovement> search(@Param("productId") UUID productId, @Param("type") MovementType type,
                               @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);
}
