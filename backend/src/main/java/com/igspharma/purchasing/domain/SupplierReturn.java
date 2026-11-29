package com.igspharma.purchasing.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.purchasing.domain.PurchasingEnums.ReturnStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Retour fournisseur, suivi jusqu'à l'avoir du fournisseur. */
@Getter
@Setter
@Entity
@Table(name = "supplier_returns")
public class SupplierReturn extends TenantAuditedEntity {
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID supplierId;
    private UUID deliveryId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReturnStatus status = ReturnStatus.DRAFT;
    @Column(nullable = false)
    private String reason;
    @Column(nullable = false)
    private long total;
    private Instant shippedAt;
    private String creditReference;
    private Long creditedAmount;
    private Instant creditedAt;
    private String notes;
}
