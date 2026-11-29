package com.igspharma.inventory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface InventoryResultRepository extends JpaRepository<InventoryResult, UUID> {
    List<InventoryResult> findByCampaignId(UUID campaignId);
}
