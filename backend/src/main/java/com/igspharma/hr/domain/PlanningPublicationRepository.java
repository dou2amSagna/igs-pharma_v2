package com.igspharma.hr.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface PlanningPublicationRepository extends JpaRepository<PlanningPublication, UUID> {

    /** Publications qui couvrent au moins un jour de la période, la plus récente d'abord. */
    @Query("select p from PlanningPublication p where p.periodTo >= :from and p.periodFrom <= :to order by p.publishedAt desc")
    List<PlanningPublication> overlapping(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
