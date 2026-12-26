package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantScoped;
import com.igspharma.finance.domain.FinanceEnums.SupplierPaymentMethod;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "supplier_payments")
public class SupplierPayment extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID supplierId;
    private UUID invoiceId;
    @Column(nullable = false)
    private LocalDate paymentDate;
    @Column(nullable = false)
    private long amount;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SupplierPaymentMethod method;
    private UUID bankAccountId;
    private UUID chequeId;
    private String reference;
    /** Règlement groupé dont ce paiement est une part (null : paiement d'une seule facture). */
    private UUID settlementId;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
    private String createdBy;
}
