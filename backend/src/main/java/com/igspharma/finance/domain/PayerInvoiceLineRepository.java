package com.igspharma.finance.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PayerInvoiceLineRepository extends JpaRepository<PayerInvoiceLine, UUID> {
    List<PayerInvoiceLine> findByInvoiceIdOrderBySaleDate(UUID invoiceId);

    void deleteByInvoiceId(UUID invoiceId);
}
