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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Comptage des billets et pièces (ouverture ou fermeture). */
@Getter
@Setter
@Entity
@Table(name = "cash_counts")
public class CashCount extends TenantScoped {
    public record Line(UUID denominationId, String label, long value, int quantity, long amount) {
    }

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID sessionId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.CountKind kind;
    @Column(nullable = false)
    private long total;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Line> lines = new ArrayList<>();
    private String countedBy;
    @Column(nullable = false)
    private Instant countedAt = Instant.now();
}
