package com.igspharma.hr.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PlanningRequestRepository extends JpaRepository<PlanningRequest, UUID> {
    List<PlanningRequest> findTop200ByOrderByCreatedAtDesc();

    List<PlanningRequest> findByEmployeeIdOrderByCreatedAtDesc(UUID employeeId);
}
