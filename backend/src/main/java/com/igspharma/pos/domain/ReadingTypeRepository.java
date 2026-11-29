package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReadingTypeRepository extends JpaRepository<ReadingType, UUID> {
    List<ReadingType> findAllByOrderBySortOrder();

    Optional<ReadingType> findByCode(String code);

    long count();
}
