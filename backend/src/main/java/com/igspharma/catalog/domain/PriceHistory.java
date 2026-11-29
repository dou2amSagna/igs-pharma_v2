package com.igspharma.catalog.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "price_history")
public class PriceHistory extends TenantScoped {
    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;
    @Column(nullable = false)
    private UUID productId;
    @Column(nullable = false)
    private long purchasePriceBox;
    @Column(nullable = false)
    private long salePriceBox;
    private Long retailPrice;
    @Column(nullable = false)
    private Instant changedAt = Instant.now();
    private String changedBy;
}
