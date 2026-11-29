package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@Entity
@Table(name = "bank_accounts")
public class BankAccount extends TenantAuditedEntity {
    @Column(nullable = false)
    private String name;
    @Column(nullable = false)
    private String bankName;
    private String accountNumber;
    @Column(nullable = false)
    private long openingBalance;
    @Column(nullable = false)
    private LocalDate openingDate = LocalDate.now();
    @Column(nullable = false)
    private boolean active = true;
}
