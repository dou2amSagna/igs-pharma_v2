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

    /** Client dont le WhatsApp ou le téléphone finit par ces 9 chiffres (numéro saisi avec ou sans indicatif). */
    @Query(value = """
            select * from customers
            where right(regexp_replace(coalesce(whatsapp, ''), '[^0-9]', '', 'g'), 9) = :digits
               or right(regexp_replace(coalesce(phone, ''), '[^0-9]', '', 'g'), 9) = :digits
            order by active desc, name
            limit 1
            """, nativeQuery = true)
    java.util.Optional<Customer> findByPhoneDigits(@Param("digits") String digits);
}
