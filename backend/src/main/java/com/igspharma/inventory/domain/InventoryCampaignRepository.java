package com.igspharma.inventory.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface InventoryCampaignRepository extends JpaRepository<InventoryCampaign, UUID> {
    Page<InventoryCampaign> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
