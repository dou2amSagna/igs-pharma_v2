package com.igspharma.accounting.domain;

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

/** Réglages comptables : comptes des écritures automatiques et date de verrouillage. */
@Getter
@Setter
@Entity
@Table(name = "accounting_settings")
public class AccountingSettings extends TenantScoped {

    @Id
    private UUID id;
    private LocalDate lockDate;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, String> plan = new LinkedHashMap<>();
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
}
