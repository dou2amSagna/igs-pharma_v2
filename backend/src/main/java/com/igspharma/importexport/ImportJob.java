package com.igspharma.importexport;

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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Suivi d'un import (contrôle à blanc ou validation). tenant_id NULL = référentiel global. */
@Getter
@Setter
@Entity
@Table(name = "import_jobs")
public class ImportJob {

    public enum Type { PRODUCTS, OPENING_STOCK, CATEGORIES, GLOBAL_PRODUCTS }

    public enum Status { PENDING, RUNNING, VALIDATED, COMPLETED, FAILED }

    public record RowError(int row, String column, String message) {
    }

    @Id
    private UUID id;
    private UUID tenantId;
    @Enumerated(EnumType.STRING)
    @Column(name = "import_type", nullable = false)
    private Type importType;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;
    @Column(nullable = false)
    private boolean dryRun;
    private String fileName;
    @Column(nullable = false)
    private int totalRows;
    @Column(nullable = false)
    private int inserted;
    @Column(nullable = false)
    private int updated;
    @Column(nullable = false)
    private int skipped;
    @Column(nullable = false)
    private int errorCount;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<RowError> errors = new ArrayList<>();
    private String message;
    private String createdBy;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
    private Instant finishedAt;
}
