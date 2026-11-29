package com.igspharma.attendance;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttendanceRepository extends JpaRepository<AttendanceRecord, UUID> {

    Optional<AttendanceRecord> findByClientUuid(UUID clientUuid);

    Optional<AttendanceRecord> findFirstByUserIdOrderByRecordedAtDesc(UUID userId);

    @Query("""
            select a from AttendanceRecord a
            where a.recordedAt >= :from and a.recordedAt < :to
              and (:userId is null or a.userId = :userId)
              and (:anomaliesOnly = false or a.locationStatus <> com.igspharma.attendance.AttendanceRecord.LocationStatus.IN_ZONE)
            order by a.recordedAt desc
            """)
    Page<AttendanceRecord> search(@Param("from") Instant from, @Param("to") Instant to, @Param("userId") UUID userId,
                                  @Param("anomaliesOnly") boolean anomaliesOnly, Pageable pageable);

    @Query("select a from AttendanceRecord a where a.recordedAt >= :from order by a.userId, a.recordedAt")
    List<AttendanceRecord> since(@Param("from") Instant from);

    /** Vie privée : effacement des coordonnées anciennes (distance et statut conservés). */
    @Modifying
    @Query("""
            update AttendanceRecord a set a.latitude = null, a.longitude = null, a.accuracyM = null
            where a.recordedAt < :before and a.latitude is not null
            """)
    int purgeLocations(@Param("before") Instant before);
}
