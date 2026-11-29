package com.igspharma.platform.tenant;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantRepository extends JpaRepository<Tenant, UUID> {

    Optional<Tenant> findByCodeIgnoreCase(String code);

    boolean existsByCodeIgnoreCase(String code);

    @Query("""
            select t from Tenant t
            where (:status is null or t.status = :status)
              and (:q is null or lower(t.name) like lower(concat('%', cast(:q as string), '%'))
                   or lower(t.code) like lower(concat('%', cast(:q as string), '%'))
                   or lower(coalesce(t.city, '')) like lower(concat('%', cast(:q as string), '%')))
            """)
    Page<Tenant> search(@Param("q") String q, @Param("status") Tenant.Status status, Pageable pageable);

    /** Abonnements échus : date de fin dépassée alors que la pharmacie est encore active. */
    @Query("""
            select t from Tenant t
            where t.subscriptionEnd < :today and t.status in ('ACTIVE', 'TRIAL')
            order by t.subscriptionEnd
            """)
    List<Tenant> findExpiredNotUpdated(@Param("today") LocalDate today);

    @Query("""
            select t from Tenant t
            where t.subscriptionEnd between :today and :limit and t.status in ('ACTIVE', 'TRIAL')
            order by t.subscriptionEnd
            """)
    List<Tenant> findExpiringBetween(@Param("today") LocalDate today, @Param("limit") LocalDate limit);

    long countByStatus(Tenant.Status status);
}
