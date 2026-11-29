package com.igspharma.purchasing.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface SupplierReturnRepository extends JpaRepository<SupplierReturn, UUID> {
    Page<SupplierReturn> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
