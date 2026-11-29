package com.igspharma.finance.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ChequeBookRepository extends JpaRepository<ChequeBook, UUID> {
    List<ChequeBook> findByBankAccountIdOrderByFirstNumber(UUID bankAccountId);
}
