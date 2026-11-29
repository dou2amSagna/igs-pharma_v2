package com.igspharma.reference.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GlobalSupplierRepository extends JpaRepository<GlobalSupplier, UUID> {
    List<GlobalSupplier> findAllByOrderByName();

    Optional<GlobalSupplier> findByCodeIgnoreCase(String code);
}
