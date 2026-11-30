package com.igspharma.accounting.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@SuppressWarnings("unused")
public interface ChartAccountRepository extends JpaRepository<ChartAccount, UUID> {
    List<ChartAccount> findAllByOrderByCodeAsc();

    Optional<ChartAccount> findByCode(String code);
}
