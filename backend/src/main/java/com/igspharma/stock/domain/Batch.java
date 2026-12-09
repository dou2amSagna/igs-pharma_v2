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
    /** Lot bloqué (rappel, suspicion de défaut) : jamais pris par la FEFO tant qu'il n'est pas débloqué. */
    @Column(nullable = false)
    private boolean blocked;
    private String blockedReason;
    private Instant blockedAt;
    private String blockedBy;
    /** Référence dans le logiciel d'origine (reprise rejouable). */
    private String legacyRef;
    /**
     * Lot « à régulariser » : ventes faites au-delà du stock (quantités négatives ou nulles). Un seul par article,
     * soldé par la prochaine entrée en stock ; jamais pris par la FEFO.
     */
    @Column(nullable = false)
    private boolean deficit;

    public int totalUnits(int unitsPerBox) {
        return sealedBoxes * unitsPerBox + looseUnits;
    }

    public boolean isExpired(LocalDate today) {
        return expiryDate != null && expiryDate.isBefore(today);
    }

    /** Reste à régulariser (ventes au-delà du stock pas encore couvertes par une entrée). */
    public boolean hasShortfall() {
        return deficit && (sealedBoxes < 0 || looseUnits < 0);
    }

    public boolean isEmpty() {
        return sealedBoxes == 0 && looseUnits == 0;
    }
}
