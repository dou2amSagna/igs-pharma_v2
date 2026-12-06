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

/** Paie d'un mois : brouillon, validée (bulletins verrouillés, charge en Finances), payée. */
@Getter
@Setter
@Entity
@Table(name = "pay_runs")
public class PayRun extends TenantScoped {

    public enum Status { DRAFT, VALIDATED, PAID }

    @Id
    private UUID id;
    @Column(nullable = false)
    private String period;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.DRAFT;
    @Column(nullable = false)
    private long totalGross;
    @Column(nullable = false)
    private long totalNet;
    @Column(nullable = false)
    private long totalEmployer;
    private UUID expenseId;
    private LocalDate payDate;
    @Column(nullable = false, updatable = false)
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    private String validatedBy;
    private Instant validatedAt;
    private Instant paidAt;
    private String reopenReason;
}
