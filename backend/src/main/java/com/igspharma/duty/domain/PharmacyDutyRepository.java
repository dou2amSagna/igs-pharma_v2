package com.igspharma.duty.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface PharmacyDutyRepository extends JpaRepository<PharmacyDuty, UUID> {

    /** Gardes qui chevauchent la période [from, to]. */
    @Query("select d from PharmacyDuty d where d.dateTo >= :from and d.dateFrom <= :to order by d.dateFrom")
    List<PharmacyDuty> overlapping(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
