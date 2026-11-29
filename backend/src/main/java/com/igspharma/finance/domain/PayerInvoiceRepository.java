package com.igspharma.finance.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface PayerInvoiceRepository extends JpaRepository<PayerInvoice, UUID> {
    Page<PayerInvoice> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
