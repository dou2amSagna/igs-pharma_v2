package com.igspharma.hr.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ScheduleRepository extends JpaRepository<Schedule, UUID> {
    List<Schedule> findByDateBetweenOrderByDateAscStartTimeAsc(LocalDate from, LocalDate to);

    List<Schedule> findByEmployeeIdAndDateBetweenOrderByDateAscStartTimeAsc(UUID employeeId, LocalDate from, LocalDate to);

    @Modifying
    @Query("delete from Schedule s where s.date between :from and :to")
    int deletePeriod(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
