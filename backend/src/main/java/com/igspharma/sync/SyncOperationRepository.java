package com.igspharma.sync;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface SyncOperationRepository extends JpaRepository<SyncOperation, UUID> {

    Optional<SyncOperation> findByClientUuid(UUID clientUuid);

    @Query("""
            select o from SyncOperation o
            where (:status is null or o.status = :status) and (:userId is null or o.userId = :userId)
            order by o.receivedAt desc
            """)
    Page<SyncOperation> search(@Param("status") SyncOperation.Status status, @Param("userId") UUID userId,
                               Pageable pageable);

    long countByStatus(SyncOperation.Status status);
}
