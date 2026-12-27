package com.igspharma.inventory.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface InventoryCampaignRepository extends JpaRepository<InventoryCampaign, UUID> {
    Page<InventoryCampaign> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** Inventaires validés, du plus récent au plus ancien (comparaison du rapport d'inventaire). */
    List<InventoryCampaign> findByStatusOrderByClosedAtDesc(InventoryCampaign.Status status);
}
