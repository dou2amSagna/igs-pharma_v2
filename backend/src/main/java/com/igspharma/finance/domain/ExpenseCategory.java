package com.igspharma.finance.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.finance.domain.FinanceEnums.CategoryKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "expense_categories")
public class ExpenseCategory extends TenantAuditedEntity {
    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String label;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CategoryKind kind = CategoryKind.OPERATING;
    @Column(nullable = false)
    private boolean active = true;
    @Column(nullable = false)
    private int sortOrder;
}
