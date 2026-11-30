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

/** Avance sur salaire : versée, puis retenue sur le bulletin du mois. */
@Getter
@Setter
@Entity
@Table(name = "hr_advances")
public class Advance extends TenantScoped {

    public enum Status { REQUESTED, PAID, REFUSED, CANCELLED }

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID employeeId;
    @Column(nullable = false)
    private long amount;
    private String reason;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.REQUESTED;
    @Column(nullable = false)
    private boolean selfRequest;
    private LocalDate paidDate;
    @Enumerated(EnumType.STRING)
    private MoneySource source;
    private UUID bankAccountId;
    private UUID sessionId;
    private UUID slipId;
    private String decidedBy;
    private String note;
    @Column(nullable = false, updatable = false)
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
