package com.igspharma.finance.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface SupplierSettlementRepository extends JpaRepository<SupplierSettlement, UUID> {
    @Query("""
            select s from SupplierSettlement s
            where (:supplierId is null or s.supplierId = :supplierId)
            order by s.paymentDate desc, s.createdAt desc
            """)
    Page<SupplierSettlement> search(@Param("supplierId") UUID supplierId, Pageable pageable);
}
