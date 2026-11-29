package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CashCountRepository extends JpaRepository<CashCount, UUID> {
    List<CashCount> findBySessionId(UUID sessionId);

    Optional<CashCount> findBySessionIdAndKind(UUID sessionId, PosEnums.CountKind kind);
}
