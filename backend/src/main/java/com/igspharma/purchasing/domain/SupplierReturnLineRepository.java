package com.igspharma.purchasing.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SupplierReturnLineRepository extends JpaRepository<SupplierReturnLine, UUID> {
    List<SupplierReturnLine> findByReturnId(UUID returnId);
}
