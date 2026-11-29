package com.igspharma.iam;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

/** Droit accordé ou retiré individuellement (console uniquement), éventuellement temporaire. */
@Getter
@Setter
@Entity
@Table(name = "user_permission_overrides")
public class UserPermissionOverride extends TenantScoped {
    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;
    @Column(nullable = false)
    private UUID userId;
    @Column(nullable = false)
    private String permissionCode;
    @Column(nullable = false)
    private boolean granted;
    private Instant expiresAt;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
    private String createdBy;

    public boolean isActive(Instant now) {
        return expiresAt == null || expiresAt.isAfter(now);
    }
}
