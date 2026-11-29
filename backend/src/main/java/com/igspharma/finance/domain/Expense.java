package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.finance.domain.FinanceEnums.ExpenseMethod;
import com.igspharma.finance.domain.FinanceEnums.ExpenseStatus;
import com.igspharma.finance.domain.FinanceEnums.PaidFrom;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Dépense (petite dépense en caisse, facture d'énergie, loyer…) avec pièce justificative. */
@Getter
@Setter
@Entity
@Table(name = "expenses")
public class Expense extends TenantAuditedEntity {
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private LocalDate expenseDate;
    @Column(nullable = false)
    private UUID categoryId;
    @Column(nullable = false)
    private String label;
    private String beneficiary;
    @Column(nullable = false)
    private long amount;
    @Column(nullable = false)
    private long vatAmount;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExpenseMethod paymentMethod;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaidFrom paidFrom;
    private UUID sessionId;
    private UUID bankAccountId;
    private UUID chequeId;
    private String reference;
    private BigDecimal energyKwh;
    private UUID attachmentMediaId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExpenseStatus status = ExpenseStatus.RECORDED;
    private String cancelReason;
}
