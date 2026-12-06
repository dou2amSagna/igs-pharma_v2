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

/** Écriture manuelle (opérations diverses, à-nouveaux…) : équilibrée, annulable, jamais modifiée. */
@Getter
@Setter
@Entity
@Table(name = "journal_entries")
public class JournalEntry extends TenantScoped {

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private LocalDate entryDate;
    @Column(nullable = false)
    private String journal;
    private String piece;
    @Column(nullable = false)
    private long total;
    @Column(nullable = false)
    private boolean cancelled;
    private String cancelReason;
    @Column(nullable = false, updatable = false)
    private String createdBy;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
