package com.igspharma.pos.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface PayerMemberRepository extends JpaRepository<PayerMember, UUID> {
    @Query("""
            select m from PayerMember m
            where (:payerId is null or m.payerId = :payerId)
              and (:q is null or lower(m.name) like lower(concat('%', cast(:q as string), '%'))
                   or m.memberNumber = :q)
            order by m.name
            """)
    Page<PayerMember> search(@Param("payerId") UUID payerId, @Param("q") String q, Pageable pageable);
}
