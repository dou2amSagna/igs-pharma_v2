package com.igspharma.iam;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Modifying
    @Query("""
            update RefreshToken t set t.revokedAt = :now, t.revokedReason = :reason
            where t.familyId = :familyId and t.revokedAt is null
            """)
    int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now, @Param("reason") String reason);

    @Modifying
    @Query("""
            update RefreshToken t set t.revokedAt = :now, t.revokedReason = :reason
            where t.realm = :realm and t.subjectId = :subjectId and t.revokedAt is null
            """)
    int revokeSubject(@Param("realm") RefreshToken.Realm realm, @Param("subjectId") UUID subjectId,
                      @Param("now") Instant now, @Param("reason") String reason);

    @Query("""
            select t from RefreshToken t
            where t.realm = :realm and t.subjectId = :subjectId and t.revokedAt is null
              and t.replacedBy is null and t.expiresAt > :now
            order by t.lastActivityAt desc
            """)
    List<RefreshToken> findActiveSessions(@Param("realm") RefreshToken.Realm realm,
                                          @Param("subjectId") UUID subjectId, @Param("now") Instant now);

    @Query("""
            select count(distinct t.familyId) from RefreshToken t
            where t.realm = com.igspharma.iam.RefreshToken.Realm.TENANT and t.revokedAt is null
              and t.replacedBy is null and t.expiresAt > :now
            """)
    long countActiveTenantSessions(@Param("now") Instant now);

    boolean existsByFamilyIdAndDefaultCodeTrueAndRevokedAtIsNull(UUID familyId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.defaultCode = true where t.familyId = :familyId and t.revokedAt is null")
    int markDefaultCode(@Param("familyId") UUID familyId);

    /** Keepalive : prolonge l'activité de la session (jeton courant de la famille). */
    @Modifying
    @Query("""
            update RefreshToken t set t.lastActivityAt = :now
            where t.familyId = :familyId and t.revokedAt is null and t.replacedBy is null
            """)
    int touchFamily(@Param("familyId") UUID familyId, @Param("now") Instant now);

    @Modifying
    @Query("delete from RefreshToken t where t.expiresAt < :before")
    int purgeExpired(@Param("before") Instant before);
}
