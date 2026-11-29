package com.igspharma.purchasing.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {
    @Query("""
            select o from PurchaseOrder o
            where (:status is null or o.status = :status)
              and (:supplierId is null or o.supplierId = :supplierId)
            order by o.createdAt desc
            """)
    Page<PurchaseOrder> search(@Param("status") PurchasingEnums.OrderStatus status,
                               @Param("supplierId") UUID supplierId, Pageable pageable);
}
