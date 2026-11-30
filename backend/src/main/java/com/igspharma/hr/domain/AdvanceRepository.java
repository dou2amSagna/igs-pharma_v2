package com.igspharma.hr.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@SuppressWarnings("unused")
public interface AdvanceRepository extends JpaRepository<Advance, UUID> {
    List<Advance> findAllByOrderByCreatedAtDesc();
    List<Advance> findByEmployeeIdOrderByCreatedAtDesc(UUID employeeId);
    List<Advance> findByEmployeeIdAndStatus(UUID employeeId, Advance.Status status);
    List<Advance> findBySlipId(UUID slipId);
    long countByStatus(Advance.Status status);
}
