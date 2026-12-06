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
public interface PayslipRepository extends JpaRepository<Payslip, UUID> {
    List<Payslip> findByRunIdOrderByEmployeeNameAsc(UUID runId);
    List<Payslip> findByEmployeeIdOrderByPeriodDesc(UUID employeeId);
    @Modifying
    @Query("delete from Payslip p where p.runId = :runId")
    int deleteRun(@Param("runId") UUID runId);
}
