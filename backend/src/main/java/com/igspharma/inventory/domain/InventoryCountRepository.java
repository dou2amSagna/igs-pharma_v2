package com.igspharma.inventory.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InventoryCountRepository extends JpaRepository<InventoryCount, UUID> {
    List<InventoryCount> findByCampaignId(UUID campaignId);

    Page<InventoryCount> findByCampaignIdOrderByCountedAtDesc(UUID campaignId, Pageable pageable);

    Optional<InventoryCount> findByClientUuid(UUID clientUuid);

    long countByCampaignId(UUID campaignId);
}
