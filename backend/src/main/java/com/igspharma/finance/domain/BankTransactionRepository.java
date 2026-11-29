package com.igspharma.finance.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface BankTransactionRepository extends JpaRepository<BankTransaction, UUID> {
    Page<BankTransaction> findByBankAccountIdOrderByOperationDateDescCreatedAtDesc(UUID bankAccountId, Pageable pageable);

    @Query("select coalesce(sum(t.amount), 0) from BankTransaction t where t.bankAccountId = :accountId")
    long sumByAccount(@Param("accountId") UUID accountId);

    List<BankTransaction> findByDepositKindAndBusinessDate(FinanceEnums.DepositKind kind, LocalDate businessDate);
}
