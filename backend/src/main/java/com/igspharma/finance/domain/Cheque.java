package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.finance.domain.FinanceEnums.ChequeStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

/** Chèque émis. */
@Getter
@Setter
@Entity
@Table(name = "cheques")
public class Cheque extends TenantAuditedEntity {
    @Column(nullable = false)
    private UUID chequeBookId;
    @Column(nullable = false)
    private UUID bankAccountId;
    @Column(nullable = false)
    private int number;
    @Column(nullable = false)
    private LocalDate issuedOn;
    @Column(nullable = false)
    private String beneficiary;
    @Column(nullable = false)
    private long amount;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ChequeStatus status = ChequeStatus.ISSUED;
    private LocalDate cashedOn;
    private String reason;
    private String refType;
    private UUID refId;
}
