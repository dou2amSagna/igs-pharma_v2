package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Avoir (retour client). */
@Getter
@Setter
@Entity
@Table(name = "credit_notes")
public class CreditNote extends TenantScoped {
    public record Line(UUID saleLineId, UUID productId, String label, String mode, int quantity, long amount) {
    }

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID saleId;
    private UUID sessionId;
    @Column(nullable = false)
    private String reason;
    @Column(nullable = false)
    private long total;
    @Column(nullable = false)
    private String refundMethod;
    @Column(nullable = false)
    private boolean restocked;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Line> lines = new ArrayList<>();
    private String createdBy;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
}
