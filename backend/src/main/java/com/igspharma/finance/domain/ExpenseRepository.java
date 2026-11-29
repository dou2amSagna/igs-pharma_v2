package com.igspharma.finance.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ExpenseRepository extends JpaRepository<Expense, UUID> {
    @Query("""
            select e from Expense e
            where (:categoryId is null or e.categoryId = :categoryId)
              and (cast(:from as localdate) is null or e.expenseDate >= :from)
              and (cast(:to as localdate) is null or e.expenseDate <= :to)
              and (:status is null or e.status = :status)
            order by e.expenseDate desc, e.createdAt desc
            """)
    Page<Expense> search(@Param("categoryId") UUID categoryId, @Param("from") LocalDate from, @Param("to") LocalDate to,
                         @Param("status") FinanceEnums.ExpenseStatus status, Pageable pageable);

    List<Expense> findByStatusAndExpenseDateBetween(FinanceEnums.ExpenseStatus status, LocalDate from, LocalDate to);

    List<Expense> findBySessionIdAndStatus(UUID sessionId, FinanceEnums.ExpenseStatus status);
}
