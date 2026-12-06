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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Congé ou absence d'un salarié (jours ouvrables : dimanches et jours fériés exclus). */
@Getter
@Setter
@Entity
@Table(name = "hr_leaves")
public class Leave extends TenantScoped {

    public enum Status { PENDING, APPROVED, REFUSED, CANCELLED }

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID employeeId;
    @Column(nullable = false)
    private String type;
    @Column(nullable = false)
    private LocalDate dateFrom;
    @Column(nullable = false)
    private LocalDate dateTo;
    @Column(nullable = false)
    private BigDecimal days = BigDecimal.ZERO;
    @Column(nullable = false)
    private boolean paid = true;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;
    private String reason;
    @Column(nullable = false)
    private boolean selfRequest;
    private String decidedBy;
    private Instant decidedAt;
    private String decisionNote;
    @Column(nullable = false)
    private int removedSchedules;
    @Column(nullable = false, updatable = false)
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
