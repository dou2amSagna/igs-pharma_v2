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

/** Demande d'un salarié sur le planning (changement, échange, absence, préférence). */
@Getter
@Setter
@Entity
@Table(name = "planning_requests")
public class PlanningRequest extends TenantScoped {

    public enum Kind { CHANGE, SWAP, OFF, PREFERENCE }

    public enum Status { PENDING, ACCEPTED, REFUSED }

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID employeeId;
    private LocalDate date;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind = Kind.CHANGE;
    @Column(nullable = false)
    private String message;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;
    private String answer;
    private String decidedBy;
    private Instant decidedAt;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
