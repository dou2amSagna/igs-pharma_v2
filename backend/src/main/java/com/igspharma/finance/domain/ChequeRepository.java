package com.igspharma.finance.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ChequeRepository extends JpaRepository<Cheque, UUID> {
    boolean existsByBankAccountIdAndNumber(UUID bankAccountId, int number);

    List<Cheque> findByChequeBookIdOrderByNumber(UUID chequeBookId);

    List<Cheque> findByBankAccountIdOrderByIssuedOnDescNumberDesc(UUID bankAccountId);
}
