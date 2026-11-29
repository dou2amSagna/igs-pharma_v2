package com.igspharma.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Entrée du journal d'audit (lecture seule ; écriture via la fonction SQL {@code audit_append}). */
@Getter
@Entity
@Immutable
@Table(name = "audit_log")
public class AuditEntry {
    @Id
    private Long id;
    private UUID tenantId;
    @Column(nullable = false)
    private String actorType;
    private UUID actorId;
    private String actorName;
    @Column(nullable = false)
    private String action;
    private String entityType;
    private String entityId;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> details;
    private String ipAddress;
    private String userAgent;
    private String requestId;
    @Column(nullable = false)
    private Instant createdAt;
    private String prevHash;
    @Column(nullable = false)
    private String hash;
}
