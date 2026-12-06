package com.igspharma.accounting.domain;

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

/** Document officiel (quitus fiscal, attestations IPRES / CSS…) avec sa date de validité. */
@Getter
@Setter
@Entity
@Table(name = "official_documents")
public class OfficialDocument extends TenantScoped {

    @Id
    private UUID id;
    @Column(nullable = false)
    private String name;
    private String kind;
    private LocalDate validUntil;
    private String fileUrl;
    private String notes;
    @Column(nullable = false, updatable = false)
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
}
