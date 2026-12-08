package com.igspharma.finance.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface SupplierInvoiceRepository extends JpaRepository<SupplierInvoice, UUID> {
    @Query("""
            select i from SupplierInvoice i
            where (:supplierId is null or i.supplierId = :supplierId)
              and (:status is null or i.status = :status)
            order by i.invoiceDate desc, i.createdAt desc
            """)
    Page<SupplierInvoice> search(@Param("supplierId") UUID supplierId,
                                 @Param("status") FinanceEnums.SupplierInvoiceStatus status, Pageable pageable);

    List<SupplierInvoice> findByStatusIn(List<FinanceEnums.SupplierInvoiceStatus> statuses);

    boolean existsBySupplierIdAndSupplierInvoiceNumberIgnoreCaseAndStatusNot(UUID supplierId, String number,
                                                                            FinanceEnums.SupplierInvoiceStatus status);

    List<SupplierInvoice> findBySupplierIdAndSupplierInvoiceNumberIgnoreCaseAndStatusNot(
            UUID supplierId, String number, FinanceEnums.SupplierInvoiceStatus status);

    List<SupplierInvoice> findByStatusNot(FinanceEnums.SupplierInvoiceStatus status);
}
