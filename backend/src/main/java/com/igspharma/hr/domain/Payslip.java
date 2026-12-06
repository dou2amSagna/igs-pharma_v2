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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Bulletin de salaire : éléments du mois ({@code vars}) et calcul figé ({@code result}, avec ses taux). */
@Getter
@Setter
@Entity
@Table(name = "payslips")
public class Payslip extends TenantScoped {

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID runId;
    @Column(nullable = false)
    private String period;
    @Column(nullable = false)
    private UUID employeeId;
    @Column(nullable = false)
    private String employeeName;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> vars = new LinkedHashMap<>();
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> result = new LinkedHashMap<>();
    @Column(nullable = false)
    private long gross;
    @Column(nullable = false)
    private long net;
    @Column(nullable = false)
    private long netToPay;
    @Column(nullable = false)
    private long employerCost;
    private String note;
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
}
