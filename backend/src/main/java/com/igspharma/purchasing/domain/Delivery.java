package com.igspharma.purchasing.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.purchasing.domain.PurchasingEnums.DeliverySource;
import com.igspharma.purchasing.domain.PurchasingEnums.DeliveryStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Bon de livraison (BL) : saisi ou importé, contrôlé puis validé (entrée en stock). */
@Getter
@Setter
@Entity
@Table(name = "deliveries")
public class Delivery extends TenantAuditedEntity {
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID supplierId;
    private UUID orderId;
    private String supplierReference;
    @Column(nullable = false)
    private LocalDate deliveredOn;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DeliveryStatus status = DeliveryStatus.DRAFT;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DeliverySource source = DeliverySource.MANUAL;
    private UUID sourceMediaId;
    private Integer profileVersion;
    @Column(nullable = false)
    private long totalHt;
    @Column(nullable = false)
    private long totalVat;
    @Column(nullable = false)
    private long totalTtc;
    private Instant validatedAt;
    private String validatedBy;
    private String notes;
    /** Achat supprimé (statut CANCELLED après validation) : quand, par qui et pourquoi. */
    private Instant deletedAt;
    private String deletedBy;
    private String deleteReason;
}
