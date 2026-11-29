package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Relevé (registre de conservation). */
@Getter
@Setter
@Entity
@Table(name = "readings")
public class Reading extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID typeId;
    @Column(nullable = false)
    private BigDecimal value;
    @Column(nullable = false)
    private boolean outOfRange;
    private UUID sessionId;
    private String comment;
    private String recordedBy;
    @Column(nullable = false)
    private Instant recordedAt = Instant.now();
}
