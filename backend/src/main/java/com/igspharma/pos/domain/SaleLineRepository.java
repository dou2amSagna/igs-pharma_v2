package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SaleLineRepository extends JpaRepository<SaleLine, UUID> {
    List<SaleLine> findBySaleIdOrderByLineNo(UUID saleId);

    List<SaleLine> findBySaleIdIn(Collection<UUID> saleIds);

    void deleteBySaleId(UUID saleId);
}
