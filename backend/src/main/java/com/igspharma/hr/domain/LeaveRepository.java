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
public interface LeaveRepository extends JpaRepository<Leave, UUID> {
    List<Leave> findAllByOrderByDateFromDesc();
    List<Leave> findByEmployeeIdOrderByDateFromDesc(UUID employeeId);
    @Query("select l from Leave l where l.status in :st and l.dateTo >= :from and l.dateFrom <= :to")
    List<Leave> overlapping(@Param("st") Collection<Leave.Status> st, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
