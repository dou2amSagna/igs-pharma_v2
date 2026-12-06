package com.igspharma.regulatory.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface RxRegisterRepository extends JpaRepository<RxRegisterEntry, UUID> {

    @Query("""
            select e from RxRegisterEntry e
            where (cast(:from as timestamp) is null or e.dispensedAt >= :from)
              and (cast(:to as timestamp) is null or e.dispensedAt < :to)
              and (:schedule is null or e.drugSchedule = :schedule)
              and (:q is null or lower(e.registerNumber) like lower(concat('%', cast(:q as string), '%'))
                   or lower(e.patientName) like lower(concat('%', cast(:q as string), '%'))
                   or lower(coalesce(e.prescriberName, '')) like lower(concat('%', cast(:q as string), '%'))
                   or lower(e.productName) like lower(concat('%', cast(:q as string), '%'))
                   or lower(e.saleNumber) like lower(concat('%', cast(:q as string), '%')))
            order by e.dispensedAt desc, e.registerNumber desc
            """)
    Page<RxRegisterEntry> search(@Param("from") Instant from, @Param("to") Instant to, @Param("schedule") String schedule,
                                 @Param("q") String q, Pageable pageable);

    List<RxRegisterEntry> findBySaleId(UUID saleId);
}
