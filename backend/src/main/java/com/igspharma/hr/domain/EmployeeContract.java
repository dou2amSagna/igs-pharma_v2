package com.igspharma.hr.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Contrat de travail (ou avenant) : clauses et conditions dans {@code data}, suivi légal par le statut. */
@Getter
@Setter
@Entity
@Table(name = "employee_contracts")
public class EmployeeContract extends TenantScoped {

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID employeeId;
    @Column(nullable = false)
    private String kind = "initial";
    private UUID parentId;
    @Column(nullable = false)
    private String type;
    @Column(nullable = false)
    private LocalDate startDate;
    private LocalDate endDate;
    @Column(nullable = false)
    private String status = "Brouillon";
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> data = new LinkedHashMap<>();
    @Column(nullable = false, updatable = false)
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
}
