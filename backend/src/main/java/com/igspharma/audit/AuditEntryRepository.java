package com.igspharma.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

public interface AuditEntryRepository extends JpaRepository<AuditEntry, Long> {

    @Query("""
            select a from AuditEntry a
            where (:tenantId is null or a.tenantId = :tenantId)
              and (:action is null or a.action = :action)
              and (:actorId is null or a.actorId = :actorId)
              and (:entityType is null or a.entityType = :entityType)
              and (cast(:from as timestamp) is null or a.createdAt >= :from)
              and (cast(:to as timestamp) is null or a.createdAt < :to)
            order by a.id desc
            """)
    Page<AuditEntry> search(@Param("tenantId") UUID tenantId, @Param("action") String action,
                            @Param("actorId") UUID actorId, @Param("entityType") String entityType,
                            @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);
}
