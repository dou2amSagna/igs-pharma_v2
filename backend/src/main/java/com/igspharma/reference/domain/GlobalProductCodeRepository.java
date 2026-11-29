package com.igspharma.reference.domain;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface GlobalProductCodeRepository extends JpaRepository<GlobalProductCode, UUID> {
    List<GlobalProductCode> findByCode(String code);

    boolean existsByCodeTypeAndCode(CodeType codeType, String code);
}
