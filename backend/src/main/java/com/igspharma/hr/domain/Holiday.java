package com.igspharma.hr.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Jour férié enregistré : fête annoncée (date confirmée) ou jour légal retiré. */
@Getter
@Setter
@Entity
@Table(name = "holidays")
public class Holiday extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private LocalDate date;
    @Column(nullable = false)
    private String name;
    @Column(nullable = false)
    private String kind = "ANNOUNCED";
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
