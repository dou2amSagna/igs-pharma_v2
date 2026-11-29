package com.igspharma.purchasing.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "supplier_return_lines")
public class SupplierReturnLine extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID returnId;
    @Column(nullable = false)
    private UUID productId;
    @Column(nullable = false)
    private UUID batchId;
    @Column(nullable = false)
    private String label;
    private String lotNumber;
    private LocalDate expiryDate;
    @Column(nullable = false)
    private int boxes;
    @Column(nullable = false)
    private int units;
    @Column(nullable = false)
    private long unitCost;
    @Column(nullable = false)
    private long amount;
}
