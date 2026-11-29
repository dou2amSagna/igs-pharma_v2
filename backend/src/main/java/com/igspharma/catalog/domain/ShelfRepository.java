package com.igspharma.catalog.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShelfRepository extends JpaRepository<Shelf, UUID> {
    List<Shelf> findAllByOrderByCode();

    Optional<Shelf> findByCodeIgnoreCase(String code);

    List<Shelf> findByLocation(CatalogEnums.Location location);
}
