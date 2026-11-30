package com.igspharma.hr.domain;

import com.igspharma.common.persistence.TenantScoped;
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

/** Paiement lié à une paie : salaire d'un bulletin ou versement à un organisme (IPRES, CSS, IPM, DGID). */
@Getter
@Setter
@Entity
@Table(name = "pay_payments")
public class PayPayment extends TenantScoped {

    public enum Kind { SALARY, ORGANISM }

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID runId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;
    private UUID slipId;
    private String organism;
    @Column(nullable = false)
    private long amount;
    @Column(nullable = false)
    private LocalDate payDate;
    private String reference;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MoneySource source;
    private UUID bankAccountId;
    private UUID sessionId;
    @Column(nullable = false)
    private boolean cancelled;
    private String cancelReason;
    @Column(nullable = false, updatable = false)
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
