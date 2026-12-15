package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CreditNoteRepository extends JpaRepository<CreditNote, UUID> {
    List<CreditNote> findBySaleId(UUID saleId);

    List<CreditNote> findBySaleIdIn(java.util.Collection<UUID> saleIds);

    List<CreditNote> findBySessionId(UUID sessionId);
}
