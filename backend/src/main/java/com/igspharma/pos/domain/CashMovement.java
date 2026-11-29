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

/** Entrée / sortie d'espèces hors vente (approvisionnement en monnaie, versement…). */
@Getter
@Setter
@Entity
@Table(name = "cash_movements")
public class CashMovement extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID sessionId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.CashMovementType type;
    @Column(nullable = false)
    private long amount;
    @Column(nullable = false)
    private String reason;
    private String userName;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
}
