package com.igspharma.platform.currency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;
import java.util.UUID;

/** Activation d'une coupure pour une pharmacie (proposée ou non au comptage de caisse). */
@Getter
@Setter
@Entity
@Table(name = "tenant_denominations")
@IdClass(TenantDenomination.Key.class)
public class TenantDenomination {

    public record Key(UUID tenantId, UUID denominationId) implements Serializable {
        public Key() {
            this(null, null);
        }
    }

    @Id
    @Column(name = "tenant_id")
    private UUID tenantId;
    @Id
    @Column(name = "denomination_id")
    private UUID denominationId;
    @Column(nullable = false)
    private boolean enabled = true;
    @Column(nullable = false)
    private int sortOrder;
}
