package com.igspharma.purchasing.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PurchaseOrderLineRepository extends JpaRepository<PurchaseOrderLine, UUID> {
    List<PurchaseOrderLine> findByOrderIdOrderByLineNo(UUID orderId);

    void deleteByOrderId(UUID orderId);
}
