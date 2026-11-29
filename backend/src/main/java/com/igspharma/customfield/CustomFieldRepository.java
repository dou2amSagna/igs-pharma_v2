package com.igspharma.customfield;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CustomFieldRepository extends JpaRepository<CustomFieldDefinition, UUID> {

    List<CustomFieldDefinition> findByEntityTypeOrderBySortOrderAscLabelAsc(CustomFieldDefinition.EntityType type);

    Optional<CustomFieldDefinition> findByEntityTypeAndCode(CustomFieldDefinition.EntityType type, String code);
}
