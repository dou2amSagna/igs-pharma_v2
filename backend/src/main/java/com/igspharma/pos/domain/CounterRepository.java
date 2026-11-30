package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CounterRepository extends JpaRepository<Counter, UUID> {
    List<Counter> findByActiveTrueOrderByAreaAscNumberAsc();

    Optional<Counter> findByNumberIgnoreCase(String number);

    List<Counter> findByCurrentSaleId(UUID saleId);
}
