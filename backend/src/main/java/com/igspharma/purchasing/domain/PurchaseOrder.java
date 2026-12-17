package com.igspharma.purchasing.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderOrigin;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderStatus;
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

/** Bon de commande fournisseur (BC). */
@Getter
@Setter
@Entity
@Table(name = "purchase_orders")
public class PurchaseOrder extends TenantAuditedEntity {
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID supplierId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status = OrderStatus.DRAFT;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderOrigin origin = OrderOrigin.MANUAL;
    private LocalDate expectedAt;
    @Column(nullable = false)
    private long totalHt;
    @Column(nullable = false)
    private long totalVat;
    @Column(nullable = false)
    private long totalTtc;
    private String notes;
    private Instant sentAt;
    private String sentBy;
    private Integer profileVersion;
    /** Commande de fin de caisse : caisse dont on réassortit les ventes. */
    private UUID sourceSessionId;
}
