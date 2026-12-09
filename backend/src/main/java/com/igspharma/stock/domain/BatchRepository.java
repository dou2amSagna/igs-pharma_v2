package com.igspharma.stock.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Filtré par la RLS sur la pharmacie courante. */
public interface BatchRepository extends JpaRepository<Batch, UUID> {

    @Query("""
            select b from Batch b where b.productId = :productId
            order by case when b.expiryDate is null then 1 else 0 end, b.expiryDate, b.receivedAt
            """)
    List<Batch> findByProductFefo(@Param("productId") UUID productId);

    /** Verrou pessimiste pour les sorties concurrentes (ventes, ajustements). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select b from Batch b where b.productId = :productId
            order by case when b.expiryDate is null then 1 else 0 end, b.expiryDate, b.receivedAt
            """)
    List<Batch> lockByProductFefo(@Param("productId") UUID productId);

    List<Batch> findByProductIdIn(Collection<UUID> productIds);

    @Query("""
            select b from Batch b
            where (b.sealedBoxes > 0 or b.looseUnits > 0) and b.expiryDate is not null and b.expiryDate < :today
            order by b.expiryDate
            """)
    List<Batch> findExpiredWithStock(@Param("today") LocalDate today);

    @Query("""
            select b from Batch b
            where (b.sealedBoxes > 0 or b.looseUnits > 0) and b.expiryDate is not null
              and b.expiryDate >= :today and b.expiryDate <= :limit
            order by b.expiryDate
            """)
    List<Batch> findExpiringWithStock(@Param("today") LocalDate today, @Param("limit") LocalDate limit);

    @Query("select b from Batch b where (b.sealedBoxes > 0 or b.looseUnits > 0) and b.expiryDate is null")
    List<Batch> findWithoutExpiry();

    @Query("select b from Batch b where b.sealedBoxes > 0 or b.looseUnits > 0")
    List<Batch> findAllWithStock();

    /** Lots « à régulariser » : ventes faites au-delà du stock, pas encore couvertes par une entrée. */
    @Query("select b from Batch b where b.deficit = true and (b.sealedBoxes < 0 or b.looseUnits < 0)")
    List<Batch> findWithShortfall();
}
