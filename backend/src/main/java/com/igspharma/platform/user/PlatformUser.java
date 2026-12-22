package com.igspharma.platform.user;

import com.igspharma.common.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Membre de l'équipe backoffice (console). Comptes séparés des comptes pharmacie. */
@Getter
@Setter
@Entity
@Table(name = "platform_users")
public class PlatformUser extends AuditedEntity {

    public enum PlatformRole { SUPER_ADMIN, CONFIGURATOR, SUPPORT, SALES }

    @Column(nullable = false, unique = true)
    private String email;
    @Column(nullable = false)
    private String fullName;
    @Column(nullable = false)
    private String passwordHash;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PlatformRole role;
    private String totpSecret;
    /** Appareil en cours d'enrôlement : remplace {@code totpSecret} au premier code confirmé. */
    private String totpPendingSecret;
    @Column(nullable = false)
    private boolean totpEnabled;
    @Column(nullable = false)
    private boolean active = true;
    @Column(nullable = false)
    private int failedAttempts;
    private Instant lockedUntil;
    private Instant lastLoginAt;
}
