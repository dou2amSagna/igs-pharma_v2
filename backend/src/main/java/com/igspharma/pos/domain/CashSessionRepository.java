package com.igspharma.pos.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface CashSessionRepository extends JpaRepository<CashSession, UUID> {
    Optional<CashSession> findByCashierIdAndStatus(UUID cashierId, PosEnums.SessionStatus status);

    java.util.List<CashSession> findByStatusOrderByOpenedAt(PosEnums.SessionStatus status);

    @Query("""
            select s from CashSession s
            where (:status is null or s.status = :status)
              and (cast(:from as timestamp) is null or s.openedAt >= :from)
              and (cast(:to as timestamp) is null or s.openedAt < :to)
            order by s.openedAt desc
            """)
    Page<CashSession> search(@Param("status") PosEnums.SessionStatus status, @Param("from") Instant from,
                             @Param("to") Instant to, Pageable pageable);
}
