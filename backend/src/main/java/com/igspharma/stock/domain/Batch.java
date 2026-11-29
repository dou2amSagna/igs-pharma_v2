package com.igspharma.stock.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Lot d'un article : boîtes scellées + unités au détail issues de boîtes ouvertes
 * (déconditionnement CH). Exemple : « 12 boîtes + 7 comprimés ».
 */
@Getter
@Setter
@Entity
@Table(name = "batches")
public class Batch extends TenantAuditedEntity {
    @Column(nullable = false)
    private UUID productId;
    private String lotNumber;
    private LocalDate expiryDate;
    @Column(nullable = false)
    private int sealedBoxes;
    @Column(nullable = false)
    private int looseUnits;
    @Column(nullable = false)
    private long purchasePriceBox;
    private String supplierName;
    @Column(nullable = false)
    private Instant receivedAt = Instant.now();

    public int totalUnits(int unitsPerBox) {
        return sealedBoxes * unitsPerBox + looseUnits;
    }

    public boolean isExpired(LocalDate today) {
        return expiryDate != null && expiryDate.isBefore(today);
    }

    public boolean isEmpty() {
        return sealedBoxes == 0 && looseUnits == 0;
    }
}
