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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Publication du planning d'une période : instantané envoyé au personnel. */
@Getter
@Setter
@Entity
@Table(name = "planning_publications")
public class PlanningPublication extends TenantScoped {

    /** Horaire publié. */
    public record Row(UUID employeeId, String date, String start, String end, boolean guard, String post) {
    }

    @Id
    private UUID id;
    @Column(nullable = false)
    private LocalDate periodFrom;
    @Column(nullable = false)
    private LocalDate periodTo;
    @Column(nullable = false)
    private int version;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Row> rows = new ArrayList<>();
    private String message;
    /** Salariés dont le planning a changé depuis la publication précédente. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<UUID> changed = new ArrayList<>();
    @Column(nullable = false)
    private int emailsSent;
    @Column(nullable = false)
    private Instant publishedAt = Instant.now();
    private String publishedBy;
}
