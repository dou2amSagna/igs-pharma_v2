package com.igspharma.inventory.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Comptage élémentaire (événement additif). Plusieurs personnes peuvent compter le même article
 * dans des zones différentes ; une correction se saisit avec des quantités négatives.
 * {@code clientUuid} rend l'envoi idempotent (synchronisation mobile / hors ligne).
 */
@Getter
@Setter
@Entity
@Table(name = "inventory_counts")
public class InventoryCount extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID campaignId;
    @Column(nullable = false)
    private UUID productId;
    private UUID batchId;
    private UUID shelfId;
    @Column(nullable = false)
    private int countedBoxes;
    @Column(nullable = false)
    private int countedUnits;
    @Column(nullable = false)
    private UUID clientUuid;
    private UUID deviceId;
    /** Péremption lue sur les boîtes (null : non saisie) ; appliquée au lot à la validation. */
    private LocalDate expiryDate;
    private UUID countedBy;
    private String countedByName;
    @Column(nullable = false)
    private Instant countedAt = Instant.now();
}
