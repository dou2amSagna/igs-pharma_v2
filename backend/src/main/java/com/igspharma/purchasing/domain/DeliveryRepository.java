package com.igspharma.purchasing.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface DeliveryRepository extends JpaRepository<Delivery, UUID> {
    @Query("""
            select d from Delivery d
            where (:status is null or d.status = :status)
              and (:supplierId is null or d.supplierId = :supplierId)
              and (cast(:from as localdate) is null or d.deliveredOn >= :from)
              and (cast(:to as localdate) is null or d.deliveredOn <= :to)
            order by d.deliveredOn desc, d.createdAt desc
            """)
    Page<Delivery> search(@Param("status") PurchasingEnums.DeliveryStatus status, @Param("supplierId") UUID supplierId,
                          @Param("from") LocalDate from, @Param("to") LocalDate to, Pageable pageable);

    boolean existsBySupplierIdAndSupplierReferenceIgnoreCaseAndStatusNot(UUID supplierId, String reference,
                                                                        PurchasingEnums.DeliveryStatus status);

    List<Delivery> findBySupplierIdAndSupplierReferenceIgnoreCaseAndStatusNot(UUID supplierId, String reference,
                                                                            PurchasingEnums.DeliveryStatus status);

    List<Delivery> findByStatus(PurchasingEnums.DeliveryStatus status);
}
