package com.igspharma.finance.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExpenseCategoryRepository extends JpaRepository<ExpenseCategory, UUID> {
    List<ExpenseCategory> findAllByOrderBySortOrderAscLabelAsc();

    Optional<ExpenseCategory> findByCodeIgnoreCase(String code);

    long count();
}
