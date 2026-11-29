package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.finance.domain.FinanceEnums.PayerInvoiceStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Bordereau de facturation d'un tiers payant (IPM, assurance, mutuelle) sur une période. */
@Getter
@Setter
@Entity
@Table(name = "payer_invoices")
public class PayerInvoice extends TenantAuditedEntity {
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID payerId;
    @Column(nullable = false)
    private LocalDate periodFrom;
    @Column(nullable = false)
    private LocalDate periodTo;
    @Column(nullable = false)
    private long total;
    @Column(nullable = false)
    private long rejectedAmount;
    @Column(nullable = false)
    private long paidAmount;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PayerInvoiceStatus status = PayerInvoiceStatus.DRAFT;
    private Instant sentAt;
    private String notes;
}
