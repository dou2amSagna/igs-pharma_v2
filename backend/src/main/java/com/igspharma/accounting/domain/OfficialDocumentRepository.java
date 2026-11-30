package com.igspharma.accounting.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@SuppressWarnings("unused")
public interface OfficialDocumentRepository extends JpaRepository<OfficialDocument, UUID> {
    List<OfficialDocument> findAllByOrderByValidUntilAscNameAsc();
}
