package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SalePaymentRepository extends JpaRepository<SalePayment, UUID> {
    List<SalePayment> findBySaleId(UUID saleId);

    List<SalePayment> findBySaleIdIn(Collection<UUID> saleIds);
}
