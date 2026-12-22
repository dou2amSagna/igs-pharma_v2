package com.igspharma.iam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Jeton de renouvellement (seule son empreinte SHA-256 est stockée). */
@Getter
@Setter
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {

    public enum Realm { TENANT, PLATFORM }

    @Id
    private UUID id;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Realm realm;
    private UUID tenantId;
    @Column(nullable = false)
    private UUID subjectId;
    @Column(nullable = false)
    private UUID familyId;
    @Column(nullable = false, unique = true)
    private String tokenHash;
    @Column(nullable = false)
    private String channel = "WEB";
    private UUID deviceId;
    private String userAgent;
    private String ipAddress;
    @Column(nullable = false)
    private Instant createdAt;
    @Column(nullable = false)
    private Instant lastActivityAt;
    @Column(nullable = false)
    private Instant expiresAt;
    private Instant revokedAt;
    private String revokedReason;
    private UUID replacedBy;
    /** Console : session ouverte avec un code par défaut (vaut double authentification). */
    @Column(nullable = false)
    private boolean defaultCode;

    public boolean isUsable(Instant now) {
        return revokedAt == null && replacedBy == null && expiresAt.isAfter(now);
    }
}
