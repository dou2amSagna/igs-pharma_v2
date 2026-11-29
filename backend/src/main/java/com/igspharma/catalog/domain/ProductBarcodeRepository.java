package com.igspharma.catalog.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductBarcodeRepository extends JpaRepository<ProductBarcode, UUID> {
    List<ProductBarcode> findByProductId(UUID productId);

    List<ProductBarcode> findByProductIdIn(Collection<UUID> productIds);

    Optional<ProductBarcode> findByCode(String code);

    boolean existsByCode(String code);
}
