package com.igspharma.finance.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SupplierPaymentRepository extends JpaRepository<SupplierPayment, UUID> {
    List<SupplierPayment> findByInvoiceIdOrderByPaymentDate(UUID invoiceId);

    List<SupplierPayment> findBySupplierIdOrderByPaymentDateDesc(UUID supplierId);

    List<SupplierPayment> findBySettlementId(UUID settlementId);

    List<SupplierPayment> findBySettlementIdIn(java.util.Collection<UUID> settlementIds);
}
