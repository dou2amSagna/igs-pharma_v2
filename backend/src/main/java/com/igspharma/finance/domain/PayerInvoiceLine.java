package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "payer_invoice_lines")
public class PayerInvoiceLine extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID invoiceId;
    @Column(nullable = false)
    private UUID saleId;
    @Column(nullable = false)
    private String saleNumber;
    @Column(nullable = false)
    private Instant saleDate;
    private String memberName;
    private String memberNumber;
    @Column(nullable = false)
    private long saleTotal;
    @Column(nullable = false)
    private long amount;
    @Column(nullable = false)
    private long rejectedAmount;
    private String rejectReason;
}
