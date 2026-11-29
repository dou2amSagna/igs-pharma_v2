package com.igspharma.pos.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface DemandItemRepository extends JpaRepository<DemandItem, UUID> {
    Page<DemandItem> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
