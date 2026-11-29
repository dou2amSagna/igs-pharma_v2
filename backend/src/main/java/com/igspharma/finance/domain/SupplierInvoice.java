package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.finance.domain.FinanceEnums.SupplierInvoiceStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Facture fournisseur (périodique), rapprochée des BL de la période. */
@Getter
@Setter
@Entity
@Table(name = "supplier_invoices")
public class SupplierInvoice extends TenantAuditedEntity {
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID supplierId;
    @Column(nullable = false)
    private String supplierInvoiceNumber;
    @Column(nullable = false)
    private LocalDate invoiceDate;
    private LocalDate dueDate;
    private LocalDate periodFrom;
    private LocalDate periodTo;
    @Column(nullable = false)
    private long totalHt;
    @Column(nullable = false)
    private long totalVat;
    @Column(nullable = false)
    private long totalTtc;
    @Column(nullable = false)
    private long paidAmount;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SupplierInvoiceStatus status = SupplierInvoiceStatus.UNPAID;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<UUID> deliveryIds = new ArrayList<>();
    @Column(nullable = false)
    private long deliveriesTotal;
    @Column(nullable = false)
    private boolean openingBalance;
    private UUID attachmentMediaId;
    private String notes;
}
