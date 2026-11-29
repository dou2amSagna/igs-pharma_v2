package com.igspharma.common.persistence;

import com.igspharma.common.tenant.TenantContext;
import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/**
 * Entité simple (sans colonnes d'audit) rattachée à une pharmacie. L'identifiant est géré par
 * la sous-classe.
 */
@Getter
@Setter
@MappedSuperclass
public abstract class TenantScoped {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @PrePersist
    void assignTenant() {
        if (tenantId == null) {
            tenantId = TenantContext.requireTenantId();
        }
    }
}
