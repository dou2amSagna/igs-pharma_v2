package com.igspharma.reference.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface CatalogContributionRepository extends JpaRepository<CatalogContribution, UUID> {
    Page<CatalogContribution> findByStatusOrderByCreatedAtDesc(CatalogContribution.Status status, Pageable pageable);

    boolean existsByProductIdAndStatus(UUID productId, CatalogContribution.Status status);
}
