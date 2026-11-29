package com.igspharma.purchasing.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "purchase_order_lines")
public class PurchaseOrderLine extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID orderId;
    @Column(nullable = false)
    private int lineNo;
    @Column(nullable = false)
    private UUID productId;
    @Column(nullable = false)
    private String label;
    @Column(nullable = false)
    private int quantity;
    @Column(nullable = false)
    private long unitPrice;
    @Column(nullable = false)
    private BigDecimal vatRate = BigDecimal.ZERO;
    @Column(nullable = false)
    private long lineTotal;
    @Column(nullable = false)
    private int receivedQty;
    private Integer suggestedQty;
}
