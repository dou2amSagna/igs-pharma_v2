package com.igspharma.pos.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SaleRepository extends JpaRepository<Sale, UUID> {
    Optional<Sale> findByClientUuid(UUID clientUuid);

    List<Sale> findBySessionId(UUID sessionId);

    List<Sale> findBySessionIdIn(java.util.Collection<UUID> sessionIds);

    List<Sale> findByStatusOrderByCreatedAtDesc(PosEnums.SaleStatus status);

    @Query("""
            select s from Sale s
            where s.status = com.igspharma.pos.domain.PosEnums.SaleStatus.COMPLETED
              and s.completedAt >= :from and s.completedAt < :to
            """)
    List<Sale> findCompletedBetween(@Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select s from Sale s
            where (:status is null or s.status = :status)
              and (:kind is null or s.kind = :kind)
              and (:sessionId is null or s.sessionId = :sessionId)
              and (:customerId is null or s.customerId = :customerId)
              and (:q is null or s.number = :q or lower(coalesce(s.customerName, '')) like lower(concat('%', cast(:q as string), '%')))
              and (cast(:from as timestamp) is null or s.createdAt >= :from)
              and (cast(:to as timestamp) is null or s.createdAt < :to)
            order by s.createdAt desc
            """)
    Page<Sale> search(@Param("status") PosEnums.SaleStatus status, @Param("kind") PosEnums.SaleKind kind,
                      @Param("sessionId") UUID sessionId, @Param("customerId") UUID customerId,
                      @Param("q") String q, @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);

    /** Ventes à la charge d'un tiers payant (créances IPM et assurances), toutes périodes. */
    @Query("""
            select s from Sale s
            where s.payerId is not null and s.payerAmount > 0
              and (:status is null or s.status = :status)
              and (:payerId is null or s.payerId = :payerId)
            order by s.createdAt desc
            """)
    Page<Sale> searchThirdParty(@Param("status") PosEnums.SaleStatus status, @Param("payerId") UUID payerId, Pageable pageable);
}
