package com.igspharma.pos.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {
    @Query("""
            select c from Customer c
            where (:q is null or lower(c.name) like lower(concat('%', cast(:q as string), '%'))
                   or c.phone like concat('%', cast(:q as string), '%')
                   or lower(coalesce(c.code, '')) = lower(cast(:q as string)))
              and (:active is null or c.active = :active)
            """)
    Page<Customer> search(@Param("q") String q, @Param("active") Boolean active, Pageable pageable);
}
