package com.igspharma.reference.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ReferenceValueRepository extends JpaRepository<ReferenceValue, UUID> {
    List<ReferenceValue> findByListTypeAndActiveTrueOrderBySortOrder(String listType);

    List<ReferenceValue> findAllByOrderByListTypeAscSortOrderAsc();

    boolean existsByListTypeAndCode(String listType, String code);
}
