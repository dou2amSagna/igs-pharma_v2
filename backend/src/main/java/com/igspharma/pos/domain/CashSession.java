package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Session de caisse d'un caissier (par équipe). */
@Getter
@Setter
@Entity
@Table(name = "cash_sessions")
public class CashSession extends TenantAuditedEntity {
    @Column(nullable = false)
    private String number;
    private String team;
    @Column(nullable = false)
    private UUID cashierId;
    @Column(nullable = false)
    private String cashierName;
    private UUID deviceId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.SessionStatus status = PosEnums.SessionStatus.OPEN;
    @Column(nullable = false)
    private Instant openedAt = Instant.now();
    private Instant closedAt;
    private Instant validatedAt;
    private String validatedBy;
    @Column(nullable = false)
    private long openingFloat;
    private Long expectedCash;
    private Long countedCash;
    private Long cashDifference;
    private String differenceReason;
    private String notes;
    /** Numéro provisoire (HL-…) d'une caisse ouverte pendant une coupure, rejouée au retour du réseau. */
    private String offlineNumber;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> summary;
}
