package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "cheque_books")
public class ChequeBook extends TenantAuditedEntity {
    @Column(nullable = false)
    private UUID bankAccountId;
    @Column(nullable = false)
    private int firstNumber;
    @Column(nullable = false)
    private int lastNumber;
    @Column(nullable = false)
    private LocalDate receivedOn = LocalDate.now();
    @Column(nullable = false)
    private boolean active = true;
}
