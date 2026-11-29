package com.igspharma.reference.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Article créé par une pharmacie et absent du référentiel : proposé à l'équipe backoffice. */
@Getter
@Setter
@Entity
@Table(name = "catalog_contributions")
public class CatalogContribution extends TenantScoped {

    public enum Status { PENDING, APPROVED, REJECTED }

    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;
    @Column(nullable = false)
    private UUID productId;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> payload;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;
    private UUID globalProductId;
    private String reviewComment;
    private String reviewedBy;
    private Instant reviewedAt;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
}
