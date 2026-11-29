package com.igspharma.stock.domain;

import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Mouvement de stock (historique complet, jamais modifié). */
@Getter
@Setter
@Entity
@Table(name = "stock_movements")
public class StockMovement extends TenantScoped {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private UUID productId;
    private UUID batchId;
    @Enumerated(EnumType.STRING)
    @Column(name = "movement_type", nullable = false)
    private MovementType movementType;
    @Column(nullable = false)
    private int boxesDelta;
    @Column(nullable = false)
    private int unitsDelta;
    private String reason;
    private String comment;
    private String referenceType;
    private String referenceId;
    private UUID userId;
    private String userName;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
}
