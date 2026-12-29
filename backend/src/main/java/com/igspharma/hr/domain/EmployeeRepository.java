package com.igspharma.hr.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EmployeeRepository extends JpaRepository<Employee, UUID> {
    List<Employee> findByStatusOrderByLastNameAscFirstNameAsc(Employee.Status status);

    List<Employee> findByStatusInOrderByStatusAscLastNameAscFirstNameAsc(Collection<Employee.Status> statuses);

    Optional<Employee> findByUserId(UUID userId);

    long countByStatusAndToCompleteTrue(Employee.Status status);
}
