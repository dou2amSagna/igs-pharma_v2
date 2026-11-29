package com.igspharma.inventory.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

/** Résultat figé à la clôture : attendu / compté / écart (en unités de base) et valeur de l'écart. */
@Getter
@Setter
@Entity
@Table(name = "inventory_results")
public class InventoryResult extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID campaignId;
    @Column(nullable = false)
    private UUID productId;
    private UUID batchId;
    @Column(nullable = false)
    private int expectedUnits;
    @Column(nullable = false)
    private int countedUnits;
    @Column(nullable = false)
    private int diffUnits;
    @Column(nullable = false)
    private long unitCost;
    @Column(nullable = false)
    private long valueDiff;
    private LocalDate expiryDate;
}
