package com.igspharma.pos.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReadingRepository extends JpaRepository<Reading, UUID> {
    @Query("""
            select r from Reading r
            where (:typeId is null or r.typeId = :typeId)
              and (cast(:from as timestamp) is null or r.recordedAt >= :from)
              and (cast(:to as timestamp) is null or r.recordedAt < :to)
            order by r.recordedAt desc
            """)
    Page<Reading> search(@Param("typeId") UUID typeId, @Param("from") Instant from, @Param("to") Instant to,
                         Pageable pageable);

    List<Reading> findBySessionId(UUID sessionId);
}
