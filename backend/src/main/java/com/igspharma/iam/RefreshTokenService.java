package com.igspharma.iam;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.util.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Jetons de renouvellement opaques, à rotation : chaque utilisation remplace le jeton. La
 * réutilisation d'un jeton déjà remplacé révoque toute la session (famille).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    public record Issued(String rawToken, RefreshToken token) {
    }

    public record Context(String channel, UUID deviceId, String userAgent, String ip) {
    }

    private final RefreshTokenRepository repository;

    @Transactional
    public Issued create(RefreshToken.Realm realm, UUID tenantId, UUID subjectId, UUID familyId, Duration ttl,
                         Context ctx) {
        String raw = Tokens.randomToken();
        Instant now = Instant.now();
        RefreshToken t = new RefreshToken();
        t.setId(UUID.randomUUID());
        t.setRealm(realm);
        t.setTenantId(tenantId);
        t.setSubjectId(subjectId);
        t.setFamilyId(familyId == null ? UUID.randomUUID() : familyId);
        t.setTokenHash(Tokens.sha256(raw));
        t.setChannel(ctx.channel() == null ? "WEB" : ctx.channel());
        t.setDeviceId(ctx.deviceId());
        t.setUserAgent(ctx.userAgent() == null ? null : ctx.userAgent().substring(0, Math.min(300, ctx.userAgent().length())));
        t.setIpAddress(ctx.ip());
        t.setCreatedAt(now);
        t.setLastActivityAt(now);
        t.setExpiresAt(now.plus(ttl));
        repository.save(t);
        return new Issued(raw, t);
    }

    /**
     * Valide un jeton et le remplace par un nouveau (même famille). La durée de vie de la session
     * glisse à chaque renouvellement.
     */
    @Transactional
    public void touch(UUID familyId) {
        if (familyId != null) {
            repository.touchFamily(familyId, Instant.now());
        }
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Issued rotate(String raw, RefreshToken.Realm expectedRealm, Duration ttl, Duration idleTimeout,
                         Context ctx) {
        if (raw == null || raw.isBlank()) {
            throw new ApiException(ErrorCode.REFRESH_TOKEN_INVALID);
        }
        RefreshToken current = repository.findByTokenHash(Tokens.sha256(raw))
                .orElseThrow(() -> new ApiException(ErrorCode.REFRESH_TOKEN_INVALID));
        Instant now = Instant.now();
        if (current.getRealm() != expectedRealm) {
            throw new ApiException(ErrorCode.REFRESH_TOKEN_INVALID);
        }
        if (current.getReplacedBy() != null) {
            // Réutilisation d'un ancien jeton : vol probable, on coupe toute la session
            repository.revokeFamily(current.getFamilyId(), now, "REUSE_DETECTED");
            log.warn("Réutilisation d'un jeton de renouvellement détectée (famille {})", current.getFamilyId());
            throw new ApiException(ErrorCode.REFRESH_TOKEN_REUSED);
        }
        if (!current.isUsable(now)) {
            throw new ApiException(ErrorCode.REFRESH_TOKEN_INVALID);
        }
        if (idleTimeout != null && current.getLastActivityAt().plus(idleTimeout).isBefore(now)) {
            repository.revokeFamily(current.getFamilyId(), now, "IDLE_TIMEOUT");
            throw new ApiException(ErrorCode.REFRESH_TOKEN_INVALID, "Session expirée pour inactivité");
        }
        Issued next = create(current.getRealm(), current.getTenantId(), current.getSubjectId(), current.getFamilyId(),
                ttl, new Context(current.getChannel(), current.getDeviceId(), ctx.userAgent(), ctx.ip()));
        next.token().setDefaultCode(current.isDefaultCode());
        repository.save(next.token());
        current.setReplacedBy(next.token().getId());
        current.setLastActivityAt(now);
        repository.save(current);
        return next;
    }

    /** La session vient de présenter un code par défaut de la console. */
    @Transactional
    public void markDefaultCode(UUID familyId) {
        repository.markDefaultCode(familyId);
    }

    @Transactional(readOnly = true)
    public boolean hasDefaultCode(UUID familyId) {
        return familyId != null && repository.existsByFamilyIdAndDefaultCodeTrueAndRevokedAtIsNull(familyId);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void revokeByRaw(String raw, String reason) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        repository.findByTokenHash(Tokens.sha256(raw))
                .ifPresent(t -> repository.revokeFamily(t.getFamilyId(), Instant.now(), reason));
    }

    @Transactional
    public void revokeFamily(UUID familyId, String reason) {
        repository.revokeFamily(familyId, Instant.now(), reason);
    }

    @Transactional
    public void revokeSubject(RefreshToken.Realm realm, UUID subjectId, String reason) {
        repository.revokeSubject(realm, subjectId, Instant.now(), reason);
    }

    /** Nettoyage quotidien des jetons expirés depuis plus de 30 jours. */
    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void purge() {
        int n = repository.purgeExpired(Instant.now().minus(30, ChronoUnit.DAYS));
        if (n > 0) {
            log.info("{} jetons de renouvellement expirés supprimés", n);
        }
    }
}
