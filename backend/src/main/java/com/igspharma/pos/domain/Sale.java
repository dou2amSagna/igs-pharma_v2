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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Vente (normale ou hors visa), vente en attente ou proforma. */
@Getter
@Setter
@Entity
@Table(name = "sales")
public class Sale extends TenantAuditedEntity {
    private String number;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.SaleKind kind = PosEnums.SaleKind.SALE;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PosEnums.SaleStatus status;
    @Column(nullable = false)
    private String orderType = "DIRECT";
    private UUID sessionId;
    private String team;
    private UUID cashierId;
    private String cashierName;
    private UUID customerId;
    private String customerName;
    private String customerPhone;
    private UUID payerId;
    private UUID memberId;
    private BigDecimal coveragePct;
    @Column(nullable = false)
    private long subtotal;
    @Column(nullable = false)
    private long discountTotal;
    @Column(nullable = false)
    private long total;
    @Column(nullable = false)
    private long payerAmount;
    @Column(nullable = false)
    private long patientAmount;
    @Column(nullable = false)
    private long paidAmount;
    private Long cashTendered;
    @Column(nullable = false)
    private long changeAmount;
    @Column(nullable = false)
    private long costTotal;
    @Column(nullable = false)
    private boolean rxRequired;
    private String prescriptionNumber;
    private String prescriber;
    private String prescriptionCheckedBy;
    private String discountApprovedBy;
    private String notes;
    private UUID quoteId;
    private String voidReason;
    private String voidedBy;
    private Instant voidedAt;
    private UUID clientUuid;
    private UUID deviceId;
    private Instant completedAt;
    private LocalDate validUntil;
    /** Corrections faites après la clôture de la caisse (titulaire) : qui, quand, motif, lignes changées, totaux. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Map<String, Object>> corrections = new ArrayList<>();
}
