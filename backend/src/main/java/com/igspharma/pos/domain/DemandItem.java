package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantScoped;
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

/** Article demandé mais indisponible (conseil / ordonnance). */
@Getter
@Setter
@Entity
@Table(name = "demand_items")
public class DemandItem extends TenantScoped {
    @Id
    private UUID id;
    private UUID productId;
    @Column(nullable = false)
    private String label;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.DemandOrigin origin;
    @Column(nullable = false)
    private int quantity = 1;
    private String customerPhone;
    private String createdBy;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
    private Instant fulfilledAt;
}
