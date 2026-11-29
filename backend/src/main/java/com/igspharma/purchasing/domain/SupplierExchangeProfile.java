package com.igspharma.purchasing.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Profil d'échange d'un fournisseur du référentiel, versionné (géré dans la console). */
@Getter
@Setter
@Entity
@Table(name = "supplier_exchange_profiles")
public class SupplierExchangeProfile {
    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;
    @Column(nullable = false)
    private UUID supplierId;
    @Column(nullable = false)
    private int version;
    @Column(nullable = false)
    private boolean active = true;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private ExchangeConfig config;
    private String notes;
    @Column(nullable = false)
    private Instant publishedAt = Instant.now();
    private String publishedBy;
}
