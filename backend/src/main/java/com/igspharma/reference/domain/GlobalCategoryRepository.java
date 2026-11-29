package com.igspharma.reference.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GlobalCategoryRepository extends JpaRepository<GlobalCategory, UUID> {
    List<GlobalCategory> findAllByOrderBySortOrder();

    List<GlobalCategory> findByActiveTrueOrderBySortOrder();

    Optional<GlobalCategory> findByCodeIgnoreCase(String code);

    Optional<GlobalCategory> findByNameIgnoreCase(String name);
}
