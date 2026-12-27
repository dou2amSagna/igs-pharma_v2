package com.igspharma.inventory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface InventoryResultRepository extends JpaRepository<InventoryResult, UUID> {
    List<InventoryResult> findByCampaignId(UUID campaignId);

    /** L'inventaire a-t-il des lots comptés (rapport d'un inventaire validé avant les chiffres figés) ? */
    boolean existsByCampaignIdAndCountedUnitsGreaterThan(UUID campaignId, int units);

    /** Résultat d'un lot (reprise d'un inventaire validé : le changement de stock s'y cumule). */
    java.util.Optional<InventoryResult> findFirstByCampaignIdAndBatchId(UUID campaignId, UUID batchId);
}
