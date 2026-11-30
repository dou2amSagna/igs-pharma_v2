package com.igspharma.duty.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Garde de la pharmacie (tour de garde publié par l'Ordre / la région). */
@Getter
@Setter
@Entity
@Table(name = "pharmacy_duties")
public class PharmacyDuty extends TenantScoped {

    /** Jour, nuit, dimanche, 24 h / 24, semaine. */
    public enum Kind { DAY, NIGHT, SUNDAY, FULL_DAY, WEEK }

    @Id
    private UUID id;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;
    @Column(nullable = false)
    private LocalDate dateFrom;
    @Column(nullable = false)
    private LocalDate dateTo;
    @Column(nullable = false)
    private LocalTime startTime;
    @Column(nullable = false)
    private LocalTime endTime;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<String> team = new ArrayList<>();
    private String phone;
    private String notes;
    private Instant sharedAt;
    private String sharedBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(updatable = false)
    private String createdBy;
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
}
