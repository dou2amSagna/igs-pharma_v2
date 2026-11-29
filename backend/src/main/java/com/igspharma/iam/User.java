package com.igspharma.iam;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Utilisateur d'une pharmacie. */
@Getter
@Setter
@Entity
@Table(name = "users")
public class User extends TenantAuditedEntity {

    public enum Status { ACTIVE, SUSPENDED }

    @Column(nullable = false)
    private String username;
    @Column(nullable = false)
    private String firstName;
    @Column(nullable = false)
    private String lastName;
    private String email;
    private String phone;
    private String whatsapp;
    private String matricule;
    private String jobTitle;
    private String team;
    private String language;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;
    @Column(nullable = false)
    private String passwordHash;
    @Column(nullable = false)
    private boolean mustChangePassword = true;
    private Instant tempPasswordExpiresAt;
    private String pinHash;
    @Column(nullable = false)
    private int failedAttempts;
    private Instant lockedUntil;
    private Instant lastLoginAt;
    private UUID avatarMediaId;

    /** tenant_id des lignes de jointure : renseigné par défaut depuis le contexte de session PostgreSQL. */
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<Role> roles = new HashSet<>();

    public String fullName() {
        return firstName + " " + lastName;
    }
}
