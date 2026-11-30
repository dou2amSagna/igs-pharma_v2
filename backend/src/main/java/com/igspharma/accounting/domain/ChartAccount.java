package com.igspharma.accounting.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Compte du plan comptable de la pharmacie (SYSCOHADA). */
@Getter
@Setter
@Entity
@Table(name = "chart_accounts")
public class ChartAccount extends TenantScoped {

    @Id
    private UUID id;
    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String label;
    @Column(nullable = false)
    private boolean active = true;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
