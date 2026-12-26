package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.finance.domain.FinanceEnums.SupplierPaymentMethod;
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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Règlement groupé d'un fournisseur : sa facture récapitulative (quinzaine, mois, période) payée en une fois. Un seul
 * chèque ou virement pour le montant réglé, réparti en paiements ({@link SupplierPayment#getSettlementId()}) sur les
 * factures et BL couverts, du plus ancien au plus récent.
 */
@Getter
@Setter
@Entity
@Table(name = "supplier_settlements")
public class SupplierSettlement extends TenantAuditedEntity {

    public static final String ACTIVE = "ACTIVE";
    public static final String CANCELLED = "CANCELLED";

    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID supplierId;
    private String supplierInvoiceNumber;
    private LocalDate invoiceDate;
    private LocalDate periodFrom;
    private LocalDate periodTo;
    private UUID attachmentMediaId;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<UUID> invoiceIds = new ArrayList<>();
    @Column(nullable = false)
    private long totalHt;
    @Column(nullable = false)
    private long totalVat;
    @Column(nullable = false)
    private long totalTtc;
    @Column(nullable = false)
    private long amount;
    @Column(nullable = false)
    private LocalDate paymentDate;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SupplierPaymentMethod method;
    private UUID bankAccountId;
    private UUID chequeId;
    private String reference;
    private String notes;
    @Column(nullable = false)
    private String status = ACTIVE;
    private String cancelReason;
    private Instant cancelledAt;
    private String cancelledBy;
}
