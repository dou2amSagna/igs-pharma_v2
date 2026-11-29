package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantScoped;
import com.igspharma.finance.domain.FinanceEnums.BankTxType;
import com.igspharma.finance.domain.FinanceEnums.DepositKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Mouvement bancaire (montant signé : + entrée, - sortie). */
@Getter
@Setter
@Entity
@Table(name = "bank_transactions")
public class BankTransaction extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID bankAccountId;
    @Column(nullable = false)
    private LocalDate operationDate;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BankTxType type;
    @Enumerated(EnumType.STRING)
    private DepositKind depositKind;
    /** Journée de recette versée (rapprochement « recette corrigée »). */
    private LocalDate businessDate;
    @Column(nullable = false)
    private long amount;
    @Column(nullable = false)
    private String label;
    private String receiptNumber;
    private UUID attachmentMediaId;
    private UUID chequeId;
    private String refType;
    private UUID refId;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();
    private String createdBy;
}
