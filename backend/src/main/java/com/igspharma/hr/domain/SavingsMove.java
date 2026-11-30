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

/** Épargne du personnel : dépôt (retenu sur le bulletin validé) ou remise au salarié. */
@Getter
@Setter
@Entity
@Table(name = "hr_savings")
public class SavingsMove extends TenantScoped {

    public enum Kind { DEPOSIT, WITHDRAW }

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID employeeId;
    @Column(nullable = false)
    private LocalDate moveDate;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;
    @Column(nullable = false)
    private long amount;
    private UUID slipId;
    @Enumerated(EnumType.STRING)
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
