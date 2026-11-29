package com.igspharma.common.persistence;

import com.igspharma.common.tenant.TenantContext;
import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/**
 * Entité rattachée à une pharmacie. Le {@code tenant_id} est renseigné automatiquement à
 * partir du contexte courant ; l'isolation est garantie par la RLS PostgreSQL.
 */
@Getter
@Setter
@MappedSuperclass
public abstract class TenantAuditedEntity extends AuditedEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @PrePersist
    void assignTenant() {
        if (tenantId == null) {
            tenantId = TenantContext.requireTenantId();
        }
    }
}
