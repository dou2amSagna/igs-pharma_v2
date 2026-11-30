package com.igspharma.accounting.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Ligne d'une écriture manuelle. */
@Getter
@Setter
@Entity
@Table(name = "journal_lines")
public class JournalLine extends TenantScoped {

    @Id
    private UUID id;
    @Column(nullable = false, updatable = false)
    private UUID entryId;
    @Column(nullable = false, updatable = false)
    private int lineNo;
    @Column(nullable = false, updatable = false)
    private String account;
    @Column(nullable = false, updatable = false)
    private String label;
    @Column(nullable = false, updatable = false)
    private long debit;
    @Column(nullable = false, updatable = false)
    private long credit;
}
